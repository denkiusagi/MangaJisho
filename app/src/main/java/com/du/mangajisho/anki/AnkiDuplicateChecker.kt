package com.du.mangajisho.anki

import com.du.mangajisho.anki.backend.AnkiBackend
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
     * States for an expression already present in the button's deck: the
     * terminal ADDED icon plus, when the duplicate behavior allows another
     * tap, the add-anyway mode (ADD_DUPLICATE = purple, OVERWRITE = orange;
     * null under PREVENT, where no sub-button is offered).
     */
    fun presentModes(behavior: DuplicateBehavior): Pair<ButtonMode, ButtonMode?> =
        ButtonMode.ADDED to when (behavior) {
            DuplicateBehavior.NEW -> ButtonMode.ADD_DUPLICATE
            DuplicateBehavior.OVERWRITE -> ButtonMode.OVERWRITE
            DuplicateBehavior.PREVENT -> null
        }

    /** Cache/identity key for a probe: deck + model + first field + value. */
    data class ProbeKey(
        val deck: String,
        val model: String,
        val field: String,
        val value: String
    )

    fun probeKeyFor(note: AnkiNote): ProbeKey? {
        val first = note.fields.entries.firstOrNull() ?: return null
        if (first.value.isBlank()) return null
        return ProbeKey(note.deckName, note.modelName, first.key, first.value)
    }

    /**
     * Deck-scoped existence probe for one built note: true when the note's
     * first field already identifies a note in **that note's own deck**
     * ([DuplicateScope.DECK]), regardless of the global duplicate scope.
     * Used for the per-button "already in this deck" indicator.
     */
    suspend fun hasDuplicateInDeck(backend: AnkiBackend, note: AnkiNote): Boolean =
        backend.findDuplicates(note, DuplicateScope.DECK).isNotEmpty()
}
