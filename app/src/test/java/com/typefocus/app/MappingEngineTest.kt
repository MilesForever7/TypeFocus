package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class MappingEngineTest {
    private fun c(id:Int,x:Float,y:Float,w:Float=105f,h:Float=138f,parent:Int=29,
        complete:Boolean=true,collection:Boolean=true,card:Boolean=true,kind:String="item_root|CardView") =
        MappingEngine.Cell(id,parent,kind,XRayBox(x,y,x+w,y+h),complete,collection,card)

    @Test fun documentCardsFromLogKeepMajorityVisibleLastRow() {
        // BlackBox #2508, density-normalized bounds. Provider may already clip raw bounds.
        val cells=listOf(c(35,15f,174f),c(36,126f,174f),c(37,237f,174f),c(38,15f,318f,h=82f))
        assertEquals(mapOf(35 to 'Q',36 to 'W',37 to 'E',38 to 'A'),MappingEngine.grid(cells,1f)?.slots)
    }
    @Test fun gridUsesKeyboardRowsAndPhysicalColumnNotCompacted(){
        val cells=listOf(c(1,10f,10f),c(2,121f,10f),c(3,232f,10f),c(4,121f,154f),c(5,232f,154f))
        assertEquals(mapOf(1 to 'Q',2 to 'W',3 to 'E',4 to 'S',5 to 'D'),MappingEngine.grid(cells,1f)?.slots)
    }
    @Test fun clippedLeadingGridRowDoesNotStealQ(){
        val cells=listOf(c(1,10f,0f,h=65f),c(2,121f,0f,h=65f),c(3,232f,0f,h=65f),
            c(4,10f,71f),c(5,121f,71f),c(6,232f,71f))
        assertEquals(mapOf(4 to 'Q',5 to 'W',6 to 'E'),MappingEngine.grid(cells,1f)?.slots)
    }
    @Test fun gridIgnoresIndependentPreviewChildrenOfDifferentKind(){
        val cells=listOf(c(1,15f,40f),c(2,126f,40f),c(3,237f,40f),
            c(4,80f,40f,w=26f,h=26f,parent=1,kind="preview",card=false),
            c(5,191f,40f,w=26f,h=26f,parent=2,kind="preview",card=false))
        assertEquals(setOf(1,2,3),MappingEngine.grid(cells,1f)?.slots?.keys)
    }
    @Test fun competingGridsAreNotGuessed(){
        val a=listOf(c(1,10f,10f),c(2,121f,10f),c(3,232f,10f))
        val b=listOf(c(4,10f,200f,parent=30),c(5,121f,200f,parent=30),c(6,232f,200f,parent=30))
        assertNull(MappingEngine.grid(a+b,1f))
    }
    @Test fun proximityWithoutNativeGroupIsNotAGrid(){
        assertNull(MappingEngine.grid(listOf(c(1,10f,10f,parent=1),c(2,121f,10f,parent=2),c(3,232f,10f,parent=3)),1f))
    }
    @Test fun mismatchingColumnsAndOverlapsAreRejected(){
        assertNull(MappingEngine.grid(listOf(c(1,10f,10f),c(2,100f,10f),c(3,210f,10f)),1f))
        assertNull(MappingEngine.grid(listOf(c(1,10f,10f),c(2,121f,10f),c(3,232f,10f),c(4,60f,154f)),1f))
    }
    @Test fun horizontalConflictLeavesHoleInsteadOfMovingLaterSlots(){
        assertEquals(mapOf(1 to 'A',2 to 'B',3 to 'C',4 to 'D',6 to 'F'),
            MappingEngine.horizontal(listOf(1,2,3,4,5,6),setOf('E')))
    }
    @Test fun searchIdRecognizesGrowwAndRejectsResultControls(){
        assertTrue(MappingEngine.searchId("com.groww:id/fl_search_icon_v2"))
        assertTrue(MappingEngine.searchId("option_menu_search_button"))
        for(id in listOf("search_result_icon","search_results_row","search_history_button","clear_search_icon","voice_search_button","research_icon","search_query_submit"))
            assertFalse(id,MappingEngine.searchId(id))
    }
    @Test fun fixedMeaningWinsAndFallbackIsNotDirect(){
        val fixed=listOf<Char?>(null,'S',null,null)
        val structural=listOf<Char?>(null,null,'Q','S')
        val result=MappingEngine.display(fixed,structural,listOf('S','C','A','W'),emptySet(),MappingEngine.verbs+MappingEngine.rowKeys)
        assertEquals('S',result[1]);assertEquals('Q',result[2])
        assertEquals(4,result.distinct().size)
        assertNotEquals('S',result[0]);assertFalse(MappingEngine.ownership(fixed[0],result[0]))
        assertTrue(MappingEngine.ownership(fixed[1],result[1]))
    }
    @Test fun unusedVerbsAndRowKeysAreLastResort(){
        val reserved=MappingEngine.verbs+MappingEngine.rowKeys
        val count=26-reserved.size
        val small=MappingEngine.display(List(count){null},List(count){null},List(count){null},emptySet(),reserved)
        assertTrue(small.none { it in reserved })
        val full=MappingEngine.display(List(26){null},List(26){null},List(26){null},emptySet(),reserved)
        assertEquals(26,full.distinct().size);assertFalse(Char.MIN_VALUE in full)
    }
    @Test fun taughtAndPointReservationsCannotBeBorrowed(){
        val full=MappingEngine.display(List(26){null},List(26){null},List(26){null},setOf('A','K'),emptySet())
        assertFalse('A' in full);assertFalse('K' in full);assertEquals(2,full.count { it==Char.MIN_VALUE })
    }
    @Test fun persistentChromeBeatsReadingOrderAndPriorFiller(){
        val result=MappingEngine.display(listOf(null,null,null),listOf(null,null,null),listOf('J','A','J'),
            emptySet(),emptySet(),listOf(null,'J',null))
        assertEquals('J',result[1]);assertEquals(3,result.distinct().size)
    }
    @Test fun chromeMemoryIsScopedBoundedAndCannotRetainTwoOwners(){
        val m=MappingEngine.ChromeMemory(2)
        m.remember("screen1",mapOf("toolbar/search" to 'I',"toolbar/profile" to 'J'))
        m.remember("screen1",mapOf("toolbar/other" to 'J'))
        assertEquals(mapOf("toolbar/search" to 'I',"toolbar/other" to 'J'),m.get("screen1"))
        m.remember("screen2",mapOf("button" to 'O'));m.remember("screen3",mapOf("button" to 'U'))
        assertTrue(m.get("screen1").isEmpty())
        m.clear();assertTrue(m.get("screen3").isEmpty())
    }
    @Test fun chromeRequiresNativeStructureNotFeedItem(){
        fun part(i:Int,id:String,col:Boolean=false)=XRayContext.Part(i,id,"android.view.View",col,XRayBox(0f,0f,100f,100f))
        assertTrue(MappingEngine.eligibleChrome(listOf(part(1,"root"),part(2,"toolbar"),part(3,"filter_button")),true,false))
        assertFalse(MappingEngine.eligibleChrome(listOf(part(1,"root"),part(2,"feed",true),part(3,"toolbar"),part(4,"like_button")),true,false))
        assertFalse(MappingEngine.eligibleChrome(listOf(part(1,"root"),part(2,"toolbar"),part(3,"")),true,false))
    }
    @Test fun assignmentIsDeterministicForSameSnapshot(){
        val fixed=listOf('S',null,null,null)
        val position=listOf(null,'Q','W',null)
        val prior=listOf(null,null,null,null)
        val expected=MappingEngine.display(fixed,position,prior,emptySet(),MappingEngine.verbs)
        repeat(10){assertEquals(expected,MappingEngine.display(fixed,position,prior,emptySet(),MappingEngine.verbs))}
    }
    @Test fun attachmentAliasesAreExplicitAndNotDangerous(){
        assertEquals("document",PersonalFlowPolicy.role("attach","","Choose files",""))
        assertEquals("gallery",PersonalFlowPolicy.role("attach","","Photos and videos",""))
        assertEquals("camera",PersonalFlowPolicy.role("attach","","Take a picture",""))
        assertNull(PersonalFlowPolicy.role("attach","","Pay now",""))
        assertNull(PersonalFlowPolicy.role("attach","","Upload settings",""))
    }
    @Test fun intentionalTypingExitIsNotFailure(){
        assertTrue(Resolution.normalExit("typing resumed"))
        assertTrue(Resolution.normalExit("flow dismissed by key"))
        assertTrue(Resolution.normalExit("existing shortcut"))
        assertFalse(Resolution.normalExit("flow timeout"))
    }
}
