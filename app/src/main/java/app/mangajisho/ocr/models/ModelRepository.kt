package app.mangajisho.ocr.models

import android.content.Context
import android.os.StatFs
import android.util.Log
import app.mangajisho.BuildConfig
import app.mangajisho.net.BoundedStreams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * State of one model pack, as shown in Settings → OCR → Models.
 */
sealed interface ModelStatus {
    /** Nothing is on disk yet (and no bundled asset to fall back on). */
    data object Absent : ModelStatus

    /** Every file in the pack is present and the right size. */
    data object Installed : ModelStatus

    /** A download is in flight. [bytes]/[total] cover the whole pack. */
    data class Downloading(val bytes: Long, val total: Long) : ModelStatus {
        val fraction: Float
            get() = if (total <= 0L) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
    }

    /** The last download attempt failed; [message] is user-facing. */
    data class Failed(val message: String) : ModelStatus
}

/**
 * Raised when an engine or detector is asked to run before its weights are on
 * disk, so hosts can point the user at Settings → OCR → Models instead of
 * surfacing a raw file-not-found stack trace.
 */
class ModelsMissingException(
    val packId: String,
    val packTitle: String,
    val sizeBytes: Long
) : IllegalStateException("$packTitle models are not installed")

/**
 * Owns the on-device OCR weights.
 *
 * They live in `filesDir/models/<packId>/` and arrive one of two ways:
 *
 * 1. **Bundled dev builds** ([BuildConfig.MJ_BUNDLED_MODELS], on by default for
 *    `debug`, never for `release`) copy them out of `src/models/assets` on first
 *    use, so a dev build behaves exactly as it did before models were made
 *    optional.
 * 2. Otherwise they are downloaded from the pinned upstream revision in
 *    [ModelCatalogue], verified by SHA-256, and written to a `.part` file that is
 *    renamed into place only once it verifies — so a killed or corrupt download
 *    can never be mistaken for a good model.
 *
 * A file that is already installed is never overwritten, which is what lets the
 * bundled copy act as a plain fallback without clobbering a user's own download.
 *
 * @param rootOverride directory to keep packs in, instead of `filesDir/models`.
 *   Only tests pass this. It exists so a test that has to exercise "the model is
 *   gone" can create and delete packs somewhere disposable, rather than in the
 *   user's real model directory — the earlier version of `OcrSelectionReconcileTest`
 *   faked packs in place and its teardown deleted every pack, which silently wiped
 *   ~250 MB of real weights off the device it ran on.
 */
