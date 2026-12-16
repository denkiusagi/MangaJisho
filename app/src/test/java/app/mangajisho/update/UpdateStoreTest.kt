package app.mangajisho.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UpdateStoreTest {

    private class MemoryKeyValue : UpdateKeyValue {
        val strings = HashMap<String, String>()
        val longs = HashMap<String, Long>()
        override fun getString(key: String): String? = strings[key]
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }
        override fun getLong(key: String): Long? = longs[key]
        override fun putLong(key: String, value: Long?) {
            if (value == null) longs.remove(key) else longs[key] = value
        }
    }

    private lateinit var root: File
    private lateinit var kv: MemoryKeyValue
    private lateinit var store: UpdateStore
    private lateinit var cacheFile: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("mj-update-store").toFile()
        cacheFile = File(root, "updates/feed.json")
        kv = MemoryKeyValue()
        store = UpdateStore(kv, UpdateCacheFile(cacheFile))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun release(version: String) = ReleaseEntry(
        version = AppVersion.parse(version)!!,
        tagName = "v$version",
        title = "v$version",
        publishedAt = "2026-12-06T21:50:57Z",
        notes = "Notes $version",
        assets = listOf(
            ReleaseAsset(
                "MangaJisho-v$version-arm64-v8a.apk",
                "https://github.com/denkiusagi/MangaJisho/releases/download/v$version/a.apk",
                1234,
                "a".repeat(64)
            )
        )
    )

    @Test
    fun `stores and clears version preferences`() {
        assertNull(store.skippedVersion())
        store.setSkippedVersion(AppVersion(0, 2, 0))
        assertEquals(AppVersion(0, 2, 0), store.skippedVersion())
        store.setSkippedVersion(null)
        assertNull(store.skippedVersion())

        assertNull(store.lastSeenVersion())
        store.setLastSeenVersion(AppVersion(0, 1, 0))
        assertEquals(AppVersion(0, 1, 0), store.lastSeenVersion())

        assertNull(store.lastCheckMs())
        store.setLastCheckMs(999L)
        assertEquals(999L, store.lastCheckMs())
    }

    @Test
    fun `stores and clears a pending update`() {
        assertNull(store.pendingUpdate())
        val pending = PendingUpdate(
            targetVersion = AppVersion(0, 2, 0),
            entries = listOf(ChangelogEntry(AppVersion(0, 2, 0), "Notes"))
        )
        store.savePendingUpdate(pending)
        assertEquals(pending, store.pendingUpdate())
        store.savePendingUpdate(null)
        assertNull(store.pendingUpdate())
    }

    @Test
    fun `writes and reads the feed cache atomically`() {
        assertNull(store.cachedFeed())
        val feed = UpdateFeed(
            releases = listOf(release("0.2.0"), release("0.1.0")),
            fetchedAtMs = 555L,
            etag = "\"tag\"",
            sourceTag = "v0.2.0"
        )
        assertTrue(store.saveFeedCache(feed))
        assertTrue(cacheFile.isFile)
        assertFalse(File(root, "updates/feed.json.tmp").exists())
        assertEquals(feed, store.cachedFeed())
    }

    @Test
    fun `a corrupt cache reads as absent`() {
        cacheFile.parentFile.mkdirs()
        cacheFile.writeText("{not json")
        assertNull(store.cachedFeed())
    }
}
