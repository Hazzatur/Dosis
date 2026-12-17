package com.hazzatur.dosis.data

import kotlin.test.Test
import kotlin.test.assertEquals

class ViewFilterTest {
    @Test fun roundTripsAndRejectsGarbage() {
        for (f in listOf(ViewFilter.Everyone, ViewFilter.Person("p1"), ViewFilter.Group("p1", "Supplements"), ViewFilter.Group("p1", "a:b")))
            assertEquals(f, ViewFilter.decode(f.encode()))
        for (bad in listOf("p:", "g:", "g:p1", "g::x", "x:y", "garbage")) assertEquals(ViewFilter.Everyone, ViewFilter.decode(bad))
    }

    @Test fun resetsToEveryoneFromReminderOrWhenGone() {
        val people = setOf("p1", "p2")
        val groups = { id: String -> if (id == "p1") setOf("Supplements") else emptySet() }
        assertEquals(ViewFilter.Everyone, ViewFilter.effective("p:p1", fromReminder = true, people = people, groupsOf = groups))
        assertEquals(ViewFilter.Person("p1"), ViewFilter.effective("p:p1", false, people, groups))
        assertEquals(ViewFilter.Everyone, ViewFilter.effective("p:gone", false, people, groups))
        assertEquals(ViewFilter.Group("p1", "Supplements"), ViewFilter.effective("g:p1:Supplements", false, people, groups))
        assertEquals(ViewFilter.Everyone, ViewFilter.effective("g:p2:Supplements", false, people, groups))
    }
}