class ModelRepository(
    context: Context,
    rootOverride: File? = null
) {

    private val appContext = context.applicationContext
    private val root = rootOverride ?: File(appContext.filesDir, DIR_NAME)

    private val states = MutableStateFlow<Map<String, ModelStatus>>(emptyMap())
    private val locks = HashMap<String, Mutex>()

    /**
     * Files this process has already verified by hash (absolute paths), so the
     * bundled-copy repair hashes each file at most once per process instead of
     * on every engine warm-up.
     */
    private val repaired = HashSet<String>()

    /** Corrupt files a bundled reinstall already failed to fix — retry next process. */
    private val repairFailed = HashSet<String>()

    /**
     * Incremented by every mutation so Compose can observe that *something*
     * changed, even when the resulting status map is `.equals()` to the previous
     * one.
     *
     * This is not redundant with [status]: `MutableStateFlow` conflates a value
     * that equals the current one, and it never emits. Deleting a pack that was
     * installed on disk but never recorded in `states` (the normal case — the
     * files were written by `installFromBundle` in an earlier process, or copied
     * by an older build) produced `states - packId`, which equals the current map
     * because the key was never there. No emission, so no recomposition, so the
     * row stayed on "Ready / Delete" forever even though the files were gone.
     * The version counter always changes, so the row always refreshes.
     */
    private val _statusVersion = MutableStateFlow(0L)

    /** Per-pack download/installation state, keyed by [ModelPack.id]. */
    val status: StateFlow<Map<String, ModelStatus>> = states.asStateFlow()

    /**
     * Changes whenever any pack's on-disk state may have changed. Collect this
     * (not [status]) to drive recomposition of anything calling [statusOf].
     */
    val statusVersion: StateFlow<Long> = _statusVersion.asStateFlow()

    private fun bump() {
        _statusVersion.value = _statusVersion.value + 1
    }

    /** True when this build can satisfy models from packaged assets. */
    val modelsAreBundled: Boolean get() = BuildConfig.MJ_BUNDLED_MODELS

    private fun lockFor(packId: String): Mutex =
        synchronized(locks) { locks.getOrPut(packId) { Mutex() } }

    /**
     * Background scope for the one-shot bundled pre-install. Separate from any
     * UI scope so the copy survives the screen that triggered it.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // Only for the real model directory: the legacy-layout migration deletes
        // pre-download directories in `filesDir`, which has nothing to do with a
        // scratch root a test passes in.
        if (rootOverride == null) migrateLegacyLayout()
    }

    /**
     * Schedules the bundled-model pre-install on a background scope. Idempotent.
     *
     * Called from `Application.onCreate`, so a dev build is fully populated
     * before any screen reads the disk. The copy used to happen only inside
     * [prepare], i.e. lazily on an engine's first initialise — which is almost
     * never for a pack you are not currently using, so Settings → OCR read the
     * disk, saw nothing, and offered a Download button for weights that were in
     * the APK all along. That defeats the point of the `mjBundleModels` dev
     * build. Off the main thread; [installFromBundle] skips anything already
     * present, so calling this again costs a few stat calls, not 152 MB.
     */
    fun preinstallBundledModels() {
        if (modelsAreBundled) scope.launch { installBundledModels() }
    }

    /**
     * Copies every bundled pack onto disk, so a dev build is fully populated
     * before the user asks for anything.
     *
     * Previously the copy only happened inside [prepare], i.e. lazily, when an
     * engine was first initialised — which is almost never for a pack you are
     * not currently using. Settings → OCR then read the disk, saw nothing, and
     * greed out every row and offered a Download button for weights that were
     * sitting in the APK all along. That defeats the whole point of the
     * `mjBundleModels` dev build, so it now happens once at startup instead.
     *
     * Off the main thread and idempotent: [installFromBundle] skips any spec
     * already present with the right length, so subsequent launches cost a few
     * stat calls rather than another 152 MB copy. No-op in download-only builds.
     */
    suspend fun installBundledModels() {
        if (!modelsAreBundled) return
        for (pack in ModelCatalogue.packs) {
            // Locked per pack so a concurrent prepare() for the same pack cannot
            // interleave its asset copy with ours (both write the same .part).
            lockFor(pack.id).withLock { installFromBundle(pack) }
            // A cancelled scope (app teardown) should not keep copying.
            currentCoroutineContext().ensureActive()
        }
    }

    /**
     * Releases the pre-download layout, where each engine copied its weights out
     * of the APK into `filesDir/ocr_*`. Nothing reads those directories any more
     * (everything resolves through `filesDir/models`), so on upgrade they are
     * dead weight — ~152 MB of orphaned files on a device that had run an older
     * build. Runs once per install; the bundled assets live in the APK, so
     * deleting the copies never removes the only copy of a model.
     */
    private fun migrateLegacyLayout() {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        // The engine/manager objects each construct a repository; without this
        // two instances can both see the flag unset and race the same deletions.
        synchronized(LEGACY_MIGRATION_LOCK) {
            if (prefs.getBoolean(KEY_MIGRATED, false)) return
            var freed = 0L
            for (name in LEGACY_DIRS) {
                val dir = File(appContext.filesDir, name)
                if (!dir.isDirectory) continue
                freed += dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                if (dir.deleteRecursively()) {
                    Log.i(TAG, "Removed legacy model directory $name")
                }
            }
            prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
            if (freed > 0) Log.i(TAG, "Freed ${formatBytes(freed)} of legacy model files")
        }
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    fun fileFor(packId: String, spec: ModelSpec): File =
        File(File(root, packId), spec.fileName)

    /**
     * Installed means "present with the expected length". Length is a cheap
     * proxy; the authoritative SHA-256 check happens on download, and bundled
     * assets are trusted because they shipped inside the APK.
     */
    fun isInstalled(spec: ModelSpec, packId: String): Boolean {
        val file = fileFor(packId, spec)
        return file.isFile && file.length() == spec.sizeBytes
    }

    fun isPackInstalled(pack: ModelPack): Boolean =
        pack.specs.all { isInstalled(it, pack.id) }

    /**
     * Aggregated [ModelStatus] for [pack].
     *
     * Reads [states] directly, so it is only meaningful while recomposing from
     * [statusVersion] — see that property for why the diffable map alone cannot
     * drive recomposition.
     */
    fun statusOf(pack: ModelPack): ModelStatus {
        val live = states.value[pack.id]
        if (live is ModelStatus.Downloading || live is ModelStatus.Failed) return live
        return if (isPackInstalled(pack)) ModelStatus.Installed else ModelStatus.Absent
    }

    // ------------------------------------------------------------------
    // Preparation (called by engines before they load)
    // ------------------------------------------------------------------

    /**
     * Verifies [pack]'s installed files against their pinned SHA-256, and
     * reinstalls any corrupt one from the bundled assets.
     *
     * Length alone cannot tell a truncated rewrite from a good copy, so in a
     * bundled build the packaged asset is the authority: the first use in a
     * process hashes each file once and quietly replaces the bad ones. A
     * download-only build has no clean source to repair from, so it keeps the
     * cheap length-only check; a corrupt download there fails at model load and
     * the user resolves it by deleting and re-downloading the pack.
     *
     * Set [holdsLock] when the caller already holds [lockFor]`(`[pack]`.id)`
     * (the non-reentrant mutex would deadlock).
     */
    private suspend fun verifyAgainstBundle(pack: ModelPack, holdsLock: Boolean = false) {
        if (!modelsAreBundled) return
        if (corruptSpecs(pack).isEmpty()) return
        val repair = { repairSpecs(pack) }
        if (holdsLock) repair() else lockFor(pack.id).withLock { repair() }
    }

    /**
     * Specs whose installed file is missing, short, or got the wrong SHA-256,
     * with every good file recorded in [repaired] on the way through so this
     * hashes each file at most once per process.
     */
    private fun corruptSpecs(pack: ModelPack): List<ModelSpec> =
        pack.specs.filter { spec ->
            val file = fileFor(pack.id, spec)
            if (synchronized(repaired) { file.absolutePath in repaired }) {
                return@filter false
            }
            val good = file.isFile && file.length() == spec.sizeBytes &&
                runCatching { sha256(file).equals(spec.sha256, ignoreCase = true) }
                    .getOrDefault(false)
            if (good) {
                synchronized(repaired) { repaired.add(file.absolutePath) }
                false
            } else {
                true
            }
        }

    /**
     * Rewrites the corrupt files from the bundled assets. Callers hold
     * `lockFor`(`[pack]`.id)` — the delete/rewrite must not interleave with
     * another instance's copy. Specs whose repair already failed once this
     * process are skipped, so a genuinely unrecoverable state does not re-copy
     * on every engine warm-up.
     */
    private fun repairSpecs(pack: ModelPack) {
        for (spec in corruptSpecs(pack)) {
            val file = fileFor(pack.id, spec)
            if (synchronized(repairFailed) { file.absolutePath in repairFailed }) continue
            Log.w(TAG, "${spec.fileName} failed verification; reinstalling from bundled assets")
            file.delete()
            installFromBundle(pack)
        }
        for (spec in pack.specs) {
            val file = fileFor(pack.id, spec)
            if (file.isFile && file.length() == spec.sizeBytes) {
                synchronized(repaired) { repaired.add(file.absolutePath) }
            } else {
                synchronized(repairFailed) { repairFailed.add(file.absolutePath) }
            }
        }
    }

    /**
     * Makes sure [packId]'s files are on disk, falling back to the bundled
     * assets when this build has them. Returns false when the pack is neither
     * downloaded nor bundled; callers then let [requireFile] raise
     * [ModelsMissingException].
     */
    suspend fun prepare(packId: String): Boolean = withContext(Dispatchers.IO) {
        val pack = ModelCatalogue.pack(packId) ?: return@withContext true
        if (isPackInstalled(pack)) {
            verifyAgainstBundle(pack)
            return@withContext true
        }
        lockFor(packId).withLock {
            if (isPackInstalled(pack)) {
                verifyAgainstBundle(pack, holdsLock = true)
                true
            } else {
                installFromBundle(pack)
            }
        }
    }

    /**
     * Copies any missing packaged asset into place. No-op in download-only
     * builds. Files already present are left untouched.
     */
    fun installFromBundle(pack: ModelPack): Boolean {
        if (!modelsAreBundled) return false
        var complete = true
        for (spec in pack.specs) {
            if (isInstalled(spec, pack.id)) continue
            val target = fileFor(pack.id, spec)
            val tmp = File(target.parentFile, spec.fileName + ".part")
            try {
                target.parentFile?.mkdirs()
                // Write to a temp name and rename so a crash mid-copy can't leave
                // a half-written file that later looks installed.
                appContext.assets.open(spec.assetPath).use { input ->
                    tmp.outputStream().use { output ->
                        BoundedStreams.copy(input, output, spec.sizeBytes)
                    }
                }
                if (tmp.length() != spec.sizeBytes) {
                    throw IOException("Bundled ${spec.fileName} is truncated")
                }
                if (!tmp.renameTo(target)) throw IOException("Could not install ${spec.fileName}")
                Log.i(TAG, "Installed ${spec.id} from bundled assets (${spec.sizeBytes} B)")
            } catch (e: Exception) {
                Log.w(TAG, "Bundled asset unavailable for ${spec.id}", e)
                tmp.delete()
                complete = false
            }
        }
        if (complete) {
            states.value = states.value + (pack.id to ModelStatus.Installed)
            bump()
        }
        return complete
    }

    // ------------------------------------------------------------------
    // Download
    // ------------------------------------------------------------------

    /**
     * Downloads every file of [pack] that is not already installed, verifying
     * each against its pinned SHA-256, and publishes progress into [status].
     *
     * @param onProgress invoked with (packBytesDone, packBytesTotal)
     */
    suspend fun download(
        pack: ModelPack,
        onProgress: ((Long, Long) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        lockFor(pack.id).withLock {
            val total = pack.sizeBytes
            val already = pack.specs.filter { isInstalled(it, pack.id) }.sumOf { it.sizeBytes }
            val publish: (Long) -> Unit = { bytes ->
                val done = already + bytes
                states.value = states.value + (pack.id to ModelStatus.Downloading(done, total))
                bump()
                onProgress?.invoke(done, total)
            }
            publish(0L)
            try {
                for (spec in pack.specs) {
                    if (isInstalled(spec, pack.id)) continue
                    downloadSpec(pack.id, spec, publish)
                }
                states.value = states.value + (pack.id to ModelStatus.Installed)
                bump()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Download of pack ${pack.id} failed", e)
                states.value = states.value +
                    (pack.id to ModelStatus.Failed(userMessage(e)))
                bump()
                throw e
            }
        }
    }

    /** Downloads one spec to its final name, verifying before the rename. */
    private suspend fun downloadSpec(
        packId: String,
        spec: ModelSpec,
        onProgress: (Long) -> Unit
    ) {
        val target = fileFor(packId, spec)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, spec.fileName + ".part")
        requireFreeSpace(spec.sizeBytes)

        // A .part that is already full-length cannot be resumed (the server
        // answers a `bytes=<size>-` request with 416 and every retry fails
        // identically), but the bytes may be the completed transfer. Finalize it
        // directly; on a checksum mismatch it is dropped and the transfer
        // restarts from zero — there is no way to resume it, so keeping it
        // wedges every retry.
        if (part.isFile && part.length() == spec.sizeBytes) {
            if (tryFinalize(part, target, spec)) {
                onProgress(spec.sizeBytes)
                return
            }
            part.delete()
        }

        // Resume an interrupted transfer rather than restarting: servers that
        // ignore Range reply 200 with the full body, which we handle by
        // overwriting the partial file from the beginning.
        var resumeFrom = if (part.isFile) part.length() else 0L
        if (resumeFrom > spec.sizeBytes) {
            part.delete()
            resumeFrom = 0L
        }

        val connection = (URL(spec.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK &&
                code != HttpURLConnection.HTTP_PARTIAL
            ) {
                throw IOException("HTTP $code while downloading ${spec.fileName}")
            }
            if (code == HttpURLConnection.HTTP_OK) resumeFrom = 0L

            val downloadContext = currentCoroutineContext()
            var written = resumeFrom
            connection.inputStream.buffered().use { input ->
                FileOutputStream(part, resumeFrom > 0).use { output ->
                    val remaining = spec.sizeBytes - resumeFrom
                    BoundedStreams.copy(
                        input = input,
                        output = output,
                        maxBytes = remaining,
                        contentLength = connection.contentLengthLong
                    ) { copied ->
                        downloadContext.ensureActive()
                        written = resumeFrom + copied
                        onProgress(written)
                    }
                    output.fd.sync()
                }
            }

            if (part.length() != spec.sizeBytes) {
                throw IOException(
                    "${spec.fileName}: expected ${spec.sizeBytes} B, got ${part.length()} B"
                )
            }
            if (!tryFinalize(part, target, spec)) {
                throw IOException("${spec.fileName}: checksum mismatch")
            }
            Log.i(TAG, "Downloaded and verified ${spec.id}")
        } catch (e: Exception) {
            // Keep the .part file so an interrupted transfer can resume; drop it
            // only when the bytes are unusable (wrong length/checksum) or when
            // the server refused the resume (416 — the part is full-length, the
            // state tryFinalize already clears).
            if (e is BoundedStreams.SizeLimitExceededException) part.delete()
            if (e is IOException && e.message?.contains("expected") == true) part.delete()
            if (e is IOException && e.message?.contains("checksum") == true) part.delete()
            if (e is IOException && e.message?.contains("416") == true) part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Verifies a full-length file against [spec] and moves it into place.
     * Returns false when the bytes do not verify — the caller decides whether to
     * delete ([part] stays on disk for the checksum-mismatch messaging path).
     */
    private fun tryFinalize(candidate: File, target: File, spec: ModelSpec): Boolean {
        if (!sha256(candidate).equals(spec.sha256, ignoreCase = true)) return false
        if (!candidate.renameTo(target)) return false
        return true
    }

    /** Fails early with a readable message rather than dying mid-download. */
    private fun requireFreeSpace(needed: Long) {
        val available = runCatching { StatFs(appContext.filesDir.absolutePath).availableBytes }
            .getOrElse { Long.MAX_VALUE }
        // 5% headroom so the rename and the rest of the app still have room.
        val required = needed + needed / 20
        if (available < required) {
            throw IOException(
                "Not enough free space: need ${formatBytes(required)}, " +
                    "have ${formatBytes(available)}"
            )
        }
    }

    // ------------------------------------------------------------------
    // Consumption by engines
    // ------------------------------------------------------------------

    /**
     * Absolute path of [spec] for the runtime to open, or throws
     * [ModelsMissingException] naming the pack the user has to download.
     */
    fun requireFile(packId: String, spec: ModelSpec): File {
        val file = fileFor(packId, spec)
        if (!file.isFile || file.length() != spec.sizeBytes) {
            val pack = ModelCatalogue.pack(packId)
            throw ModelsMissingException(packId, pack?.title ?: packId, pack?.sizeBytes ?: 0L)
        }
        return file
    }

    /** Reads a text model file (vocabularies, dictionaries) as UTF-8. */
    fun readText(packId: String, spec: ModelSpec): String =
        requireFile(packId, spec).readText(Charsets.UTF_8)

    // ------------------------------------------------------------------
    // Deletion
    // ------------------------------------------------------------------

    /**
     * Removes [pack]'s downloaded files and reports whether anything was
     * actually removed.
     *
     * Runs on [Dispatchers.IO] because this walks a tree that can be ~116 MB.
     * The result matters: a silently ignored `deleteRecursively()` failure looks
     * exactly like success in the UI, which is how a broken Delete button can go
     * unnoticed.
     *
     * Note that in a bundled dev build the weights still live in the APK, so the
     * next `prepare()` restores them from assets. That is expected, and the UI
     * says so; use the download-only build to test real removal.
     */
    suspend fun delete(pack: ModelPack): Boolean = withContext(Dispatchers.IO) {
        val dir = File(root, pack.id)
        // Drop the entry first so a download in flight cannot immediately
        // repopulate the status we are about to clear.
        states.value = states.value - pack.id
        bump()
        if (!dir.exists()) {
            Log.i(TAG, "Nothing to delete for pack ${pack.id}")
            return@withContext false
        }
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val ok = dir.deleteRecursively()
        if (!ok || dir.exists()) {
            Log.w(TAG, "Failed to fully delete pack ${pack.id}")
            return@withContext false
        }
        Log.i(TAG, "Deleted pack ${pack.id} (freed ${formatBytes(bytes)})")
        true
    }

    /** Total bytes currently occupied under the models directory. */
    fun installedBytes(): Long =
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        private const val TAG = "ModelRepository"
        private const val DIR_NAME = "models"
        private const val PREFS = "mangajisho_models"
        private const val KEY_MIGRATED = "legacy_layout_removed"

        /**
         * Model directories used before models became downloadable. Kept only so
         * [migrateLegacyLayout] can clean them up on upgrade.
         */
        val LEGACY_DIRS = listOf("ocr_baberu", "ocr_det", "ocr_fast", "ocr_ppocrv6")

        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val BUFFER = 64 * 1024
        private const val USER_AGENT = "MangaJisho/1.0 (Android)"

        /** Serialises the one-shot legacy-layout migration across instances. */
        private val LEGACY_MIGRATION_LOCK = Any()

        /**
         * Human-readable size, e.g. "12.5 MB". Whole values drop the fraction
         * ("1 MB" rather than "1.0 MB") and the decimal separator is always a
         * dot, so a comma-decimal locale cannot make 12.5 MB read as 1250 MB.
         */
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return trimFraction(mb, 1) + " MB"
            return trimFraction(mb / 1024.0, 2) + " GB"
        }

        /** Formats with [decimals] places, then drops a trailing ".0"/".00". */
        private fun trimFraction(value: Double, decimals: Int): String {
            val text = String.format(Locale.US, "%.${decimals}f", value)
            if (!text.contains('.')) return text
            return text.trimEnd('0').trimEnd('.')
        }

        /**
         * Turns a raw network exception into something worth showing a user.
         * "Unable to resolve host ..." and bare socket timeouts are unhelpful;
         * the actionable case is almost always "no working connection".
         */
        fun userMessage(e: Throwable): String = when (e) {
            is java.net.UnknownHostException -> "No internet connection"
            is java.net.SocketTimeoutException -> "Connection timed out"
            is javax.net.ssl.SSLException -> "Secure connection failed"
            else -> e.message?.takeIf { it.isNotBlank() } ?: "Download failed"
        }

        /** SHA-256 of a file, lowercase hex. */
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered(BUFFER).use { input ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
