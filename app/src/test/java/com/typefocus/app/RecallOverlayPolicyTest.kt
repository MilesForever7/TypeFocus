package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
class RecallOverlayPolicyTest {
    @Test fun ordinaryLettersAreSearchRatherThanPickerCommands() {
        assertNull(RecallPolicy.rowIndex('Q',false,5))
        assertNull(RecallPolicy.rowIndex('W',false,5))
        assertEquals(0,RecallPolicy.rowIndex('Q',true,5))
        assertEquals(3,RecallPolicy.rowIndex('R',true,4))
        assertNull(RecallPolicy.rowIndex('T',true,4))
        assertNull(RecallPolicy.rowIndex('S',true,5))
    }
    @Test fun navigationNeverWrapsOrSelectsMissingItems() {
        assertEquals(0,RecallPolicy.move(0,-1,5))
        assertEquals(4,RecallPolicy.move(3,1,5))
        assertEquals(4,RecallPolicy.move(4,1,5))
        assertEquals(0,RecallPolicy.move(0,1,0))
        assertEquals(5,RecallPolicy.move(4,1,7))
    }
    @Test fun learnedKeyReplacesOldAutoAssignment() {
        val keys=XRayPolicy.assignReserved(listOf(null,'J',null),listOf('J','A','C'),emptySet())
        assertEquals('J',keys[1]);assertEquals('C',keys[2]);assertNotEquals('J',keys[0])
    }
    @Test fun missingLearnedKeyAndPointAreNeverRecycled() {
        val keys=XRayPolicy.assignReserved(listOf(null,null,'S'),listOf('J','P','S'),setOf('J','P'))
        assertFalse('J' in keys);assertFalse('P' in keys);assertEquals('S',keys[2])
        assertEquals(3,keys.distinct().size)
    }
    @Test fun fullReservationCanOmitInsteadOfStealing() {
        assertEquals(listOf('Z',Char.MIN_VALUE),XRayPolicy.assignReserved(listOf('Z',null),listOf(null,'A'),('A'..'Y').toSet()))
    }
    @Test fun repeatedAnonymousReplyGroupsHideSecondaryControlsNotReplies() {
        fun part(i:Int,box:XRayBox,collection:Boolean=false,id:String="")=XRayContext.Part(i,id,"View",collection,box)
        val list=part(1,XRayBox(0f,0f,360f,420f),true)
        val items=(0..2).flatMap{ i->
            val y=i*110f
            val row=part(10+i,XRayBox(0f,y,360f,y+90f))
            val reply=part(20+i,XRayBox(70f,y+48,130f,y+78))
            val secondary=part(30+i,XRayBox(300f,y+10,340f,y+50))
            listOf(XRayContext.Item(reply.index,listOf(list,row,reply),false,true,true),
                XRayContext.Item(secondary.index,listOf(list,row,secondary),false,true))
        }
        assertEquals(setOf(30,31,32),XRayContext.hidden(items,1f).keys)
        // Generic action lists with no Reply evidence are unchanged.
        assertTrue(XRayContext.hidden(items.map{it.copy(primaryReply=false)},1f).isEmpty())
    }
    @Test fun verticalRailCountHidesOnlyWithAdjacentActionEvidence() {
        val root=XRayContext.Part(1,"root","View",false,XRayBox(0f,0f,360f,420f))
        fun action(i:Int,id:String,y:Float,count:Boolean)=XRayContext.SurfaceAction(
            XRayContext.Item(i,listOf(root,XRayContext.Part(i,id,"Button",false,XRayBox(300f,y,345f,y+35))),false,true),false,count,true)
        val items=listOf(action(2,"like_button",30f,false),action(3,"like_count",65f,true),action(4,"custom_option",110f,true))
        assertEquals(setOf(3),XRayContext.secondary(items,1f).keys)
    }
}
