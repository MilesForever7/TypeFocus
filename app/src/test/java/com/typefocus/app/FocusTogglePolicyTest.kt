package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test
import com.typefocus.app.FocusTogglePolicy as P

class FocusTogglePolicyTest {
    @Test fun freshShortcutMayRelease() {
        assertTrue(P.shouldRelease(true,false,0,0))
        assertFalse(P.shouldRelease(false,false,0,0))
    }
    @Test fun acquisitionNeverBecomesRelease() {
        assertFalse(P.shouldRelease(true,true,0,0))
        assertFalse(P.shouldRelease(true,false,1,0))
        assertFalse(P.shouldRelease(true,false,0,1))
    }
    @Test fun releaseRequiresTwoConsecutiveClearObservations() {
        assertEquals(P.Decision.RETRY,P.verify(P.Observation.CLEAR,false,4))
        assertEquals(P.Decision.VERIFIED,P.verify(P.Observation.CLEAR,true,0))
        assertEquals(P.Decision.RETRY,P.verify(P.Observation.EDITOR_FOCUSED,true,2))
        assertEquals(P.Decision.RETRY,P.verify(P.Observation.UNKNOWN,true,2))
        assertEquals(P.Decision.UNVERIFIED,P.verify(P.Observation.CLEAR,false,0))
    }
    @Test fun uncertaintyNeverReportsSuccess() {
        assertEquals(P.Decision.CANCELLED,P.verify(P.Observation.WINDOW_CHANGED,true,4))
        assertEquals(P.Decision.UNVERIFIED,P.verify(P.Observation.EDITOR_FOCUSED,true,0))
        assertEquals(P.Decision.UNVERIFIED,P.verify(P.Observation.UNKNOWN,true,0))
    }
}
