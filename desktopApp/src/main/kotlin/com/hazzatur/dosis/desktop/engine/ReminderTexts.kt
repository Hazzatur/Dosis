package com.hazzatur.dosis.desktop.engine

import com.hazzatur.dosis.desktop.res.desk_notif_person_title
import com.hazzatur.dosis.desktop.res.desk_person_numbered
import com.hazzatur.dosis.desktop.res.desk_take_all_person
import com.hazzatur.dosis.desktop.res.desk_take_refused
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.text.DoseUnits
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.desk_action_open
import com.hazzatur.dosis.ui.res.desk_action_snooze
import com.hazzatur.dosis.ui.res.desk_action_take_all
import com.hazzatur.dosis.ui.res.desk_notif_again
import com.hazzatur.dosis.ui.res.desk_notif_open_to_see
import com.hazzatur.dosis.ui.res.desk_notif_title
import com.hazzatur.dosis.ui.res.desk_test_body
import com.hazzatur.dosis.ui.res.desk_test_title
import com.hazzatur.dosis.sync.catchUpText
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import java.util.Locale
import com.hazzatur.dosis.desktop.res.Res as DeskRes

/**
 * Every word the engine puts in a notification. The real one reads the shared UI's strings_desktop.xml, and this
 * module's strings_desktop_people.xml for the v0.7 person texts.
 */
interface ReminderTexts {
    suspend fun slotTitle(count: Int, time: String): String

    /** v0.7: one person's part of a slot, "Uno · 8:00 · 2 medicines" (the label is always shown, DECIDED 2/6). */
    suspend fun personTitle(label: String, count: Int, time: String): String

    /** v0.7: Take on a person's notification while the household has 2+ people, "Take all · Uno". */
    suspend fun takeAllPerson(label: String): String

    /** v0.7: the line added when Take was refused (the shown doses now span 2+ people): nothing was logged. */
    suspend fun takeRefused(): String

    /** v0.7: label of a person without name or label ("Person 1"; the default person is 1). Never "Me". */
    suspend fun numbered(n: Int): String
    suspend fun catchUp(time: String): String
    suspend fun openToSee(): String
    suspend fun again(): String
    suspend fun takeAll(): String
    suspend fun snooze(minutes: Int): String
    suspend fun open(): String
    suspend fun testTitle(): String
    suspend fun testBody(): String

    /** Short local time ("8:30 p.m." / "20:30"), in the zone and locale of this moment. */
    fun time(epochMs: Long): String

    /** "Testamol 500 mg · 2 tablets". Only used when names are allowed. */
    fun medLine(med: MedicationEntity): String

    /**
     * Fixed words for the plain notification posted when a slot's own one could not be built: never from resources
     * and never formatted, so a broken translation can't break it too. No names.
     */
    fun fallback(): Pair<String, String> = when (Locale.getDefault().language) {
        "es" -> "Es hora de tu medicina" to "Abre Dosis para ver qué medicinas tomar."
        else -> "Time for your medicine" to "Open Dosis to see which doses are due."
    }
}

/** [ReminderTexts] from Compose resources, in the JVM's locale (LANG). */
class ResourceTexts : ReminderTexts {
    private val dt = JvmDateTimeText()

    override suspend fun slotTitle(count: Int, time: String) = getPluralString(Res.plurals.desk_notif_title, count, count, time)
    override suspend fun personTitle(label: String, count: Int, time: String) =
        getPluralString(DeskRes.plurals.desk_notif_person_title, count, count, time, label)
    override suspend fun takeAllPerson(label: String) = getString(DeskRes.string.desk_take_all_person, label)
    override suspend fun takeRefused() = getString(DeskRes.string.desk_take_refused)
    override suspend fun numbered(n: Int) = getString(DeskRes.string.desk_person_numbered, n)
    override suspend fun catchUp(time: String) = catchUpText(time)
    override suspend fun openToSee() = getString(Res.string.desk_notif_open_to_see)
    override suspend fun again() = getString(Res.string.desk_notif_again)
    override suspend fun takeAll() = getString(Res.string.desk_action_take_all)
    override suspend fun snooze(minutes: Int) = getString(Res.string.desk_action_snooze, minutes)
    override suspend fun open() = getString(Res.string.desk_action_open)
    override suspend fun testTitle() = getString(Res.string.desk_test_title)
    override suspend fun testBody() = getString(Res.string.desk_test_body)
    override fun time(epochMs: Long): String = dt.time(epochMs)

    override fun medLine(med: MedicationEntity): String = buildString {
        append(med.name)
        if (med.strength.isNotBlank()) append(" ").append(med.strength)
        append(" · ").append(DoseUnits.format(med.doseAmount, med.doseUnit, Locale.getDefault().language))
    }
}
