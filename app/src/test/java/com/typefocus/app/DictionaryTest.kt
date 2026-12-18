package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class DictionaryTest {
    @Test fun positionsNeverSlide() {
        val keys=(0..7).map { KeyDictionary.rowKey(it,setOf('Q','R','T')) }
        assertEquals(listOf(null,'W','E',null,null,'Y','U',null),keys)
    }
    @Test fun signaturesDoNotMergeAdjacentFields() {
        assertNotEquals(KeyDictionary.token(listOf("ab","c")),KeyDictionary.token(listOf("a","bc")))
        assertNotEquals(KeyDictionary.token(listOf("app1","Cart")),KeyDictionary.token(listOf("app2","Cart")))
    }
    @Test fun namedChoices() {
        assertEquals("choices",PersonalFlowPolicy.continuation("new","whatsapp"))
        assertEquals("new",PersonalFlowPolicy.continuation("new","chrome"))
        assertEquals("history",PersonalFlowPolicy.continuation("history","phonepe"))
        assertTrue(PersonalFlowPolicy.remappable("choices"))
        assertFalse(PersonalFlowPolicy.remappable("play"))
    }
    @Test fun fixedKeysWin() {
        assertEquals(listOf('W','G','A'),XRayPolicy.keysWithPreferences(listOf('W','G',null),listOf('B','A','W')))
    }
}
