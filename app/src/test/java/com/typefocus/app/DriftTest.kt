package com.typefocus.app

import org.junit.Test
import org.junit.Assert.*
import com.typefocus.app.FlowRules.Scene
import com.typefocus.app.FlowRules.Motion
import com.typefocus.app.InspectionPolicy as P

class DriftTest {
    @Test fun partialTreeCanStillMoveVerifiedList(){
        for(key in 1..2)assertEquals(Motion.NORMAL,FlowRules.movement(Scene.UNCERTAIN,key,false,false,true,false))
        for(key in 3..8)assertEquals(Motion.BLOCK,FlowRules.movement(Scene.UNCERTAIN,key,false,false,true,true))
    }
    @Test fun uncertainStoryNeverSwipesIntoReply(){
        for(key in 1..4)assertEquals(Motion.BLOCK,FlowRules.movement(Scene.UNCERTAIN,key,true,false,true,true))
        for(key in 1..4)assertEquals(Motion.BLOCK,FlowRules.movement(Scene.UNCERTAIN,key,false,true,true,true))
    }
    @Test fun identifiedVideoKeepsVerticalWithoutBlindEdge(){
        assertEquals(Motion.NORMAL,FlowRules.movement(Scene.UNCERTAIN,2,false,false,false,true))
        assertEquals(Motion.BLOCK,FlowRules.movement(Scene.UNCERTAIN,3,false,false,false,true))
        assertEquals(Motion.BLOCK,FlowRules.movement(Scene.UNCERTAIN,2,false,false,false,false))
    }
    @Test fun noNewBindingsOnOtherScreens(){
        for(m in listOf(Scene.STORY,Scene.PAGE,Scene.REEL))for(a in 0..11)
            assertEquals(FlowRules.motion(m,a),FlowRules.movement(m,a,false,false,true,true))
    }
    private data class Scan(val pkg:String,val time:Long)
    private fun groups(rows:List<Scan>)=P.group(rows,{it.pkg},{it.time})
    @Test fun tenUploadsNineCaptures(){
        val rows=listOf(214701,215230,215243,215255,215311,215318,215335,215349,215408,215408).map {
            Scan(if(it<215335)"ig" else "sw",it.toLong())
        }
        val g=groups(rows.reversed())
        assertEquals(listOf("ig","sw"),g.keys.toList())
        assertEquals(listOf(6,3),g.values.map {it.size})
        assertEquals(rows.distinct(),g.values.flatten())
    }
    @Test fun fullBatchDoesNotDropLaterCaptures(){
        val batch=(0L..29L).map { Scan("org.${it%3}",it) }
        assertEquals(30,P.CAP)
        assertEquals(30,groups(batch+batch).values.sumOf{it.size})
        assertEquals(2,groups(listOf(Scan("org.a",1),Scan("org.b",1))).size)
    }
    @Test fun selectGroupWithoutErasingOthers(){
        val selected=setOf(1L,3L)
        val app=setOf(2L,3L)
        assertEquals(setOf(1L,2L,3L),P.toggleGroup(selected,app))
        assertEquals(setOf(1L),P.toggleGroup(P.toggleGroup(selected,app),app))
    }
    @Test fun titlesAreSingleLine(){
        assertEquals("Story screen",P.name(" Story\n\rscreen "))
        assertEquals(40,P.name("x".repeat(100)).length)
    }
    @Test fun lastCommandBoundToWindowAndTime(){
        val h=DecisionHistory()
        h.put("Scroll","ig",7,100,"edge")
        assertTrue(h.report("ig",7,90100).contains("edge"))
        assertFalse(h.report("ig",8,150).contains("edge"))
        assertFalse(h.report("sw",7,150).contains("edge"))
        assertFalse(h.report("ig",7,90101).contains("edge"))
        h.clear()
        assertFalse(h.report("ig",7,200).contains("edge"))
    }
    @Test fun newestEachDecisionOnly(){
        val h=DecisionHistory()
        h.put("X-Ray","app",1,5,"first")
        h.put("X-Ray","app",1,6,"second")
        h.put("Overlay","app",1,8,"drawn")
        val r=h.report("app",1,40)
        assertFalse(r.contains("first"))
        assertTrue(r.contains("second") && r.contains("drawn"))
    }
    @Test fun emptyFocusedPreviewOnly(){
        for(bits in 0..127)assertEquals(bits==31,P.fieldDrilldown(FlowRules.IG,bits and 1!=0,
            bits and 2!=0,bits and 4!=0,bits and 8!=0,bits and 16!=0,bits and 32!=0,bits and 64!=0))
        assertFalse(P.fieldDrilldown("other",true,true,true,true,true,false,false))
    }
    @Test fun disallowRiskyDisabledOrInvisibleTiles(){
        for(bits in 0..31)assertEquals(bits==31,P.actionTile(bits and 1!=0,bits and 2!=0,bits and 4!=0,bits and 8!=0,bits and 16!=0))
    }
}
