package app.mangajisho.update

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.mangajisho.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface InstallPhase {
    data object Idle : InstallPhase
    data object PermissionNeeded : InstallPhase
    data class Downloading(val bytesDone: Long, val bytesTotal: Long) : InstallPhase
    data object Verifying : InstallPhase
    data object Installing : InstallPhase
    data object AwaitingConfirmation : InstallPhase
}

val InstallPhase.isBusy: Boolean
    get() = this is InstallPhase.Downloading ||
        this is InstallPhase.Verifying ||
        this is InstallPhase.Installing ||
        this is InstallPhase.AwaitingConfirmation

data class UpdatePrompt(
    val release: ReleaseEntry,
    val installedVersion: AppVersion,
    val changelog: String,
    val releaseUrl: String,
    val apkSizeBytes: Long?
)

data class UpdateState(
    val canUpdate: Boolean = false,
    val installedVersion: AppVersion? = null,
    val history: List<ReleaseEntry> = emptyList(),
    val historyLoading: Boolean = false,
    val historyError: String? = null,
    val checking: Boolean = false,
    val checkError: String? = null,
    val lastCheckedMs: Long? = null,
    val latest: ReleaseEntry? = null,
    val prompt: UpdatePrompt? = null,
    val whatsNew: List<ChangelogEntry>? = null,
    val phase: InstallPhase = InstallPhase.Idle,
    val installError: String? = null
) {
    val updateAvailable: ReleaseEntry?
        get() {
            val installed = installedVersion ?: return null
            return latest?.takeIf { it.version > installed }
        }
}

class SharedPrefsUpdateKeyValue(private val prefs: SharedPreferences) : UpdateKeyValue {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.commit()
    }

    override fun getLong(key: String): Long? =
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun putLong(key: String, value: Long?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putLong(key, value)
        editor.commit()
    }
}

