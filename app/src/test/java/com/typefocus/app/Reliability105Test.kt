package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
import com.typefocus.app.FlowRules.Scene

class Reliability105Test {
    @Test fun bothEdgesUseStrictMajority(){
        for(h in listOf(49,50,51,69,75,100)){
            val expected=if(h>50)listOf(0,1,2,3) else listOf(1,2)
            assertEquals(expected,RowVisibility.slots(listOf(h,100,100,h)))
        }
    }
    @Test fun providerClippedCollectionUsesVisibleOrder(){
        fun run(h:Int):List<Int?> {
            val root=StructureTree.Part(1,0,XRayBox(0f,0f,320f,300f),"collection",true)
            val rows=listOf(h,100,100,100-h).mapIndexed { i,height->
                val t=if(i==0)0 else h+100*(i-1)
                StructureTree.Part(2+i,1,XRayBox(0f,t.toFloat(),320f,(t+height).toFloat()),"row",actionable=true,eligible=true)
            }
            return requireNotNull(StructureTree.rows(listOf(root)+rows,1f)).rows.map { it.target }
        }
        assertEquals(listOf(3,4),run(50))
        assertEquals(listOf(2,3,4),run(51))
        assertEquals(listOf(3,4,5),run(49))
    }
    @Test fun variableHeightRowsAreNotDropped(){
        val root=StructureTree.Part(1,0,XRayBox(0f,0f,320f,430f),"list",true)
        val rows=listOf(0,100,330,430).zipWithNext().mapIndexed { i,(t,b)->
            StructureTree.Part(i+2,1,XRayBox(0f,t.toFloat(),320f,b.toFloat()),"row",actionable=true,eligible=true)
        }
        assertEquals(listOf(2,3,4),StructureTree.rows(listOf(root)+rows,1f)?.rows?.map { it.target })
    }
    @Test fun mediaOnlyLeavesOrdinaryKeysAlone(){
        for(a in 1..11){
            assertFalse(FlowRules.mediaKey(Scene.PAGE,false,false,a))
            assertFalse(FlowRules.mediaKey(Scene.STORY,false,true,a))
            assertFalse(FlowRules.mediaKey(Scene.REEL,true,true,a))
            assertEquals(a in 2..4,FlowRules.mediaKey(Scene.STORY,false,false,a))
        }
    }
    @Test fun statusRequiresHeaderProgressActionsAndMedia(){
        assertTrue(FlowRules.statusSurface(true,4,5,true,true))
        assertFalse(FlowRules.statusSurface(true,4,5,false,true))
        assertFalse(FlowRules.statusSurface(false,4,5,true,true))
        assertFalse(FlowRules.statusSurface(true,0,5,true,true))
        assertFalse(FlowRules.statusSurface(true,4,5,true,false))
    }
    @Test fun sharedSnapCanvasIsInsufficient(){
        assertFalse(FlowRules.snapSurface(false,false,true,true,true))
        assertFalse(FlowRules.snapSurface(true,true,true,true,true))
        assertFalse(FlowRules.snapSurface(true,true,false,true,false))
        assertTrue(FlowRules.snapSurface(true,true,false,true,true))
    }
    @Test fun reportCannotBeBorrowed(){
        for(k in "JK"){
            val labels=MappingEngine.display(listOf(k,null,null),listOf(null,k,null),listOf(null,null,k),setOf(k),emptySet())
            assertFalse(k in labels)
        }
    }
}
