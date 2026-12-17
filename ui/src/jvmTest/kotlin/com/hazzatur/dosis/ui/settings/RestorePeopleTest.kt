package com.hazzatur.dosis.ui.settings

import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.repo.RestoreCheck
import com.hazzatur.dosis.ui.report.PersonChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure v0.7 restore / person-choice rules (plan §3, RT H5). */
class RestorePeopleTest {
    private fun b(version: Int) = Backup(
        version = version, exportedAt = 1L, prescriptions = emptyList(), medications = emptyList(), doses = emptyList(),
        vitals = emptyList(), instructions = emptyList(), appointments = emptyList(),
    )
    private fun check(version: Int, owners: Set<String>) = RestoreCheck(version, null, owners, emptyList(), emptyMap())
    private val uno = PersonEntity(id = PersonEntity.DEFAULT_ID, name = "Persona Uno", updatedAt = 1, updatedBy = "t")
    private val dos = PersonEntity(id = "person-dos", name = "Persona Dos", sortOrder = 1, updatedAt = 1, updatedBy = "t")
    private val gone = PersonEntity(id = "person-gone", name = "Niño Prueba", sortOrder = 2, deleted = true, updatedAt = 1, updatedBy = "t")

    @Test fun collisionKinds() {
        assertEquals(RestorePeople.Collision.None, RestorePeople.collision(null))
        assertEquals(RestorePeople.Collision.None, RestorePeople.collision(check(1, emptySet())))
        assertEquals(RestorePeople.Collision.Into("a"), RestorePeople.collision(check(1, setOf("a"))))
        assertEquals(RestorePeople.Collision.Mixed, RestorePeople.collision(check(1, setOf("a", "b"))))
        // v2 rows keep their people: "Restore into" can't apply.
        assertEquals(RestorePeople.Collision.Mixed, RestorePeople.collision(check(2, setOf("a"))))
    }

    @Test fun v1NeedsItsPersonWithTwoOrMorePeople() {
        assertTrue(RestorePeople.asksWhose(b(1), 2))
        assertFalse(RestorePeople.asksWhose(b(1), 1))
        assertFalse(RestorePeople.asksWhose(b(2), 3))
        assertFalse(RestorePeople.canMerge(b(1), null, check(1, emptySet())))
        assertTrue(RestorePeople.canMerge(b(1), "x", check(1, emptySet())))
        assertFalse(RestorePeople.canMerge(b(1), "x", check(1, setOf("y"))))
        assertFalse(RestorePeople.canMerge(b(2), null, null))
        assertTrue(RestorePeople.canMerge(b(2), null, check(2, emptySet())))
        assertFalse(RestorePeople.canReplace(b(1), null))
        assertTrue(RestorePeople.canReplace(b(2), null))
        assertEquals("only", RestorePeople.undoTarget(listOf(uno.copy(id = "only"))))
        assertEquals(PersonEntity.DEFAULT_ID, RestorePeople.undoTarget(listOf(uno, dos)))
    }

    @Test fun bulkActionsNeverPreselectWithTwoPeople() {
        assertNull(PersonChoice.bulk(listOf(uno, dos), null))
        assertEquals(dos.id, PersonChoice.bulk(listOf(uno, dos), dos.id))
        assertNull(PersonChoice.bulk(listOf(uno, dos), "person-unknown"))
        assertEquals(uno.id, PersonChoice.bulk(listOf(uno), null))
    }

    @Test fun singleItemScreensStartWithTheFilterPerson() {
        assertEquals(dos.id, PersonChoice.initial(listOf(uno, dos), null, dos.id))
        assertEquals(uno.id, PersonChoice.initial(listOf(uno, dos), null, "person-gone-away"))
        assertEquals(uno.id, PersonChoice.initial(listOf(uno, dos), uno.id, dos.id))
        assertEquals(PersonChoice.UNKNOWN, PersonChoice.initial(listOf(uno), PersonChoice.UNKNOWN, null, unknownOffered = true))
        assertEquals(uno.id, PersonChoice.initial(listOf(uno), PersonChoice.UNKNOWN, null, unknownOffered = false))
    }

    @Test fun deletedPeopleWithRowsAndUnknownIds() {
        val everyone = listOf(uno, dos, gone)
        assertEquals(listOf(uno, dos), PersonChoice.choices(listOf(uno, dos), everyone, setOf(uno.id)))
        assertEquals(listOf(uno, dos, gone), PersonChoice.choices(listOf(uno, dos), everyone, setOf(gone.id)))
        assertTrue(PersonChoice.hasUnknown(everyone, setOf("person-ghost")))
        assertFalse(PersonChoice.hasUnknown(everyone, setOf(gone.id, uno.id)))
        assertTrue(PersonChoice.matches("person-ghost", PersonChoice.UNKNOWN, everyone))
        assertFalse(PersonChoice.matches(gone.id, PersonChoice.UNKNOWN, everyone))
        assertEquals("Persona Dos", PersonChoice.name(dos.id, everyone) { "Person $it" })
        assertEquals("?", PersonChoice.name("person-ghost", everyone) { "Person $it" })
        assertEquals("Person 1", PersonChoice.name(PersonEntity.DEFAULT_ID, listOf(PersonEntity.DEFAULT)) { "Person $it" })
    }
}