class UpdateManager(
    context: Context,
    private val store: UpdateStore,
    private val client: GitHubReleaseClient,
    private val downloader: UpdateDownloader,
    private val inspector: ApkInspector,
    private val installer: PackageInstallerController,
    private val repo: String,
    private val installedVersion: AppVersion?,
    private val canUpdate: Boolean,
    private val supportedAbis: List<String>,
    private val userAgent: String,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        UpdateState(
            canUpdate = canUpdate,
            installedVersion = installedVersion,
            lastCheckedMs = store.lastCheckMs()
        )
    )
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var started = false
    private var dismissedThisSession = false
    private var awaitingPermission = false
    private var checkJob: Job? = null
    private var periodicCheckJob: Job? = null
    private var installJob: Job? = null
    private var lastProgressEmitMs = 0L
    @Volatile
    private var pendingInstallVersion: AppVersion? = null

    fun onAppStart() {
        if (started) return
        started = true
        handleVersionOnLaunch()
        if (!canUpdate) return
        val cached = store.cachedFeed()
        if (cached != null) {
            _state.update {
                it.copy(
                    history = cached.releases,
                    latest = cached.latest,
                    lastCheckedMs = store.lastCheckMs() ?: it.lastCheckedMs
                )
            }
            evaluatePrompt(cached, force = false, createIfMissing = true)
        }
        refreshFeed(reportAsCheck = false, forcePrompt = false, auto = true, createPromptIfMissing = true)
        periodicCheckJob = scope.launch {
            while (true) {
                delay(UpdatePolicy.AUTO_CHECK_INTERVAL_MS)
                if (UpdatePolicy.shouldAutoCheck(store.lastCheckMs(), clock())) {
                    refreshFeed(
                        reportAsCheck = false,
                        forcePrompt = false,
                        auto = true,
                        createPromptIfMissing = true
                    )
                }
            }
        }
    }

    fun refreshHistory() {
        refreshFeed(reportAsCheck = false, forcePrompt = false, auto = false, createPromptIfMissing = false)
    }

    fun checkForUpdatesManually() {
        if (!canUpdate) return
        refreshFeed(reportAsCheck = true, forcePrompt = true, auto = false, createPromptIfMissing = true)
    }

    private fun refreshFeed(
        reportAsCheck: Boolean,
        forcePrompt: Boolean,
        auto: Boolean,
        createPromptIfMissing: Boolean
    ) {
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update {
                if (reportAsCheck) it.copy(checking = true, checkError = null)
                else it.copy(historyLoading = true, historyError = null)
            }
            try {
                val previous = store.cachedFeed()
                val result = withContext(Dispatchers.IO) {
                    client.fetchFeed(repo, userAgent, previous)
                }
                val feed = when (result) {
                    is FeedFetch.Updated -> result.feed
                    is FeedFetch.NotModified -> result.feed
                }
                withContext(Dispatchers.IO) { store.saveFeedCache(feed) }
                val now = clock()
                store.setLastCheckMs(now)
                _state.update {
                    it.copy(
                        history = feed.releases,
                        latest = feed.latest,
                        lastCheckedMs = now,
                        historyLoading = false,
                        historyError = null,
                        checkError = null
                    )
                }
                if (canUpdate) {
                    if (forcePrompt) {
                        evaluatePrompt(feed, force = true, createIfMissing = true)
                    } else if (createPromptIfMissing || _state.value.prompt != null) {
                        evaluatePrompt(feed, force = false, createIfMissing = createPromptIfMissing)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { android.util.Log.w("UpdateCheck", "check failed: ${e.message}") }
                val message = UpdateErrors.message(e)
                _state.update {
                    if (reportAsCheck) it.copy(checkError = message)
                    else if (!auto) it.copy(historyError = message) else it
                }
            } finally {
                _state.update {
                    it.copy(
                        checking = if (reportAsCheck) false else it.checking,
                        historyLoading = if (!reportAsCheck) false else it.historyLoading
                    )
                }
            }
        }
    }

    private fun evaluatePrompt(feed: UpdateFeed, force: Boolean, createIfMissing: Boolean) {
        if (!canUpdate) return
        val installed = installedVersion ?: return
        val latest = feed.latest
        val current = _state.value
        if (current.phase.isBusy || current.phase == InstallPhase.PermissionNeeded) return
        if (latest == null || latest.version <= installed) {
            if (current.prompt != null) _state.update { it.copy(prompt = null) }
            return
        }
        if (current.prompt != null) {
            if (current.prompt.release.version == latest.version) return
            _state.update { it.copy(prompt = buildPrompt(latest, feed, installed)) }
            return
        }
        if (!createIfMissing) return
        if (!force) {
            if (dismissedThisSession) return
            val skipped = store.skippedVersion()
            if (!UpdatePolicy.shouldPrompt(installed, latest.version, skipped, dismissedThisSession)) return
        } else if (latest.version <= installed) {
            return
        }
        _state.update { it.copy(prompt = buildPrompt(latest, feed, installed), installError = null) }
    }

    private fun buildPrompt(latest: ReleaseEntry, feed: UpdateFeed, installed: AppVersion): UpdatePrompt {
        val changelog = UpdatePolicy.combinedNotesBetween(feed.releases, installed, latest.version)
        val asset = ReleaseAssetSelector.pick(latest.assets, supportedAbis)
        return UpdatePrompt(
            release = latest,
            installedVersion = installed,
            changelog = changelog,
            releaseUrl = UpdateEndpoints.releasePageUrl(repo, latest.tagName),
            apkSizeBytes = asset?.sizeBytes?.takeIf { it > 0L }
        )
    }

    fun dismissPrompt() {
        if (_state.value.phase != InstallPhase.Idle) return
        dismissedThisSession = true
        awaitingPermission = false
        _state.update { it.copy(prompt = null, phase = InstallPhase.Idle, installError = null) }
    }

    fun skipPromptVersion() {
        if (_state.value.phase != InstallPhase.Idle) return
        val prompt = _state.value.prompt ?: return
        store.setSkippedVersion(prompt.release.version)
        dismissedThisSession = true
        _state.update { it.copy(prompt = null, phase = InstallPhase.Idle, installError = null) }
    }

    fun dismissWhatsNew() {
        _state.update { it.copy(whatsNew = null) }
    }

    fun onUpdateConfirmed() {
        val current = _state.value
        val prompt = current.prompt ?: return
        if (current.phase.isBusy) return
        if (current.phase == InstallPhase.PermissionNeeded) return
        val asset = ReleaseAssetSelector.pick(prompt.release.assets, supportedAbis)
        if (asset == null) {
            _state.update {
                it.copy(phase = InstallPhase.Idle, installError = "No update package is available for this device.")
            }
            return
        }
        startDownload(prompt, asset)
    }

    fun openInstallPermissionSettings() {
        val packageUri = Uri.parse("package:${appContext.packageName}")
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { appContext.startActivity(intent); true }.getOrDefault(false)
        if (!opened) {
            runCatching {
                appContext.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun cancelPermissionRequest() {
        if (_state.value.phase != InstallPhase.PermissionNeeded) return
        awaitingPermission = false
        pendingInstallVersion = null
        _state.update { it.copy(phase = InstallPhase.Idle, installError = null) }
    }

    fun onResume() {
        if (!awaitingPermission) return
        if (!installer.canInstallPackages()) return
        awaitingPermission = false
        val prompt = _state.value.prompt
        if (prompt == null) {
            _state.update { it.copy(phase = InstallPhase.Idle) }
            return
        }
        val asset = ReleaseAssetSelector.pick(prompt.release.assets, supportedAbis)
        if (asset == null) {
            _state.update {
                it.copy(
                    phase = InstallPhase.Idle,
                    installError = "No update package is available for this device."
                )
            }
            return
        }
        startDownload(prompt, asset)
    }

    private fun startDownload(prompt: UpdatePrompt, asset: ReleaseAsset) {
        if (installJob?.isActive == true) return
        val targetVersion = prompt.release.version
        installJob = scope.launch {
            lastProgressEmitMs = 0L
            _state.update {
                it.copy(
                    phase = InstallPhase.Downloading(0L, asset.sizeBytes),
                    installError = null
                )
            }
            try {
                val file = downloader.download(asset, targetVersion) { done, total ->
                    val now = System.currentTimeMillis()
                    if (done >= total || now - lastProgressEmitMs >= PROGRESS_EMIT_MS) {
                        lastProgressEmitMs = now
                        _state.update { state ->
                            if (state.phase is InstallPhase.Downloading) {
                                state.copy(phase = InstallPhase.Downloading(done.coerceAtMost(total), total))
                            } else {
                                state
                            }
                        }
                    }
                }
                _state.update { it.copy(phase = InstallPhase.Verifying) }
                withContext(Dispatchers.IO) { inspector.verify(file, targetVersion) }
                val entries = whatsNewEntriesFor(targetVersion)
                store.savePendingUpdate(PendingUpdate(targetVersion = targetVersion, entries = entries))
                _state.update { it.copy(phase = InstallPhase.Installing) }
                withContext(Dispatchers.IO) {
                    installer.install(file) {
                        pendingInstallVersion = targetVersion
                        _state.update { state -> state.copy(phase = InstallPhase.AwaitingConfirmation) }
                    }
                }
            } catch (e: CancellationException) {
                downloader.discard(targetVersion)
                _state.update {
                    it.copy(phase = InstallPhase.Idle, installError = null)
                }
                throw e
            } catch (e: UpdateVerificationException) {
                downloader.discard(targetVersion)
                store.savePendingUpdate(null)
                _state.update {
                    it.copy(
                        phase = InstallPhase.Idle,
                        installError = e.message ?: "The update file failed verification."
                    )
                }
            } catch (e: Exception) {
                runCatching { android.util.Log.w("UpdateInstall", "update failed: ${e.message}") }
                _state.update {
                    it.copy(phase = InstallPhase.Idle, installError = UpdateErrors.message(e))
                }
            }
        }
    }

    private fun whatsNewEntriesFor(targetVersion: AppVersion): List<ChangelogEntry> {
        val installed = installedVersion ?: return emptyList()
        val history = _state.value.history
        val between = UpdatePolicy.whatsNewBetween(history, installed, targetVersion)
        if (between.any { it.version == targetVersion }) return between
        val release = _state.value.prompt?.release?.takeIf { it.version == targetVersion }
        return listOf(
            ChangelogEntry(
                version = targetVersion,
                notes = release?.notes.orEmpty(),
                publishedAt = release?.publishedAt
            )
        ) + between
    }

    fun cancelDownload() {
        val job = installJob ?: return
        if (_state.value.phase is InstallPhase.Downloading || _state.value.phase is InstallPhase.Verifying) {
            job.cancel()
        } else if (_state.value.phase is InstallPhase.Installing) {
            job.cancel()
        }
    }

    fun onInstallResult(status: Int, message: String?) {
        if (status == PackageInstaller.STATUS_SUCCESS) {
            awaitingPermission = false
            pendingInstallVersion?.let(downloader::discard)
            pendingInstallVersion = null
            _state.update { it.copy(phase = InstallPhase.Idle, installError = null) }
            return
        }
        if (status == PackageInstaller.STATUS_FAILURE_BLOCKED && !installer.canInstallPackages()) {
            awaitingPermission = true
            _state.update {
                it.copy(
                    phase = InstallPhase.PermissionNeeded,
                    installError = "Android needs permission to install updates from MangaJisho."
                )
            }
            return
        }
        awaitingPermission = false
        pendingInstallVersion = null
        val friendly = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Update was cancelled."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installation was blocked by the system."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "The update conflicts with the installed app."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install the update."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update isn't compatible with this device."
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> "The installer timed out."
            else -> "The update couldn't be installed."
        }
        val detail = message?.trim()?.takeIf { it.isNotEmpty() && status != PackageInstaller.STATUS_FAILURE_ABORTED }
        _state.update {
            it.copy(
                phase = InstallPhase.Idle,
                installError = if (detail != null) "$friendly ($detail)" else friendly
            )
        }
    }

    fun onInstallLaunchFailure(message: String?) {
        onInstallResult(PackageInstaller.STATUS_FAILURE_BLOCKED, message)
    }

    private fun handleVersionOnLaunch() {
        val current = installedVersion
        val pending = store.pendingUpdate()
        if (current == null) {
            store.savePendingUpdate(null)
            return
        }
        val lastSeen = store.lastSeenVersion()
        if (lastSeen == null) {
            store.setLastSeenVersion(current)
            if (pending != null && pending.targetVersion > current) store.savePendingUpdate(null)
            return
        }
        if (current <= lastSeen) {
            if (current < lastSeen) store.setLastSeenVersion(current)
            if (pending != null) {
                if (pending.targetVersion == current) {
                    _state.update { it.copy(whatsNew = pending.entries) }
                }
                store.savePendingUpdate(null)
            }
            return
        }
        val cached = store.cachedFeed()
        val entries = when {
            pending != null && pending.targetVersion == current ->
                pending.entries.filter { it.version > lastSeen && it.version <= current }
                    .ifEmpty { pending.entries }
            else -> UpdatePolicy.whatsNewBetween(cached?.releases.orEmpty(), lastSeen, current)
        }.ifEmpty {
            listOf(ChangelogEntry(version = current, notes = "", publishedAt = null))
        }
        _state.update { it.copy(whatsNew = entries) }
        store.setLastSeenVersion(current)
        store.savePendingUpdate(null)
    }

    companion object {
        private const val PROGRESS_EMIT_MS = 100L

        fun create(context: Context): UpdateManager {
            val app = context.applicationContext
            val repo = BuildConfig.MJ_UPDATE_REPO.takeIf { UpdateEndpoints.validRepo(it) }
                ?: UpdateEndpoints.DEFAULT_REPO
            val prefs = app.getSharedPreferences("mangajisho_updates", Context.MODE_PRIVATE)
            val store = UpdateStore(
                kv = SharedPrefsUpdateKeyValue(prefs),
                cacheFile = UpdateCacheFile(File(app.filesDir, "updates/feed.json"))
            )
            val canUpdate = BuildConfig.BUILD_TYPE == "release" && app.packageName == "app.mangajisho"
            return UpdateManager(
                context = app,
                store = store,
                client = GitHubReleaseClient(),
                downloader = UpdateDownloader(File(app.cacheDir, "updates")),
                inspector = ApkInspector(app),
                installer = PackageInstallerController(app),
                repo = repo,
                installedVersion = AppVersion.parse(BuildConfig.VERSION_NAME),
                canUpdate = canUpdate,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
                userAgent = "MangaJisho/${BuildConfig.VERSION_NAME}"
            )
        }
    }
}
