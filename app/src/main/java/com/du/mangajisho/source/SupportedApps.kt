package com.du.mangajisho.source

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The bare minimum persistence the supported-app list needs.
 *
 * Deliberately not [android.content.SharedPreferences]: that is an interface the
 * platform stubs out in JVM unit tests, and the resolution logic below is the
 * part worth testing. Keeping the seam this small means the tests use a
 * three-line in-memory map instead of a mocking framework, for the same reason
 * [TreeSnapshot] avoids `android.graphics.Rect`.
 */
interface StringSetStore {
    fun read(key: String): Set<String>
    fun write(key: String, value: Set<String>)
}

/** The real store, over the app's shared prefs. */
class SharedPrefsStringSetStore(
    private val prefs: android.content.SharedPreferences
) : StringSetStore {

    // `getStringSet` hands back a set the caller must not modify, so it is copied
    // on the way in; and a prefs read can throw if the file is corrupt, which is
    // indistinguishable from "nothing chosen" and must not take the app down.
    override fun read(key: String): Set<String> =
        runCatching { prefs.getStringSet(key, null)?.toSet() }.getOrNull() ?: emptySet()

    override fun write(key: String, value: Set<String>) {
        prefs.edit().putStringSet(key, value).apply()
    }
}

/** One app an integration may read from and inject taps into. */
data class SupportedApp(
    val packageName: String,
    val displayName: String,
    /**
     * Shipped with the app and on by default, versus one the user added from the
     * settings list.
     */
    val prebaked: Boolean,
    /** Resolved from the prebaked set plus the user's edits. */
    val enabled: Boolean
)

/**
 * The apps one integration is allowed to act on, resolved as
 * `prebaked + added - removed`, persisted across launches.
 *
 * ## Why a list at all
 *
 * Recognition is deliberately structural (a `ViewPager`, the upstream reader
 * activity), because a fork rebrands its package and nothing else worth
 * matching on. But injecting a tap is a different question: it reaches into
 * another app's UI. Structural matching is too loose to answer it — `ViewPager`
 * is one of the most common classes on Android, so any tabbed UI in the
 * foreground would otherwise receive our taps. Gating the tap on an explicit
 * app list closes that: we only ever touch an app the user has named.
 *
 * ## Why prebaked + added - removed, not a single stored set
 *
 * A single persisted set cannot express "the app also ships a new fork in the
 * next release" — it would already exist and never be re-seeded. Storing the
 * user's *edits* instead means an update that adds a prebaked entry shows up on
 * its own, while a prebaked entry the user switched off stays off. The
 * resolution is a pure function so it can be pinned by JVM tests without a
 * device.
 *
 * A prebaked entry the user removes must not silently return on next launch,
 * which is why removal is a real persisted edit rather than a UI-only flag.
 */
class SupportedApps(
    private val store: StringSetStore,
    private val integrationId: String,
    /** The apps that ship enabled unless the user turns them off. */
    private val prebaked: List<SupportedApp>
) {

    private val _entries = MutableStateFlow(resolve())
    val entries: StateFlow<List<SupportedApp>> = _entries.asStateFlow()

    /**
     * The packages detection may currently act on.
     *
     * Checked *before* the node tree is walked, so a window belonging to any
     * other app costs a package read and nothing else.
     */
    fun enabledPackages(): Set<String> = _entries.value.filter { it.enabled }.map { it.packageName }.toSet()

    /** True when [packageName] is one of the apps this integration may act on. */
    fun supports(packageName: String): Boolean = packageName in enabledPackages()

    /**
     * Turns an app on or off and persists the edit.
     *
     * Adding an unknown package (from a future catalogue entry) is rejected —
     * this list is exactly what the integration offers, and the popup surfaces
     * it to the user, so there is nothing legitimate to add from outside.
     */
    fun setEnabled(packageName: String, enabled: Boolean) {
        val added = addedPrefs().toMutableSet()
        val removed = removedPrefs().toMutableSet()
        val known = prebaked.any { it.packageName == packageName }
        if (!known && enabled) return
        if (enabled) {
            added += packageName
            removed -= packageName
        } else {
            added -= packageName
            removed += packageName
        }
        store.write(key(KEY_ADDED), added)
        store.write(key(KEY_REMOVED), removed)
        _entries.value = resolve()
    }

    /**
     * Adds a package the catalogue does not ship, for a fork this build does not
     * know about.
     *
     * Separate from [setEnabled] because that deliberately refuses an unknown
     * package — a switch can only appear on an entry the list already offers,
     * and silently widening the gate from a toggle would be a way to open it on
     * an arbitrary app by accident. Typing a package name is an explicit act, so
     * it gets its own entry point and its own validation.
     *
     * Returns false when the input cannot be a package name, so the caller can
     * tell the user. A silent failure here is the worst possible behaviour: the
     * user types a fork's name, taps Add, and nothing happens — no row, no
     * error, and no way to tell the entry was rejected.
     */
    fun add(packageName: String): Boolean {
        val pkg = normalizePackageName(packageName)
        if (!isPackageName(pkg)) return false
        store.write(key(KEY_ADDED), addedPrefs() + pkg)
        store.write(key(KEY_REMOVED), removedPrefs() - pkg)
        _entries.value = resolve()
        return true
    }

    /**
     * Drops a user-added package entirely.
     *
     * Not the same as switching it off: a removed entry is forgotten, whereas a
     * disabled one is remembered so the app can be switched back on. Prebaked
     * entries are never removed this way — switching one off is the user's
     * lever there.
     */
    fun remove(packageName: String) {
        store.write(key(KEY_ADDED), addedPrefs() - packageName)
        store.write(key(KEY_REMOVED), removedPrefs() - packageName)
        _entries.value = resolve()
    }

    /**
     * The offered apps in display order, each carrying its resolved on/off state.
     *
     * Order is the catalogue's, not the user's: this is a short, curated list
     * (one line per fork) and letting it reorder on every toggle would be noise.
     */
    private fun resolve(): List<SupportedApp> {
        val added = addedPrefs()
        val removed = removedPrefs()
        return prebaked
            .map { app -> app.copy(enabled = app.packageName !in removed) }
            // A user-added package that the catalogue no longer offers must not
            // linger in the list, but it stays enabled so an upgrade that drops a
            // fork does not silently disable a reader the user relies on.
            .plus(
                added.filter { pkg -> prebaked.none { it.packageName == pkg } }
                    .map { pkg -> SupportedApp(pkg, pkg, prebaked = false, enabled = true) }
            )
    }

    private fun addedPrefs(): Set<String> = store.read(key(KEY_ADDED))
    private fun removedPrefs(): Set<String> = store.read(key(KEY_REMOVED))

    private fun key(suffix: String) = "${PREFIX}_${integrationId}_$suffix"

    companion object {
        /** Namespaced so it cannot collide with the rest of the shared prefs. */
        const val PREFIX = "integration_apps"

        private const val KEY_ADDED = "added"
        private const val KEY_REMOVED = "removed"
    }
}

