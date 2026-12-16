package app.mangajisho.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GitHubReleaseClientTest {

    private class FakeTransport : TextTransport {
        val requests = ArrayList<Pair<String, Map<String, String>>>()
        val responses = HashMap<String, TextResponse>()
        var error: IOException? = null

        override fun get(url: String, headers: Map<String, String>): TextResponse {
            requests += url to headers
            error?.let { throw it }
            return responses[url] ?: TextResponse(404, "", null)
        }
    }

    private fun releasesJson(vararg versions: String): String {
        val array = JSONArray()
        versions.forEach { version ->
            array.put(
                JSONObject()
                    .put("tag_name", "v$version")
                    .put("name", "MangaJisho v$version")
                    .put("draft", false)
                    .put("prerelease", false)
                    .put("published_at", "2026-12-06T21:50:57Z")
                    .put("body", "Release body $version")
                    .put(
                        "assets",
                        JSONArray().put(
                            JSONObject()
                                .put("name", "MangaJisho-v$version-arm64-v8a.apk")
                                .put("size", 100)
                                .put("digest", "sha256:" + "c".repeat(64))
                                .put(
                                    "browser_download_url",
                                    "https://github.com/denkiusagi/MangaJisho/releases/download/v$version/a.apk"
                                )
                        )
                    )
            )
        }
        return array.toString()
    }

    private val releasesUrl = UpdateEndpoints.releasesUrl(UpdateEndpoints.DEFAULT_REPO)

    @Test
    fun `fetches releases and notes from the changelog at the latest tag`() {
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(200, releasesJson("0.2.0", "0.1.0"), "\"etag-1\"")
            responses[UpdateEndpoints.changelogUrl(UpdateEndpoints.DEFAULT_REPO, "v0.2.0")] =
                TextResponse(200, "# Changelog\n\n## 0.2.0\n\nChangelog notes two\n\n## 0.1.0\n\nOld notes", null)
        }
        val client = GitHubReleaseClient(transport) { 5000L }
        val result = client.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "MangaJisho/test")
        val feed = (result as FeedFetch.Updated).feed
        assertEquals(5000L, feed.fetchedAtMs)
        assertEquals("\"etag-1\"", feed.etag)
        assertEquals("v0.2.0", feed.sourceTag)
        assertEquals(listOf("0.2.0", "0.1.0"), feed.releases.map { it.version.toString() })
        assertEquals("Changelog notes two", feed.releases[0].notes)
        assertEquals("Old notes", feed.releases[1].notes)

        val releaseHeaders = transport.requests.first().second
        assertEquals("application/vnd.github+json", releaseHeaders["Accept"])
        assertEquals("2022-11-28", releaseHeaders["X-GitHub-Api-Version"])
        assertEquals("MangaJisho/test", releaseHeaders["User-Agent"])
        assertNull(releaseHeaders["If-None-Match"])
        assertTrue(transport.requests[1].second["User-Agent"] == "MangaJisho/test")
    }

    @Test
    fun `falls back to the release body when changelog is missing`() {
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(200, releasesJson("0.2.0"), "\"etag-2\"")
        }
        val client = GitHubReleaseClient(transport) { 100L }
        val feed = (client.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "ua") as FeedFetch.Updated).feed
        assertEquals("Release body 0.2.0", feed.releases.single().notes)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `a changelog fetch failure keeps release bodies instead of failing the check`() {
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(200, releasesJson("0.2.0"), "\"etag-3\"")
            responses[UpdateEndpoints.changelogUrl(UpdateEndpoints.DEFAULT_REPO, "v0.2.0")] =
                TextResponse(500, "oops", null)
        }
        val client = GitHubReleaseClient(transport) { 100L }
        val feed = (client.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "ua") as FeedFetch.Updated).feed
        assertEquals("Release body 0.2.0", feed.releases.single().notes)
    }

    @Test
    fun `sends if-none-match and reuses the cached feed on 304`() {
        val previous = UpdateFeed(
            releases = listOf(
                ReleaseEntry(
                    AppVersion(0, 2, 0),
                    "v0.2.0",
                    "v0.2.0",
                    null,
                    "cached notes",
                    emptyList()
                )
            ),
            fetchedAtMs = 100L,
            etag = "\"abc\"",
            sourceTag = "v0.2.0"
        )
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(304, "", null)
        }
        val client = GitHubReleaseClient(transport) { 900L }
        val result = client.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "ua", previous)
        assertEquals("\"abc\"", transport.requests.single().second["If-None-Match"])
        val feed = (result as FeedFetch.NotModified).feed
        assertEquals(900L, feed.fetchedAtMs)
        assertEquals("cached notes", feed.releases.single().notes)
        assertEquals("\"abc\"", feed.etag)
    }

    @Test
    fun `reports github http errors`() {
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(403, "", null)
        }
        val client = GitHubReleaseClient(transport) { 1L }
        try {
            client.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "ua")
            throw AssertionError("expected failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("rate limit"))
        }
    }

    @Test
    fun `maps network errors to friendly messages`() {
        assertEquals("No internet connection", UpdateErrors.message(java.net.UnknownHostException("x")))
        assertEquals("Connection timed out", UpdateErrors.message(java.net.SocketTimeoutException("x")))
        assertEquals("Couldn't check for updates: nope", UpdateErrors.message(IOException("Couldn't check for updates: nope")))
    }

    @Test
    fun `empty release list produces an empty feed without a changelog request`() {
        val transport = FakeTransport().apply {
            responses[releasesUrl] = TextResponse(200, "[]", "\"e\"")
        }
        val feed = (GitHubReleaseClient(transport) { 7L }.fetchFeed(UpdateEndpoints.DEFAULT_REPO, "ua") as FeedFetch.Updated).feed
        assertTrue(feed.releases.isEmpty())
        assertEquals(1, transport.requests.size)
    }
}
