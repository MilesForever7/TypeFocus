package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import android.view.inputmethod.EditorInfo
import java.util.ArrayDeque
import kotlin.math.max

/** One explicit key-down transaction. No global Back, synthetic Enter, gestures or text replacement. */
@Suppress("DEPRECATION")
internal class SmartSendEngine(private val service:AccessibilityService,private val report:(String)->Unit) {
    private val observer=SmartSendObserver(service)
    private fun action(n:Node,id:Int)=n.actionList.any { it.id==id }
    private fun editor(n:Node)=n.isEditable || action(n,Node.ACTION_SET_TEXT)
    private fun same(n:Node,r:Node)=n.windowId==r.windowId && n.packageName==r.packageName
    private fun root():Node? {
        val r=service.rootInActiveWindow ?: return null
        val w=r.window
        val ok=try { w!=null && w.type==Window.TYPE_APPLICATION } finally { w?.recycle() }
        if(ok) return r
        r.recycle(); return null
    }
    private fun sensitive(type:Int):Boolean {
        val cls=type and InputType.TYPE_MASK_CLASS
        val variation=type and InputType.TYPE_MASK_VARIATION
        return (cls==InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls==InputType.TYPE_CLASS_NUMBER && variation==InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }
    private fun multiline(type:Int)=type and InputType.TYPE_MASK_CLASS==InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_TEXT_FLAG_MULTI_LINE!=0
    private fun label(n:Node):String {
        val d=n.contentDescription?.toString().orEmpty()
        return if(d.isNotBlank()) d else n.text?.toString().orEmpty()
    }
    private fun target(n:Node)=n.isVisibleToUser && n.isClickable && action(n,Node.ACTION_CLICK) &&
        !editor(n) && SmartSendPolicy.sendControl(label(n),n.viewIdResourceName.orEmpty())
    private fun near(n:Node,field:Rect):Boolean {
        val b=Rect(); n.getBoundsInScreen(b)
        if(b.isEmpty || field.isEmpty) return false
        val dx=max(0,max(b.left-field.right,field.left-b.right))
        val dy=max(0,max(b.top-field.bottom,field.top-b.bottom))
        val density=service.resources.displayMetrics.density
        return dx<=120*density && dy<=64*density
    }
    private data class Scan(val nodes:List<Node>,val complete:Boolean)
    private fun scan(r:Node,field:Rect,deadline:Long,trace:SmartSendObserver.Attempt):Scan {
        val scanStarted=SystemClock.uptimeMillis()
        var visited=0
        var limit="none"
        val owned=ArrayList<Node>(); val queue=ArrayDeque<Node>(); val hits=ArrayList<Node>()
        val first=Node.obtain(r); owned.add(first); queue.add(first)
        var complete=true
        try {
            while(queue.isNotEmpty()) {
                if(SystemClock.uptimeMillis()>=deadline) { complete=false; limit="time"; break }
                val n=queue.removeFirst(); visited++
                if(!same(n,r) || !n.isVisibleToUser) continue
                if(target(n) && near(n,field) && hits.none { it==n }) hits.add(Node.obtain(n))
                for(i in 0 until n.childCount) {
                    if(owned.size>=650 || SystemClock.uptimeMillis()>=deadline) { complete=false; limit=if(owned.size>=650) "nodes" else "time"; break }
                    val child=n.getChild(i) ?: continue
                    owned.add(child); queue.add(child)
                }
                if(!complete) break
            }
            return Scan(hits,complete)
        } catch(e:RuntimeException) { hits.forEach { it.recycle() }; throw e }
        finally {
            trace.scan="visited=$visited queued=${owned.size} complete=$complete limit=$limit hits=${hits.size} ms=${SystemClock.uptimeMillis()-scanStarted}"
            owned.forEach { it.recycle() }
        }
    }
    private fun current(r:Node,f:Node):Boolean {
        val now=root() ?: return false
        try {
            if(!same(now,r)) return false
            val focus=now.findFocus(Node.FOCUS_INPUT) ?: return false
            return try { focus==f && focus.isFocused && !focus.isPassword && editor(focus) } finally { focus.recycle() }
        } finally { now.recycle() }
    }
    private fun nonempty(f:Node)=!f.isShowingHintText && !f.text.isNullOrBlank()
    fun handle(send:Boolean,excluded:Set<String>):Boolean {
        val trace=observer.begin(send)
        fun finish(result:String,consume:Boolean=true):Boolean { trace.outcome=result; trace.consumed=consume; report(result); return consume }
        var protect=false
        try {
            val r=root() ?: return if(send) finish("SEND BLOCKED: no application window") else trace.pass("no application window")
            try {
                val pkg=r.packageName?.toString().orEmpty()
                trace.pkg=pkg
                if(pkg.isBlank() || pkg in excluded) return trace.pass("excluded or unknown app")
                val f=r.findFocus(Node.FOCUS_INPUT)
                if(f==null) return if(send) finish("SEND BLOCKED: no focused editor") else trace.pass("no focused editor")
                try {
                    if(!same(f,r) || !f.isFocused || !f.isVisibleToUser || !f.isEnabled || !editor(f) || f.isPassword || sensitive(f.inputType))
                        return if(send) finish("SEND BLOCKED: protected or unsupported editor") else trace.pass("protected or unsupported editor")
                    val hint=f.hintText?.toString().orEmpty()
                    val id=f.viewIdResourceName.orEmpty()
                    val method=if(Build.VERSION.SDK_INT>=33) service.inputMethod as? SmartInputMethod else null
                    val session=method?.session
                    val info=method?.currentInputEditorInfo?.takeIf { it.packageName==pkg }
                    val imeAction=info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
                    val excludedField=SmartSendPolicy.searchOrSensitive(hint,id) || imeAction==EditorInfo.IME_ACTION_SEARCH || (info!=null && sensitive(info.inputType))
                    if(excludedField) return if(send) finish("SEND BLOCKED: search or protected field") else trace.pass("search or protected field")
                    val multi=multiline(info?.inputType ?: f.inputType)
                    val composer=SmartSendPolicy.composer(hint,id)
                    val explicit=imeAction==EditorInfo.IME_ACTION_SEND
                    trace.editor="class=${SmartSendObserver.safeClass(f)} id=${SmartSendObserver.safeId(f)} nodeType=${f.inputType} imeType=${info?.inputType} imeAction=$imeAction multi=$multi composer=$composer explicitSend=$explicit imeStarted=${method?.currentInputStarted} compositionClear=${method?.compositionClear} draft=${nonempty(f)}"
                    protect=SmartSendPolicy.protect(multi,composer,explicit,false,false)
                    val bounds=Rect(); f.getBoundsInScreen(bounds)
                    // A known multiline/editor context needs no tree traversal for ordinary Enter.
                    val found=if(send || !protect) scan(r,bounds,SystemClock.uptimeMillis()+140L,trace) else Scan(emptyList(),true)
                    try {
                        val nearby=found.nodes.isNotEmpty()
                        protect=SmartSendPolicy.protect(multi,composer,explicit,nearby,false)
                        trace.gates="protect=$protect nearby=$nearby complete=${found.complete} targets=${found.nodes.size} enabled=${found.nodes.singleOrNull()?.isEnabled} draft=${nonempty(f)} composerEvidence=${composer || explicit || multi || nearby}"
                        if(!send && !protect) return trace.pass("not a recognized composer")
                        if(send) {
                            if(!SmartSendPolicy.maySend(found.complete,found.nodes.size,found.nodes.singleOrNull()?.isEnabled==true,nonempty(f),composer || explicit || multi || nearby)) {
                                trace.reasons=buildList {
                                    if(!found.complete) add("incomplete_scan")
                                    if(found.nodes.isEmpty()) add("no_direct_target")
                                    if(found.nodes.size>1) add("ambiguous_targets")
                                    if(found.nodes.singleOrNull()?.isEnabled==false) add("disabled_target")
                                    if(!nonempty(f)) add("empty_or_hint_draft")
                                    if(!(composer || explicit || multi || nearby)) add("no_composer_evidence")
                                }.joinToString(",")
                                observer.schedule(trace,r,f,bounds)
                                return finish("SEND BLOCKED: empty, ambiguous, disabled or incomplete target")
                            }
                            val n=found.nodes.single()
                            if(!current(r,f) || !f.refresh() || !nonempty(f) || !n.refresh() || !same(n,r) || !n.isEnabled || !target(n) || !near(n,bounds))
                                return finish("SEND BLOCKED: target changed")
                            return finish(if(n.performAction(Node.ACTION_CLICK)) "SEND REQUESTED: native button" else "SEND BLOCKED: action rejected")
                        }
                        if(!multi) return finish("ENTER BLOCKED: single-line editor")
                        if(Build.VERSION.SDK_INT<33 || method==null || info==null || !method.currentInputStarted)
                            return finish("ENTER BLOCKED: input connection unavailable")
                        if(!method.compositionClear) return finish("ENTER BLOCKED: composing or selection state unknown")
                        val connection=method.currentInputConnection ?: return finish("ENTER BLOCKED: no input connection")
                        if(!current(r,f) || method.session!=session || method.currentInputEditorInfo?.packageName!=pkg || !method.compositionClear)
                            return finish("ENTER BLOCKED: editor changed")
                        connection.commitText("\n",1,null)
                        return finish("NEWLINE REQUESTED: native input connection")
                    } finally { found.nodes.forEach { it.recycle() } }
                } finally { f.recycle() }
            } finally { r.recycle() }
        } catch(e:RuntimeException) { trace.error=e.javaClass.simpleName; return if(send || protect) finish(if(send) "SEND BLOCKED: platform error" else "ENTER BLOCKED: platform error") else trace.pass("platform error") }
        finally { observer.end(trace) }
    }
}
