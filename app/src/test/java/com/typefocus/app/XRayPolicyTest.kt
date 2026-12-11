package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class XRayPolicyTest {
    @Test fun knownKeysPreferProfileWithoutReplacingExistingAssignments() {
        assertEquals(listOf('D','F','A'),XRayPolicy.keysWithPreferences(listOf('D',null,null),listOf(null,'F',null)))
    }
    @Test fun hardwareTrigger() {
        assertTrue(XRayPolicy.trigger(251,113,true,false,false))
        assertFalse(XRayPolicy.trigger(251,113,false,false,false))
        assertFalse(XRayPolicy.trigger(29,113,true,false,false))
        assertFalse(XRayPolicy.trigger(251,113,true,true,false))
        assertFalse(XRayPolicy.trigger(251,113,true,false,true))
    }
    @Test fun uniqueKeysAndStableAssignments() {
        assertEquals(listOf('A','B','C'),XRayPolicy.keys(listOf(null,null,null)))
        assertEquals(listOf('C','A','B','D'),XRayPolicy.keys(listOf('C',null,'B','B')))
        assertEquals(26,XRayPolicy.keys(List(26){null}).toSet().size)
        assertEquals(emptyList<Char>(),XRayPolicy.keys(emptyList()))
    }
}
