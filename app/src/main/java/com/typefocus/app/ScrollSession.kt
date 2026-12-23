package com.typefocus.app

/** Window-scoped manual choice plus a short continuity hint, never a cached target. */
internal class ScrollSession {
    private var forced:Pair<String,Int>?=null
    private var confirmed:Pair<String,Int>?=null
    private var at=0L
    private var transaction=0L
    private var deadline=0L
    fun manual(app:String,window:Int)=forced==(app to window)
    fun toggle(app:String,window:Int):Boolean {
        forced=if(manual(app,window))null else app to window
        confirmed=null
        return forced!=null
    }
    fun reset(){forced=null;confirmed=null;deadline=0;transaction++}
    fun video(app:String,window:Int,now:Long,strong:Boolean,canvas:Boolean,pager:Boolean,
              feed:Boolean,story:Boolean,covered:Boolean,complete:Boolean):Boolean {
        val surface=app to window
        if(covered || story){confirmed=null;return false}
        val detected=!feed && (strong || canvas && pager)
        if(detected){confirmed=surface;at=now}
        val bridge=!complete && !feed && canvas && confirmed==surface && now-at in 0..1600
        if(!detected && !bridge)confirmed=null
        return manual(app,window) || detected || bridge
    }
    fun begin(now:Long):Long? {
        if(now<deadline)return null
        deadline=now+550L
        return ++transaction
    }
    fun finish(id:Long):Boolean {
        if(transaction!=id || deadline==0L)return false
        deadline=0
        return true
    }
    companion object {
        private val roots=Regex("""(?:^|_)(?:reels?|shorts?|clips?|short_video|vertical_video)(?:_viewer|_watch)?_(?:pager|view_pager|player_page_container|player_container|player|viewer|viewer_root|video_layout|video_container|watch_fragment|container)$""")
        fun viewerRoot(id:String)=id!="reel_viewer_root" && !id.contains("preview") &&
            (roots.containsMatchIn(id) || id=="video_pager" || id=="video_view_pager")
        fun panel(id:String,clazz:String,interactive:Boolean,bounded:Boolean):Boolean =
            clazz.endsWith("Dialog") || (bounded || interactive) &&
                (id.contains("bottom_sheet") || id.contains("comments_sheet") || id.contains("share_sheet") ||
                    id.endsWith("modal_panel") || id.endsWith("dialog_container"))
    }
}
