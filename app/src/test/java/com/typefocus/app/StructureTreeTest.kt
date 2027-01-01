package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class StructureTreeTest {
    private fun part(id:Int,parent:Int,l:Int,t:Int,r:Int,b:Int,kind:String="row",
        collection:Boolean=false,click:Boolean=false,eligible:Boolean=click,primary:Boolean=false,hash:Int=id)=
        StructureTree.Part(id,parent,XRayBox(l.toFloat(),t.toFloat(),r.toFloat(),b.toFloat()),kind,collection,click,eligible,primary,hash)

    /** Geometry and native hierarchy match the user's redacted Snapchat
     * Inspector. It intentionally doesn't claim a click owner not in the log. */
    private fun conversationFixture():List<StructureTree.Part>{
        val tree=mutableListOf(part(36,20,0,195,1000,921,"list",collection=true))
        tree+=part(49,36,0,195,1000,270)
        tree+=part(68,49,0,195,1000,270,"wrapper")
        repeat(6){i->tree+=part(81+i,68,13+128*i,208,125+128*i,265,"filter",click=true)}
        for(i in 0..6){
            val t=272+100*i;val b=minOf(t+98,921)
            tree+=part(50+i,36,0,t,1000,b)
            tree+=part(69+i,50+i,0,t,1000,b,"wrapper")
            tree+=part(200+i,69+i,12,t+7,105,minOf(t+91,b),"avatar",click=true)
            tree+=part(210+i,69+i,804,t+17,987,minOf(t+82,b),"option",click=true)
            tree+=part(220+i,69+i,109,t+30,279,minOf(t+60,b),"title",click=true)
        }
        return tree
    }
    @Test fun nativeRowsExistEvenWithoutClickableContainers(){
        val run=requireNotNull(StructureTree.rows(conversationFixture(),2f))
        assertEquals((50..55).toList(),run.rows.map { it.owner })
        assertEquals((0..5).toList(),run.rows.map { it.slot })
        assertTrue(run.rows.all { it.target==null })
        assertTrue(56 in run.clipped); assertTrue(49 !in run.clipped)
    }
    @Test fun exactOpenEvidenceUsesPositionWithoutGuessingAdjacentActions(){
        val parts=conversationFixture().map { if(it.id in setOf(220,222,224,225))it.copy(primary=true) else it }
        val run=requireNotNull(StructureTree.rows(parts,2f))
        assertEquals(listOf(220,null,222,null,224,225),run.rows.map { it.target })
        assertEquals(mapOf(220 to 'Q',222 to 'E',224 to 'T',225 to 'Y'),StructureTree.slots(run.rows.map { it.target },emptySet()))
    }
    @Test fun twoExplicitPrimariesAreAmbiguous(){
        val parts=conversationFixture().map { if(it.id in setOf(200,220))it.copy(primary=true) else it }
        assertNull(StructureTree.rows(parts,2f)?.rows?.first()?.target)
    }
    @Test fun wholeNativeDelegateIsPreferredToItsChildren(){
        val parts=conversationFixture().map { if(it.id==69)it.copy(actionable=true,eligible=true) else it }
        // same-size native delegate excludes avatar/camera/title ambiguity
        assertEquals(69,StructureTree.rows(parts,2f)?.rows?.first()?.target)
    }
    @Test fun scrollOrRecycledContentChangesWitness(){
        val parts=conversationFixture().map { if(it.id==220)it.copy(primary=true) else it }
        val changed=parts.map { if(it.id==220)it.copy(hash=9999) else it }
        assertNotEquals(StructureTree.rows(parts,2f)?.rows?.first()?.witness,
            StructureTree.rows(changed,2f)?.rows?.first()?.witness)
    }
    @Test fun unsafeRowDoesNotShiftLaterSlots(){
        val parts=listOf(part(1,0,0,0,320,300,"collection",true),
            part(2,1,0,0,320,100,click=true),part(3,1,0,100,320,200,click=true,eligible=false),
            part(4,1,0,200,320,300,click=true))
        val run=requireNotNull(StructureTree.rows(parts,1f))
        assertEquals(listOf(2,null,4),run.rows.map { it.target })
        assertEquals(mapOf(4 to 'E'),StructureTree.slots(run.rows.map { it.target },setOf('Q')))
    }
    @Test fun attachmentMenuUsesNativeSiblingsNotAppName(){
        val items=(0..3).map { i->MenuShape.Item(i+1,99,12,210+i*42,310,250+i*42,true) }
        assertEquals(listOf(1,2,3,4),StructureTree.vertical(items,1f))
        assertEquals(mapOf(1 to 'Q',2 to 'W',3 to 'E',4 to 'R'),StructureTree.slots(StructureTree.vertical(items,1f),emptySet()))
        assertTrue(StructureTree.vertical(items.map { it.copy(parent=it.index) },1f).isEmpty())
    }
    @Test fun strongOpenEvidenceNotAnyClick(){
        assertTrue(StructureTree.openIntent("Open conversation with someone"))
        for(s in listOf("Photo","Camera","Profile photo","Send message","Call","Delete conversation","Open payment"))assertFalse(s,StructureTree.openIntent(s))
    }
    @Test fun reportKeyNeverBorrowedEvenAtCapacity(){
        for(k in "KJ"){
            val result=MappingEngine.display(List(26){null},List(26){null},List(26){k},setOf(k),emptySet())
            assertFalse(k in result);assertEquals(1,result.count { it==Char.MIN_VALUE })
        }
    }
    @Test fun vocabularyRecognisesExactCrossAppControls(){
        assertEquals('F',Unbound.match("","Add photos and files",""))
        assertEquals('L',Unbound.match("","Like",""))
        assertEquals('U',Unbound.match("","Bookmark",""))
        assertNull(Unbound.match("","Delete bookmark",""))
        assertNull(Unbound.match("","Send payment",""))
    }
}
