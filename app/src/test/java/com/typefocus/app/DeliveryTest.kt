package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
class DeliveryTest {
    @Test fun secondAttemptCannotInheritDraw() {
        assertEquals("TIMEOUT_OBSERVED",Delivery.outcome("flow timeout",true,true,true,true,0))
        assertEquals("NO_DRAW",Delivery.outcome("flow timeout",false,false,false,false,0))
    }
    @Test fun cancellationBeforeFrame() {
        assertEquals("NO_DRAW",Delivery.outcome("flow manual interaction",false,false,false,true,0))
    }
    @Test fun visibilityGap() {
        assertEquals("TIMEOUT_UNVERIFIED",Delivery.outcome("flow timeout",true,true,true,true,1))
        assertEquals("TIMEOUT_UNVERIFIED",Delivery.outcome("flow timeout",true,true,false,true,0))
        assertEquals("TIMEOUT_UNVERIFIED",Delivery.outcome("flow timeout",true,true,true,false,0))
    }
    @Test fun timerIsolation() {
        assertFalse(Delivery.timerApplies(true,10,11))
        assertFalse(Delivery.timerApplies(false,11,11))
        assertTrue(Delivery.timerApplies(true,11,11))
    }
}
