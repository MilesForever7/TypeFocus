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
import android.hardware.display.DisplayManager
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
        private const val RETRY_MS=550L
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
    private var extended=false
    private var emptyNotified=false
    private var theme="auto"
    private data class Continuation(val action:String,val before:Set<String>,val until:Long,var shown:Boolean=false,var waited:Boolean=false)
    private var continuation:Continuation?=null
    private var retryUsed=false
    private var dirtySince=0L
    private var geometry:Geometry?=null
    private var displayRegistered=false
    private val displays get()=service.getSystemService(DisplayManager::class.java)
    private val displayListener=object:DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId:Int) {}
        override fun onDisplayRemoved(displayId:Int) { if(displayId==0) stop("display removed") }
        override fun onDisplayChanged(displayId:Int) { if(displayId==0) geometryChanged() }
    }
    private data class Geometry(val root:Rect,val display:Rect,val viewport:Rect,val density:Float,val rotation:Int)
    private val refresh=Runnable { if(active) rebuild() }
    private val timeout=Runnable { stop(if(continuation!=null) "flow timeout" else "idle timeout") }
    private data class Fingerprint(val clazz:String,val id:String,val description:Int,val content:Int,val editable:Boolean)
    private data class Candidate(val node:Node,val bounds:Rect,val visible:Rect,val depth:Int,val stamp:Fingerprint,
        val index:Int,val ancestors:List<Int>,val parentIndex:Int,val named:Boolean,
        val context:XRayContext.Item,val anchors:MutableList<Rect> = mutableListOf(),val menuRole:String?=null)
    private data class Target(val key:Char,val candidate:Candidate,val chip:RectF)
    private data class Scan(val nodes:List<Candidate>,val complete:Boolean,val protected:Boolean,val visited:Int,val longOnly:Int,val disabled:Int)

    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    private fun geometry(r:Node):Geometry {
        val manager=wm ?: error("Window manager unavailable")
        val screen=Rect(manager.maximumWindowMetrics.bounds)
        val view=overlay
        val viewport=if(view!=null && view.width>0 && view.height>0) {
            val xy=IntArray(2); view.getLocationOnScreen(xy)
            Rect(xy[0],xy[1],xy[0]+view.width,xy[1]+view.height)
        } else Rect(screen)
        return Geometry(bounds(r),screen,viewport,density,manager.defaultDisplay.rotation)
    }
    fun geometryChanged() { if(active) invalidate(100L,true) }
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

    fun start(blocked:Set<String>,labelTheme:String) {
        if(active) return
        try {
            val r=root() ?: return feedback("No supported active app window")
            try {
                val pkg=r.packageName?.toString().orEmpty()
                if(pkg in blocked) return feedback("X-Ray unavailable in excluded app")
                origin=pkg; windowId=r.windowId; excluded=blocked.toSet()
            } finally { r.recycle() }
            active=true
            continuation=null
            extended=false; emptyNotified=false; theme=labelTheme; retryUsed=false; dirtySince=0L
            events(true)
            displays?.let { it.registerDisplayListener(displayListener,main); displayRegistered=true }
            renew()
            rebuild()
        } catch(e:RuntimeException) { stop("start error "+e.javaClass.simpleName) }
    }
    fun startContinuation(pkg:String,action:String,before:Set<String>,blocked:Set<String>,labelTheme:String) {
        if(active || pkg in blocked || !PersonalFlowPolicy.supports(action))return
        try {
            val r=root() ?: return
            try {
                if(r.packageName?.toString()!=pkg)return
                origin=pkg; windowId=r.windowId; excluded=blocked.toSet()
            } finally { r.recycle() }
            active=true; extended=false; emptyNotified=false; theme=labelTheme; retryUsed=false; dirtySince=0L
            continuation=Continuation(action,before,SystemClock.uptimeMillis()+PersonalFlowPolicy.WINDOW_MS)
            events(true)
            displays?.let { it.registerDisplayListener(displayListener,main); displayRegistered=true }
            main.postDelayed(timeout,PersonalFlowPolicy.WINDOW_MS)
            invalidate(160L)
            Log.i(TAG,"FLOW start "+action)
        } catch(e:RuntimeException) { stop("flow start error "+e.javaClass.simpleName) }
    }
    fun stop(reason:String) {
        if(!active) return
        active=false
        continuation=null
        if(displayRegistered) { try { displays?.unregisterDisplayListener(displayListener) } catch(_:RuntimeException) {} }
        displayRegistered=false; geometry=null; dirtySince=0L; retryUsed=false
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
    private fun renew() { if(continuation!=null)return; main.removeCallbacks(timeout); main.postDelayed(timeout,IDLE_MS) }
    private fun invalidate(delay:Long,hide:Boolean=true) {
        if(!active) return
        val now=SystemClock.uptimeMillis()
        if(dirtySince==0L) dirtySince=now
        generation++; drawn=-1L
        if(hide) overlay?.setLabels(emptyList(),generation)
        main.removeCallbacks(refresh)
        // Coalesce event bursts without allowing continuous content updates to starve refresh.
        main.postDelayed(refresh,minOf(delay,(dirtySince+350L-now).coerceAtLeast(0L)))
    }
    fun onEvent(e:AccessibilityEvent) {
        if(!active) return
        if(locked) { stop("locked"); return }
        // Our own non-interactive overlay never participates in target discovery.
        if(e.packageName?.toString()==service.packageName && origin!=service.packageName) return
        when(e.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                invalidate(140L)
            AccessibilityEvent.TYPE_VIEW_SCROLLED,AccessibilityEvent.TYPE_VIEW_CLICKED ->
                if(e.windowId==windowId) invalidate(100L)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,AccessibilityEvent.TYPE_VIEW_FOCUSED ->
                if(e.windowId==windowId) invalidate(100L,false)
        }
    }

    private data class Entry(val node:Node,val depth:Int,val ancestors:List<Int>,val parentIndex:Int,
        val path:List<XRayContext.Part>)
    private fun scan(r:Node,clip:Rect):Scan {
        val queue=ArrayDeque<Entry>()
        val kept=ArrayList<Candidate>()
        val deadline=SystemClock.uptimeMillis()+(if(retryUsed) RETRY_MS else SCAN_MS)
        var visited=0; var longOnly=0; var disabled=0; var complete=true; var sensitive=false
        queue.add(Entry(Node.obtain(r),0,emptyList(),-1,emptyList()))
        try {
            while(queue.isNotEmpty()) {
                if(visited>=MAX_NODES || SystemClock.uptimeMillis()>=deadline) { complete=false; break }
                val (n,depth,ancestors,parentIndex,parentPath)=queue.removeFirst()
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
                    val isTarget=inView && clickable(n)
                    val clazz=n.className?.toString().orEmpty()
                    val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
                    val collection=n.collectionInfo!=null || clazz.endsWith("RecyclerView") ||
                        clazz.endsWith("ListView") || clazz.endsWith("GridView")
                    val path=parentPath+XRayContext.Part(visited,id,clazz,collection,box(if(inView) visible else raw))
                    val named=!n.contentDescription.isNullOrBlank() || (!editable(n) && !n.text.isNullOrBlank())
                    if(isTarget) {
                        val edit=editable(n)
                        val functional=XRayContext.functional(id,if(edit) "" else n.contentDescription?.toString().orEmpty(),clazz,edit)
                        val context=XRayContext.Item(visited,path,edit,functional)
                        val menuRole=continuation?.let { flow ->
                            if(edit)null else PersonalFlowPolicy.role(flow.action,id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
                        }
                        kept.add(Candidate(Node.obtain(n),raw,visible,depth,fingerprint(n),visited,ancestors,parentIndex,named,context,menuRole=menuRole))
                    }
                    // Visible noninteractive descendants may anchor a large click row visually.
                    // They are never substitute action targets.
                    // Menu tile labels may be non-clickable children of a compact native target.
                    if(inView && !isTarget && !editable(n) && ancestors.isNotEmpty() && continuation!=null) {
                        val role=PersonalFlowPolicy.role(continuation!!.action,id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
                        if(role!=null) {
                            val index=kept.indexOfLast { it.index==ancestors.last() }
                            if(index>=0) {
                                val parent=kept[index]
                                if(parent.visible.contains(visible) && parent.visible.width()<=dp(180f) && parent.visible.height()<=dp(120f) &&
                                    depth-parent.depth<=3 && !PersonalCatalog.riskyControl(parent.stamp.id,parent.node.contentDescription?.toString().orEmpty()))
                                    kept[index]=parent.copy(menuRole=if(parent.menuRole==null || parent.menuRole==role) role else "!ambiguous")
                            }
                        }
                    }
                    if(inView && !isTarget && !editable(n) && n.childCount==0 && ancestors.isNotEmpty()) {
                        val clazz=n.className?.toString().orEmpty()
                        if((clazz.endsWith("ImageView") || clazz.endsWith("TextView") && named) &&
                            visible.width()>=dp(12f) && visible.height()>=dp(12f)) {
                            val parent=kept.lastOrNull { it.index==ancestors.last() }
                            if(parent!=null && parent.anchors.size<12 && parent.visible.contains(visible))
                                parent.anchors.add(Rect(visible))
                        }
                    }
                    val childAncestors=if(isTarget) ancestors+visited else ancestors
                    for(i in 0 until n.childCount) {
                        if(visited+queue.size>=MAX_NODES || SystemClock.uptimeMillis()>=deadline) { complete=false; break }
                        val child=n.getChild(i) ?: continue
                        queue.add(Entry(child,depth+1,childAncestors,visited,path))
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
        if(a.index !in b.ancestors && b.index !in a.ancestors) return false
        val overlap=Rect(a.visible)
        if(!overlap.intersect(b.visible)) return false
        val aa=area(a.visible); val bb=area(b.visible)
        return minOf(aa,bb)>0 && area(overlap)*100>=maxOf(aa,bb)*85
    }
    private fun role(c:Candidate):Int {
        if(c.context.functional) return 0
        val clazz=c.stamp.clazz.substringAfterLast('.')
        return 1+XRayPrecision.priority(clazz,c.stamp.editable,c.named,
            c.visible.width()/density,c.visible.height()/density)
    }
    private fun sameMeaning(a:Candidate,b:Candidate):Boolean {
        val x=a.stamp; val y=b.stamp
        return (x.description!=0 && (x.description==y.description || x.description==y.content)) ||
            (x.content!=0 && (x.content==y.content || x.content==y.description))
    }
    private fun redundant(c:Candidate,all:List<Candidate>):Boolean {
        if(c.stamp.editable) return false
        val clazz=c.stamp.clazz
        val container=clazz.endsWith("Layout") || clazz.endsWith("ViewGroup") || clazz=="android.view.View"
        val descendants=all.filter { c.index in it.ancestors && c.visible.contains(it.visible) }
        if(container && !c.named && descendants.any { it.stamp.editable }) return true
        if(extended) return false
        // Only suppress a wrapper when there is concrete hierarchy and semantic evidence.
        // Distinct sibling actions remain available in Extended even if visually similar.
        if(container && descendants.any { sameMeaning(c,it) && area(it.visible)*100>=area(c.visible)*45 }) return true
        if(container && !c.named && descendants.size==1 && area(descendants[0].visible)*100>=area(c.visible)*55) return true
        if(c.parentIndex>=0 && all.any { other ->
            other.index!=c.index && other.parentIndex==c.parentIndex && sameMeaning(c,other) &&
                role(other)<role(c) && XRayPrecision.near(box(c.visible),box(other.visible),dp(18f))
        }) return true
        return false
    }
    private fun anchor(c:Candidate):Rect {
        val b=c.visible
        val useful=c.anchors.filter { area(it)*100<area(b)*80 }.distinct().sortedByDescending { area(it) }
        val largest=useful.firstOrNull()
        if(largest!=null && useful.drop(1).none { area(it)*2>=area(largest) && !Rect.intersects(it,largest) })
            return largest
        // Accessibility often exposes a padded hit box rather than actual icon pixels.
        // Infer a centred glyph only for icon-like controls; never infer a click position.
        val clazz=c.stamp.clazz.substringAfterLast('.')
        val iconLike=clazz=="ImageButton" || clazz=="ImageView" ||
            (clazz=="Button" && c.stamp.content==0 && c.named)
        if(iconLike && b.height()<=dp(100f) && b.width()<=dp(150f)) {
            val half=minOf(dp(13f),b.width()/2f,b.height()/2f)
            val x=b.exactCenterX(); val y=b.exactCenterY()
            return Rect((x-half).toInt(),(y-half).toInt(),(x+half).toInt(),(y+half).toInt())
        }
        return b
    }
    private fun box(r:Rect)=XRayBox(r.left.toFloat(),r.top.toFloat(),r.right.toFloat(),r.bottom.toFloat())
    private fun box(r:RectF)=XRayBox(r.left,r.top,r.right,r.bottom)
    private fun chip(c:Candidate,placed:List<RectF>,clip:Rect,obstacles:List<XRayBox>):RectF? {
        val p=XRayPlacement.precise(box(anchor(c)),box(c.visible),box(clip),obstacles,placed.map { box(it) },density) ?: return null
        return RectF(p.left,p.top,p.right,p.bottom)
    }
    private fun rebuild() {
        if(!active) return
        dirtySince=0L
        var scanned:Scan?=null
        try {
            val r=root() ?: return stop("active window unavailable")
            try {
                if(r.packageName?.toString()!=origin || origin in excluded) return stop("app changed")
                val newWindow=r.windowId
                val sameSurface=newWindow==windowId
                val geo=geometry(r)
                val clip=Rect(geo.root)
                if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport)) return stop("empty viewport")
                val result=scan(r,clip); scanned=result
                Log.i(TAG,"SCAN window="+newWindow+" visited="+result.visited+" clickable="+result.nodes.size+
                    " longOnly="+result.longOnly+" disabled="+result.disabled+" complete="+result.complete)
                if(result.protected) { feedback("X-Ray paused on protected input"); return stop("protected input") }
                if(!result.complete) {
                    if(!retryUsed) {
                        retryUsed=true
                        Log.i(TAG,"RETRY dense screen after settle")
                        invalidate(200L)
                        return
                    }
                    feedback("Screen scan incomplete"); return stop("scan budget")
                }
                retryUsed=false
                val flow=continuation
                if(flow!=null && SystemClock.uptimeMillis()>=flow.until)return stop("flow timeout")
                val contextual=if(extended || flow!=null) emptyMap<Int,String>() else XRayContext.hidden(result.nodes.map { it.context },density)
                val eligible=if(flow==null)result.nodes.filterNot { it.index in contextual || redundant(it,result.nodes) } else {
                    val menu=result.nodes.filter { it.menuRole!=null && it.menuRole!="!ambiguous" && !it.stamp.editable &&
                        it.visible.width()<=dp(180f) && it.visible.height()<=dp(120f) }
                    val roles=PersonalFlowPolicy.newRoles(menu.mapNotNull { it.menuRole },flow.before)
                    val candidates=menu.filter { it.menuRole in roles }
                    // Require a coherent group of at least two new choices with a shared container.
                    val common=candidates.firstOrNull()?.context?.path?.map { it.index }?.filter { idx ->
                        candidates.all { c -> c.context.path.any { it.index==idx } }
                    }.orEmpty()
                    val group=candidates.size>=2 && common.size>=2
                    if(!group) {
                        if(!flow.shown && SystemClock.uptimeMillis()<flow.until-8_800L) {
                            if(!flow.waited) { flow.waited=true; invalidate(380L); return }
                        }
                        return stop("flow menu not confirmed")
                    }
                    candidates
                }
                val sorted=eligible.sortedWith(compareBy<Candidate>(
                    { role(it) },{ it.visible.top },{ it.visible.left },{-it.depth},{area(it.visible)}))
                val capacity=XRayPolicy.CAPACITY
                if(contextual.isNotEmpty()) Log.i(TAG,"CONTEXT omitted="+contextual.size+" groups="+
                    contextual.values.groupingBy { it }.eachCount())
                val distinct=ArrayList<Candidate>()
                val positions=ArrayList<RectF>()
                val obstacles=eligible.map { anchor(it) }.filter { it.width()<=dp(140f) && it.height()<=dp(110f) }.map { box(it) }
                for(c in sorted) {
                    if(distinct.size==capacity) break
                    if(distinct.any { duplicate(c,it) }) continue
                    val p=chip(c,positions,clip,obstacles) ?: continue
                    distinct.add(c); positions.add(p)
                }
                // Reading order for newly assigned keys, while retaining unchanged labels.
                val ordered=if(flow==null)distinct.indices.sortedWith(compareBy<Int>({distinct[it].visible.top},{distinct[it].visible.left}))
                    else distinct.indices.sortedWith(compareBy<Int>({(distinct[it].visible.exactCenterY()/dp(24f)).toInt()},{distinct[it].visible.left}))
                val old=targets
                val prior=ordered.map { i ->
                    val c=distinct[i]
                    val exact=if(sameSurface) old.firstOrNull { it.candidate.node==c.node && it.candidate.stamp==c.stamp } else null
                    // Across windows retain a key only for a unique resource/semantic
                    // identity at the same visual location. Never reuse its old action node.
                    val persistent=if(c.stamp.id.isNotBlank() &&
                        eligible.count { it.stamp==c.stamp }==1)
                        old.filter { it.candidate.stamp==c.stamp &&
                            XRayPrecision.near(box(it.candidate.visible),box(c.visible),dp(8f)) &&
                            kotlin.math.abs(it.candidate.visible.exactCenterX()-c.visible.exactCenterX())<=dp(8f) &&
                            kotlin.math.abs(it.candidate.visible.exactCenterY()-c.visible.exactCenterY())<=dp(8f) }.singleOrNull()
                    else null
                    (exact ?: persistent)?.key
                }
                val keys=if(flow==null)XRayPolicy.keys(prior) else ordered.indices.map { ('A'.code+it).toChar() }
                if(flow!=null) {
                    if(ordered.size<2)return stop("flow insufficient placed choices")
                    if(flow.shown && (old.size!=ordered.size || ordered.indices.any { i ->
                        val c=distinct[ordered[i]]
                        val previous=old[i].candidate
                        previous.menuRole!=c.menuRole || previous.stamp!=c.stamp || previous.bounds!=c.bounds ||
                            previous.node!=c.node
                    }))return stop("flow menu changed")
                    flow.shown=true
                }
                val next=ordered.mapIndexed { index,i ->
                    val c=distinct[i]
                    Target(keys[index],c.copy(node=Node.obtain(c.node)),positions[i])
                }
                targets=next
                old.forEach { it.candidate.node.recycle() }
                windowId=newWindow
                geometry=geo
                generation++; drawn=-1L
                if(targets.isEmpty()) {
                    if(extended) { feedback("No exposed clickable controls"); return stop("no targets") }
                    overlay?.setLabels(emptyList(),generation)
                    if(!emptyNotified) { feedback("No essential controls. Tab for Extended"); emptyNotified=true }
                    return
                }
                emptyNotified=false
                val view=overlay ?: attachOverlay()
                view.setLabels(targets.map { it.key to RectF(it.chip) },generation)
                Log.i(TAG,"LABELS count="+targets.size+" omitted="+(result.nodes.size-targets.size)+" mode="+(if(flow!=null) "continuation" else if(extended) "extended" else "essential")+" redundant="+
                    (result.nodes.size-eligible.size)+" window="+windowId+" viewport="+geo.viewport.width()+"x"+geo.viewport.height())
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
        view.addOnLayoutChangeListener { _,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom ->
            if(left!=oldLeft || top!=oldTop || right!=oldRight || bottom!=oldBottom) geometryChanged()
        }
        return view
    }
    private inner class LabelsView:View(service) {
        private var labels=emptyList<Pair<Char,RectF>>()
        private var version=-1L
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; isFocusable=false }
        private var rendered=false
        fun setLabels(next:List<Pair<Char,RectF>>,v:Long) {
            val unchanged=labels==next && rendered && isAttachedToWindow
            labels=next; version=v
            if(unchanged) {
                if(active && next.isNotEmpty() && v==generation) drawn=v
            } else { rendered=false; invalidate() }
        }
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val xy=IntArray(2); getLocationOnScreen(xy)
            for((key,screen) in labels) {
                val rect=RectF(screen).apply { offset(-xy[0].toFloat(),-xy[1].toFloat()) }
                val dark=service.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK==android.content.res.Configuration.UI_MODE_NIGHT_YES
                val lightChip=theme!="auto" || dark
                val app=if(theme=="app") PersonalSettings.profile(service.getSharedPreferences(FocusService.PREFS,0),origin) else null
                val fill=if(app!=null) Color.parseColor(app.bg) else when(theme) {
                    "peach" -> Color.rgb(255,187,145)
                    "mono" -> Color.rgb(225,228,232)
                    else -> if(dark) Color.rgb(225,228,232) else Color.rgb(43,47,52)
                }
                val ink=if(app!=null) Color.parseColor(app.fg) else if(theme=="app") {
                    if(dark) Color.rgb(24,27,31) else Color.WHITE
                } else if(lightChip) Color.rgb(24,27,31) else Color.WHITE
                val border=if(app!=null) Color.parseColor(app.accent) else ink
                // Opposite-tone outer border preserves contrast over mixed photos.
                paint.style=Paint.Style.FILL; paint.color=border
                canvas.drawRoundRect(rect,dp(3f),dp(3f),paint)
                rect.inset(dp(0.8f),dp(0.8f))
                paint.color=fill
                canvas.drawRoundRect(rect,dp(2.5f),dp(2.5f),paint)
                paint.color=ink; paint.typeface=Typeface.DEFAULT_BOLD
                paint.textSize=minOf(dp(11f),rect.height()*0.78f); paint.textAlign=Paint.Align.CENTER
                canvas.drawText(key.toString(),rect.centerX(),rect.centerY()-(paint.ascent()+paint.descent())/2,paint)
            }
            rendered=true
            if(active && labels.isNotEmpty() && version==generation) drawn=version
        }
    }
    fun key(e:KeyEvent):Boolean {
        if(!active) return false
        val flow=continuation
        if(flow!=null) {
            if(SystemClock.uptimeMillis()>=flow.until) { stop("flow timeout");return false }
            if(!e.hasNoModifiers() || e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
                drawn!=generation) { stop("flow dismissed by key");return false }
            val letter=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
            val hit=targets.firstOrNull { it.key==letter } ?: run { stop("flow unassigned key");return false }
            try {
                val r=root() ?: run { stop("flow window unavailable");return false }
                try {
                    if(r.packageName?.toString()!=origin || r.windowId!=windowId || origin in excluded || geometry(r)!=geometry ||
                        targets.any { t ->
                            val n=t.candidate.node
                            !n.refresh() || !sameWindow(n,r) || !clickable(n) || protected(n) ||
                                bounds(n)!=t.candidate.bounds || fingerprint(n)!=t.candidate.stamp
                        }) { stop("flow stale menu");return false }
                    // Re-scan on selection: parent semantics can originate from a child,
                    // so a parent fingerprint alone is insufficient to prove menu identity.
                    val geo=geometry(r)
                    val clip=Rect(geo.root)
                    if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport)) { stop("flow empty viewport");return false }
                    val fresh=scan(r,clip)
                    try {
                        if(!fresh.complete || fresh.protected || targets.any { target ->
                            val c=target.candidate
                            fresh.nodes.count { it.menuRole==c.menuRole }!=1 ||
                                fresh.nodes.none { it.node==c.node && it.menuRole==c.menuRole && it.stamp==c.stamp && it.bounds==c.bounds }
                        }) { stop("flow menu no longer confirmed");return false }
                        val node=Node.obtain(hit.candidate.node)
                        try {
                            stop("flow selection")
                            val accepted=try { node.performAction(Node.ACTION_CLICK) } catch(_:RuntimeException) { false }
                            Log.i(TAG,"FLOW CLICK "+letter+" accepted="+accepted)
                            if(!accepted)feedback("Control rejected native click")
                        } finally { node.recycle() }
                        return true
                    } finally { fresh.nodes.forEach { it.node.recycle() } }
                } finally { r.recycle() }
            } catch(_:RuntimeException) { stop("flow click error");return false }
        }
        // Preserve the physical symbol layer even when manual X-Ray is visible.
        if(e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && !e.hasNoModifiers()) {
            stop("modified letter"); return false
        }
        if(e.keyCode==KeyEvent.KEYCODE_TAB && e.hasNoModifiers()) {
            extended=!extended
            emptyNotified=false
            renew()
            Log.i(TAG,"MODE "+(if(extended) "extended" else "essential"))
            invalidate(0L)
            return true
        }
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
                if(geometry(r)!=geometry) { invalidate(100L); return true }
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
