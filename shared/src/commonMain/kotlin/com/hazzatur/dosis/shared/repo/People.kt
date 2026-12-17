package com.hazzatur.dosis.shared.repo

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.PersonEntity

/**
 * How a person is shown (plan v0.7 §0.2, §2, DECIDED 2/6/7). Pure; the caller passes the localized numbered fallback
 * (`person_numbered_fallback`: "Person %1$d" / "Persona %1$d"). Never "Me"/"Yo".
 */
object PersonLabel {
    /** Shown for a row whose person isn't known on this device (plus `person_unknown_hint`). */
    const val UNKNOWN = "?"

    /**
     * The short tag on every dose surface: the label; else the name's first word; else the numbered fallback ("Person 1"
     * for the default person, which comes first). A deleted person keeps its label. Null person = [UNKNOWN].
     * @param people every known person in display order (see [ordered]); used for the fallback number only.
     */
    fun display(person: PersonEntity?, people: List<PersonEntity>, numbered: (Int) -> String): String {
        if (person == null) return UNKNOWN
        person.label.trim().takeIf { it.isNotEmpty() }?.let { return it }
        firstWord(person.name)?.let { return it }
        return numbered(number(person, people))
    }

    /** The full name, or the numbered fallback while it is blank (the default person before it is named). */
    fun name(person: PersonEntity?, people: List<PersonEntity>, numbered: (Int) -> String): String {
        if (person == null) return UNKNOWN
        person.name.trim().takeIf { it.isNotEmpty() }?.let { return it }
        return numbered(number(person, people))
    }

    /** 1–2 characters for the badge: a label of ≤ 2 chars as is; else the initials of its first two words; else its first letter. */
    fun badge(display: String): String {
        val t = display.trim()
        if (t.isEmpty() || t == UNKNOWN) return UNKNOWN
        if (t.length <= 2) return t
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (words.size >= 2) "${words[0].first()}${words[1].first()}" else t.first().toString()
    }

    /** Position-based number for the fallback: the default person is 1. */
    fun number(person: PersonEntity, people: List<PersonEntity>): Int {
        if (person.id == PersonEntity.DEFAULT_ID) return 1
        val ordered = ordered(people)
        val i = ordered.indexOfFirst { it.id == person.id }
        return if (i >= 0) i + 1 else ordered.size + 1
    }

    /** Display order: the default person first, then by sortOrder, createdAt, id. */
    fun ordered(people: List<PersonEntity>): List<PersonEntity> =
        people.sortedWith(compareBy<PersonEntity>({ it.id != PersonEntity.DEFAULT_ID }, { it.sortOrder }, { it.createdAt }, { it.id }))

    private fun firstWord(name: String): String? = name.trim().split(Regex("\\s+")).firstOrNull()?.takeIf { it.isNotEmpty() }?.take(PersonRules.MAX_LABEL)
}

/** Validation and suggestions for people's names and labels (plan §2; U1 shows the errors). Pure. */
object PersonRules {
    const val MAX_LABEL = 12

    enum class LabelError { BLANK, TOO_LONG, TAKEN }

    /** Comparison key: trimmed, case- and accent-insensitive, inner spaces collapsed. */
    fun fold(s: String): String = buildString {
        for (c in s.trim().lowercase()) append(ACCENTS[c] ?: c)
    }.replace(Regex("\\s+"), " ")

    /** Null when [label] is acceptable for [selfId] among [people] (deleted people keep their labels, so they count). */
    fun labelError(label: String, people: List<PersonEntity>, selfId: String?): LabelError? {
        val t = label.trim()
        return when {
            t.isEmpty() -> LabelError.BLANK
            t.length > MAX_LABEL -> LabelError.TOO_LONG
            people.any { it.id != selfId && fold(it.label) == fold(t) } -> LabelError.TAKEN
            else -> null
        }
    }

    /** True when another live person already has this name (names must be unique). */
    fun nameTaken(name: String, people: List<PersonEntity>, selfId: String?): Boolean =
        name.isNotBlank() && people.any { it.id != selfId && !it.deleted && fold(it.name) == fold(name) }

    /** Warn (`people_name_similar`): same first word, or one name contains the other. Exact duplicates are [nameTaken]. */
    fun nameSimilar(name: String, people: List<PersonEntity>, selfId: String?): Boolean {
        val f = fold(name)
        if (f.isEmpty()) return false
        val first = f.substringBefore(' ')
        return people.any {
            if (it.id == selfId || it.deleted) return@any false
            val o = fold(it.name)
            o.isNotEmpty() && o != f && (o.substringBefore(' ') == first || o.contains(f) || f.contains(o))
        }
    }

