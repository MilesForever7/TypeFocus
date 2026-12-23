package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
class StabilityTest {
 @Test fun localWins(){assertFalse(MenuShape.localFirst(true,true))}
 @Test fun otherScreenOnly(){assertTrue(MenuShape.localFirst(false,true))}
 @Test fun unassigned(){assertFalse(MenuShape.localFirst(false,false))}
 @Test fun tolerateSmallMotion(){assertTrue(MenuShape.stableRow(true,true,true,5,6))}
 @Test fun rejectScroll(){assertFalse(MenuShape.stableRow(true,true,true,7,6))}
 @Test fun rejectIdentityChange(){assertFalse(MenuShape.stableRow(false,true,true,0,6))}
 @Test fun rejectStampChange(){assertFalse(MenuShape.stableRow(true,false,true,0,6))}
 @Test fun rejectRecycledRow(){assertFalse(MenuShape.stableRow(true,true,false,0,6))}
}
