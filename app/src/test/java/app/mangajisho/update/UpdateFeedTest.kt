package app.mangajisho.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFeedTest {

    private fun resource(name: String): String =
        javaClass.getResource("/update/$name")!!.readText(Charsets.UTF_8)

    private fun releaseJson(
        version: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        body: String = "",
        arm64: Boolean = true,
        universal: Boolean = true,
        notes: String? = null
    ): JSONObject {
        val assets = JSONArray()
        if (arm64) {
            assets.put(
                JSONObject()
                    .put("name", "MangaJisho-v$version-arm64-v8a.apk")
                    .put("size", 1000)
                    .put("digest", "sha256:" + "a".repeat(64))
                    .put("browser_download_url", "https://github.com/denkiusagi/MangaJisho/releases/download/v$version/a.apk")
            )
        }
        if (universal) {
            assets.put(
                JSONObject()
                    .put("name", "MangaJisho-v$version-universal.apk")
                    .put("size", 2000)
                    .put("digest", "sha256:" + "b".repeat(64))
                    .put("browser_download_url", "https://github.com/denkiusagi/MangaJisho/releases/download/v$version/u.apk")
            )
        }
        return JSONObject()
            .put("tag_name", "v$version")
            .put("name", "MangaJisho v$version")
            .put("draft", draft)
            .put("prerelease", prerelease)
            .put("published_at", "2026-12-06T21:50:57Z")
            .put("body", body)
            .put("assets", assets)
            .also { obj -> notes?.let { obj.put("body", it) } }
    }

    @Test
    fun `parses the real v0_1_0 release fixture`() {
        val releases = ReleaseFeedParser.parseReleases(resource("v0_1_0_release.json"))
        assertEquals(1, releases.size)
        val release = releases.single()
        assertEquals(AppVersion(0, 1, 0), release.version)
        assertEquals("MangaJisho v0.1.0", release.title)
        assertEquals("2026-12-06T21:50:57Z", release.publishedAt)
        assertEquals("", release.body)
        assertEquals(2, release.assets.size)
        val arm64 = release.assets.first { it.name == "MangaJisho-v0.1.0-arm64-v8a.apk" }
        assertEquals(57187105L, arm64.sizeBytes)
        assertEquals("8268a8ea430fb2af6fe189f6356971f3f94c788d92a0e1f037e5115c1ba9e60b", arm64.sha256)
        assertTrue(arm64.url.startsWith("https://github.com/denkiusagi/MangaJisho/releases/download/v0.1.0/"))
    }

    @Test
    fun `filters drafts and prereleases and keeps the ten newest versions`() {
        val array = JSONArray()
        array.put(releaseJson("9.0.0", prerelease = true))
        array.put(releaseJson("8.0.0", draft = true))
        for (patch in 0..12) array.put(releaseJson("0.$patch.0"))
        val releases = ReleaseFeedParser.parseReleases(array.toString())
        assertEquals(10, releases.size)
        assertEquals("0.12.0", releases.first().version.toString())
        assertEquals("0.3.0", releases.last().version.toString())
        assertTrue(releases.none { it.version.toString() == "9.0.0" || it.version.toString() == "8.0.0" })
    }

    @Test
    fun `a prerelease newer than every stable release is never selected`() {
        val releases = ReleaseFeedParser.parseReleases(
            JSONArray()
                .put(releaseJson("0.3.0", prerelease = true, body = "Beta"))
                .put(releaseJson("0.2.0", body = "Stable"))
                .toString()
        )
        assertEquals("0.2.0", releases.first().version.toString())
        assertTrue(releases.none { it.version.toString() == "0.3.0" })
    }

    @Test
    fun `parses digest only when it is a valid sha256`() {
        val json = JSONArray()
            .put(
                releaseJson("0.2.0").also { obj ->
                    val assets = obj.getJSONArray("assets")
                    (assets.get(0) as JSONObject).put("digest", "sha512:abc")
                    (assets.get(1) as JSONObject).remove("digest")
                }
            )
        val assets = ReleaseFeedParser.parseReleases(json.toString()).single().assets
        assertNull(assets[0].sha256)
        assertNull(assets[1].sha256)
    }

    @Test
    fun `selects arm64 on arm64 devices and universal elsewhere`() {
        val release = ReleaseFeedParser.parseReleases(resource("v0_1_0_release.json")).single()
        val arm64 = ReleaseAssetSelector.pick(release.assets, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("MangaJisho-v0.1.0-arm64-v8a.apk", arm64?.name)
        val universal = ReleaseAssetSelector.pick(release.assets, listOf("x86_64"))
        assertEquals("MangaJisho-v0.1.0-universal.apk", universal?.name)
    }

    @Test
    fun `an emulator that also advertises arm64 keeps picking the universal build`() {
        val release = ReleaseFeedParser.parseReleases(resource("v0_1_0_release.json")).single()
        val picked = ReleaseAssetSelector.pick(release.assets, listOf("x86_64", "arm64-v8a"))
        assertEquals("MangaJisho-v0.1.0-universal.apk", picked?.name)
    }

    @Test
    fun `falls back to universal when the arm64 asset is missing`() {
        val release = ReleaseFeedParser.parseReleases(
            JSONArray().put(releaseJson("0.2.0", arm64 = false)).toString()
        ).single()
        val picked = ReleaseAssetSelector.pick(release.assets, listOf("arm64-v8a"))
        assertEquals("MangaJisho-v0.2.0-universal.apk", picked?.name)
    }

    @Test
    fun `returns null when no matching apk exists`() {
        val release = ReleaseFeedParser.parseReleases(
            JSONArray().put(releaseJson("0.2.0", arm64 = true, universal = false)).toString()
        ).single()
        assertNull(ReleaseAssetSelector.pick(release.assets, listOf("x86_64")))
    }

    @Test
    fun `rejects non-github or non-https asset urls`() {
        assertTrue(ReleaseAssetSelector.isAllowedAssetUrl("https://github.com/a/b/releases/download/v1/x.apk"))
        assertFalse(ReleaseAssetSelector.isAllowedAssetUrl("http://github.com/a/b/x.apk"))
        assertFalse(ReleaseAssetSelector.isAllowedAssetUrl("https://evil.example/x.apk"))
        assertFalse(ReleaseAssetSelector.isAllowedAssetUrl("https://github.com.evil.example/x.apk"))
        val assets = listOf(
            ReleaseAsset("MangaJisho-v0.2.0-arm64-v8a.apk", "https://evil.example/x.apk", 10, null)
        )
        assertNull(ReleaseAssetSelector.pick(assets, listOf("arm64-v8a")))
    }

    @Test
    fun `parses the real changelog and keeps sections without headings`() {
        val sections = ChangelogParser.parse(resource("changelog.md"))
        val notes = sections[AppVersion(0, 1, 0)]
        assertNotNull(notes)
        assertTrue(notes!!.startsWith("First public release."))
        assertTrue(notes.contains("### Highlights"))
        assertTrue(notes.contains("**Look up Japanese text anywhere:**"))
        assertFalse(notes.contains("## 0.1.0"))
        assertFalse(notes.contains("# Changelog"))
    }

    @Test
    fun `parses dated headings and ignores non-version headings`() {
        val markdown = """
            # Changelog

            ## [0.2.0] - 2026-01-01

            Big changes.

            ### Details

            - one thing

            ## Unreleased

            Not a release.

            ## 0.1.0

            Old release.
        """.trimIndent()
        val sections = ChangelogParser.parse(markdown)
        assertEquals(setOf(AppVersion(0, 2, 0), AppVersion(0, 1, 0)), sections.keys)
        assertEquals("Big changes.\n\n### Details\n\n- one thing", sections[AppVersion(0, 2, 0)])
        assertEquals("Old release.", sections[AppVersion(0, 1, 0)])
    }

    @Test
    fun `merges notes from changelog first then release body`() {
        val raw = ReleaseFeedParser.parseReleases(
            JSONArray()
                .put(releaseJson("0.3.0", body = "Body three"))
                .put(releaseJson("0.2.0", body = "Only body two"))
                .put(releaseJson("0.1.0", body = ""))
                .toString()
        )
        val sections = mapOf(
            AppVersion(0, 3, 0) to "Changelog three",
            AppVersion(0, 2, 0) to "  "
        )
        val history = ReleaseFeedParser.mergeHistory(raw, sections)
        assertEquals(listOf("0.3.0", "0.2.0", "0.1.0"), history.map { it.version.toString() })
        assertEquals("Changelog three", history[0].notes)
        assertEquals("Only body two", history[1].notes)
        assertEquals("", history[2].notes)
        assertEquals(2, ReleaseFeedParser.mergeHistory(raw, sections, limit = 2).size)
    }

    @Test
    fun `feed json round trips`() {
        val release = ReleaseFeedParser.parseReleases(resource("v0_1_0_release.json")).single()
        val feed = UpdateFeed(
            releases = listOf(
                ReleaseEntry(
                    version = release.version,
                    tagName = release.tagName,
                    title = release.title,
                    publishedAt = release.publishedAt,
                    notes = "## Notes\n- **bold**",
                    assets = release.assets,
                    releaseBody = ""
                )
            ),
            fetchedAtMs = 1234L,
            etag = "\"abc\"",
            sourceTag = "v0.1.0"
        )
        val restored = UpdateJson.feedFromJson(UpdateJson.feedToJson(feed))
        assertEquals(feed, restored)
        assertNull(UpdateJson.feedFromJson("not json"))
        assertNull(UpdateJson.feedFromJson("{}"))
    }

    @Test
    fun `pending update json round trips`() {
        val pending = PendingUpdate(
            targetVersion = AppVersion(0, 3, 0),
            entries = listOf(
                ChangelogEntry(AppVersion(0, 3, 0), "Three", "2026-12-10T00:00:00Z"),
                ChangelogEntry(AppVersion(0, 2, 0), "Two")
            )
        )
        assertEquals(pending, UpdateJson.pendingFromJson(UpdateJson.pendingToJson(pending)))
        assertNull(UpdateJson.pendingFromJson("{}"))
        assertNull(UpdateJson.pendingFromJson("nope"))
    }

    @Test
    fun `release dates format as calendar days in utc`() {
        assertEquals("2026-12-06", formatReleaseDate("2026-12-06T21:50:57Z"))
        assertNull(formatReleaseDate(null))
        assertNull(formatReleaseDate(""))
        assertNull(formatReleaseDate("not a date"))
    }

    @Test
    fun `endpoints are pinned to the repository and https`() {
        val repo = UpdateEndpoints.DEFAULT_REPO
        assertEquals("denkiusagi/MangaJisho", repo)
        assertEquals(
            "https://api.github.com/repos/denkiusagi/MangaJisho/releases?per_page=30",
            UpdateEndpoints.releasesUrl(repo)
        )
        assertEquals(
            "https://raw.githubusercontent.com/denkiusagi/MangaJisho/v0.1.0/CHANGELOG.md",
            UpdateEndpoints.changelogUrl(repo, "v0.1.0")
        )
        assertEquals(
            "https://github.com/denkiusagi/MangaJisho/releases/tag/v0.1.0",
            UpdateEndpoints.releasePageUrl(repo, "v0.1.0")
        )
        assertFalse(UpdateEndpoints.validRepo("not-a-repo"))
        assertFalse(UpdateEndpoints.validRepo("a/b/c"))
        assertTrue(runCatching { UpdateEndpoints.releasesUrl("../evil") }.isFailure)
        assertTrue(runCatching { UpdateEndpoints.changelogUrl(repo, "../main") }.isFailure)
    }
}
