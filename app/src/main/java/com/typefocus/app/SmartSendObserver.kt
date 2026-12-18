package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import java.util.ArrayDeque
import kotlin.math.max

/** Read-only research. No actions, raw labels, draft contents, hints or exception messages. */
@Suppress("DEPRECATION")
internal class SmartSendObserver(private val service:AccessibilityService) {
    private val handler=Handler(service.mainLooper)
    private val diagnosticsEnabled=(service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
    private var sequence=0L
    private var pending=false
    data class Attempt(val number:Long,val send:Boolean,val start:Long) {
        var pkg="unknown"
        var editor="not inspected"
        var scan="not needed"
        var gates="not evaluated"
        var reasons="none"
        var outcome="unknown"
        var consumed=false
        var error="none"
        fun pass(reason:String):Boolean { outcome="PASS: $reason"; return false }
    }
    fun begin(send:Boolean)=Attempt(++sequence,send,SystemClock.uptimeMillis())
    fun end(t:Attempt) {
        if(!diagnosticsEnabled) return
        val prefix="#"+t.number
        Log.i(TAG,"$prefix "+(if(t.send) "SEND" else "ENTER")+" pkg="+t.pkg+" consumed="+t.consumed+" totalMs="+(SystemClock.uptimeMillis()-t.start)+" outcome="+t.outcome+" reasons="+t.reasons+" error="+t.error)
        Log.i(TAG,"$prefix editor: "+t.editor)
        Log.i(TAG,"$prefix scan: "+t.scan+" | gates: "+t.gates)
    }
    private fun action(n:Node,id:Int)=n.actionList.any { it.id==id }
    private fun editable(n:Node)=n.isEditable || action(n,Node.ACTION_SET_TEXT)
    private fun sensitive(n:Node):Boolean {
        val t=n.inputType
        val cls=t and InputType.TYPE_MASK_CLASS
        val v=t and InputType.TYPE_MASK_VARIATION
        return n.isPassword || (cls==InputType.TYPE_CLASS_TEXT && v in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls==InputType.TYPE_CLASS_NUMBER && v==InputType.TYPE_NUMBER_VARIATION_PASSWORD) ||
            SmartSendPolicy.searchOrSensitive(n.hintText?.toString().orEmpty(),n.viewIdResourceName.orEmpty())
    }
    private fun near(b:Rect,f:Rect):Boolean {
        if(b.isEmpty || f.isEmpty) return false
        val dx=max(0,max(b.left-f.right,f.left-b.right))
        val dy=max(0,max(b.top-f.bottom,f.top-b.bottom))
        val density=service.resources.displayMetrics.density
        return dx<=120*density && dy<=64*density
    }
    private fun semantic(n:Node):String {
        if(editable(n)) return "editor"
        val d=n.contentDescription?.toString().orEmpty()
        val label=if(d.isNotBlank()) d else n.text?.toString().orEmpty()
        val id=n.viewIdResourceName.orEmpty()
        if(SmartSendPolicy.sendControl(label,id)) return "exact_send"
        if(SmartSendPolicy.sendControl("",id)) return "send_id_only"
        val words=(label+" "+id.substringAfterLast('/')).lowercase(java.util.Locale.ROOT).replace(Regex("[^a-z0-9]+")," ")
        return when {
            Regex("\\b(send|sending|submit|post|reply)\\b").containsMatchIn(words) -> "send_like"
            Regex("\\b(voice|record|microphone|mic|audio)\\b").containsMatchIn(words) -> "voice_like"
            Regex("\\b(attach|attachment|camera|photo|image|gallery)\\b").containsMatchIn(words) -> "attachment_like"
            Regex("\\b(stop|cancel|delete|discard)\\b").containsMatchIn(words) -> "other_action"
            label.isBlank() -> "unlabeled"
            else -> "other_label"
        }
    }
    private data class Entry(val node:Node,val parent:Int,val depth:Int)
    private data class Row(val index:Int,val parent:Int,val depth:Int,val clazz:String,val id:String,val bounds:Rect,val near:Boolean,val click:Boolean,val action:Boolean,val enabled:Boolean,val editable:Boolean,val semantic:String,val children:Int)
    fun schedule(t:Attempt,r:Node,f:Node,bounds:Rect) {
        if(!diagnosticsEnabled) return
        val number=t.number
        if(pending) { Log.i(TAG,"#$number snapshot skipped: another pending"); return }
        val pkg=t.pkg; val window=r.windowId; val id=safeId(f); val clazz=safeClass(f); val field=Rect(bounds)
        pending=true
        if(!handler.post {
            try { snapshot(number,pkg,window,id,clazz,field) }
            catch(e:RuntimeException) { Log.i(TAG,"#$number snapshot error="+e.javaClass.simpleName) }
            finally { pending=false }
        }) pending=false
    }
    private fun snapshot(number:Long,pkg:String,window:Int,id:String,clazz:String,field:Rect) {
        val r=service.rootInActiveWindow ?: run { Log.i(TAG,"#$number snapshot skipped: no root"); return }
        try {
            val w=r.window
            val app=try { w?.type==Window.TYPE_APPLICATION } finally { w?.recycle() }
            if(!app || r.packageName?.toString()!=pkg || r.windowId!=window) { Log.i(TAG,"#$number snapshot skipped: window changed"); return }
            val f=r.findFocus(Node.FOCUS_INPUT) ?: run { Log.i(TAG,"#$number snapshot skipped: focus missing"); return }
            try {
                val b=Rect(); f.getBoundsInScreen(b)
                if(!f.isFocused || !f.isVisibleToUser || !editable(f) || sensitive(f) || f.windowId!=window || f.packageName?.toString()!=pkg || safeId(f)!=id || safeClass(f)!=clazz || b!=field) {
                    Log.i(TAG,"#$number snapshot skipped: editor changed or protected"); return
                }
            } finally { f.recycle() }
            val started=SystemClock.uptimeMillis()
            val deadline=started+250L
            val entries=ArrayList<Entry>(); val queue=ArrayDeque<Int>(); val rows=ArrayList<Row>()
            entries.add(Entry(Node.obtain(r),-1,0)); queue.add(0)
            var limit="none"
            try {
                while(queue.isNotEmpty()) {
                    if(SystemClock.uptimeMillis()>=deadline) { limit="time"; break }
                    val index=queue.removeFirst()
                    val entry=entries[index]; val n=entry.node
                    if(n.windowId!=window || n.packageName?.toString()!=pkg || !n.isVisibleToUser) continue
                    val b=Rect(); n.getBoundsInScreen(b)
                    rows.add(Row(index,entry.parent,entry.depth,safeClass(n),safeId(n),b,near(b,field),n.isClickable,action(n,Node.ACTION_CLICK),n.isEnabled,editable(n),semantic(n),n.childCount))
                    for(i in 0 until n.childCount) {
                        if(entries.size>=900 || SystemClock.uptimeMillis()>=deadline) { limit=if(entries.size>=900) "nodes" else "time"; break }
                        val child=n.getChild(i) ?: continue
                        entries.add(Entry(child,index,entry.depth+1)); queue.add(entries.lastIndex)
                    }
                    if(limit!="none") break
                }
            } finally { entries.forEach { it.node.recycle() } }
            val byIndex=rows.associateBy { it.index }
            val relevant=rows.filter { it.semantic in setOf("exact_send","send_id_only","send_like") }
            val local=rows.filter { it.near && (it.click || it.action || it.editable || it.semantic in setOf("voice_like","attachment_like","other_action")) }
            val chosen=LinkedHashSet<Int>()
            for(row in relevant+local) {
                var cursor:Row?=row
                repeat(4) {
                    val current=cursor
                    if(current!=null && chosen.size<48) {
                        chosen.add(current.index)
                        cursor=byIndex[current.parent]
                    }
                }
                if(chosen.size>=48) break
            }
            Log.i(TAG,"#$number snapshot AFTER decision pkg=$pkg field=$field visited="+rows.size+" queued="+entries.size+" limit=$limit ms="+(SystemClock.uptimeMillis()-started)+" sendSignals="+relevant.size+" nearbyControls="+local.size+" printed="+chosen.size)
            for(i in chosen.sorted()) {
                val row=byIndex[i] ?: continue
                Log.i(TAG,"#$number node="+row.index+" parent="+row.parent+" depth="+row.depth+" class="+row.clazz+" id="+row.id+" bounds="+row.bounds+" near="+row.near+" clickable="+row.click+" clickAction="+row.action+" enabled="+row.enabled+" editable="+row.editable+" semantic="+row.semantic+" children="+row.children)
            }
        } finally { r.recycle() }
    }
    companion object {
        const val TAG="TypeFocusObserver"
        private val classPattern=Regex("[A-Za-z0-9_.$]{1,160}")
        private val idPattern=Regex("[A-Za-z0-9_.]+:id/[A-Za-z0-9_.$]{1,120}")
        fun safeClass(n:Node)=n.className?.toString()?.takeIf { classPattern.matches(it) } ?: "-"
        fun safeId(n:Node)=n.viewIdResourceName?.takeIf { idPattern.matches(it) } ?: "-"
    }
}
