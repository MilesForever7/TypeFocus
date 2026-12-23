package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class MenuShapeTest {
    private fun row(i:Int,p:Int=5,semantic:Boolean=true)=MenuShape.Item(i,p,0,120+i*55,360,170+i*55,semantic)
    private fun detect(vararg items:MenuShape.Item)=MenuShape.detect(items.toList(),360,640,1f)
    @Test fun rowsRestartAtQ(){
        val group=detect(row(2),row(0),row(1))!!
        assertEquals(listOf(0,1,2),group.ids)
        assertEquals("QWERTY",group.letters.take(6))
    }
    @Test fun floating(){
        assertNotNull(detect(row(1).copy(l=150,semantic=false),row(0).copy(l=150,semantic=false)))
    }
    @Test fun noFullScreenGuess(){assertNull(detect(row(0,5,false),row(1,5,false)))}
    @Test fun noOverlap(){assertNull(detect(row(0),row(1).copy(t=156)))}
    @Test fun noSingleton(){assertNull(detect(row(0)))}
    @Test fun competingMenus(){assertNull(detect(row(0),row(1),row(2,7),row(3,7)))}
    @Test fun toolbar(){
        val icons=(0..4).map { MenuShape.Item(it,2,it*50,22,46+it*50,64,true) }
        val group=detect(*icons.reversed().toTypedArray())!!
        assertTrue(group.horizontal)
        assertEquals("ABCDF",group.letters.take(5))
        assertEquals((0..4).toList(),group.ids)
        assertNull(detect(*icons.map { it.copy(semantic=false) }.toTypedArray()))
    }
    @Test fun boundedEarlyChoice(){
        assertTrue(MenuShape.buffered(0));assertTrue(MenuShape.buffered(450))
        assertFalse(MenuShape.buffered(451));assertFalse(MenuShape.buffered(-1))
    }
    @Test fun dominantRows(){
        assertTrue(MenuShape.dominant(4,2));assertTrue(MenuShape.dominant(2,0))
        assertFalse(MenuShape.dominant(3,2));assertFalse(MenuShape.dominant(4,4))
    }
    @Test fun menuRemaps(){assertTrue(PersonalFlowPolicy.remappable("precision"))}
}
