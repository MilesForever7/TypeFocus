package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class ConsistencyTest {
    @Test fun clipThreshold(){
        assertFalse(MenuShape.visible(100,50))
        assertTrue(MenuShape.visible(100,51))
        assertTrue(MenuShape.visible(100,60))
        assertTrue(MenuShape.visible(100,100))
    }
    @Test fun invalidBounds(){
        assertFalse(MenuShape.visible(0,0))
        assertFalse(MenuShape.visible(45,-1))
    }
    @Test fun gmailCompose(){
        val candidates=MenuShape.xPositions(14,1019)
        assertTrue(candidates.first() !in 690..990)
        assertEquals(516,candidates.first())
    }
    @Test fun middleBlocked(){
        assertEquals(380,MenuShape.xPositions(0,1000).first{it !in 440..560})
        assertNull(MenuShape.xPositions(0,1000).firstOrNull{it !in 0..999})
    }
    @Test fun compactToolbar(){assertEquals(listOf('A','B'),MenuShape.menuKeys(true,2))}
    @Test fun nestedLists(){assertEquals("QWERTY",MenuShape.menuKeys(false,6).joinToString(""))}
    @Test fun horizontalReservesE(){assertEquals("ABCDF",MenuShape.menuKeys(true,5).joinToString(""))}
}
