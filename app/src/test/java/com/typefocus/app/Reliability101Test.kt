package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class Reliability101Test {
    @Test fun majorityVisibleTopTakesFirstSlot(){
        assertEquals(listOf(0,1,2,3),RowVisibility.slots(listOf(60,106,107,106)))
    }
    @Test fun clippedBottomDoesNotTakeSlot(){
        assertEquals(listOf(0,1,2),RowVisibility.slots(listOf(106,105,106,48)))
    }
    @Test fun comparableRowsKeepSlots(){
        assertEquals(listOf(0,1,2),RowVisibility.slots(listOf(101,108,110)))
    }
    @Test fun variableRowsDoNotInferClippingFromTwoRows(){
        assertEquals(listOf(0,1),RowVisibility.slots(listOf(50,130)))
    }
    @Test fun recallNavigationClampsAtEnds(){
        assertEquals(0,RecallPolicy.move(0,-5,12))
        assertEquals(11,RecallPolicy.move(9,5,12))
        assertEquals(4,RecallPolicy.move(3,1,12))
    }
}