/**
 * The apps each integration ships with.
 *
 * Deliberately short and deliberately *incomplete*: this is a list of forks
 * verified to work, not an attempt to enumerate the ecosystem. A fork not listed
 * here is simply not detected until the user types its package name in the
 * settings list — which is why adding is user-editable and why the catalogue
 * does not need to be exhaustive.
 */
object AppCatalogue {

    private val TACHIYOMI = listOf(
        SupportedApp("eu.kanade.tachiyomi", "Tachiyomi / Mihon", prebaked = true, enabled = true),
        SupportedApp("app.komikku", "Komikku", prebaked = true, enabled = true)
    )

    /** Every catalogue entry, for resolving a package to a display name. */
    val KNOWN: Map<String, List<SupportedApp>> = mapOf(
        TachiyomiReaderDetector.ID to TACHIYOMI
    )

    /** The apps [integrationId] ships enabled unless the user turns them off. */
    fun prebakedFor(integrationId: String): List<SupportedApp> = KNOWN[integrationId].orEmpty()

    /** Best-effort friendly name for [packageName], for logs and the preview. */
    fun labelFor(packageName: String): String =
        KNOWN.values.flatten().firstOrNull { it.packageName == packageName }?.displayName
            ?: packageName
}

/**
 * Folds what the user typed into the shape an Android package name actually has.
 *
 * Every fold here exists because it is a way the typed text was *meant* to be
 * that package, and rejecting it would be pedantry:
 *
 *  - **full-width → half-width**. A Japanese IME is the default for a Japanese
 *    reader app, and it readily commits `．` and `ａ` alongside ASCII. Without
 *    this, typing a perfectly correct package next to that keyboard produces a
 *    name that can never match anything, and the entry silently does nothing.
 *  - **whitespace removed**. A trailing space from a paste or an autocomplete is
 *    not a different package.
 *  - **lowercased**. Android package names are always lower case, so upper case
 *    is a casing slip rather than a different app — and storing it verbatim
 *    would add an entry that could never match.
 */
fun normalizePackageName(raw: String): String {
    val out = StringBuilder(raw.length)
    for (ch in raw) {
        val folded = when (ch.code) {
            // U+FF01..U+FF5E is full-width ASCII; U+3000 is the ideographic space.
            in 0xFF01..0xFF5E -> (ch.code - 0xFEE0).toChar()
            0x3000 -> ' '
            else -> ch
        }
        if (!folded.isWhitespace()) out.append(folded.lowercaseChar())
    }
    return out.toString()
}

/**
 * Whether [name] could be an Android package name.
 *
 * Deliberately structural and deliberately loose: the whole point of the manual
 * entry is to accept a fork nobody has heard of, and this runs without
 * package-visibility access, so it cannot confirm the app is even installed.
 * It exists to reject the things a user actually types by mistake — a bare
 * word, a store URL, a path — rather than to police the input.
 */
fun isPackageName(name: String): Boolean =
    name.length in 3..255 &&
        name.contains('.') &&
        name.all { it.isLetterOrDigit() || it == '.' || it == '_' } &&
        !name.startsWith('.') &&
        !name.endsWith('.') &&
        !name.contains("..")