    /**
     * Default label for [name] (RT L2, UX 1.5): its first word; if taken, first word + the next word's initial; then
     * first word + a number. Always ≤ [MAX_LABEL] and free among [people].
     */
    fun suggestLabel(name: String, people: List<PersonEntity>, selfId: String? = null): String {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val first = words.firstOrNull()?.take(MAX_LABEL) ?: return ""
        fun free(l: String) = labelError(l, people, selfId) == null
        if (free(first)) return first
        words.getOrNull(1)?.firstOrNull()?.let { initial ->
            val l = "${first.take(MAX_LABEL - 2)} ${initial.uppercaseChar()}"
            if (free(l)) return l
        }
        for (n in 2..99) {
            val suffix = " $n"
            val l = first.take(MAX_LABEL - suffix.length) + suffix
            if (free(l)) return l
        }
        return first
    }

    private val ACCENTS: Map<Char, Char> = buildMap {
        "áàäâãå".forEach { put(it, 'a') }
        "éèëê".forEach { put(it, 'e') }
        "íìïî".forEach { put(it, 'i') }
        "óòöôõ".forEach { put(it, 'o') }
        "úùüû".forEach { put(it, 'u') }
        put('ñ', 'n'); put('ç', 'c'); put('ý', 'y'); put('ÿ', 'y')
    }
}

/** Live rows that point at a person (Delete is refused while any exists, stopped medicines included). */
data class PersonUsage(val medications: Int, val prescriptions: Int, val vitals: Int, val instructions: Int, val appointments: Int) {
    val total: Int get() = medications + prescriptions + vitals + instructions + appointments
    val isEmpty: Boolean get() = total == 0
}

/** Outcome of `DosisRepository.deletePerson`. */
sealed interface DeletePersonResult {
    data object Deleted : DeletePersonResult
    /** The default person is never deletable. */
    data object DefaultPerson : DeletePersonResult
    data object NotFound : DeletePersonResult
    /** Live rows still point at it (`people_delete` shows them via `people_show_meds`). */
    data class InUse(val usage: PersonUsage) : DeletePersonResult
}

/**
 * Doses that ring now, split by this device's [com.hazzatur.dosis.shared.reminders.RingScope] (plan §5.1). Both got
 * their bookkeeping (alert count, next re-alert), so un-muting a person never replays an old alert; only [inScope]
 * rings / notifies. Keyed by planned time, in time order.
 */
data class DueAlerts(val inScope: Map<Long, List<DoseEntity>>, val outOfScope: Map<Long, List<DoseEntity>>) {
    val isEmpty: Boolean get() = inScope.isEmpty() && outOfScope.isEmpty()

    companion object {
        val NONE = DueAlerts(emptyMap(), emptyMap())
    }
}

/** Result of importing a prescription file for a person (plan §3). */
data class ImportResult(
    /** The prescription id the file maps to for that person (existing or new). */
    val prescriptionId: String,
    val outcome: Outcome,
    /** [Outcome.SAME_FILE_OTHER]: the other person(s) that already have this file. */
    val otherPeople: Set<String> = emptySet(),
) {
    enum class Outcome {
        /** Imported (default person: v0.6 ids; others: ids namespaced by person). */
        NEW,
        /** Already imported for this person: nothing written (`import_already_same`). */
        ALREADY_SAME,
        /** Another person already has this file: imported with ids namespaced by person (`import_same_file_other`). */
        SAME_FILE_OTHER,
    }
}

/**
 * What a merge-restore would do (plan §3). [collisionOwners] non-empty = refused: rows of the backup exist here under
 * those other people (one → `restore_collision` + `restore_into`; 2+ → `restore_collision_mixed`).
 */
data class RestoreCheck(
    val version: Int,
    /** v1: the person new rows go to. v2: null (rows keep the backup's people). */
    val target: String?,
    val collisionOwners: Set<String>,
    /** v2: people of the backup that will be added (`restore_new_people`), after remapping. */
    val newPeople: List<PersonEntity>,
    /** v2: backup person id → local id (a differently named `person-default` becomes a new person, RT H3). */
    val remap: Map<String, String>,
) {
    val refused: Boolean get() = collisionOwners.isNotEmpty()
}

/** Thrown by `restoreBackup` when [RestoreCheck.refused]; nothing was written. Carries ids only. */
class RestoreCollisionException(val owners: Set<String>) : IllegalStateException("backup rows belong to other people here (${owners.size})")
