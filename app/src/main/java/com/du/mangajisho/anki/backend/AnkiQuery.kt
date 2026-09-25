package com.du.mangajisho.anki.backend

/**
 * Duplicate-query helpers — port of the query building in `anki-connect.js`
 * (`findNotes`/`_escapeQuery`, ~line 548) and `anki-util.js`
 * (`getRootDeckName`, `INVALID_NOTE_ID`).
 */

const val INVALID_NOTE_ID = -1L

/** Root deck of a `Parent::Child` name (the part before the first `::`). */
fun getRootDeckName(deckName: String): String {
    val index = deckName.indexOf("::")
    return if (index >= 0) deckName.substring(0, index) else deckName
}

/** Strips `"` (Anki query syntax character) from a searched value. */
fun escapeQuery(value: String): String = value.replace("\"", "")

/**
 * Builds the duplicate-search query for a note — exact port of Yomitan's
 * `_getNoteQuery` + `_fieldsToQuery` (`anki-connect.js`): first-field identity
 * as `"<lowercased-field>:<value>"` (whole query quoted), prefixed with
 * `"deck:<name>"` for deck scopes (`DECK_ROOT` arrives here already resolved
 * to its root deck name via [getRootDeckName]; Anki's `deck:` search already
 * covers child decks). Collection scope has no prefix.
 *
 * `checkChildren`/`checkAllModels` are stored in settings for the future
 * native path but play no role in this query — same as Yomitan, where they
 * are only written into `note.options` and never consumed here.
 */
fun buildDuplicateQuery(
    firstFieldName: String,
    firstFieldValue: String,
    deckName: String?,
    scope: String
): String {
    val fieldQuery = "\"${firstFieldName.lowercase()}:${escapeQuery(firstFieldValue)}\""
    return if (deckName.isNullOrBlank() || scope == "collection") {
        fieldQuery
    } else {
        "\"deck:${escapeQuery(deckName)}\" $fieldQuery"
    }
}
