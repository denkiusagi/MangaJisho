package com.du.mangajisho.anki

import android.content.SharedPreferences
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
    val apiKey: String = "",
    val tags: List<String> = listOf("mangajisho"),
    val duplicateScope: DuplicateScope = DuplicateScope.COLLECTION,
    val checkForDuplicates: Boolean = true,
    val duplicateBehavior: DuplicateBehavior = DuplicateBehavior.NEW,
    val checkAllModels: Boolean = false,
    val duplicateCheckFirst: Boolean = false,
    val suspendNewCards: Boolean = false,
    val displayTagsAndFlags: DisplayTagsAndFlags = DisplayTagsAndFlags.NEVER,
    val noteGuiMode: NoteGuiMode = NoteGuiMode.BROWSE,
    val downloadTimeoutMs: Long = 0L,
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
    val useUniversalOverwrite: Boolean = false,
    val universalOverwriteMode: OverwriteMode = OverwriteMode.OVERWRITE,
    /**
     * Custom Handlebars field-template source. Blank = use the bundled
     * Yomitan default. Rendered per marker via the `{{> (lookup . "marker")}}`
     * dispatch line (appended automatically when missing).
     */
    val fieldTemplate: String = "",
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
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("enable", enable)
        o.put("backend", backend.name)
        o.put("server", server)
        o.put("apiKey", apiKey)
        o.put("tags", JSONArray(tags))
        o.put("duplicateScope", duplicateScope.name)
        o.put("checkForDuplicates", checkForDuplicates)
        o.put("duplicateBehavior", duplicateBehavior.name)
        o.put("checkAllModels", checkAllModels)
        o.put("duplicateCheckFirst", duplicateCheckFirst)
        o.put("suspendNewCards", suspendNewCards)
        o.put("displayTagsAndFlags", displayTagsAndFlags.name)
        o.put("noteGuiMode", noteGuiMode.name)
        o.put("downloadTimeoutMs", downloadTimeoutMs)
        o.put("forceSync", forceSync)
        o.put("screenshotFormat", screenshotFormat)
        o.put("screenshotQuality", screenshotQuality)
        o.put("screenshotPromptInApp", screenshotPromptInApp)
        o.put("screenshotPromptInPopup", screenshotPromptInPopup)
        o.put("useUniversalOverwrite", useUniversalOverwrite)
        o.put("universalOverwriteMode", universalOverwriteMode.name)
        o.put("fieldTemplate", fieldTemplate)
        val formats = JSONArray()
        cardFormats.forEach { f ->
            val fo = JSONObject()
            fo.put("type", f.type.name)
            fo.put("name", f.name)
            fo.put("deck", f.deck)
            fo.put("model", f.model)
            fo.put("icon", f.icon.name)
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

        fun fromJson(raw: String?): AnkiSettings {
            if (raw.isNullOrBlank()) return AnkiSettings()
            return try {
                fromObject(JSONObject(raw))
            } catch (_: Exception) {
                AnkiSettings()
            }
        }

        private fun fromObject(o: JSONObject): AnkiSettings {
            fun <T : Enum<T>> enumOf(value: String, default: T, values: Array<T>): T =
                values.firstOrNull { it.name == value } ?: default
            val tags = mutableListOf<String>()
            o.optJSONArray("tags")?.let { arr ->
                for (i in 0 until arr.length()) tags.add(arr.optString(i))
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
                                    fv.optString("value", ""),
                                    enumOf(
                                        fv.optString("overwriteMode", "OVERWRITE"),
                                        OverwriteMode.OVERWRITE,
                                        OverwriteMode.values()
                                    )
                                )
                            } else {
                                AnkiField(fobj.optString(k, ""))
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
                            icon = AddNoteIcon.fromPersistedName(fo.optString("icon", null))
                        )
                    )
                }
            }
            return AnkiSettings(
                enable = o.optBoolean("enable", false),
                backend = enumOf(o.optString("backend", "ANKIDROID"), AnkiBackendKind.ANKIDROID, AnkiBackendKind.values()),
                server = o.optString("server", "http://127.0.0.1:8765"),
                apiKey = o.optString("apiKey", ""),
                tags = tags.ifEmpty { listOf("mangajisho") },
                duplicateScope = enumOf(o.optString("duplicateScope", "COLLECTION"), DuplicateScope.COLLECTION, DuplicateScope.values()),
                checkForDuplicates = o.optBoolean("checkForDuplicates", true),
                duplicateBehavior = enumOf(o.optString("duplicateBehavior", "NEW"), DuplicateBehavior.NEW, DuplicateBehavior.values()),
                checkAllModels = o.optBoolean("checkAllModels", false),
                duplicateCheckFirst = o.optBoolean("duplicateCheckFirst", false),
                suspendNewCards = o.optBoolean("suspendNewCards", false),
                displayTagsAndFlags = enumOf(o.optString("displayTagsAndFlags", "NEVER"), DisplayTagsAndFlags.NEVER, DisplayTagsAndFlags.values()),
                noteGuiMode = enumOf(o.optString("noteGuiMode", "BROWSE"), NoteGuiMode.BROWSE, NoteGuiMode.values()),
                downloadTimeoutMs = o.optLong("downloadTimeoutMs", 0L),
                forceSync = o.optBoolean("forceSync", false),
                screenshotFormat = o.optString("screenshotFormat", "png"),
                screenshotQuality = o.optInt("screenshotQuality", 92),
                screenshotPromptInApp = o.optBoolean("screenshotPromptInApp", false),
                screenshotPromptInPopup = o.optBoolean("screenshotPromptInPopup", false),
                useUniversalOverwrite = o.optBoolean("useUniversalOverwrite", false),
                universalOverwriteMode = enumOf(
                    o.optString("universalOverwriteMode", "OVERWRITE"),
                    OverwriteMode.OVERWRITE,
                    OverwriteMode.values()
                ),
                fieldTemplate = o.optString("fieldTemplate", ""),
                cardFormats = formats.ifEmpty { defaultCardFormats() }.take(5)
            )
        }

        fun load(prefs: SharedPreferences): AnkiSettings =
            fromJson(prefs.getString(KEY_JSON, null))
    }

    fun save(prefs: SharedPreferences) {
        prefs.edit().putString(KEY_JSON, toJson().toString()).apply()
    }
}
