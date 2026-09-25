package com.du.mangajisho.anki

import com.du.mangajisho.anki.backend.buildDuplicateQuery

/**
 * Duplicate + add flow — port of the duplicate half of `anki-connect.js` and
 * the button-state logic in `display-anki.js`.
 *
 * Identity is first-field based: a skeleton note with only the first field
 * set identifies duplicates of the term (mirrors Yomitan).
 */
object AnkiDuplicateChecker {

    /**
     * Builds the duplicate query for [note]: first field entry + deck prefix.
     * Returns null when the note has no fields to identify with.
     */
    fun duplicateQueryFor(
        note: AnkiNote,
        scope: DuplicateScope
    ): String? {
        val first = note.fields.entries.firstOrNull() ?: return null
        val (effectiveScope, queryDeck) = AnkiNoteBuilder.resolveDuplicateScope(scope, note.deckName)
        return buildDuplicateQuery(
            firstFieldName = first.key,
            firstFieldValue = first.value,
            deckName = queryDeck.takeIf { effectiveScope != DuplicateScope.COLLECTION },
            scope = if (effectiveScope == DuplicateScope.COLLECTION) "collection" else "deck"
        )
    }

    /**
     * Computes the per-button state: disabled when Anki refuses the note,
     * add/duplicate/overwrite from existing IDs + duplicate behavior.
     */
    fun resolveState(
        canAdd: Boolean?,
        duplicateIds: List<Long>,
        behavior: DuplicateBehavior
    ): ButtonMode {
        if (canAdd == false) return ButtonMode.DISABLED
        if (duplicateIds.isEmpty()) return ButtonMode.ADD
        return when (behavior) {
            DuplicateBehavior.NEW -> ButtonMode.ADD_DUPLICATE
            DuplicateBehavior.OVERWRITE -> ButtonMode.OVERWRITE
            DuplicateBehavior.PREVENT -> ButtonMode.DISABLED
        }
    }
}
