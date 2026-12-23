package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class InstinctTest {
    @Test fun headingsCannotStealRows(){
        assertEquals("ABCDF", Spatial.headers.take(5))
        for(count in 0..Spatial.headers.length){
            val slots=Spatial.positions(count)
            assertEquals("QWERTY",slots.take(6))
            assertEquals(26,(slots+Spatial.headers.take(count)).toSet().size)
            assertEquals(26,count+slots.length)
        }
    }
    @Test fun expandedSearch(){
        assertEquals('S',Unbound.match("pkg:id/search_view_container","",""))
        assertEquals('S',Unbound.match("","Search in mail",""))
        assertNull(Unbound.match("","Search in mail","Play"))
    }
    @Test fun edgeAnchoring(){
        val mic=Spot("A",1015,1080,1076,1200)
        assertEquals(939 to 880,mic.position(1000,1000))
        assertEquals(mic,Spot.read(mic.encoded()))
        assertNull(mic.position(40,40))
    }
    @Test fun holdAndTimedActions(){
        val point=Spot("A",100,30,200,200).encoded()
        assertTrue(Unbound.validSaved(point+":hold"))
        assertTrue(Unbound.validSaved(point+":long"))
        assertFalse(Unbound.validSaved(point+":send"))
    }
}
