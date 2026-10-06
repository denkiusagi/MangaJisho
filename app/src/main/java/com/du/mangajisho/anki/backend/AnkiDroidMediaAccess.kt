package com.du.mangajisho.anki.backend

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.du.mangajisho.anki.AnkiLog

/**
 * Reads AnkiDroid's `collection.media` files through a Storage Access Framework
 * folder grant instead of the Play-restricted "All files access"
 * (MANAGE_EXTERNAL_STORAGE) permission. AnkiDroid's content provider is
 * insert-only for media, so a persisted SAF tree is the only permission-free
 * way to display images on cards the app did not create.
 *
 * The user grants the folder once (Settings → Anki → AnkiDroid access); the
 * URI is persisted with a read grant. Both picking the `AnkiDroid` folder (the
 * `collection.media` child is located automatically) and picking
 * `collection.media` itself work.
 */
object AnkiDroidMediaAccess {
    private const val TAG = "AnkiDroid"
    private const val PREFS = "mangajisho_anki_media"
    private const val KEY_TREE_URI = "saf_tree_uri"

    /** Cached resolved `collection.media` document id for [cachedTree]. */
    @Volatile
    private var cachedTree: Uri? = null

    @Volatile
    private var cachedMediaDirId: String? = null

    /** The persisted tree URI, or null when not granted / revoked. */
    fun treeUri(context: Context): Uri? {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null) ?: return null
        val uri = Uri.parse(saved)
        val stillGranted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        return uri.takeIf { stillGranted }
    }

    fun isGranted(context: Context): Boolean = treeUri(context) != null

    /** Persists a read grant for [uri] (from `OpenDocumentTree`). */
    fun setTreeUri(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        cachedTree = null
        cachedMediaDirId = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TREE_URI, uri.toString()).apply()
    }

    fun clear(context: Context) {
        treeUri(context)?.let { uri ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        cachedTree = null
        cachedMediaDirId = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_TREE_URI).apply()
    }

    /** Bytes of [fileName] in the granted `collection.media`, or null. */
    fun read(context: Context, fileName: String): ByteArray? {
        if (!isSafeName(fileName)) return null
        val tree = treeUri(context) ?: return null
        val resolver = context.contentResolver
        return runCatching {
            val parentId = mediaDirId(context, tree)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null, null, null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == fileName) {
                        val docUri =
                            DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                        return@use resolver.openInputStream(docUri)?.use { it.readBytes() }
                    }
                }
                null
            }
        }.getOrElse {
            AnkiLog.w(TAG, "SAF media read failed for \"$fileName\"", it)
            null
        }
    }

    /** Resolves (and caches) the `collection.media` child under [tree]. */
    private fun mediaDirId(context: Context, tree: Uri): String {
        cachedMediaDirId?.let { id -> if (cachedTree == tree) return id }
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val found = runCatching {
            resolver.query(
                childUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val isDir = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                    if (isDir && cursor.getString(1) == "collection.media") {
                        return@use cursor.getString(0)
                    }
                }
                null
            }
        }.getOrNull()
        // Fall back to the picked folder itself (the user picked collection.media).
        val id = found ?: rootId
        cachedTree = tree
        cachedMediaDirId = id
        return id
    }

    private fun isSafeName(name: String): Boolean =
        name.isNotBlank() && !name.contains('/') && !name.contains('\\') && !name.contains("..")
}
