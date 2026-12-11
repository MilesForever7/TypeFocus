package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class PersonalFlowPolicyTest {
    @Test fun preservesNativeEditingAndUncertainFocus() {
        for(k in listOf('A','C','X','Z','V')) {
            assertFalse(PersonalFlowPolicy.allowFn(true,true,k,true,true))
            assertFalse(PersonalFlowPolicy.allowFn(true,true,k,false,false))
            assertTrue(PersonalFlowPolicy.allowFn(true,true,k,true,false))
        }
        assertFalse(PersonalFlowPolicy.allowFn(false,true,'S',true,false))
        assertFalse(PersonalFlowPolicy.allowFn(true,false,'S',true,false))
        assertTrue(PersonalFlowPolicy.allowFn(true,true,'S',true,true))
    }
    @Test fun onlyNewUniqueKnownChoices() {
        assertEquals("gallery",PersonalFlowPolicy.role("attach","","Gallery",""))
        assertNull(PersonalFlowPolicy.role("attach","","Video call",""))
        assertNull(PersonalFlowPolicy.role("attach","","Send money",""))
        assertNull(PersonalFlowPolicy.role("attach","","An arbitrary message",""))
        assertEquals(setOf("gallery","audio"),PersonalFlowPolicy.newRoles(listOf("camera","camera","gallery","audio","contact"),setOf("contact")))
        assertEquals(10_000L,PersonalFlowPolicy.WINDOW_MS)
    }
}
