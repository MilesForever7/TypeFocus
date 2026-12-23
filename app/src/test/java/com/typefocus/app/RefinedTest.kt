package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class RefinedTest {
    private fun tap(g:ScrollGesture,mode:String="both") {
        assertFalse(g.press(1,100L,350,mode))
        g.release(1,160L)
    }
    @Test fun doubleTapNeedsNoSecondHold() {
        val g=ScrollGesture()
        tap(g)
        assertTrue(g.press(1,250,350,"both"))
        assertTrue(g.finish(1,251,"both",2500))
        assertFalse(g.finish(1,252,"both",2500))
    }
    @Test fun cleanSingleAltFnStaysXRay() {
        val g=ScrollGesture()
        g.press(1,100,350,"both")
        assertFalse(g.finish(1,900,"both",2500))
        g.release(1,950)
        assertFalse(g.press(1,980,350,"both"))
        assertTrue(g.finish(1,3480,"both",2500))
    }
    @Test fun gesturePreferences() {
        val g=ScrollGesture()
        tap(g,"hold")
        assertFalse(g.press(1,300,350,"hold"))
        assertFalse(g.finish(1,303,"hold",2500))
        g.press(1,500,350,"double")
        assertFalse(g.finish(1,4500,"double",2500))
        tap(g,"double")
        assertTrue(g.press(1,510,350,"double"))
        assertTrue(g.finish(1,650,"double",2500))
    }
    @Test fun staleAndMixedDevices() {
        val g=ScrollGesture()
        tap(g);assertFalse(g.press(1,511,350,"both"))
        assertFalse(g.finish(2,4000,"both",2500))
        tap(g);assertFalse(g.press(2,240,350,"both"))
        g.reset();assertFalse(g.finish(2,4000,"both",2500))
    }
    @Test fun alternateTimingAndCancel() {
        for(w in 200L..500L step 50) {
            val g=ScrollGesture()
            tap(g); assertTrue(g.press(1,160+w,w,"both"))
            g.release(1,165+w)
            assertFalse(g.finish(1,170+w,"both",2500))
            tap(g); assertFalse(g.press(1,161+w,w,"both"))
        }
    }
    @Test fun focusedComposerAndProtectedInput() {
        assertTrue(RefinedPolicy.canScroll(false,true,false))
        assertFalse(RefinedPolicy.canScroll(true,false,false))
        assertFalse(RefinedPolicy.canScroll(false,true,true))
    }
    @Test fun inboxLabels() {
        assertEquals("primary",RefinedPolicy.headings("Primary, selected, tab 1 of 3"))
        assertEquals("general",RefinedPolicy.headings("General"))
        assertEquals("requests",RefinedPolicy.headings("Requests (2)"))
        assertNull(RefinedPolicy.headings("Open general settings"))
        assertNull(RefinedPolicy.headings("Requests from customers"))
        assertEquals("QWRTY",Spatial.vertical(5).take(5))
    }
    @Test fun onlyExplicitStagedMedia() {
        fun valid(app:String=RefinedPolicy.OB,send:Boolean=true,editors:Int=1,hits:Int=1,
            media:Boolean=true,full:Boolean=true,unsafe:Boolean=false)=RefinedPolicy.staged(app,send,editors,hits,media,full,unsafe)
        assertTrue(valid())
        assertFalse(valid(app="com.whatsapp"))
        assertFalse(valid(send=false))
        assertFalse(valid(editors=2))
        assertFalse(valid(hits=0))
        assertFalse(valid(hits=2))
        assertFalse(valid(media=false))
        assertFalse(valid(full=false))
        assertFalse(valid(unsafe=true))
    }
    @Test fun replyChoicesAndBoundaries() {
        assertEquals("skip",RefinedPolicy.replyChoice(0))
        assertEquals("single",RefinedPolicy.replyChoice(1))
        assertEquals("choose",RefinedPolicy.replyChoice(2))
        assertEquals("choose",RefinedPolicy.replyChoice(26))
        assertEquals("skip",RefinedPolicy.replyChoice(27))
        assertEquals("QWE",Spatial.vertical(0).take(3))
        assertTrue(RefinedPolicy.replyAction("Reply"))
        assertTrue(RefinedPolicy.replyAction("Quick reply"))
        listOf("View","Reply all","Send reply","Mark as read","Reply later").forEach { assertFalse(RefinedPolicy.replyAction(it)) }
    }
    @Test fun videoMatchesOnlyExplicitControls() {
        listOf("Play","Pause video","Play / pause","Resume playback").forEach { assertTrue(RefinedPolicy.playback(it)) }
        listOf("Play next","Resume all","Play playlist","Pause downloads","Mute","").forEach { assertFalse(RefinedPolicy.playback(it)) }
    }
    @Test fun attachmentChoiceDuringRemap() {
        assertTrue(RefinedPolicy.holdChoice(true,true,false))
        assertFalse(RefinedPolicy.holdChoice(false,true,false))
        assertFalse(RefinedPolicy.holdChoice(true,true,true))
        assertFalse(RefinedPolicy.holdChoice(true,false,false))
    }
    @Test fun previewSizeAndBounds() {
        val clip=XRayBox(0f,0f,320f,340f)
        val owner=XRayBox(10f,10f,110f,100f)
        listOf(16f,18f,20f).forEach {
            val badge=XRayPlacement.precise(owner,owner,clip,emptyList(),emptyList(),1f,it)!!
            assertEquals(it,badge.width,.01f)
            assertTrue(clip.contains(badge))
        }
    }
    @Test fun pairedAltRoutingForNativeAndIsolated() {
        for(isolate in listOf(false,true)) {
            val c=ConsumedKeys()
            val g=ScrollGesture()
            val release:(Int,Long)->Unit={ device,at->g.release(device,at) }
            val alt=android.view.KeyEvent.KEYCODE_ALT_LEFT
            assertNull(c.route(7,alt,1L,0,0,1L,release))
            g.press(7,1,350,"both")
            if(isolate)c.claim(7,alt,1)
            assertEquals(isolate,c.route(7,alt,1,0,1,33,release))
            assertEquals(isolate,c.route(7,alt,1,1,0,65,release))
            assertNull(c.route(7,alt,150,0,0,150,release))
            assertTrue(g.press(7,150,350,"both"))
            assertTrue(g.finish(7,160,"both",2500))
        }
    }
    @Test fun isolationMatchesDeviceAndDownTime() {
        val c=ConsumedKeys()
        val alt=android.view.KeyEvent.KEYCODE_ALT_RIGHT
        c.claim(1,alt,20L)
        assertEquals(false,c.route(2,alt,20L,1,0,40,null))
        assertEquals(false,c.route(1,alt,19L,1,0,41,null))
        assertEquals(true,c.route(1,alt,20L,1,0,42,null))
        assertEquals(false,c.route(1,alt,20L,1,0,43,null))
    }
    @Test fun mediaEvidenceMustBeExplicit() {
        assertTrue(RefinedPolicy.pendingMedia("app:id/pending_attachment",""))
        assertTrue(RefinedPolicy.pendingMedia("","Remove photo"))
        listOf("Remove","Camera","Photo","Attachment","Attach file","Gallery","Send","Delete message","").forEach {
            assertFalse(RefinedPolicy.pendingMedia("",it))
        }
    }
}
