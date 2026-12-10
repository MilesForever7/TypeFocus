package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import android.widget.Toast
import java.util.ArrayDeque

/** Explicit keyboard-controlled session. Native clicks only; no synthetic touch or typing. */
@Suppress("DEPRECATION")
internal class XRayController(
    private val service:AccessibilityService,
    private val events:(Boolean)->Unit
) {
    companion object {
        private const val TAG="TypeFocusXRay"
        private const val MAX_NODES=700
        private const val SCAN_MS=300L
        private const val IDLE_MS=90_000L
    }
    private val main=Handler(service.mainLooper)
    private val density get()=service.resources.displayMetrics.density
    private val wm get()=service.getSystemService(WindowManager::class.java)
    private val locked get()=service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false
    private fun dp(n:Float)=n*density
    var active=false
        private set
    private var origin=""
    private var windowId=-1
    private var excluded=emptySet<String>()
    private var generation=0L
    private var drawn=-1L
    private var overlay:LabelsView?=null
    private var targets=emptyList<Target>()
    private val refresh=Runnable { if(active) rebuild() }
    private val timeout=Runnable { stop("idle timeout") }
    private data class Fingerprint(val clazz:String,val id:String,val description:Int,val content:Int,val editable:Boolean)
    private data class Candidate(val node:Node,val bounds:Rect,val visible:Rect,val depth:Int,val stamp:Fingerprint)
    private data class Target(val key:Char,val candidate:Candidate,val chip:RectF)
    private data class Scan(val nodes:List<Candidate>,val complete:Boolean,val protected:Boolean,val visited:Int,val longOnly:Int,val disabled:Int)

    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    private fun action(n:Node,id:Int)=n.actionList.any { it.id==id }
    private fun editable(n:Node)=n.isEditable || action(n,Node.ACTION_SET_TEXT)
    private fun fingerprint(n:Node):Fingerprint {
        val edit=editable(n)
        // Hash non-editor control identity in memory only; never read draft text.
        return Fingerprint(n.className?.toString().orEmpty(),n.viewIdResourceName.orEmpty(),
            if(edit) 0 else n.contentDescription?.toString()?.hashCode() ?: 0,
            if(edit) 0 else n.text?.toString()?.hashCode() ?: 0,edit)
    }
    private fun sameWindow(n:Node,r:Node)=n.windowId==r.windowId && n.packageName==r.packageName
    private fun clickable(n:Node)=n.isVisibleToUser && n.isEnabled && !n.isPassword &&
        n.isClickable && action(n,Node.ACTION_CLICK)
    private fun protected(n:Node)=n.isPassword || (editable(n) && SmartSendPolicy.searchOrSensitive(
        n.hintText?.toString().orEmpty(),n.viewIdResourceName.orEmpty()) &&
        !((n.hintText?.toString().orEmpty()+" "+n.viewIdResourceName.orEmpty()).contains("search",true)))
    private fun root():Node? {
        if(locked) return null
        val r=service.rootInActiveWindow ?: return null
        val w=r.window
        val ok=try { w!=null && w.type==Window.TYPE_APPLICATION && w.isActive && w.displayId==0 }
        finally { w?.recycle() }
        if(ok && !r.packageName.isNullOrBlank()) return r
        r.recycle()
        return null
    }

    fun start(blocked:Set<String>) {
        if(active) return
        try {
            val r=root() ?: return feedback("No supported active app window")
            try {
                val pkg=r.packageName?.toString().orEmpty()
                if(pkg in blocked) return feedback("X-Ray unavailable in excluded app")
                origin=pkg; windowId=r.windowId; excluded=blocked.toSet()
            } finally { r.recycle() }
            active=true
            events(true)
            renew()
            rebuild()
        } catch(e:RuntimeException) { stop("start error "+e.javaClass.simpleName) }
    }
    fun stop(reason:String) {
        if(!active) return
        active=false
        main.removeCallbacks(refresh); main.removeCallbacks(timeout)
        generation++; drawn=-1L
        val view=overlay; overlay=null
        if(view!=null) try { wm?.removeViewImmediate(view) } catch(_:RuntimeException) {}
        targets.forEach { it.candidate.node.recycle() }; targets=emptyList()
        origin=""; windowId=-1; excluded=emptySet()
        try { events(false) } catch(_:RuntimeException) {}
        Log.i(TAG,"STOP reason="+reason)
    }
    private fun feedback(message:String) {
        Log.i(TAG,"BLOCK "+message)
        Toast.makeText(service,message,Toast.LENGTH_SHORT).show()
    }
    private fun renew() { main.removeCallbacks(timeout); main.postDelayed(timeout,IDLE_MS) }
    private fun invalidate(delay:Long) {
        if(!active) return
        generation++; drawn=-1L
        overlay?.setLabels(emptyList(),generation)
        main.removeCallbacks(refresh)
        main.postDelayed(refresh,delay)
    }
    fun onEvent(e:AccessibilityEvent) {
        if(!active) return
        if(locked) { stop("locked"); return }
        // Our own non-interactive overlay never participates in target discovery.
        if(e.packageName?.toString()==service.packageName && origin!=service.packageName) return
        when(e.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                invalidate(140L)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,AccessibilityEvent.TYPE_VIEW_FOCUSED ->
                if(e.windowId==windowId) invalidate(100L)
        }
    }

    private data class Entry(val node:Node,val depth:Int)
    private fun scan(r:Node):Scan {
        val queue=ArrayDeque<Entry>()
        val kept=ArrayList<Candidate>()
        val clip=bounds(r)
        val deadline=SystemClock.uptimeMillis()+SCAN_MS
        var visited=0; var longOnly=0; var disabled=0; var complete=true; var sensitive=false
        queue.add(Entry(Node.obtain(r),0))
        try {
            while(queue.isNotEmpty()) {
                if(visited>=MAX_NODES || SystemClock.uptimeMillis()>=deadline) { complete=false; break }
                val (n,depth)=queue.removeFirst()
                try {
                    visited++
                    if(!sameWindow(n,r) || !n.isVisibleToUser) continue
                    if(protected(n)) { sensitive=true; break }
                    val raw=bounds(n)
                    val visible=Rect(raw)
                    val inView=!raw.isEmpty && !clip.isEmpty && visible.intersect(clip)
                    val click=action(n,Node.ACTION_CLICK)
                    if(inView && n.isClickable && !n.isEnabled) disabled++
                    if(inView && !click && (n.isLongClickable || action(n,Node.ACTION_LONG_CLICK))) longOnly++
                    if(inView && clickable(n)) kept.add(Candidate(Node.obtain(n),raw,visible,depth,fingerprint(n)))
                    for(i in 0 until n.childCount) {
                        if(visited+queue.size>=MAX_NODES || SystemClock.uptimeMillis()>=deadline) { complete=false; break }
                        val child=n.getChild(i) ?: continue
                        queue.add(Entry(child,depth+1))
                    }
                    if(!complete) break
                } finally { n.recycle() }
            }
            return Scan(kept,complete,sensitive,visited,longOnly,disabled)
        } catch(e:RuntimeException) {
            kept.forEach { it.node.recycle() }; throw e
        } finally { queue.forEach { it.node.recycle() } }
    }
    private fun area(r:Rect)=r.width().toLong()*r.height()
    private fun duplicate(a:Candidate,b:Candidate):Boolean {
        if(a.node==b.node) return true
        if(a.stamp.editable!=b.stamp.editable) return false
        val overlap=Rect(a.visible)
        if(!overlap.intersect(b.visible)) return false
        val aa=area(a.visible); val bb=area(b.visible)
        return minOf(aa,bb)>0 && area(overlap)*100>=maxOf(aa,bb)*85
    }
    private fun chip(c:Candidate,placed:List<RectF>,clip:Rect):RectF? {
        val b=c.visible
        val side=dp(23f)
        val cx=b.exactCenterX(); val cy=b.exactCenterY()
        // Candidate positions stay anchored to the actual control, never a different row.
        val points=listOf(cx to cy, b.left+side/2 to cy,b.right-side/2 to cy,
            cx to b.top+side/2,cx to b.bottom-side/2)
        for((x,y) in points) {
            if(!b.contains(x.toInt(),y.toInt())) continue
            val p=RectF(x-side/2,y-side/2,x+side/2,y+side/2)
            if(p.left<clip.left || p.top<clip.top || p.right>clip.right || p.bottom>clip.bottom) continue
            val padded=RectF(p).apply { inset(-dp(2f),-dp(2f)) }
            if(placed.none { RectF.intersects(padded,it) }) return p
        }
        return null
    }
    private fun rebuild() {
        if(!active) return
        var scanned:Scan?=null
        try {
            val r=root() ?: return stop("active window unavailable")
            try {
                if(r.packageName?.toString()!=origin || origin in excluded) return stop("app changed")
                val newWindow=r.windowId
                val sameSurface=newWindow==windowId
                val result=scan(r); scanned=result
                Log.i(TAG,"SCAN window="+newWindow+" visited="+result.visited+" clickable="+result.nodes.size+
                    " longOnly="+result.longOnly+" disabled="+result.disabled+" complete="+result.complete)
                if(result.protected) { feedback("X-Ray paused on protected input"); return stop("protected input") }
                if(!result.complete) { feedback("Screen scan incomplete"); return stop("scan budget") }
                val sorted=result.nodes.sortedWith(compareBy<Candidate>(
                    { if(it.stamp.editable) 1 else 0 },
                    { if(it.visible.width()<=dp(140f) && it.visible.height()<=dp(110f)) 0 else 1 },
                    { area(it.visible) },{-it.depth},{it.visible.top},{it.visible.left}))
                val distinct=ArrayList<Candidate>()
                val positions=ArrayList<RectF>()
                val rootBounds=bounds(r)
                for(c in sorted) {
                    if(distinct.size==XRayPolicy.CAPACITY) break
                    if(distinct.any { duplicate(c,it) }) continue
                    val p=chip(c,positions,rootBounds) ?: continue
                    distinct.add(c); positions.add(p)
                }
                // Reading order for newly assigned keys, while retaining unchanged labels.
                val ordered=distinct.indices.sortedWith(compareBy<Int>({distinct[it].visible.top},{distinct[it].visible.left}))
                val old=targets
                val prior=ordered.map { i ->
                    if(!sameSurface) null else old.firstOrNull { it.candidate.node==distinct[i].node &&
                        it.candidate.stamp==distinct[i].stamp && it.candidate.bounds==distinct[i].bounds }?.key
                }
                val keys=XRayPolicy.keys(prior)
                val next=ordered.mapIndexed { index,i ->
                    val c=distinct[i]
                    Target(keys[index],c.copy(node=Node.obtain(c.node)),positions[i])
                }
                targets=next
                old.forEach { it.candidate.node.recycle() }
                windowId=newWindow
                generation++; drawn=-1L
                if(targets.isEmpty()) { feedback("No exposed clickable controls"); return stop("no targets") }
                val view=overlay ?: attachOverlay()
                view.setLabels(targets.map { it.key to RectF(it.chip) },generation)
                Log.i(TAG,"LABELS count="+targets.size+" omitted="+(result.nodes.size-targets.size)+" window="+windowId)
                if(service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    targets.forEach { Log.i(TAG,"LABEL "+it.key+" class="+SmartSendObserver.safeClass(it.candidate.node)+
                        " id="+SmartSendObserver.safeId(it.candidate.node)) }
                }
            } finally { r.recycle() }
        } catch(e:RuntimeException) { stop("scan/overlay error "+e.javaClass.simpleName) }
        finally { scanned?.nodes?.forEach { it.node.recycle() } }
    }
    private fun attachOverlay():LabelsView {
        val manager=wm ?: error("Window manager unavailable")
        val view=LabelsView()
        val lp=WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity=Gravity.TOP or Gravity.LEFT; title="TypeFocus X-Ray" }
        manager.addView(view,lp)
        overlay=view
        return view
    }
    private inner class LabelsView:View(service) {
        private var labels=emptyList<Pair<Char,RectF>>()
        private var version=-1L
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; isFocusable=false }
        fun setLabels(next:List<Pair<Char,RectF>>,v:Long) { labels=next; version=v; invalidate() }
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val xy=IntArray(2); getLocationOnScreen(xy)
            for((key,screen) in labels) {
                val rect=RectF(screen).apply { offset(-xy[0].toFloat(),-xy[1].toFloat()) }
                paint.style=Paint.Style.FILL; paint.color=Color.rgb(28,22,18)
                canvas.drawRoundRect(rect,dp(5f),dp(5f),paint)
                rect.inset(dp(1f),dp(1f))
                paint.color=Color.rgb(255,187,145)
                canvas.drawRoundRect(rect,dp(4f),dp(4f),paint)
                paint.color=Color.rgb(28,22,18); paint.typeface=Typeface.DEFAULT_BOLD
                paint.textSize=dp(15f); paint.textAlign=Paint.Align.CENTER
                canvas.drawText(key.toString(),rect.centerX(),rect.centerY()-(paint.ascent()+paint.descent())/2,paint)
            }
            if(active && labels.isNotEmpty() && version==generation) drawn=version
        }
    }
    fun key(e:KeyEvent):Boolean {
        if(!active) return false
        if(e.keyCode==KeyEvent.KEYCODE_BACK || e.keyCode==KeyEvent.KEYCODE_ESCAPE) { stop("dismissed"); return true }
        if(e.keyCode==KeyEvent.KEYCODE_ENTER || e.keyCode==KeyEvent.KEYCODE_NUMPAD_ENTER) { stop("typing resumed"); return true }
        if(e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) return false
        // While visible, never leak an unassigned letter into a focused message.
        if(!e.hasNoModifiers() || drawn!=generation) return true
        val letter=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
        val hit=targets.firstOrNull { it.key==letter } ?: return true
        renew()
        try {
            val r=root() ?: run { stop("window unavailable"); return true }
            try {
                val c=hit.candidate; val n=c.node
                if(r.packageName?.toString()!=origin || r.windowId!=windowId || origin in excluded ||
                    !n.refresh() || !sameWindow(n,r) || !clickable(n) || protected(n) ||
                    bounds(n)!=c.bounds || fingerprint(n)!=c.stamp) {
                    Log.i(TAG,"CLICK BLOCK stale target "+letter)
                    invalidate(120L); return true
                }
                // Invalidate BEFORE the click; no queued second action or touch fallback.
                invalidate(180L)
                val accepted=n.performAction(Node.ACTION_CLICK)
                Log.i(TAG,"CLICK "+letter+" accepted="+accepted)
                if(c.stamp.editable && accepted) stop("editor selected")
                else if(!accepted) feedback("Control rejected native click")
            } finally { r.recycle() }
        } catch(ex:RuntimeException) { stop("click error "+ex.javaClass.simpleName) }
        return true
    }
}
