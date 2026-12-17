package com.hazzatur.dosis.data

/**
 * What the Today / Meds (/ Calendar) lists show (v0.7 multi-person). A VIEW choice only: reminders, AlertPlan, the
 * widget and every Take rule never read it (a test greps reminders/, widget/ and summary/ for this class).
 *
 * Stored as a string in [AppSettings.viewFilter]: "" = everyone, "p:<personId>" = one person,
 * "g:<personId>:<group>" = one group of one person. Unknown or malformed values read as [Everyone].
 */
sealed interface ViewFilter {
    data object Everyone : ViewFilter
    data class Person(val personId: String) : ViewFilter
    data class Group(val personId: String, val group: String) : ViewFilter

    fun encode(): String = when (this) {
        Everyone -> ""
        is Person -> "p:$personId"
        is Group -> "g:$personId:$group"
    }

    /** The person this filter selects, or null for [Everyone]. */
    val personIdOrNull: String? get() = when (this) {
        Everyone -> null
        is Person -> personId
        is Group -> personId
    }

    companion object {
        fun decode(s: String): ViewFilter = when {
            s.startsWith("p:") && s.length > 2 -> Person(s.substring(2))
            s.startsWith("g:") -> s.substring(2).split(':', limit = 2).let { parts ->
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) Group(parts[0], parts[1]) else Everyone
            }
            else -> Everyone
        }

        /**
         * The filter to use now: [Everyone] when opened from a reminder (notification, alarm "Open", widget) or when the
         * selected person / group no longer exists, so a due dose is never hidden by a stale choice.
         */
        fun effective(stored: String, fromReminder: Boolean, people: Set<String>, groupsOf: (String) -> Set<String>): ViewFilter {
            if (fromReminder) return Everyone
            return when (val f = decode(stored)) {
                Everyone -> Everyone
                is Person -> if (f.personId in people) f else Everyone
                is Group -> if (f.personId in people && f.group in groupsOf(f.personId)) f else Everyone
            }
        }
    }
}
