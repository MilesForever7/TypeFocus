package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class RecallRefinementTest {
    private fun part(i:Int,l:Float,t:Float,r:Float,b:Float,collection:Boolean=false,id:String="",clazz:String="View")=
        XRayContext.Part(i,id,clazz,collection,XRayBox(l,t,r,b))
    private fun item(vararg path:XRayContext.Part,editable:Boolean=false,action:Boolean=false,reply:Boolean=false)=
        XRayContext.Item(path.last().index,path.toList(),editable,action,reply)

    // Derived from the Inspector dialog: bounds normalized to 0..1000.
    // Same rule also runs for a generic photo chooser with no app/package IDs.
    @Test fun boundedForegroundPanelWithScrimHidesBackground() {
        val root=part(0,0f,0f,1000f,1000f)
        val layer=part(12,0f,102f,1000f,1000f)
        val scrim=part(15,0f,102f,1000f,1000f)
        val panel=part(16,191f,227f,808f,875f)
        val list=part(53,191f,343f,808f,873f,true)
        val search=part(86,299f,278f,623f,343f)
        val background=item(root,part(105,125f,387f,171f,455f),action=true)
        val rows=(0..3).map { n->item(root,layer,panel,list,part(61+n,191f,343f+n*115,808f,448f+n*115),action=true) }
        val field=item(root,layer,panel,search,editable=true)
        val all=listOf(background,item(root,layer,scrim),item(root,layer,panel),field)+rows
        assertEquals(16,XRayContext.modal(all,root.box,2f))
        assertEquals(16,XRayContext.modal(all.filterNot {it.index==16},root.box,2f)) // nonclickable panel
        assertNull(XRayContext.modal(all.filterNot {it.index==15},root.box,2f)) // ordinary split layout
        assertNull(XRayContext.modal(listOf(background,item(root,layer,scrim)),root.box,2f)) // no guessed modal
    }

    @Test fun countersSecondaryButDistinctButtonsRemain() {
        val root=part(1,0f,0f,360f,400f)
        val row=part(2,0f,240f,360f,300f)
        val like=item(root,row,part(3,10f,245f,40f,285f),action=true)
        val count=item(root,row,part(4,40f,245f,65f,285f),action=true)
        val share=item(root,row,part(5,75f,245f,110f,285f),action=true)
        val field=item(root,row,part(6,120f,245f,250f,285f),editable=true)
        val hidden=XRayContext.secondary(listOf(
            XRayContext.SurfaceAction(like,false,false,true),XRayContext.SurfaceAction(count,false,true,true),
            XRayContext.SurfaceAction(share,false,false,true),XRayContext.SurfaceAction(field,false,true,true)),1f)
        assertEquals(setOf(4),hidden.keys)
        assertTrue(XRayContext.countOnly("1.2K",""))
        assertFalse(XRayContext.countOnly("42","Reply"))
        assertFalse(XRayContext.countOnly("",""))
    }

    @Test fun replyIsMeaningfulEvenInsideCommentRow() {
        val list=part(1,0f,0f,360f,400f,true,id="comments_list")
        val row=part(2,0f,0f,360f,90f,id="comment_row")
        val reply=item(list,row,part(3,100f,50f,180f,85f,id="reply_button"),action=true,reply=true)
        val secondary=item(list,row,part(4,310f,10f,350f,50f,id="like_button"),action=true)
        val hidden=XRayContext.hidden(listOf(reply,secondary),1f)
        assertFalse(reply.index in hidden)
        assertTrue(secondary.index in hidden)
        assertTrue(XRayContext.primaryReply("","Reply",""))
        assertFalse(XRayContext.primaryReply("share_button","Share",""))
    }

    @Test fun pinsSurviveExpiryAndHistoryLimits() {
        val now=100L*86400000
        fun entry(id:String,age:Int,pin:Boolean=false)=RecallItem(id,id,id,"text/plain",now-age*86400000L,pin,5,id)
        val retained=RecallPolicy.keep(listOf(entry("old-pin",50,true),entry("old",40),entry("new",1)),now,30,50)
        assertEquals(listOf("old-pin","new"),retained.map {it.id})
        val full=RecallPolicy.keep((1..100).map {entry("x$it",0)}+entry("pin",99,true),now,30,50)
        assertEquals(51,full.size)
        assertTrue(full.first().pinned)
    }
    @Test fun dedupePreservesPinAndStoredOriginal() {
        val a=RecallItem("old","old","same","text/plain",1,true,4,"hash")
        val b=a.copy(id="new",date=20,pinned=false)
        assertEquals(a.copy(date=20),RecallPolicy.merge(listOf(a),b))
        val image=b.copy(mime="image/png")
        assertEquals(image,RecallPolicy.merge(listOf(a),image))
    }
    @Test fun keyboardSelectionOnlyActualRange() {
        assertEquals("world",RecallPolicy.selectedText("Hello world",6,11))
        assertEquals("world",RecallPolicy.selectedText("Hello world",11,6))
        assertNull(RecallPolicy.selectedText("Hello world",0,0))
        assertNull(RecallPolicy.selectedText("Hello world",-1,11))
        assertNull(RecallPolicy.selectedText("OTP: 123456",5,11))
    }
    @Test fun privacyAndSearch() {
        assertTrue(RecallPolicy.privateText("123456"))
        assertTrue(RecallPolicy.privateText("Your OTP: 1234"))
        assertTrue(RecallPolicy.privateText("password: hello"))
        assertFalse(RecallPolicy.privateText("9503000090"))
        assertFalse(RecallPolicy.privateText("Thanks for confirming."))
        assertTrue(RecallPolicy.privateText("x".repeat(32001)))
        val item=RecallItem("a","MUSic","Full value","text/plain",0,false,4,"hash")
        assertTrue(RecallPolicy.matches(item,"music"))
        assertTrue(RecallPolicy.matches(item,"full"))
        assertFalse(RecallPolicy.matches(item,"no match"))
    }
}
