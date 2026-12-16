package app.mangajisho.update

import org.json.JSONArray
import org.json.JSONObject

object UpdateJson {

    fun feedToJson(feed: UpdateFeed): String {
        val root = JSONObject()
        root.put("fetchedAtMs", feed.fetchedAtMs)
        feed.etag?.let { root.put("etag", it) }
        feed.sourceTag?.let { root.put("sourceTag", it) }
        val releases = JSONArray()
        feed.releases.forEach { releases.put(releaseToJson(it)) }
        root.put("releases", releases)
        return root.toString()
    }

    fun feedFromJson(json: String): UpdateFeed? = runCatching {
        val root = JSONObject(json)
        val releases = ArrayList<ReleaseEntry>()
        val array = root.optJSONArray("releases") ?: return null
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val version = AppVersion.parse(obj.optString("version")) ?: continue
            val assets = ArrayList<ReleaseAsset>()
            val assetArray = obj.optJSONArray("assets") ?: JSONArray()
            for (j in 0 until assetArray.length()) {
                val asset = assetArray.optJSONObject(j) ?: continue
                val name = asset.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
                val url = asset.optString("url").trim().takeIf { it.isNotEmpty() } ?: continue
                assets += ReleaseAsset(
                    name = name,
                    url = url,
                    sizeBytes = asset.optLong("sizeBytes", 0L),
                    sha256 = asset.optString("sha256").trim().ifEmpty { null }
                )
            }
            releases += ReleaseEntry(
                version = version,
                tagName = obj.optString("tagName").trim().ifEmpty { version.tag },
                title = obj.optString("title").trim().ifEmpty { version.tag },
                publishedAt = obj.optString("publishedAt").trim().ifEmpty { null },
                notes = obj.optString("notes").orEmpty(),
                assets = assets,
                releaseBody = obj.optString("releaseBody").orEmpty()
            )
        }
        UpdateFeed(
            releases = releases.take(ReleaseFeedParser.HISTORY_LIMIT),
            fetchedAtMs = root.optLong("fetchedAtMs", 0L),
            etag = root.optString("etag").trim().ifEmpty { null },
            sourceTag = root.optString("sourceTag").trim().ifEmpty { null }
        )
    }.getOrNull()

    private fun releaseToJson(release: ReleaseEntry): JSONObject {
        val obj = JSONObject()
        obj.put("version", release.version.toString())
        obj.put("tagName", release.tagName)
        obj.put("title", release.title)
        release.publishedAt?.let { obj.put("publishedAt", it) }
        obj.put("notes", release.notes)
        obj.put("releaseBody", release.releaseBody)
        val assets = JSONArray()
        release.assets.forEach { asset ->
            val a = JSONObject()
            a.put("name", asset.name)
            a.put("url", asset.url)
            a.put("sizeBytes", asset.sizeBytes)
            asset.sha256?.let { a.put("sha256", it) }
            assets.put(a)
        }
        obj.put("assets", assets)
        return obj
    }

    fun pendingToJson(pending: PendingUpdate): String {
        val root = JSONObject()
        root.put("targetVersion", pending.targetVersion.toString())
        val entries = JSONArray()
        pending.entries.forEach { entry ->
            val obj = JSONObject()
            obj.put("version", entry.version.toString())
            obj.put("notes", entry.notes)
            entry.publishedAt?.let { obj.put("publishedAt", it) }
            entries.put(obj)
        }
        root.put("entries", entries)
        return root.toString()
    }

    fun pendingFromJson(json: String): PendingUpdate? = runCatching {
        val root = JSONObject(json)
        val target = AppVersion.parse(root.optString("targetVersion")) ?: return null
        val entries = ArrayList<ChangelogEntry>()
        val array = root.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val version = AppVersion.parse(obj.optString("version")) ?: continue
            entries += ChangelogEntry(
                version = version,
                notes = obj.optString("notes").orEmpty(),
                publishedAt = obj.optString("publishedAt").trim().ifEmpty { null }
            )
        }
        PendingUpdate(targetVersion = target, entries = entries)
    }.getOrNull()
}
