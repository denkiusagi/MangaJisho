package app.mangajisho.update

import org.json.JSONArray
import org.json.JSONObject

data class RawRelease(
    val version: AppVersion,
    val tagName: String,
    val title: String,
    val publishedAt: String?,
    val body: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<ReleaseAsset>
)

object ReleaseFeedParser {

    const val HISTORY_LIMIT = 10

    fun parseReleases(json: String, limit: Int = HISTORY_LIMIT): List<RawRelease> {
        val array = JSONArray(json)
        val parsed = ArrayList<RawRelease>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            if (obj.optBoolean("prerelease", false)) continue
            val tag = obj.optString("tag_name").trim()
            val version = AppVersion.parse(tag) ?: continue
            val assets = parseAssets(obj.optJSONArray("assets"))
            parsed += RawRelease(
                version = version,
                tagName = tag,
                title = obj.optString("name").trim().ifEmpty { tag },
                publishedAt = obj.optString("published_at").trim().ifEmpty { null },
                body = obj.optString("body").orEmpty(),
                draft = false,
                prerelease = false,
                assets = assets
            )
        }
        return parsed.sortedByDescending { it.version }.take(limit.coerceAtLeast(0))
    }

    private fun parseAssets(array: JSONArray?): List<ReleaseAsset> {
        if (array == null) return emptyList()
        val assets = ArrayList<ReleaseAsset>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val url = obj.optString("browser_download_url").trim().takeIf { it.isNotEmpty() } ?: continue
            val size = obj.optLong("size", 0L)
            val rawDigest = obj.optString("digest").trim()
            val digest = rawDigest
                .takeIf { it.startsWith("sha256:", ignoreCase = true) }
                ?.substring(7)
                ?.lowercase()
                ?.takeIf { hex -> hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' } }
            assets += ReleaseAsset(name = name, url = url, sizeBytes = size, sha256 = digest)
        }
        return assets
    }

    fun mergeHistory(
        releases: List<RawRelease>,
        changelogSections: Map<AppVersion, String>,
        limit: Int = HISTORY_LIMIT
    ): List<ReleaseEntry> = releases
        .sortedByDescending { it.version }
        .take(limit.coerceAtLeast(0))
        .map { release ->
            ReleaseEntry(
                version = release.version,
                tagName = release.tagName,
                title = release.title,
                publishedAt = release.publishedAt,
                notes = ChangelogParser.resolveNotes(changelogSections, release),
                assets = release.assets,
                releaseBody = release.body
            )
        }
}

object ReleaseAssetSelector {

    private const val ARM64_TOKEN = "arm64-v8a"
    private const val UNIVERSAL_TOKEN = "universal"

    fun pick(assets: List<ReleaseAsset>, supportedAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { asset ->
            asset.name.endsWith(".apk", ignoreCase = true) && isAllowedAssetUrl(asset.url)
        }
        fun find(token: String): ReleaseAsset? =
            apks.firstOrNull { it.name.contains(token, ignoreCase = true) }
        val arm64 = find(ARM64_TOKEN)
        val universal = find(UNIVERSAL_TOKEN)
        val primaryAbi = supportedAbis.firstOrNull()
        return if (primaryAbi.equals(ARM64_TOKEN, ignoreCase = true)) {
            arm64 ?: universal
        } else {
            universal
        }
    }

    fun isAllowedAssetUrl(url: String): Boolean = runCatching {
        val parsed = java.net.URI(url)
        parsed.scheme.equals("https", ignoreCase = true) &&
            parsed.host.equals("github.com", ignoreCase = true)
    }.getOrDefault(false)
}
