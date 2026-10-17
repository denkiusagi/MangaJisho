package app.mangajisho.dictionary

import java.io.File

/**
 * Resolves and validates the on-disk directory a dictionary is imported into.
 *
 * hoshidicts derives its storage directory from the zip's `index.json` `title`,
 * which is **untrusted** (it ships inside the dictionary `.zip`). The app mirrors
 * that derivation so it can skip an already-materialised import and delete the
 * output on removal — which means a crafted title is a path-traversal vector:
 *
 * - `title = "../../../data/data/app.mangajisho/databases"` resolves outside
 *   [resolve]'s `storageDir`, and that path is later handed to
 *   `File.deleteRecursively()` by `DictionaryManager.removeDictionary`.
 * - `title = "a/b"` produces a nested path the skip check never looks in.
 *
 * This object enforces the one invariant that makes the two sides agree and the
 * destructive operation safe: the resolved directory must be a **direct child**
 * of `storageDir`. It is deliberately pure (no Android, no native) so the policy
 * is unit-testable on the JVM.
 */
object DictionaryStoragePath {

    /** Control characters, including NUL, are never valid in a path segment. */
    private val CONTROL_CHARS = Regex("[\\u0000-\\u001f]")

    /**
     * Resolves the storage directory for [title] under [storageDir], or `null`
     * when [title] is not a safe single path segment.
     *
     * Rejecting (rather than sanitising) is deliberate: hoshidicts derives its
     * own directory from the same raw title, so a path the app rewrote would no
     * longer match the one hoshidicts actually writes to — the skip check and
     * the delete would then point at different directories. A title that cannot
     * be a direct child is not a dictionary this app can support.
     *
     * A title that resolves *back inside* `storageDir` after `..` is accepted,
     * because it is not an escape: `a/../evil` normalises to the direct child
     * `storageDir/evil`.
     */
    fun resolve(storageDir: File, title: String): File? {
        if (title.isBlank() || CONTROL_CHARS.containsMatchIn(title)) return null
        val base = storageDir.absoluteFile.normalize()
        val candidate = File(base, title).normalize()
        if (candidate == base) return null
        if (candidate.parentFile != base) return null
        return candidate
    }

    /**
     * Whether [path] is a direct child directory of [storageDir]. Used to guard
     * the destructive `deleteRecursively()` when removing a dictionary, so a
     * path persisted by an older build (before [resolve] existed) cannot be
     * deleted outside the dictionary area.
     */
    fun isDirectChild(storageDir: File, path: File): Boolean {
        val base = storageDir.absoluteFile.normalize()
        val target = path.absoluteFile.normalize()
        return target != base && target.parentFile == base
    }
}
