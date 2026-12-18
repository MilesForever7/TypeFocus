package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class PersonalCatalogTest {
    @Test fun catalogHasNineProfilesAndUniqueDefaultKeys() {
        assertEquals(9,PersonalCatalog.profiles.size)
        for(p in PersonalCatalog.profiles) {
            assertEquals(p.actions.size,p.actions.map { it.id }.distinct().size)
            assertEquals(p.actions.size,p.actions.map { it.key }.distinct().size)
            assertTrue(p.actions.none { it.labels.isEmpty() || it.key !in 'A'..'Z' || PersonalFlowPolicy.protectEditing(it.key) })
        }
    }
    @Test fun nativeSemanticMatchingIsExact() {
        val a=PersonalCatalog.profiles.first().actions.first()
        assertTrue(PersonalCatalog.matches(a,"com.whatsapp:id/attachment_button","",""))
        assertTrue(PersonalCatalog.matches(a,"","Add attachments",""))
        assertFalse(PersonalCatalog.matches(a,"","Add",""))
        assertFalse(PersonalCatalog.matches(a,"","Video call",""))
        assertFalse(PersonalCatalog.matches(a,"com.whatsapp:id/attachment_button","Delete conversation",""))
    }
    @Test fun ambiguityAndConflictsAreRejected() {
        assertEquals(2,PersonalCatalog.unique(listOf(2,2)))
        assertNull(PersonalCatalog.unique(listOf(1,2)))
        assertNull(PersonalCatalog.unique(emptyList()))
        assertTrue(PersonalCatalog.conflict('A',listOf('A'),emptyList()))
        assertTrue(PersonalCatalog.conflict('S',emptyList(),listOf('S')))
        assertFalse(PersonalCatalog.conflict('N',listOf('S'),listOf('A')))
    }
    @Test fun phonePeHasNoTransactionFunctions() {
        val p=PersonalCatalog.profiles.single { it.id=="phonepe" }
        assertEquals(setOf("search","home","history","profile","help"),p.actions.map { it.id }.toSet())
        val h=p.actions.single { it.id=="history" }
        assertTrue(PersonalCatalog.matches(h,"","Payment history",""))
        assertFalse(PersonalCatalog.matches(h,"","Confirm payment",""))
    }
}
