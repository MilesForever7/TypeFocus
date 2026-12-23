package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class RecallScrollSessionTest {
    @Test fun manualChoiceFollowsWindowAndStopClearsIt(){
        val mode=ScrollSession()
        assertTrue(mode.toggle("reader",4))
        assertFalse(mode.manual("reader",5))
        assertFalse(mode.manual("browser",4))
        assertTrue(mode.manual("reader",4))
        assertFalse(mode.toggle("reader",4))
        mode.toggle("reader",4)
        mode.reset()
        assertFalse(mode.manual("reader",4))
    }
    @Test fun pagedPlayerButNotAnOrdinaryFeed(){
        val mode=ScrollSession()
        assertTrue(mode.video("a",1,100,false,true,true,false,false,false,true))
        assertFalse(mode.video("a",1,200,false,true,true,true,false,false,true))
        assertFalse(mode.video("a",1,300,false,true,false,false,false,false,true))
        assertFalse(mode.video("a",1,400,false,false,true,false,false,false,true))
    }
    @Test fun incompleteTreeStillNeedsCurrentCanvasAndFreshHistory(){
        val mode=ScrollSession()
        assertTrue(mode.video("a",1,100,true,true,false,false,false,false,true))
        assertTrue(mode.video("a",1,500,false,true,false,false,false,false,false))
        assertFalse(mode.video("a",1,1800,false,true,false,false,false,false,false))
        assertTrue(mode.video("a",1,1900,true,true,false,false,false,false,true))
        assertFalse(mode.video("a",2,2000,false,true,false,false,false,false,false))
        assertTrue(mode.video("a",1,2100,true,true,false,false,false,false,true))
        assertFalse(mode.video("a",1,2200,false,false,false,false,false,false,false))
    }
    @Test fun manualNeverOverridesStoriesOrForegroundPanels(){
        val mode=ScrollSession()
        mode.toggle("a",1)
        assertFalse(mode.video("a",1,100,true,true,true,false,true,false,true))
        assertFalse(mode.video("a",1,200,true,true,true,false,false,true,true))
        assertTrue(mode.video("a",1,300,false,false,false,false,false,false,true))
    }
    @Test fun emptyHostAndRealPanelDiffer(){
        assertFalse(ScrollSession.panel("comments_sheet","Layout",false,false))
        assertTrue(ScrollSession.panel("comments_sheet","Layout",false,true))
        assertTrue(ScrollSession.panel("share_sheet","Layout",true,false))
        assertTrue(ScrollSession.panel("","Dialog",false,false))
    }
    @Test fun videoAndStoryRootsDiffer(){
        for(id in listOf("clips_viewer_view_pager","shorts_player","clips_video_container","reel_watch_fragment","vertical_video_pager","reel_player_page_container"))
            assertTrue(id,ScrollSession.viewerRoot(id))
        for(id in listOf("reel_viewer_root","story_viewer","video_container","video_player","shorts_preview","feed_recycler","clips_tab"))
            assertFalse(id,ScrollSession.viewerRoot(id))
    }
    @Test fun gestureCallbacksCannotReleaseNextSwipe(){
        val mode=ScrollSession()
        val token=mode.begin(100L)!!
        assertNull(mode.begin(150L))
        assertTrue(mode.finish(token))
        val next=mode.begin(190L)!!
        assertFalse(mode.finish(token))
        assertNull(mode.begin(350L))
        val timed=mode.begin(800L)!!
        assertFalse(mode.finish(next))
        assertTrue(mode.finish(timed))
    }
    @Test fun modifiersEditorAndOverlaysDoNotOwnMovement(){
        for(a in listOf(1,5,6)){
            assertTrue(FlowRules.owns(a,false,false,false,false))
            assertFalse(FlowRules.owns(a,true,false,false,false))
            assertFalse(FlowRules.owns(a,false,true,false,false))
            assertFalse(FlowRules.owns(a,false,false,true,false))
        }
    }
    private fun fresh()=ScreenshotProgress(100450,100,emptySet(),emptySet())
    @Test fun importRespectsEnableTime(){
        val p=fresh()
        assertFalse(p.accept(1,99,0))
        assertFalse(p.accept(1,100,100100))
        assertFalse(p.accept(1,100,0))
        assertTrue(p.accept(1,100,100900))
        assertTrue(p.accept(2,101,0))
    }
    @Test fun twoImagesInSameSecondAndLatePublication(){
        val p=fresh()
        p.record(10,120,true);p.record(11,140,true)
        val next=ScreenshotProgress(100450,p.latest,p.seen(),p.failed())
        assertFalse(next.accept(10,120,0))
        assertTrue(next.accept(12,120,0))
        assertTrue(next.accept(13,140,0))
    }
    @Test fun failedImageCanRetryWithoutBlockingNewerOnes(){
        val p=fresh()
        p.record(10,120,false);p.record(11,400,true)
        val next=ScreenshotProgress(100450,p.latest,p.seen(),p.failed())
        assertEquals(listOf(10L),next.retries())
        assertTrue(next.accept(10,120,0))
        assertFalse(next.accept(11,400,0))
        next.record(10,120,true)
        assertTrue(next.failed().isEmpty())
        assertFalse(next.accept(10,120,0))
    }
    @Test fun damagedFileEventuallyStopsRetrying(){
        val p=fresh()
        repeat(3){p.record(5,102,false)}
        assertTrue(p.failed().isEmpty())
        assertFalse(p.accept(5,102,0))
        assertTrue(p.accept(6,102,0))
    }

    @Test fun largeInlineVideoIsNotAVerticalViewer(){
        assertFalse(ScrollSession.viewerRoot("feed_video_player"))
        assertFalse(ScrollSession.viewerRoot("post_video_container"))
        assertFalse(ScrollSession().video("a",1,200,true,true,true,true,false,false,true))
    }
}
