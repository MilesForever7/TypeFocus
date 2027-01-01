package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

/** Redacted geometry and structure only. No private titles, labels or diagnostics. */
class DeviceRegressionTest {
    private fun chats(heights:List<Int>,types:String,unsafe:Int = -1):List<StructureTree.Part> {
        var y=341
        val list=StructureTree.Part(58,1,XRayBox(0f,341f,1076f,(341+heights.sum()).toFloat()),"list",true)
        return listOf(list)+heights.mapIndexed { i,h->
            val b=XRayBox(0f,y.toFloat(),1076f,(y+h).toFloat());y+=h
            val cls=if(types[i]=='B')"android.widget.Button" else "android.widget.LinearLayout"
            StructureTree.Part(72+i,58,b,"$cls|contact_row_container",actionable=true,eligible=i!=unsafe)
        }
    }
    @Test fun mixedConversationClassesWithTwoClippedEdges(){
        val parts=chats(listOf(22,144,144,144,144,110),"LBBLBL")
        val run=requireNotNull(StructureTree.rows(parts,2.75f))
        assertEquals(setOf(72),run.clipped)
        assertEquals(mapOf(73 to 'Q',74 to 'W',75 to 'E',76 to 'R',77 to 'T'),
            StructureTree.slots(run.rows.map { it.target },emptySet()))
    }
    @Test fun changingReadStateDoesNotRenameAConversation(){
        val keys=mapOf(72 to 'Q',73 to 'W',74 to 'E',75 to 'R',76 to 'T')
        repeat(32){mask->
            val types=(0..4).map { if(mask and (1 shl it)==0)'B' else 'L' }.joinToString("")
            val run=requireNotNull(StructureTree.rows(chats(List(5){144},types).reversed(),2.5f))
            assertEquals(keys,StructureTree.slots(run.rows.map { it.target },emptySet()))
        }
    }
    @Test fun exactlyHalfIsNotEnoughAtEitherEnd(){
        for(h in listOf(71,72,73)){
            val run=requireNotNull(StructureTree.rows(chats(listOf(h,144,144,144,h),"BLLBB"),2f))
            assertEquals(if(h==73)5 else 3,run.rows.size)
            assertEquals(if(h==73)72 else 73,run.rows.first().target)
        }
    }
    @Test fun unavailableMiddleCellLeavesItsLetterVacant(){
        val run=requireNotNull(StructureTree.rows(chats(List(5){144},"BLLBB",2),2f))
        assertEquals(mapOf(72 to 'Q',73 to 'W',75 to 'R',76 to 'T'),
            StructureTree.slots(run.rows.map { it.target },emptySet()))
    }
    @Test fun aSavedCoordinateInTheGapStillBelongsToTheMovingCollection(){
        val regions=listOf(XRayBox(0f,234f,1076f,1105f))
        assertTrue(MappingEngine.movingPoint(393,421,regions))
        assertFalse(MappingEngine.movingPoint(393,233,regions))
        assertFalse(MappingEngine.movingPoint(393,1105,regions))
    }
    @Test fun essentialNeverBackfillsAbsentCommandsEvenWhenFull(){
        val fixed=listOf<Char?>('S','Q',null)+List(23){null}
        val slots=listOf<Char?>('S','Q','A')+List(23){null}
        val prior=List<Char?>(26){'M'}
        val soft=MappingEngine.verbs+MappingEngine.rowKeys
        val hard=MappingEngine.reservations(setOf('K'),fixed,slots,false)
        val map=MappingEngine.display(fixed,slots,prior,hard,soft)
        assertEquals(listOf('S','Q','A'),map.take(3))
        assertFalse(map.drop(3).any { it in soft || it=='K' })
        assertTrue(MappingEngine.reservations(setOf('K'),fixed,slots,true)==setOf('K'))
    }
    @Test fun searchContainerIsRecognisedByBothPolicies(){
        val id="example:id/search_bar_inner_layout"
        assertEquals('S',Unbound.match(id,"Ask an assistant or Search",""))
        val search=PersonalCatalog.profiles.first { it.id=="whatsapp" }.actions.first { it.id=="search" }
        assertTrue(PersonalCatalog.matches(search,id,"Ask an assistant or Search",""))
        assertNull(Unbound.match("app:id/search_result_row","", ""))
    }
    @Test fun reportMayOmitOnlyNonSensitivePaymentIconLeaves(){
        for(id in listOf("payment_button","menuitem_payment_rupee_icon")){
            assertTrue(FlowRules.risk(id))
            assertTrue(FlowRules.omitPaymentIcon(id,true,true,true,false,false))
            assertFalse(FlowRules.omitPaymentIcon(id,true,true,true,true,false))
            assertFalse(FlowRules.omitPaymentIcon(id,true,true,true,false,true))
            assertFalse(FlowRules.omitPaymentIcon(id,true,true,false,false,false))
        }
        for(id in listOf("payment_form","password","verification_code","otp","checkout"))
            assertFalse(FlowRules.omitPaymentIcon(id,true,true,true,false,false))
    }
    @Test fun persistentStatusFooterMustNotMaskRealSheets(){
        fun footer(pkg:String,id:String,interactive:Boolean,top:Float)=FlowRules.statusFooter(pkg,id,interactive,top,1f,1f)
        assertTrue(footer(FlowRules.WA,"bottom_sheet",false,.73f))
        assertFalse(footer(FlowRules.WA,"bottom_sheet",true,.73f))
        assertFalse(footer(FlowRules.WA,"bottom_sheet",false,.40f))
        assertFalse(footer(FlowRules.IG,"bottom_sheet",false,.73f))
        assertFalse(footer(FlowRules.WA,"share_sheet",false,.73f))
        assertFalse(FlowRules.statusSurface(true,4,2,true,false))
    }
    @Test fun storyAndReelUseDifferentGestures(){
        assertEquals(0L,FlowRules.holdDelay(FlowRules.motion(FlowRules.Scene.STORY,2)))
        for(k in 3..4){
            assertEquals(330L,FlowRules.holdDelay(FlowRules.motion(FlowRules.Scene.STORY,k)))
            assertEquals(150L,FlowRules.holdDelay(FlowRules.motion(FlowRules.Scene.REEL,k)))
        }
        assertTrue(FlowRules.edgeFractions(true,false).first()<.10f)
        assertTrue(FlowRules.edgeFractions(true,true).first()>.90f)
        assertEquals(-1L,FlowRules.holdDelay(FlowRules.Motion.BLOCK))
    }
    @Test fun pickerRetriesAreBoundedAndNeverRefreshAnAlreadyShownMenu(){
        for(a in listOf("attach","choices")){
            assertEquals(listOf(1,4),(0..20).filter { FlowRules.refreshPicker(a,false,it) })
            assertFalse(FlowRules.refreshPicker(a,true,1))
        }
        assertFalse(FlowRules.refreshPicker("inbox",false,1))
    }
    @Test fun fullNativeRunOutranksAPartialClassMatch(){
        val all=listOf(73,74,75,76,77)
        val partial=listOf(73,74,76)
        assertEquals(all,StructureTree.reconcile(all,partial,false){false})
        assertEquals(all,StructureTree.reconcile(partial,all,false){false})
        assertTrue(StructureTree.reconcile(all,partial,false){it==75}.isEmpty())
        assertTrue(StructureTree.reconcile(all,listOf(80,81),false){false}.isEmpty())
        assertTrue(StructureTree.reconcile(emptyList(),partial,true){false}.isEmpty())
        assertEquals(partial,StructureTree.reconcile(emptyList(),partial,false){false})
    }
    @Test fun aMovedRowNeverOpensItsReplacement(){
        assertFalse(MenuShape.stableRow(true,true,false,0,5))
        assertFalse(MenuShape.stableRow(false,true,true,0,5))
        assertFalse(MenuShape.stableRow(true,true,true,144,5))
        assertTrue(MenuShape.stableRow(true,true,true,0,5))
    }
}
