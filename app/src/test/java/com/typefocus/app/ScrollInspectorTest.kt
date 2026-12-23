package com.typefocus.app

import org.junit.Test
import org.junit.Assert.*
import com.typefocus.app.FlowRules as Rules
import com.typefocus.app.FlowRules.Scene
import com.typefocus.app.FlowRules.Motion
import com.typefocus.app.SemanticClassifier as SC

class ScrollInspectorTest {
    @Test fun inputAndModifiersTakePriority() {
        for(a in 0..12)for(flags in 0..15)assertEquals(a in 1..11 && flags==0,
            Rules.owns(a,flags and 1!=0,flags and 2!=0,flags and 4!=0,flags and 8!=0))
    }
    @Test fun smartOnlyReleasesAnEmptyMatchingFieldOnPurpose() {
        for(f in 0..31)assertEquals(f==15,
            Rules.reclaim(f and 1!=0,f and 2!=0,f and 4!=0,f and 8!=0,f and 16!=0))
    }
    @Test fun bothGesturesCanBeRepeatedWithoutArmingAnOrdinaryXray() {
        val g=ScrollGesture()
        repeat(4){
            g.press(1,10,350,"both")
            assertFalse(g.finish(1,200,"both",2500))
            g.press(1,400,350,"both")
            assertTrue(g.finish(1,2900,"both",2500))
            g.press(1,3100,350,"both")
            g.release(1,3210)
            assertTrue(g.press(1,3330,350,"both"))
            assertTrue(g.finish(1,3350,"both",2500))
            assertFalse(g.finish(1,3370,"both",2500))
        }
    }
    @Test fun storiesSupportBothApps() {
        for(app in listOf(Rules.IG,Rules.SNAP))assertEquals(Scene.STORY,Rules.scene(app,true,false,true,false))
        for(key in 3..4)assertEquals(Motion.STORY_EDGE,Rules.motion(Scene.STORY,key))
        assertEquals(Motion.FREEZE,Rules.motion(Scene.STORY,2))
        for(key in listOf(1,5,6,7,8))assertEquals(Motion.BLOCK,Rules.motion(Scene.STORY,key))
    }
    @Test fun noSidewaysReelsOrBlockedPlayback() {
        assertEquals(Scene.REEL,Rules.scene(Rules.IG,false,true,true,false))
        for(key in 3..4)assertEquals(Motion.FAST,Rules.motion(Scene.REEL,key))
        for(key in listOf(1,2,9))assertEquals(Motion.NORMAL,Rules.motion(Scene.REEL,key))
        assertEquals(Scene.UNCERTAIN,Rules.scene(Rules.SNAP,false,true,true,false))
    }
    @Test fun obscuredMissingAndConflictingViewers() {
        assertEquals(Scene.UNCERTAIN,Rules.scene(Rules.IG,true,true,true,false))
        assertEquals(Scene.UNCERTAIN,Rules.scene(Rules.IG,true,false,false,false))
        assertEquals(Scene.UNCERTAIN,Rules.scene(Rules.IG,false,true,true,true))
        for(key in 1..8)assertEquals(Motion.BLOCK,Rules.motion(Scene.UNCERTAIN,key))
    }
    @Test fun regularListsRemainRegular() {
        assertEquals(Scene.PAGE,Rules.scene(Rules.WA,true,true,true,false))
        assertEquals(Scene.PAGE,Rules.scene(Rules.IG,false,false,false,false))
        for(key in 1..11)assertEquals(Motion.NORMAL,Rules.motion(Scene.PAGE,key))
    }
    @Test fun reversedListEndsAndGrids(){
        assertEquals(0 to 0,Rules.target(false,40,1,false))
        assertEquals(39 to 0,Rules.target(true,40,1,false))
        assertEquals(0 to 0,Rules.target(true,40,1,true))
        assertEquals(39 to 2,Rules.target(false,40,3,true))
        assertEquals(0 to 0,Rules.target(true,1,-1,false))
        for(size in listOf(-1,0,Int.MAX_VALUE))assertNull(Rules.target(true,size,1,false))
    }
    @Test fun boundedPagination(){
        for(step in 1..7)assertTrue(Rules.pageAgain(step,true,true))
        assertFalse(Rules.pageAgain(8,true,true))
        assertFalse(Rules.pageAgain(1,false,true))
        assertFalse(Rules.pageAgain(1,true,false))
    }
    @Test fun singleShotAndMatchingKeyboard(){
        val press=ScanPress()
        assertFalse(press.fire())
        press.start(39,7,900L)
        assertTrue(press.matches(39,7,900L))
        assertFalse(press.matches(39,7,901L))
        assertFalse(press.matches(39,1,900L))
        assertFalse(press.matches(38,7,900L))
        assertTrue(press.fire())
        assertFalse(press.fire())
        press.cancel()
        assertFalse(press.fire())
        press.start(39,7,1000L)
        assertTrue(press.fire())
    }
    @Test fun denyProtectedApps(){
        for(id in listOf("","com.android.systemui","com.phonepe.app","com.acme.bank","org.bitwarden","com.google.android.apps.authenticator2","com.my.wallet","in.secure.paytm"))assertFalse(id,Rules.scanAllowed(id))
        for(id in listOf(Rules.IG,Rules.WA,"in.swiggy.android","com.reddit.frontpage"))assertTrue(id,Rules.scanAllowed(id))
    }
    @Test fun sensitiveFieldPatterns(){
        for(field in listOf("enter OTP","pin_entry","a:id/creditCardNumber","security code","account_password","verifyOtp","payment_button","cvv2","sign_in","verificationCode"))assertTrue(field,Rules.risk(field))
        for(field in listOf("pinch","spinner","shopping_list","searchBox","search restaurants","stories"))assertFalse(field,Rules.risk(field))
    }
    private val root=SC.Item(0,-1,"secret.Widget","secret:id/secret","secret hint","secret desc","secret contact",
        SC.Box(0,0,1200,1200),true,true,false,false,false,false,false,false,false,false,false)
    private val editor=root.copy(index=1,parent=0,id="secret:id/search_box",clazz="android.widget.EditText",
        box=SC.Box(60,60,1140,120),editable=true,setText=true,focusable=true,focused=true,
        focusAction=true,click=true,hint="Search",desc="",label="secret draft")
    @Test fun structuralReportNeverPrintsCapturedStrings(){
        val result=ScanFormat.describe(listOf(root,editor),listOf("","focus"),false,true)
        assertFalse(result.toString().contains("secret"))
        assertTrue(result.first.contains("50,50,950,100"))
        assertEquals(1,result.third["focused editors"])
        assertTrue(result.second.contains("Native input candidate"))
        assertEquals(1,result.third["search candidates"])
    }
    @Test fun partialScansDontPromiseAbsence(){
        val r=ScanFormat.describe(listOf(root),listOf(""),true,true)
        assertTrue(r.second.startsWith("Partial"))
        assertFalse(r.second.contains("No eligible"))
    }
    @Test fun compareAddedAndRemovedCounts(){
        assertEquals("editors  0 → 1\nopeners  1 → 0",Rules.delta(mapOf("openers" to 1,"nodes" to 7),mapOf("nodes" to 7,"editors" to 1)))
        assertTrue(Rules.delta(emptyMap(),emptyMap()).startsWith("No change"))
    }
    @Test fun overlappingControlsAndDisabledNodes(){
        val result=ScanFormat.describe(listOf(root,editor,editor.copy(index=2),editor.copy(index=3,enabled=false)),
            List(4){""},false,true)
        assertEquals(2,result.third["overlap controls"])
        assertTrue(result.first.contains("disabled"))
        assertFalse(result.toString().contains("secret"))
    }

    @Test fun noEditorDoesNotLeaveModeSuspended(){
        val w=WritingGuard()
        val deadline=w.start(500)
        assertTrue(w.waiting(2499))
        assertFalse(w.due(deadline,2499))
        assertTrue(w.due(deadline,2500))
        assertFalse(w.waiting(2500))
    }
    @Test fun olderTimeoutCannotInterruptNewEditorRequest(){
        val w=WritingGuard()
        val old=w.start(0)
        val current=w.start(1500)
        assertFalse(w.due(old,2001))
        assertTrue(w.waiting(2001))
        w.clear()
        assertFalse(w.due(current,3500))
    }
    @Test fun inspectorSeparatesListActionsFromHiddenControls(){
        val result=ScanFormat.describe(listOf(root,editor.copy(visible=false,enabled=false)),listOf("collection,indexed",""),false,true)
        for(key in listOf("collections","indexed scroll","hidden","disabled"))assertEquals(1,result.third[key])
    }
}
