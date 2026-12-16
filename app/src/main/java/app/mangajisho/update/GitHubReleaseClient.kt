package app.mangajisho.update

import app.mangajisho.net.BoundedStreams
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

data class TextResponse(
    val code: Int,
    val body: String,
    val etag: String?
)

interface TextTransport {
    fun get(url: String, headers: Map<String, String>): TextResponse
}

class UrlConnectionTextTransport : TextTransport {
    override fun get(url: String, headers: Map<String, String>): TextResponse {
        requireHttps(url)
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept-Charset", "utf-8")
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = if (stream == null) "" else stream.use { input ->
                val length = connection.contentLengthLong
                val max = if (code in 200..299) maxBytesFor(url) else ERROR_BODY_LIMIT
                BoundedStreams.readText(input, maxBytes = max, contentLength = length)
            }
            return TextResponse(
                code = code,
                body = body,
                etag = connection.getHeaderField("ETag")?.trim()?.ifEmpty { null }
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun maxBytesFor(url: String): Long =
        if (url.startsWith("https://api.github.com/")) MAX_JSON_BYTES else MAX_CHANGELOG_BYTES

    companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val MAX_JSON_BYTES = 2L * 1024L * 1024L
        const val MAX_CHANGELOG_BYTES = 1024L * 1024L
        const val ERROR_BODY_LIMIT = 4L * 1024L
    }
}

sealed interface FeedFetch {
    data class Updated(val feed: UpdateFeed) : FeedFetch
    data class NotModified(val feed: UpdateFeed) : FeedFetch
}

class GitHubReleaseClient(
    private val transport: TextTransport = UrlConnectionTextTransport(),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    fun fetchFeed(repo: String, userAgent: String, previous: UpdateFeed? = null): FeedFetch {
        val headers = buildMap {
            put("Accept", "application/vnd.github+json")
            put("X-GitHub-Api-Version", "2022-11-28")
            put("User-Agent", userAgent)
            previous?.etag?.takeIf { it.isNotBlank() }?.let { put("If-None-Match", it) }
        }
        val releasesResponse = transport.get(UpdateEndpoints.releasesUrl(repo), headers)
        if (releasesResponse.code == HttpURLConnection.HTTP_NOT_MODIFIED) {
            val cached = previous ?: throw IOException("GitHub returned 304 without a cached feed")
            val refreshed = cached.copy(fetchedAtMs = clock())
            return FeedFetch.NotModified(refreshed)
        }
        if (releasesResponse.code != HttpURLConnection.HTTP_OK) {
            throw IOException(githubError(releasesResponse))
        }
        val rawReleases = ReleaseFeedParser.parseReleases(releasesResponse.body)
        val now = clock()
        if (rawReleases.isEmpty()) {
            return FeedFetch.Updated(
                UpdateFeed(
                    releases = emptyList(),
                    fetchedAtMs = now,
                    etag = releasesResponse.etag,
                    sourceTag = null
                )
            )
        }
        val latestTag = rawReleases.first().tagName
        val sections = runCatching {
            val response = transport.get(
                UpdateEndpoints.changelogUrl(repo, latestTag),
                mapOf("User-Agent" to userAgent, "Accept" to "text/plain")
            )
            if (response.code == HttpURLConnection.HTTP_OK) ChangelogParser.parse(response.body) else emptyMap()
        }.getOrDefault(emptyMap())

        val releases = ReleaseFeedParser.mergeHistory(rawReleases, sections)
        return FeedFetch.Updated(
            UpdateFeed(
                releases = releases,
                fetchedAtMs = now,
                etag = releasesResponse.etag,
                sourceTag = latestTag
            )
        )
    }

    private fun githubError(response: TextResponse): String {
        val hint = when (response.code) {
            HttpURLConnection.HTTP_FORBIDDEN -> "GitHub rate limit reached"
            HttpURLConnection.HTTP_NOT_FOUND -> "Release feed not found"
            else -> "GitHub returned HTTP ${response.code}"
        }
        return "Couldn't check for updates: $hint"
    }
}

object UpdateEndpoints {
    const val DEFAULT_REPO = "denkiusagi/MangaJisho"
    const val RELEASES_PAGE_SIZE = 30
    private val segmentPattern = Regex("""[A-Za-z0-9_.-]+""")

    fun validRepo(repo: String): Boolean {
        val parts = repo.split('/')
        return parts.size == 2 && parts.all { part ->
            part.isNotEmpty() && part != "." && part != ".." && segmentPattern.matches(part)
        }
    }

    fun releasesUrl(repo: String): String {
        require(validRepo(repo)) { "Invalid update repository: $repo" }
        return "https://api.github.com/repos/$repo/releases?per_page=$RELEASES_PAGE_SIZE"
    }

    fun changelogUrl(repo: String, tag: String): String {
        require(validRepo(repo)) { "Invalid update repository: $repo" }
        return "https://raw.githubusercontent.com/$repo/${safeReleaseTag(tag)}/CHANGELOG.md"
    }

    fun releasePageUrl(repo: String, tag: String): String {
        require(validRepo(repo)) { "Invalid update repository: $repo" }
        return "https://github.com/$repo/releases/tag/${safeReleaseTag(tag)}"
    }

    private fun safeReleaseTag(tag: String): String =
        tag.trim().takeIf { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch in "._-" } }
            ?: throw IllegalArgumentException("Invalid release tag: $tag")
}

object UpdateErrors {
    fun message(error: Throwable): String = when (error) {
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "Connection timed out"
        is javax.net.ssl.SSLException -> "Secure connection failed"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "Something went wrong"
    }
}
