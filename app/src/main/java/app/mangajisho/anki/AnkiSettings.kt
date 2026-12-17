package app.mangajisho.anki

import android.content.SharedPreferences
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full Anki settings model + defaults + JSON (de)serialization.
 * Defaults mirror Yomitan's `options-schema.json` (see plan.md §1.1).
 * Persisted as a single JSON string in the `mangajisho_anki` prefs.
 */
data class AnkiSettings(
    val enable: Boolean = false,
    val backend: AnkiBackendKind = AnkiBackendKind.ANKIDROID,
    val server: String = "http://127.0.0.1:8765",
    /** Runtime-only value; persistence and exports keep it in [AnkiApiKeyStore]. */
    val apiKey: String = "",
    /** Explicit opt-in for an AnkiConnect server configured with plain HTTP. */
    val allowInsecureHttp: Boolean = false,
    val tags: List<String> = listOf("mangajisho"),
    val duplicateScope: DuplicateScope = DuplicateScope.COLLECTION,
    val checkForDuplicates: Boolean = true,
    val duplicateBehavior: DuplicateBehavior = DuplicateBehavior.NEW,
    val suspendNewCards: Boolean = false,
    val forceSync: Boolean = false,
    val screenshotFormat: String = "png",
    val screenshotQuality: Int = 92,
    /**
     * Prompt for a screen-region screenshot (via the OCR selection overlay)
     * when adding an expression to Anki. Separate toggles: adds from the
     * in-app dictionary page vs adds from the floating popup. The prompt only
     * fires when the tapped card format actually uses the `{screenshot}`
     * marker; otherwise the add goes through directly.
     */
    val screenshotPromptInApp: Boolean = false,
    val screenshotPromptInPopup: Boolean = false,
    /**
     * Prompt for a free-text "source" when adding an expression, exposed to
     * card templates as `{source}`. Master [sourcePromptEnabled] switch plus
     * per-host toggles (in-app dictionary page / floating popup), mirroring the
     * screenshot prompt. It runs after the screenshot step.
     *
     * This is the *fallback*, not the normal path: a card format only has to
     * contain `{source}`, and when the lookup came from a reader app that told
     * us the series and chapter, `{source}` fills itself in and the prompt is
     * skipped entirely — see [shouldPromptSource].
     */
    val sourcePromptEnabled: Boolean = false,
    val sourcePromptInApp: Boolean = false,
    val sourcePromptInPopup: Boolean = false,
    /**
     * When on, the source prompt opens pre-filled with the last value the user
     * entered (so a run of cards from the same source is one tap to accept);
     * the user can still clear and type a new one.
     */
    val sourceRememberLast: Boolean = false,
    /**
     * Anki tab list behaviour: which action (if any) each swipe direction
     * performs, and whether a deletion first asks for confirmation (on the
     * swiped row or in a dialog for the detail screen's delete button).
     */
    val swipeLeftAction: AnkiSwipeAction = AnkiSwipeAction.DELETE,
    val swipeRightAction: AnkiSwipeAction = AnkiSwipeAction.NONE,
    val confirmDelete: Boolean = true,
    /**
     * Anki tab layout: show the card list and the card detail side by side on
     * large screens. A separate toggle from the app-wide Tablet mode so the
     * Anki tab can stay single-pane (or split) independently of the shell.
     */
    val ankiTabletMode: Boolean = true,
    val useUniversalOverwrite: Boolean = false,
    val universalOverwriteMode: OverwriteMode = OverwriteMode.OVERWRITE,
    /**
     * Custom Handlebars field-template source. Blank = use the bundled
     * Yomitan default. Rendered per marker via the `{{> (lookup . "marker")}}`
     * dispatch line (appended automatically when missing).
     */
    val fieldTemplate: String = "",
    /**
     * Every `{marker}` the effective template provides, extracted by
     * [app.mangajisho.anki.template.AnkiFieldMarkers] and re-derived
     * by [AnkiManager.updateSettings] whenever [fieldTemplate] changes.
     *
     * Persisted rather than computed on read because the catalogue comes from
     * the asset when no custom template is set: re-scanning it on every
     * composition of the field picker would mean reading a file from the UI
     * thread, and a cached list that is *silently* wrong is worse than one
     * that is refreshed on the only input that can change it.
     */
    val availableMarkers: List<String> = emptyList(),
    /**
     * Lines shown in the duplicate-card preview, in order. Empty = the default
     * "show every field the card has", which is note-type agnostic. Any rows
     * here take over: each renders the first of its [AnkiPreviewField.fieldNames]
     * the card actually has, under its own label.
     */
    val previewFields: List<AnkiPreviewField> = emptyList(),
    /**
     * Toggle for the Preview fields screen: when true the duplicate preview
     * shows every field the card has ("Use Default") — user rows stay stored
     * but unused (they are greyed out in the UI, not deleted); when false the
     * rows in [previewFields] drive the preview.
     */
    val previewUseDefault: Boolean = true,
    val cardFormats: List<AnkiCardFormat> = defaultCardFormats()
) {
    /**
     * Overwrite rule in force for [fieldName]: the universal rule when the
     * toggle is on, otherwise the field's own rule.
     */
    fun effectiveOverwriteMode(format: AnkiCardFormat, fieldName: String): OverwriteMode =
        if (useUniversalOverwrite) {
            universalOverwriteMode
        } else {
            format.fields[fieldName]?.overwriteMode ?: OverwriteMode.OVERWRITE
        }

    /**
     * True when an add from [inApp] (in-app dictionary page) or not (floating
     * popup) should prompt for a source before creating the card. The master
     * toggle gates both hosts.
     */
    fun shouldPromptSource(inApp: Boolean): Boolean =
        sourcePromptEnabled && (if (inApp) sourcePromptInApp else sourcePromptInPopup)

    /**
     * The decision the hosts actually make: prompt only when the *lookup* could
     * not already answer `{source}` on its own.
     *
     * [detectedSource] is `MangaSourceInfo.sourceLabel` — what the reader app's
     * own UI told us about the current chapter, blank when no integration
     * matched, the reader app was not in the foreground, or the integration is
     * switched off. Asking the user for something we already read would be the
     * prompt's real cost: it is an overlay, an IME and a tap on every single
     * card, forever, for an answer that is already on screen.
     */
    fun shouldPromptSource(inApp: Boolean, detectedSource: String): Boolean =
        shouldPromptSource(inApp) && detectedSource.isBlank()

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("schemaVersion", CURRENT_SCHEMA_VERSION)
        o.put("enable", enable)
        o.put("backend", backend.name)
        o.put("server", server)
        // Never write this into preferences, the on-disk settings mirror, or
        // an exported backup. Legacy JSON is still read so it can be migrated
        // once into Android Keystore-backed storage.
        o.put("allowInsecureHttp", allowInsecureHttp)
        o.put("tags", JSONArray(tags))
        o.put("duplicateScope", duplicateScope.name)
        o.put("checkForDuplicates", checkForDuplicates)
        o.put("duplicateBehavior", duplicateBehavior.name)
        o.put("suspendNewCards", suspendNewCards)
        o.put("forceSync", forceSync)
        o.put("screenshotFormat", screenshotFormat)
        o.put("screenshotQuality", screenshotQuality)
        o.put("screenshotPromptInApp", screenshotPromptInApp)
        o.put("screenshotPromptInPopup", screenshotPromptInPopup)
        o.put("sourcePromptEnabled", sourcePromptEnabled)
        o.put("sourcePromptInApp", sourcePromptInApp)
        o.put("sourcePromptInPopup", sourcePromptInPopup)
        o.put("sourceRememberLast", sourceRememberLast)
        o.put("swipeLeftAction", swipeLeftAction.name)
        o.put("swipeRightAction", swipeRightAction.name)
        o.put("confirmDelete", confirmDelete)
        o.put("ankiTabletMode", ankiTabletMode)
        o.put("useUniversalOverwrite", useUniversalOverwrite)
        o.put("universalOverwriteMode", universalOverwriteMode.name)
        o.put("fieldTemplate", fieldTemplate)
        o.put("availableMarkers", JSONArray(availableMarkers))
        val preview = JSONArray()
        previewFields.forEach { pf ->
            val po = JSONObject()
            po.put("label", pf.label)
            po.put("fieldNames", JSONArray(pf.fieldNames))
            preview.put(po)
        }
        o.put("previewFields", preview)
        o.put("previewUseDefault", previewUseDefault)
        val formats = JSONArray()
        cardFormats.forEach { f ->
            val fo = JSONObject()
            fo.put("type", f.type.name)
            fo.put("name", f.name)
            fo.put("deck", f.deck)
            fo.put("model", f.model)
            fo.put("icon", f.icon.name)
            fo.put("enabledInBrowser", f.enabledInBrowser)
            val fields = JSONObject()
            f.fields.forEach { (k, v) ->
                val fieldObj = JSONObject()
                fieldObj.put("value", v.value)
                fieldObj.put("overwriteMode", v.overwriteMode.name)
                fields.put(k, fieldObj)
            }
            fo.put("fields", fields)
            formats.put(fo)
        }
        o.put("cardFormats", formats)
        return o
    }

    companion object {
        const val PREFS_NAME = "mangajisho_anki"
        private const val KEY_JSON = "anki_settings_json"
        private const val KEY_JSON_BACKUP = "anki_settings_json_backup"

        /**
         * Bumped whenever the persisted shape changes in a way a future
         * version must migrate. Old blobs without the field are treated as
         * version 0.
         */
        const val CURRENT_SCHEMA_VERSION = 4

        /**
         * Markers renamed after they were persisted in card-formatter settings.
         * Older backups/installs still send these, and the template engine also
         * keeps aliases so custom templates using the old spelling keep working.
         */
        private val LEGACY_MARKER_RENAMES = mapOf(
            "{glossary-striped}" to "{glossary-stripped}"
        )

        internal fun migrateLegacyMarkers(value: String): String =
            LEGACY_MARKER_RENAMES.entries.fold(value) { text, (old, new) ->
                text.replace(old, new)
            }

        /** Sensible starter fields; deck/model stay empty until the user picks them. */
        fun defaultCardFormats(): List<AnkiCardFormat> = listOf(
            AnkiCardFormat(
                type = CardFormatType.TERM,
                name = "MangaJisho",
                fields = mapOf(
                    "Expression" to AnkiField("{expression}"),
                    "Reading" to AnkiField("{reading}"),
                    "Glossary" to AnkiField("{glossary}"),
                    "Sentence" to AnkiField("{sentence}")
                )
            )
        )

        /**
         * Parses [raw], returning null when it is missing/blank or corrupt.
         * Unlike [fromJson] this distinguishes "no usable data" from a valid
         * settings object, which is what lets [load] fall back to a backup
         * instead of silently resetting everything to defaults.
         */
        fun parseOrNull(raw: String?): AnkiSettings? {
            if (raw.isNullOrBlank()) return null
            return try {
                fromObject(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }

        fun fromJson(raw: String?): AnkiSettings =
            parseOrNull(raw) ?: AnkiSettings()

        private fun fromObject(o: JSONObject): AnkiSettings {
            fun <T : Enum<T>> enumOf(value: String, default: T, values: Array<T>): T =
                values.firstOrNull { it.name == value } ?: default
val tags = mutableListOf<String>()
        o.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) tags.add(arr.optString(i))
        }
        val markers = mutableListOf<String>()
        o.optJSONArray("availableMarkers")?.let { arr ->
            for (i in 0 until arr.length()) markers.add(arr.optString(i))
        }
        val previewFields = mutableListOf<AnkiPreviewField>()
        o.optJSONArray("previewFields")?.let { arr ->
            for (i in 0 until arr.length()) {
                val po = arr.optJSONObject(i) ?: continue
                val names = mutableListOf<String>()
                po.optJSONArray("fieldNames")?.let { fa ->
                    for (j in 0 until fa.length()) {
                        fa.optString(j).trim().takeIf { it.isNotEmpty() }?.let { names.add(it) }
                    }
                }
                val label = po.optString("label", "").trim()
                // A line with no Anki fields is kept, not dropped: it is a line
                // the user is still setting up, and silently discarding it made
                // a half-configured preview look like the setting never saved.
                // Only a fully empty row (no label *and* no fields) is dropped.
                if (label.isNotEmpty() || names.isNotEmpty()) {
                    previewFields.add(AnkiPreviewField(label, names))
                }
            }
        }
            val formats = mutableListOf<AnkiCardFormat>()
            o.optJSONArray("cardFormats")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val fo = arr.optJSONObject(i) ?: continue
                    val fields = LinkedHashMap<String, AnkiField>()
                    fo.optJSONObject("fields")?.let { fobj ->
                        val keys = fobj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val fv = fobj.optJSONObject(k)
                            fields[k] = if (fv != null) {
                                AnkiField(
                                    migrateLegacyMarkers(fv.optString("value", "")),
                                    enumOf(
                                        fv.optString("overwriteMode", "OVERWRITE"),
                                        OverwriteMode.OVERWRITE,
                                        OverwriteMode.values()
                                    )
                                )
                            } else {
                                AnkiField(migrateLegacyMarkers(fobj.optString(k, "")))
                            }
                        }
                    }
                    formats.add(
                        AnkiCardFormat(
                            type = enumOf(fo.optString("type", "TERM"), CardFormatType.TERM, CardFormatType.values()),
                            name = fo.optString("name", "MangaJisho"),
                            deck = fo.optString("deck", ""),
                            model = fo.optString("model", ""),
                            fields = fields,
                            icon = AddNoteIcon.fromPersistedName(fo.optString("icon", null)),
                            enabledInBrowser = fo.optBoolean("enabledInBrowser", true)
                        )
                    )
                }
            }
            // Card-list swipe actions replaced the removed single-direction
            // `swipeDirection` (LEFT/RIGHT). Migrate old payloads: the
            // previously-configured direction keeps DELETE, the other is NONE.
            val legacySwipe = o.optString("swipeDirection", "")
            val swipeLeftDefault =
                if (legacySwipe == "RIGHT") AnkiSwipeAction.NONE else AnkiSwipeAction.DELETE
            val swipeRightDefault =
                if (legacySwipe == "RIGHT") AnkiSwipeAction.DELETE else AnkiSwipeAction.NONE
            return AnkiSettings(
                enable = o.optBoolean("enable", false),
                backend = enumOf(o.optString("backend", "ANKIDROID"), AnkiBackendKind.ANKIDROID, AnkiBackendKind.values()),
                server = o.optString("server", "http://127.0.0.1:8765"),
                apiKey = o.optString("apiKey", ""),
                allowInsecureHttp = o.optBoolean("allowInsecureHttp", false),
                tags = tags.ifEmpty { listOf("mangajisho") },
                duplicateScope = enumOf(o.optString("duplicateScope", "COLLECTION"), DuplicateScope.COLLECTION, DuplicateScope.values()),
                checkForDuplicates = o.optBoolean("checkForDuplicates", true),
                duplicateBehavior = enumOf(o.optString("duplicateBehavior", "NEW"), DuplicateBehavior.NEW, DuplicateBehavior.values()),
                suspendNewCards = o.optBoolean("suspendNewCards", false),
                forceSync = o.optBoolean("forceSync", false),
                screenshotFormat = o.optString("screenshotFormat", "png"),
                screenshotQuality = o.optInt("screenshotQuality", 92),
                screenshotPromptInApp = o.optBoolean("screenshotPromptInApp", false),
                screenshotPromptInPopup = o.optBoolean("screenshotPromptInPopup", false),
                sourcePromptEnabled = o.optBoolean("sourcePromptEnabled", false),
                sourcePromptInApp = o.optBoolean("sourcePromptInApp", false),
                sourcePromptInPopup = o.optBoolean("sourcePromptInPopup", false),
                sourceRememberLast = o.optBoolean("sourceRememberLast", false),
                swipeLeftAction = if (o.has("swipeLeftAction")) {
                    enumOf(
                        o.optString("swipeLeftAction", "DELETE"),
                        AnkiSwipeAction.DELETE,
                        AnkiSwipeAction.values()
                    )
                } else {
                    swipeLeftDefault
                },
                swipeRightAction = if (o.has("swipeRightAction")) {
                    enumOf(
                        o.optString("swipeRightAction", "NONE"),
                        AnkiSwipeAction.NONE,
                        AnkiSwipeAction.values()
                    )
                } else {
                    swipeRightDefault
                },
                confirmDelete = o.optBoolean("confirmDelete", true),
                ankiTabletMode = o.optBoolean("ankiTabletMode", true),
                useUniversalOverwrite = o.optBoolean("useUniversalOverwrite", false),
                universalOverwriteMode = enumOf(
                    o.optString("universalOverwriteMode", "OVERWRITE"),
                    OverwriteMode.OVERWRITE,
                    OverwriteMode.values()
                ),
                fieldTemplate = o.optString("fieldTemplate", ""),
                availableMarkers = markers,
                previewFields = previewFields,
                // Absent key = pre-toggle payload: rows configured means the
                // user fields were in force, no rows means "all card fields"
                // (identical to the old empty-list behavior).
                previewUseDefault = o.optBoolean("previewUseDefault", previewFields.isEmpty()),
                cardFormats = formats.ifEmpty { defaultCardFormats() }.take(5)
            )
        }

        /**
         * Reads settings from every redundant slot — primary key, backup key,
         * then the on-disk mirror(s) — and returns the first that parses.
         * When the primary is missing/corrupt but another copy is good, the
         * primary is repaired from that copy (self-healing) so a single bad
         * blob can never wipe decks/models/fields/templates.
         *
         * Slots are tried lazily and short-circuit on the first hit: the blob
         * embeds the whole Handlebars template, so parsing it is not cheap, and
         * eagerly reading both mirror files meant four disk reads plus up to
         * five full parses even when the primary was perfectly fine. This runs
         * on the caller's thread during construction, so it is the first thing
         * that made opening Settings → Anki stutter.
         */
        fun load(prefs: SharedPreferences, mirrorFile: File? = null): AnkiSettings {
            val primary = prefs.getString(KEY_JSON, null)
            val candidates = sequenceOf(
                { primary },
                { prefs.getString(KEY_JSON_BACKUP, null) },
                { mirrorFile?.let { readFile(it) } },
                { mirrorFile?.let { readFile(File(it.parentFile, it.name + ".bak")) } }
            )
            for (candidate in candidates) {
                val raw = candidate() ?: continue
                val parsed = parseOrNull(raw) ?: continue
                if (raw != primary) {
                    // The parsed legacy key remains in memory for AnkiManager
                    // to migrate into Keystore. A repaired copy is canonical
                    // settings JSON, so this self-heal never spreads plaintext.
                    val canonical = parsed.toJson().toString()
                    prefs.edit().putString(KEY_JSON, canonical).commit()
                    mirrorFile?.let { writeMirror(it, canonical) }
                }
                return parsed
            }
            return AnkiSettings()
        }

        private fun readFile(file: File): String? =
            runCatching { if (file.isFile) file.readText() else null }.getOrNull()

        /** True when a legacy settings copy still carries the plaintext field. */
        internal fun hasPersistedApiKey(prefs: SharedPreferences, mirrorFile: File?): Boolean {
            val mirrorBackup = mirrorFile?.let { File(it.parentFile, it.name + ".bak") }
            val mirrorTemp = mirrorFile?.let { File(it.parentFile, it.name + ".tmp") }
            val mirrorBackupTemp = mirrorBackup?.let { File(it.parentFile, it.name + ".tmp") }
            return sequenceOf(
                prefs.getString(KEY_JSON, null),
                prefs.getString(KEY_JSON_BACKUP, null),
                mirrorFile?.let(::readFile),
                mirrorBackup?.let(::readFile),
                mirrorTemp?.let(::readFile),
                mirrorBackupTemp?.let(::readFile)
            ).filterNotNull().any { raw ->
                runCatching { JSONObject(raw).has("apiKey") }.getOrDefault(false)
            }
        }

        /** Reads a legacy API key from any recoverable settings copy for migration. */
        internal fun readPersistedApiKey(prefs: SharedPreferences, mirrorFile: File?): String? {
            val mirrorBackup = mirrorFile?.let { File(it.parentFile, it.name + ".bak") }
            val mirrorTemp = mirrorFile?.let { File(it.parentFile, it.name + ".tmp") }
            val mirrorBackupTemp = mirrorBackup?.let { File(it.parentFile, it.name + ".tmp") }
            return sequenceOf(
                prefs.getString(KEY_JSON, null),
                prefs.getString(KEY_JSON_BACKUP, null),
                mirrorFile?.let(::readFile),
                mirrorBackup?.let(::readFile),
                mirrorTemp?.let(::readFile),
                mirrorBackupTemp?.let(::readFile)
            ).filterNotNull().firstNotNullOfOrNull { raw ->
                runCatching { JSONObject(raw).optString("apiKey").takeIf(String::isNotBlank) }
                    .getOrNull()
            }
        }

        /**
         * Removes legacy API-key fields from every redundant settings copy,
         * preserving each valid configuration and repairing invalid slots from
         * the current configuration. Called only after AnkiManager has saved
         * the key in the device-bound secure store.
         */
        internal fun scrubPersistedApiKey(
            prefs: SharedPreferences,
            mirrorFile: File?,
            current: AnkiSettings
        ): Boolean {
            val currentJson = current.copy(apiKey = "").toJson().toString()
            fun sanitized(raw: String?): String? = parseOrNull(raw)?.toJson()?.toString()

            val primary = sanitized(prefs.getString(KEY_JSON, null)) ?: currentJson
            val backup = sanitized(prefs.getString(KEY_JSON_BACKUP, null)) ?: primary
            val prefsSaved = prefs.edit()
                .putString(KEY_JSON, primary)
                .putString(KEY_JSON_BACKUP, backup)
                .commit()

            val mirrorSaved = if (mirrorFile == null) {
                true
            } else {
                runCatching {
                    val mirrorBackup = File(mirrorFile.parentFile, mirrorFile.name + ".bak")
                    val mirror = sanitized(readFile(mirrorFile)) ?: currentJson
                    val backupMirror = sanitized(readFile(mirrorBackup)) ?: mirror
                    writeAtomic(mirrorFile, mirror)
                    writeAtomic(mirrorBackup, backupMirror)
                    File(mirrorFile.parentFile, mirrorFile.name + ".tmp").delete()
                    File(mirrorFile.parentFile, mirrorBackup.name + ".tmp").delete()
                }.isSuccess
            }
            return prefsSaved && mirrorSaved
        }

        private fun sanitizedJson(raw: String?): String? = parseOrNull(raw)?.toJson()?.toString()

        private fun writeMirror(file: File, json: String): Unit = runCatching {
            file.parentFile?.mkdirs()
            sanitizedJson(readFile(file))?.let {
                writeAtomic(File(file.parentFile, file.name + ".bak"), it)
            }
            writeAtomic(file, json)
        }.getOrNull() ?: Unit

        private fun writeAtomic(file: File, text: String) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    /**
     * Persists to the primary key, promoting the previous valid primary to the
     * backup slot, and mirrors the JSON to [mirrorFile] atomically. Uses
     * `commit()` so the write is durable (settings edits are rare and small).
     */
    fun save(prefs: SharedPreferences, mirrorFile: File? = null) {
        val json = toJson().toString()
        val previous = prefs.getString(KEY_JSON, null)
        val editor = prefs.edit().putString(KEY_JSON, json)
        val safePrevious = sanitizedJson(previous)
        if (safePrevious != null) {
            editor.putString(KEY_JSON_BACKUP, safePrevious)
        } else {
            val safeBackup = sanitizedJson(prefs.getString(KEY_JSON_BACKUP, null))
            if (safeBackup != null) editor.putString(KEY_JSON_BACKUP, safeBackup)
            else editor.putString(KEY_JSON_BACKUP, json)
        }
        if (!editor.commit()) {
            throw IllegalStateException("Could not persist Anki settings")
        }
        mirrorFile?.let { writeMirror(it, json) }
    }
}
