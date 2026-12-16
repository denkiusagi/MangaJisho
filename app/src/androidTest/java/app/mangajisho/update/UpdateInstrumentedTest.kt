package app.mangajisho.update

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mangajisho.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpdateInstrumentedTest {

    private lateinit var context: Context
    private lateinit var prefsName: String
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        prefsName = "mj_test_updates_${System.nanoTime()}"
        cacheDir = File(context.cacheDir, "mj_test_updates_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        cacheDir.deleteRecursively()
    }

    private fun newStore(): UpdateStore = UpdateStore(
        kv = SharedPrefsUpdateKeyValue(context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)),
        cacheFile = UpdateCacheFile(File(cacheDir, "feed.json"))
    )

    @Test
    fun updatePreferencesPersistAcrossStoreInstances() {
        val store = newStore()
        store.setSkippedVersion(AppVersion(0, 2, 0))
        store.setLastSeenVersion(AppVersion(0, 1, 0))
        store.setLastCheckMs(1234L)
        val pending = PendingUpdate(
            targetVersion = AppVersion(0, 2, 0),
            entries = listOf(ChangelogEntry(AppVersion(0, 2, 0), "Notes"))
        )
        store.savePendingUpdate(pending)

        val reopened = newStore()
        assertEquals(AppVersion(0, 2, 0), reopened.skippedVersion())
        assertEquals(AppVersion(0, 1, 0), reopened.lastSeenVersion())
        assertEquals(1234L, reopened.lastCheckMs())
        assertEquals(pending, reopened.pendingUpdate())

        reopened.setSkippedVersion(null)
        reopened.savePendingUpdate(null)
        assertEquals(null, newStore().skippedVersion())
        assertEquals(null, newStore().pendingUpdate())
    }

    @Test
    fun feedCachePersistsAcrossStoreInstances() {
        val feed = UpdateFeed(
            releases = listOf(
                ReleaseEntry(
                    AppVersion(0, 2, 0),
                    "v0.2.0",
                    "MangaJisho v0.2.0",
                    "2026-12-06T21:50:57Z",
                    "Notes",
                    listOf(
                        ReleaseAsset(
                            "MangaJisho-v0.2.0-arm64-v8a.apk",
                            "https://github.com/denkiusagi/MangaJisho/releases/download/v0.2.0/a.apk",
                            100,
                            "a".repeat(64)
                        )
                    )
                )
            ),
            fetchedAtMs = 42L,
            etag = "\"etag\"",
            sourceTag = "v0.2.0"
        )
        assertTrue(newStore().saveFeedCache(feed))
        assertEquals(feed, newStore().cachedFeed())
    }

    @Test
    fun apkInspectorValidatesTheInstalledApk() {
        val version = AppVersion.parse(BuildConfig.VERSION_NAME)
        assumeTrue("Only applies to builds with a release-style version name", version != null)
        val apk = File(context.applicationInfo.sourceDir)
        val inspector = ApkInspector(context)
        val metadata = inspector.inspect(apk)
        assertNotNull(metadata)
        assertEquals(context.packageName, metadata!!.packageName)
        assertTrue(metadata.signerDigests.isNotEmpty())
        val verified = inspector.verify(apk, version!!)
        assertEquals(context.packageName, verified.packageName)
    }

    @Test
    fun apkInspectorRejectsAnUnexpectedVersion() {
        val apk = File(context.applicationInfo.sourceDir)
        val inspector = ApkInspector(context)
        try {
            inspector.verify(apk, AppVersion(99, 0, 0))
            throw AssertionError("expected version rejection")
        } catch (e: UpdateVerificationException) {
            assertTrue(e.message!!.contains("expected version"))
        }
    }
}
