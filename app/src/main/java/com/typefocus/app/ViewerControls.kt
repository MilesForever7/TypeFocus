package com.typefocus.app

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import com.typefocus.app.FlowRules.Motion
import com.typefocus.app.FlowRules.Scene

internal data class Viewer(val scene:Scene,val rect:Rect,val blocked:List<Rect>,
    val storyHint:Boolean=false,val reelHint:Boolean=false,val obscured:Boolean=false,
    val signals:String="ordinary page",val confidence:String="low"){
    companion object {
        // Prefer a portrait media surface inside the viewer. Side navigation and
        // letterboxing are outside that surface on square phones.
        fun detect(pkg:String,nodes:List<Node>,viewport:Rect,complete:Boolean):Viewer {
            if(pkg!=FlowRules.IG && pkg!=FlowRules.SNAP && pkg!=FlowRules.WA)return Viewer(Scene.PAGE,viewport,emptyList())
            val w=viewport.width();val h=viewport.height()
            var strip=false;var header=0;var footer=0;var statusCanvas=false
            var snapRail=false;var snapTray=false;var snapList=false
            var rootStory=false;var rootReel=false;var progress=false;var reply=false
            var selected=false;var feed=false;var obscure=false;var storyParts=0
            val clues=mutableSetOf<String>()
            val surfaces=mutableListOf<Pair<Rect,Int>>()
            val controls=mutableListOf<Rect>()
            for(n in nodes){
                if(!n.isVisibleToUser)continue
                val b=Rect().also(n::getBoundsInScreen)
                if(!b.intersect(viewport))continue
                val id=n.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
                val cls=n.className?.toString().orEmpty()
                val tall=b.height()>=h*.54 && b.width()>=w*.34 &&
                    b.centerX() in (viewport.left+w/4)..(viewport.right-w/4)
                val topRatio=(b.top-viewport.top).toFloat()/h
                val bottomRatio=(b.bottom-viewport.top).toFloat()/h
                if(pkg==FlowRules.WA){
                    if(topRatio in .01f.. .2f && b.width()>=w*.90f && b.height() in 1..(h*.024f).toInt())strip=true
                    if(n.isClickable && topRatio in .04f.. .19f && bottomRatio<=.24f && b.height()>=h*.04f)header++
                    if(n.isClickable && topRatio>=.86f && b.height()>=h*.04f)footer++
                    if(tall && b.height()>=h*.90f && b.width() in (w*.40f).toInt()..(w*.90f).toInt() &&
                        kotlin.math.abs(b.centerX()-viewport.centerX())<w*.05f){
                        statusCanvas=true;surfaces.add(b to 5)
                    }
                }
                if(pkg==FlowRules.SNAP && (n.collectionInfo!=null || cls.endsWith("RecyclerView"))){
                    if(topRatio<.06f && bottomRatio in .2f.. .46f && b.left>=viewport.left+w*.4f && b.width()>=w*.32f)snapRail=true
                    if(topRatio in .65f.. .86f && bottomRatio>=.86f && b.width()>=w*.86f)snapTray=true
                    if(b.height()>h*.55f && b.width()>w*.8f)snapList=true
                }
                val storyPart=id.startsWith("reel_viewer_") || id.startsWith("story_viewer_") ||
                    id.startsWith("stories_viewer_") || id.startsWith("snap_viewer_story")
                val clipPart=id.startsWith("clips_") || id.startsWith("reel_watch_")
                val storyBox=id in setOf("story_viewer","stories_viewer","story_viewer_root","story_viewer_container","story_viewer_content","snap_viewer_story","reel_viewer_root")
                val reelBox=id in setOf("clips_viewer_view_pager","clips_video_container","clips_viewer_video_layout","reel_watch_fragment","reel_player_page_container")
                if(n.isScrollable && tall && (id.contains("feed_list") || id.contains("feed_recycler") || id.contains("inbox")))feed=true
                if(tall && storyBox)rootStory=true
                if(tall && reelBox)rootReel=true
                if(id=="clips_tab" && n.isSelected)selected=true
                if(id.startsWith("clips_ufi_") || id=="clips_author_username")clues.add(id)
                if(storyPart)storyParts++
                val top=b.centerY()<viewport.top+h*.32 && b.width()>=w*.34
                if(top && (id in setOf("story_progress_bar","story_progress","stories_progress_bar","segmented_progress_bar","story_progress_view") ||
                    storyPart && (id.contains("progress") || b.height()<=h*.012)))progress=true
                if(b.centerY()>viewport.top+h*.65 && (id in setOf("story_reply","story_reply_bar","story_message_composer") ||
                    storyPart && (id.contains("reply") || id.contains("composer"))))reply=true
                val player=cls.endsWith("TextureView") || cls.endsWith("SurfaceView") ||
                    id in setOf("video_view","video_surface","story_media","story_image","story_video","snap_viewer","media_container")
                if(tall && (storyPart || clipPart || storyBox || reelBox || player)){
                    val quality=when{
                        player->4
                        (storyPart || clipPart) && b.width()<w*.74 && b.height()>=h*.65->3
                        storyBox || reelBox->2
                        else->1
                    }
                    surfaces.add(b to quality)
                }
                // A permanent full-window sheet host is not a modal sheet.
                if(n.isEditable && n.isFocused || ScrollSession.panel(id,cls,n.isClickable || n.isScrollable,b.height()<h*.84))obscure=true
                if((n.isClickable || n.isEditable || n.isLongClickable) && !tall)controls.add(b)
            }
            if(pkg==FlowRules.WA){
                if(!FlowRules.statusSurface(strip,header,footer,statusCanvas,complete))return Viewer(Scene.PAGE,viewport,emptyList(),obscured=obscure)
                rootStory=true
            }
            if(pkg==FlowRules.SNAP && FlowRules.snapSurface(snapRail,snapTray,snapList,surfaces.isNotEmpty(),complete))rootStory=true
            val story=rootStory || storyParts>=2 || progress || reply
            val reel=rootReel || selected || clues.size>=2 && !feed
            val best=surfaces.sortedWith(compareByDescending<Pair<Rect,Int>>{it.second}
                .thenByDescending{it.first.height()}.thenBy{it.first.width()}).firstOrNull()?.first
            val decisiveStory=rootStory || progress && reply || storyParts>=2 && (progress || reply)
            val decisiveReel=rootReel || selected && clues.isNotEmpty() || clues.size>=2 && !feed
            val conflicting=story && reel
            val scene=when{
                obscure || conflicting->Scene.UNCERTAIN
                story && decisiveStory && best!=null && (complete || progress || reply || storyParts>=2 && surfaces.size>=2)->Scene.STORY
                reel && decisiveReel && best!=null && pkg==FlowRules.IG && (complete || selected || clues.isNotEmpty())->Scene.REEL
                story || reel || !feed && (best!=null || !complete)->Scene.UNCERTAIN
                else->Scene.PAGE
            }
            val evidence=listOfNotNull(if(rootStory)"story root" else null,if(storyParts>0)"story parts $storyParts" else null,
                if(progress)"progress" else null,if(reply)"reply" else null,if(rootReel)"reel root" else null,
                if(selected)"selected Reels" else null,if(clues.isNotEmpty())"clip controls ${clues.size}" else null,
                if(feed)"feed" else null,if(obscure)"obstruction" else null,if(!complete)"partial" else null,
                if(best==null)"no media bounds" else null).joinToString().ifEmpty{"media surface"}
            val confidence=when{
                scene==Scene.UNCERTAIN->"low"
                !complete->"medium"
                else->"high"
            }
            return Viewer(scene,best ?: viewport,controls,story,reel,obscure,evidence,confidence)
        }
    }
    fun target(right:Boolean,center:Boolean):Pair<Int,Int>? {
        if(rect.width()<100 || rect.height()<100)return null
        val x=if(center)rect.centerX() else rect.left+(rect.width()*if(right) .89f else .11f).toInt()
        for(frac in listOf(.47f,.39f,.55f)){
            val y=rect.top+(rect.height()*frac).toInt()
            if(blocked.none { it.contains(x,y) })return x to y
        }
        return null
    }
}

