package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import java.util.ArrayDeque

/** One explicit key press, one bounded foreground scan, at most one native click.
 * No gestures, coordinate clicks, queued retries, draft reads, or screen content logging.
 */
@Suppress("DEPRECATION")
internal class PersonalActionResolver(private val service:AccessibilityService) {
    private data class Entry(val node:Node,val depth:Int,val parent:Int?)
    private data class Target(val node:Node,val bounds:Rect,val depth:Int,val id:String,val desc:String,val clazz:String)
    private data class Match(val index:Int,val evidence:Node,val bounds:Rect,val id:String,val desc:String,val text:String)
    private val density get()=service.resources.displayMetrics.density
    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    private fun edit(n:Node)=n.isEditable || n.actionList.any { it.id==Node.ACTION_SET_TEXT }
    private fun safeClick(n:Node)=n.isVisibleToUser && n.isEnabled && !n.isPassword &&
        n.actionList.any { it.id==Node.ACTION_CLICK }
    private fun id(n:Node)=n.viewIdResourceName.orEmpty()
    private fun desc(n:Node)=if(edit(n)) "" else n.contentDescription?.toString().orEmpty()
    private fun clazz(n:Node)=n.className?.toString().orEmpty()
    private fun label(n:Node)=if(!edit(n) && (clazz(n).endsWith("Button") || clazz(n).endsWith("Tab") ||
        clazz(n).endsWith("TextView") && (n.isClickable || n.parent?.let { p -> try { safeClick(p) && bounds(p).width()<=160f*density && bounds(p).height()<=120f*density } finally { p.recycle() } }==true))) n.text?.toString().orEmpty() else ""
    private val sensitiveWords=Regex("\\b(password|passcode|otp|pin|verification|credit card|payment)\\b")
    private fun sensitive(n:Node)=n.isPassword || (edit(n) && sensitiveWords
        .containsMatchIn(PersonalCatalog.norm(n.hintText?.toString().orEmpty()+" "+id(n).substringAfterLast('/'))))
    private fun locked()=service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false
    private fun root(pkg:String):Node? {
        if(locked())return null
        val r=service.rootInActiveWindow ?: return null
        val w=r.window
        val ok=try { w!=null && w.type==Window.TYPE_APPLICATION && w.isActive && w.displayId==0 && r.packageName?.toString()==pkg }
        finally { w?.recycle() }
        if(ok)return r
        r.recycle(); return null
    }
    private fun same(n:Node,r:Node)=n.windowId==r.windowId && n.packageName==r.packageName
    private fun compact(parent:Rect,child:Rect):Boolean =
        !parent.isEmpty && !child.isEmpty && parent.contains(child) &&
        parent.width()<=160f*density && parent.height()<=120f*density
    private fun stillUnder(child:Node,target:Node):Boolean {
        if(child==target)return true
        var cursor=child.parent
        repeat(3) {
            val n=cursor ?: return false
            if(n==target) { n.recycle(); return true }
            cursor=n.parent; n.recycle()
        }
        cursor?.recycle();return false
    }
    fun run(pkg:String,profile:PersonalCatalog.Profile,action:PersonalCatalog.Action,onMenu:(Set<String>)->Unit):String {
        val started=SystemClock.uptimeMillis()
        val r=root(pkg) ?: return "No active app"
        val queue=ArrayDeque<Entry>()
        val targets=ArrayList<Target>()
        val matches=ArrayList<Match>()
        val hasActionChild=hashSetOf<Int>()
        var visited=0
        val editors=ArrayList<Rect>()
        val before=hashSetOf<String>()
        val diagnostic=ArrayList<String>()
        val debug=service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE!=0
        val deadline=SystemClock.uptimeMillis()+300L
        try {
            queue.add(Entry(Node.obtain(r),0,null))
            val clip=bounds(r)
            while(queue.isNotEmpty()) {
                if(visited>=700 || SystemClock.uptimeMillis()>=deadline)return "Screen scan incomplete"
                val (n,depth,parent)=queue.removeFirst()
                try {
                    visited++
                    if(!same(n,r) || !n.isVisibleToUser)continue
                    if(sensitive(n))return "Protected input"
                    val b=bounds(n)
                    val visible=!b.isEmpty && Rect.intersects(clip,b)
                    val nodeId=id(n); val description=desc(n); val kind=clazz(n)
                    if(visible && edit(n) && !SmartSendPolicy.searchOrSensitive(n.hintText?.toString().orEmpty(),nodeId))editors.add(Rect(b))
                    val clickable=visible && safeClick(n)
                    var targetIndex=parent
                    if(clickable) {
                        parent?.let { hasActionChild.add(it) }
                        targetIndex=targets.size
                        targets.add(Target(Node.obtain(n),b,depth,nodeId,description,kind))
                    }
                    // Read only bounded, non-editor control labels; generic Compose nodes can
                    // expose semantics as text rather than native Button/TextView classes.
                    val text=if(!edit(n) && n.childCount==0)
                        n.text?.toString()?.takeIf { it.length<=80 }.orEmpty() else label(n)
                    if(clickable && PersonalFlowPolicy.supports(action.id)) {
                        before.add(PersonalFlowPolicy.controlKey(r.windowId,nodeId,kind,b.left,b.top,b.right,b.bottom))
                    }
                    if(debug && visible && diagnostic.size<24 && (clickable || nodeId.isNotBlank()) && !edit(n)) {
                        diagnostic.add("class="+SmartSendObserver.safeClass(n)+" id="+SmartSendObserver.safeId(n)+
                            " click="+clickable+" desc="+description.isNotBlank()+" label="+text.isNotBlank()+
                            " matched="+PersonalCatalog.matches(action,nodeId,description,text)+" bounds="+b.flattenToString())
                    }
                    if(visible && n.isEnabled && PersonalCatalog.matches(action,nodeId,description,text)) {
                        if(clickable && targetIndex!=null)matches.add(Match(targetIndex,Node.obtain(n),b,nodeId,description,text))
                        else if(profile.id!="phonepe" && targetIndex!=null) {
                            val t=targets[targetIndex]
                            if(depth-t.depth<=3 && (compact(t.bounds,b) ||
                                action.id=="search" && t.bounds.contains(b) && t.bounds.height()<=100f*density && t.bounds.width()<=clip.width()) &&
                                !PersonalCatalog.riskyControl(t.id,t.desc))
                                matches.add(Match(targetIndex,Node.obtain(n),b,nodeId,description,text))
                        }
                    }
                    for(i in 0 until n.childCount) {
                        if(visited+queue.size>=700 || SystemClock.uptimeMillis()>=deadline)return "Screen scan incomplete"
                        n.getChild(i)?.let { queue.add(Entry(it,depth+1,targetIndex)) }
                    }
                } finally { n.recycle() }
            }
            if(action.editor && editors.isEmpty())return "Open a composer first"
            val usable=matches.filter { m ->
                val t=targets[m.index]
                val native=m.evidence==t.node
                val closeToEditor=!action.editor || editors.any { editor ->
                    val near=Rect(editor).apply { inset(-(120f*density).toInt(),-(100f*density).toInt()) }
                    Rect.intersects(near,t.bounds)
                }
                closeToEditor && (native || m.index !in hasActionChild)
            }
            BlackBox.add("visited=$visited targets="+targets.size+" matches="+matches.size+" usable="+usable.map { it.index }.distinct().size)
            val index=PersonalCatalog.unique(usable.map { it.index }) ?: run {
                Log.i("TypeFocusPersonal","DISCOVERY "+profile.id+" "+action.id+" visited="+visited+
                    " native="+targets.size+" matches="+matches.size+" eligible="+usable.size)
                if(service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE!=0)
                    diagnostic.forEach { Log.i("TypeFocusPersonal","NODE "+it) }
                return if(usable.isEmpty()) "Not available here" else "Ambiguous control"
            }
            val t=targets[index]
            val chosen=usable.firstOrNull { it.index==index && it.evidence==t.node } ?: usable.first { it.index==index }
            val current=root(pkg) ?: return "App changed"
            try {
                val n=t.node; val evidence=chosen.evidence
                if(current.windowId!=r.windowId || !n.refresh() || !evidence.refresh() ||
                    !same(n,current) || !same(evidence,current) || !safeClick(n) ||
                    !evidence.isVisibleToUser || !evidence.isEnabled || sensitive(n) || sensitive(evidence) ||
                    bounds(n)!=t.bounds || id(n)!=t.id || desc(n)!=t.desc || clazz(n)!=t.clazz ||
                    bounds(evidence)!=chosen.bounds || id(evidence)!=chosen.id || desc(evidence)!=chosen.desc ||
                    (if(!edit(evidence) && evidence.childCount==0) evidence.text?.toString()?.takeIf { it.length<=80 }.orEmpty() else label(evidence))!=chosen.text || !PersonalCatalog.matches(action,chosen.id,chosen.desc,chosen.text) ||
                    !stillUnder(evidence,n) || locked())return "Control changed"
                val accepted=if(action.id=="search" && edit(n) && n.actionList.any { it.id==Node.ACTION_FOCUS })
                    n.performAction(Node.ACTION_FOCUS) else n.performAction(Node.ACTION_CLICK)
                Log.i("TypeFocusPerf","personal "+profile.id+" "+action.id+" dispatch_ms="+(SystemClock.uptimeMillis()-started)+" accepted="+accepted)
                BlackBox.add("native request accepted=$accepted")
                if(accepted && PersonalFlowPolicy.supports(action.id) && profile.id!="phonepe" &&
                    (action.id!="inbox" || profile.id in setOf("whatsapp","openbubbles","instagram")))onMenu(before.toSet())
                return if(accepted)"Action requested" else "App rejected action"
            } finally { current.recycle() }
        } catch(e:RuntimeException) {
            Log.i("TypeFocusPersonal","Resolver error "+e.javaClass.simpleName)
            return "Action unavailable"
        } finally {
            Log.i("TypeFocusPerf","personal scan nodes="+visited+" total_ms="+(SystemClock.uptimeMillis()-started))
            queue.forEach { it.node.recycle() }
            targets.forEach { it.node.recycle() }
            matches.forEach { it.evidence.recycle() }
            r.recycle()
        }
    }
}
