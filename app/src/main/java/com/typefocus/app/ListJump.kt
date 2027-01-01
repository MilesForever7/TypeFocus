package com.typefocus.app

import android.graphics.Rect
import android.os.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node

@Suppress("DEPRECATION")
internal class ListJump(private val main:Handler,private val valid:(String,Int)->Boolean){
    private val pos=Node.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id
    private val up=Node.AccessibilityAction.ACTION_SCROLL_UP.id
    private val down=Node.AccessibilityAction.ACTION_SCROLL_DOWN.id
    private var target:Node?=null
    private var window=-1
    private var name=""
    private var steps=0
    private var command=0
    private var previous=""
    private var moved=false
    private var indexed=false
    private var row=-1
    private var bounds=Rect()
    private val next=Runnable { runCatching { advance() }.onFailure { cancel() } }
    fun cancel(){
        main.removeCallbacks(next)
        target?.recycle();target=null;previous="";moved=false;steps=0;indexed=false
    }
    private fun offers(n:Node,id:Int)=n.actionList.any { it.id==id }
    private fun box(n:Node)=Rect().also(n::getBoundsInScreen)
    private fun canMove(n:Node)=offers(n,up)||offers(n,down)||offers(n,Node.ACTION_SCROLL_FORWARD)||offers(n,Node.ACTION_SCROLL_BACKWARD)||offers(n,pos)
    private fun candidate(nodes:List<Node>,view:Rect):Node?{
        val scrollers=nodes.filter { it.isEnabled && it.isVisibleToUser && it.isScrollable && !it.isEditable && canMove(it) &&
            box(it).let { b->b.intersect(view) && b.height()>=view.height()*.18 && b.width()>=view.width()*.35 } }
        if(scrollers.isEmpty())return null
        val panels=nodes.filter { n->n.isVisibleToUser && (n.viewIdResourceName.orEmpty().contains("bottom_sheet") ||
            n.className?.toString()?.endsWith("Dialog")==true || n.viewIdResourceName.orEmpty().endsWith("/menu_list")) }.map(::box)
        val eligible=scrollers.filter { n->panels.isEmpty() || panels.any { it.contains(box(n)) } }
        val ranked=eligible.map { n->
            val b=box(n);b.intersect(view)
            val area=b.width().toDouble()*b.height()/(view.width().toDouble()*view.height()).coerceAtLeast(1.0)
            val score=area*40+(if(n.collectionInfo!=null)30 else 0)+(if(offers(n,up)||offers(n,down))22 else 0)+
                (if(offers(n,pos))20 else 0)+(if(n.isAccessibilityFocused)50 else 0)
            n to score
        }.sortedByDescending { it.second }
        if(ranked.size>1 && ranked[0].second-ranked[1].second<5)return null
        return ranked.firstOrNull()?.first
    }
    private fun live(n:Node)=valid(name,window) && n.refresh() && n.windowId==window &&
        n.isVisibleToUser && n.isEnabled && n.packageName?.toString()==name && box(n)==bounds
    fun start(pkg:String,id:Int,nodes:List<Node>,view:Rect,last:Boolean){
        cancel();name=pkg;window=id
        if(!valid(pkg,id))return
        if(last && pkg==FlowRules.WA && nodes.none { it.viewIdResourceName.orEmpty().contains("bottom_sheet") }){
            val latest=nodes.singleOrNull { it.isClickable && it.isEnabled && it.isVisibleToUser && it.windowId==id &&
                it.viewIdResourceName.orEmpty().substringAfterLast('/') in setOf("scroll_to_bottom","scroll_to_bottom_button","jump_to_latest") &&
                it.contentDescription?.toString()?.lowercase() in setOf("scroll to bottom","jump to latest","jump to latest message","scroll to latest message") }
            if(latest!=null && latest.refresh() && latest.isEnabled && latest.isVisibleToUser && latest.isClickable &&
                offers(latest,Node.ACTION_CLICK) && valid(name,id) && latest.performAction(Node.ACTION_CLICK))return
        }
        val n=candidate(nodes,view) ?:run { BlackBox.flag("jump: no unique list");return }
        bounds=box(n)
        if(!live(n)){BlackBox.flag("jump: target changed");return}
        val info=n.collectionInfo
        val reversed=nodes.filter { it.collectionItemInfo!=null && it.isVisibleToUser && bounds.contains(box(it)) }
            .map { box(it).top to it.collectionItemInfo.rowIndex }.sortedBy { it.first }
            .let { it.size>1 && it.first().second>it.last().second }
        val dest=FlowRules.target(last,info?.rowCount ?:0,info?.columnCount ?:1,reversed)
        command=when {
            offers(n,if(last)down else up)->if(last)down else up
            last!=reversed->Node.ACTION_SCROLL_FORWARD
            else->Node.ACTION_SCROLL_BACKWARD
        }
        target=Node.obtain(n)
        if(dest!=null && offers(n,pos)){
            row=dest.first
            indexed=n.performAction(pos,Bundle().apply {
                putInt(Node.ACTION_ARGUMENT_ROW_INT,dest.first)
                putInt(Node.ACTION_ARGUMENT_COLUMN_INT,dest.second)
            })
            BlackBox.add("jump indexed accepted=$indexed")
            if(indexed){main.postDelayed(next,360);return}
        }
        advance()
    }
    private fun bottomReached(e:AccessibilityEvent)=row>0 && e.toIndex==e.itemCount-1
    fun event(e:AccessibilityEvent){
        val n=target ?:return
        if(e.windowId!=window || e.eventType!=AccessibilityEvent.TYPE_VIEW_SCROLLED)return
        val from=e.source ?:return
        try { if(from!=n)return }finally{from.recycle()}
        if(indexed && (row in e.fromIndex..e.toIndex || e.itemCount>0 && bottomReached(e))){cancel();return}
        val sample="${e.fromIndex}/${e.toIndex}/${e.scrollY}"
        if(e.scrollDeltaY!=0 || sample!=previous && (e.scrollY>=0 || e.fromIndex>=0))moved=true
        previous=sample
    }
    private fun advance(){
        val n=target ?:return
        if(indexed && moved || !live(n) || !offers(n,command) || steps>0 && !FlowRules.pageAgain(steps,moved,true))return cancel()
        indexed=false;moved=false
        if(!n.performAction(command)){BlackBox.add("jump action rejected step="+(steps+1));return cancel()}
        steps++
        BlackBox.add("jump page step=$steps")
        main.postDelayed(next,if(steps<3)260L else 185L)
    }
}