@Suppress("DEPRECATION")
internal class ViewerControls(val service:FocusService,val main:Handler,val valid:(String,Int)->Boolean) {
    private data class Pending(val key:KeyEvent,val pkg:String,val window:Int,val scene:Scene,
        val bounds:Rect,val viewport:Rect,val action:Int,val motion:Motion,val point:Pair<Int,Int>)
    private var pending:Pending?=null
    private val long=Runnable { pending?.let { runCatching { perform(it,true) };pending=null } }
    fun cancel(){main.removeCallbacks(long);pending=null;service.studio.cancelScroll()}
    fun release(e:KeyEvent){
        val p=pending ?:return
        if(e.keyCode!=p.key.keyCode || e.deviceId!=p.key.deviceId || e.downTime!=p.key.downTime)return
        main.removeCallbacks(long);pending=null
        if(!e.isCanceled && p.motion==Motion.STORY_EDGE)runCatching {perform(p,e.eventTime-e.downTime>=330)}
    }
    fun arm(e:KeyEvent,pkg:String,window:Int,v:Viewer,viewport:Rect,action:Int,motion:Motion) {
        cancel()
        val point=v.target(action==4,motion==Motion.FREEZE) ?:run {
            Insights.note("Scroll",pkg,window,"Edge blocked by controls or small frame")
            return
        }
        pending=Pending(KeyEvent(e),pkg,window,v.scene,Rect(v.rect),Rect(viewport),action,motion,point)
        main.postAtTime(long,e.downTime+if(motion==Motion.STORY_EDGE)330L else 190L)
    }
    private fun perform(p:Pending,isLong:Boolean) {
        if(!valid(p.pkg,p.window))return
        val root=service.rootInActiveWindow ?:return
        val nodes=arrayListOf(root)
        try {
            if(root.windowId!=p.window || root.packageName?.toString()!=p.pkg || Rect().also(root::getBoundsInScreen)!=p.viewport)return
            val deadline=android.os.SystemClock.uptimeMillis()+180
            var i=0
            var complete=true
            walk@while(i<nodes.size){
                val n=nodes[i++]
                if(n.isPassword || n.isFocused && n.isEditable || n.windowId!=p.window)return
                if(!n.isVisibleToUser)continue
                for(j in 0 until n.childCount){
                    if(nodes.size>=400 || android.os.SystemClock.uptimeMillis()>deadline){complete=false;break@walk}
                    n.getChild(j)?.let(nodes::add)
                }
            }
            val live=Viewer.detect(p.pkg,nodes,p.viewport,complete)
            val (x,y)=p.point
            if(live.scene!=p.scene || live.rect!=p.bounds || live.blocked.any { it.contains(x,y) } || !valid(p.pkg,p.window)){
                Insights.note("Scroll",p.pkg,p.window,"Edge cancelled · changed, covered or unconfirmed viewer · "+live.signals)
                return
            }
            Insights.note("Scroll",p.pkg,p.window,"${p.scene} · ${p.motion} · held=$isLong · bounds ${live.rect.toShortString()}")
            if(p.motion!=Motion.STORY_EDGE){
                if(isLong)service.studio.touch(p.pkg,p.window,p.key,x,y,"hold",p.viewport,true)
                return
            }
            val path=Path().apply {
                moveTo(x.toFloat(),y.toFloat())
                if(isLong)lineTo((p.bounds.left+p.bounds.right-x).toFloat(),y.toFloat())
            }
            service.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,if(isLong)205L else 44L)).build(),null,null)
        } finally {nodes.forEach {it.recycle()}}
    }
}
