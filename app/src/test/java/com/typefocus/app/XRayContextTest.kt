package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class XRayContextTest {
    private fun part(i:Int,id:String,clazz:String="ViewGroup",collection:Boolean=false,
        x:Float=0f,y:Float=0f,w:Float=360f,h:Float=500f)=
        XRayContext.Part(i,id,clazz,collection,XRayBox(x,y,x+w,y+h))
    private fun item(path:List<XRayContext.Part>,editable:Boolean=false,functional:Boolean=false)=
        XRayContext.Item(path.last().index,path,editable,functional)
    @Test fun commentRowsButNotComposerOrToolbar() {
        val root=part(1,"root")
        val list=part(2,"comments_list",collection=true)
        val rows=(0..2).flatMap { i ->
            val row=part(10+i,"comment_row",y=50f+i*80f,h=70f)
            listOf(item(listOf(root,list,row)),item(listOf(root,list,row,
                part(20+i,"like_button","ImageButton",x=300f,y=60f+i*80f,w=40f,h=40f)),functional=true))
        }
        val composer=item(listOf(root,part(30,"comment_input","EditText",y=440f,h=50f)),editable=true)
        val open=item(listOf(root,part(31,"comments_button","ImageButton",w=48f,h=48f)),functional=true)
        val hidden=XRayContext.hidden(rows+composer+open,1f)
        assertEquals(rows.map { it.index }.toSet(),hidden.keys)
        assertFalse(composer.index in hidden); assertFalse(open.index in hidden)
    }
    @Test fun pickerTilesButNotSearchOrCategory() {
        val root=part(1,"sticker_picker")
        val grid=part(2,"grid",collection=true)
        val tiles=(0..5).map { i -> item(listOf(root,grid,
            part(10+i,"sticker_item","ImageView",x=(i%3)*100f,y=(i/3)*100f,w=90f,h=90f))) }
        val search=item(listOf(root,part(30,"search_button","ImageButton",w=48f,h=48f)),functional=true)
        val tab=item(listOf(root,part(31,"sticker_category_tab","Button",w=80f,h=40f)),functional=true)
        assertEquals(tiles.map { it.index }.toSet(),XRayContext.hidden(tiles+search+tab,1f).keys)
    }
    @Test fun conversationRowsStayButSecondaryImagesHide() {
        val root=part(1,"root")
        val list=part(2,"conversation_list",collection=true)
        val rows=(0..2).flatMap { i ->
            val row=part(10+i,"conversation_row",y=i*90f,h=80f)
            listOf(item(listOf(root,list,row)),item(listOf(root,list,row,
                part(20+i,"avatar","ImageView",y=i*90f,w=64f,h=64f))))
        }
        assertEquals(setOf(20,21,22),XRayContext.hidden(rows,1f).keys)
    }
    @Test fun repetitiveMediaGridButNotAttachmentMenu() {
        val grid=part(1,"grid",collection=true)
        val tiles=(0..5).map { i -> item(listOf(grid,
            part(10+i,"thumbnail","ImageView",x=(i%3)*100f,y=(i/3)*100f,w=90f,h=90f))) }
        assertEquals(tiles.map { it.index }.toSet(),XRayContext.hidden(tiles,1f).keys)
        val menu=(0..5).map { i -> item(listOf(grid,
            part(20+i,"option_button","Button",x=(i%3)*100f,y=(i/3)*100f,w=90f,h=90f)),functional=true) }
        assertTrue(XRayContext.hidden(menu,1f).isEmpty())
    }
    @Test fun preservePickerCategoryAndUnknownMessageRows() {
        val root=part(1,"sticker_picker")
        val list=part(2,"grid",collection=true)
        val categories=(0..5).map { i -> item(listOf(root,list,
            part(10+i,"sticker_category_item","Button",x=(i%3)*100f,y=(i/3)*100f,w=90f,h=90f)),functional=true) }
        assertTrue(XRayContext.hidden(categories,1f).isEmpty())
        val unknown=item(listOf(part(50,"root"),part(51,"message_row",h=80f)))
        assertTrue(XRayContext.hidden(listOf(unknown),1f).isEmpty())
    }
    @Test fun unknownRowsAndFunctionalControlsRemain() {
        val root=part(1,"root")
        val a=item(listOf(root,part(2,"custom_row",y=40f,h=70f)))
        val b=item(listOf(root,part(3,"custom_row",y=120f,h=70f)))
        assertTrue(XRayContext.hidden(listOf(a,b),1f).isEmpty())
        assertTrue(XRayContext.functional("like_button","Like","ImageView",false))
        assertTrue(XRayContext.functional("","Play","View",false))
        assertFalse(XRayContext.functional("comment_row","","ViewGroup",false))
        assertFalse(XRayContext.functional("sticker_item","","ImageView",false))
    }
}
