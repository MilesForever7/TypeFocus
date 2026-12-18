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

/** Explicit keyboard-controlled session. Native actions plus the optional validated Instagram Story gesture. */
@Suppress("DEPRECATION")
internal class XRayController(
    private val service:AccessibilityService,
    private val events:(Boolean)->Unit,
    private val haptic:()->Unit={}
) {
    companion object {
        private const val TAG="TypeFocusXRay"
        private const val MAX_NODES=700
        private const val SCAN_MS=300L
        private const val RETRY_MS=550L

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
    private data class Continuation(val action:String,val before:Set<String>,val discoveryUntil:Long,var visibleUntil:Long=0L,var shown:Boolean=false,var attempts:Int=0,var firstFrameAt:Long=0L)
    private var startedAt=0L
    private var firstDraw=false
    private var reference=false
    private var allowReassign=true
    private val retired = mutableSetOf<Char>()
    private var sheetSnapshot = emptyList<Pair<String?, Rect>>()
    private var sheetSince = 0L
    private var manualScrollUntil = 0L
    private var moving = false
    private var sheetOnly = false
    private var slowRetry = false
    private fun movable() = PersonalFlowPolicy.remappable(continuation?.action)
    private fun settle() {
        moving=true
        manualScrollUntil=SystemClock.uptimeMillis()+32L
        invalidate(32L)
    }
    private val fadeOut = Runnable {
        if (active && continuation == null) overlay?.animate()?.alpha(0.12f)?.setDuration(145L)?.start()
    }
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
    private var timeout=Runnable {}
    private var epoch=0L
    private var timerEnd=0L
    private var lastHealth=""
    private var gaps=0
    private var sampled=false
    private var inspected=false
    private var lastAssignment=""
    private fun arm(ms:Long) {
        main.removeCallbacks(timeout)
        val token=++epoch
        timerEnd=SystemClock.uptimeMillis()+ms
        timeout=Runnable {
            if(Delivery.timerApplies(active,token,epoch)) {
                if(continuation!=null && !firstDraw && prefs.getBoolean("tf_feedback",true))
                    feedback(if(continuation?.action=="stories")"Instagram did not expose a Story row" else "No safe choices found")
                stop(if(continuation!=null)"flow timeout" else "idle timeout")
            }
        }
        main.postAtTime(timeout,timerEnd)
        BlackBox.add("timer "+ms)
    }
    private fun launchMonitor() {
        storyChecks=0;teaching=0; learned="";lostAt=0;transitioning=false;directKeys=emptySet()
        moving=false
        sheetOnly=false
        slowRetry=false
        retired.clear()
        sheetSnapshot = emptyList()
        sheetSince = 0L
        manualScrollUntil = 0L
        gaps=0; sampled=false; inspected=false; lastHealth=""; lastAssignment=""
        main.removeCallbacks(watch)
        main.postDelayed(watch,250)
    }
    private val watch=object:Runnable {
        override fun run() {
            if(!active)return
            val now=SystemClock.uptimeMillis()
            val state=when {
                reference -> "reference"
                !firstDraw -> "waiting for draw"
                drawn!=generation -> "refreshing"
                targets.isEmpty() || overlay?.healthy(targets.size)!=true -> "view unavailable"
                else -> "drawn and attached"
            }
            if(state!=lastHealth) {
                BlackBox.add("sample $state remaining="+if(timerEnd==Long.MAX_VALUE)"until exit" else (timerEnd-now).toString())
                lastHealth=state
            }
            if(state=="drawn and attached")sampled=true
            if(firstDraw && !reference && state!="drawn and attached")gaps++
            if(locked) {stop("locked");return}
            if(timerEnd!=Long.MAX_VALUE && now>timerEnd+500)BlackBox.flag("timer overdue")
            main.postDelayed(this,if(firstDraw)750L else 250L)
        }
    }
    private data class Fingerprint(val clazz:String,val id:String,val description:Int,val content:Int,val editable:Boolean)
    private data class Candidate(val node:Node,val bounds:Rect,val visible:Rect,val depth:Int,val stamp:Fingerprint,
        val index:Int,val ancestors:List<Int>,val parentIndex:Int,val named:Boolean,
        val context:XRayContext.Item,val anchors:MutableList<Rect> = mutableListOf(),val menuRole:String?=null,
        var rowIdentity:Int=0)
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
    fun geometryChanged() { if(active) {
        if(movable()) settle() else if(continuation?.visibleUntil?.let { it>0 }==true)stop("flow geometry changed") else invalidate(16L,true)
    } }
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
        (n.isClickable && action(n,Node.ACTION_CLICK) ||
            n.packageName?.toString()=="com.instagram.android" && prefs.getBoolean("story_tap",false) &&
            n.viewIdResourceName.orEmpty().endsWith("/outer_container") && n.className.toString().endsWith("LinearLayout"))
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
                BlackBox.begin(pkg,"manual")
                origin=pkg; windowId=r.windowId; excluded=blocked.toSet()
            } finally { r.recycle() }
            active=true
            launchMonitor(); startedAt=SystemClock.uptimeMillis(); firstDraw=false; reference=false; allowReassign=true
            continuation=null
            if(origin=="com.instagram.android" && android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
            if(origin!=service.packageName && origin!="com.phonepe.app" &&
                prefs.getLong("teach_next",0L)-System.currentTimeMillis() in 1L..60000L &&
                prefs.getBoolean(PersonalSettings.ENABLED,false)) {
                prefs.edit().remove("teach_next").apply()
                teaching=1
            }
            extended=false; emptyNotified=false; theme=labelTheme; retryUsed=false; dirtySince=0L
            events(true)
            displays?.let { it.registerDisplayListener(displayListener,main); displayRegistered=true }
            renew()
            rebuild()
        } catch(e:RuntimeException) { stop("start error "+e.javaClass.simpleName) }
    }
    fun startContinuation(pkg:String,action:String,before:Set<String>,blocked:Set<String>,labelTheme:String,trigger:String=action) {
        if (active || pkg in blocked || (!PersonalFlowPolicy.supports(action) && action!="choosePlay")) return
        try {
            val r=root() ?: return
            try {
                if(r.packageName?.toString()!=pkg)return
                origin=pkg; windowId=r.windowId; excluded=blocked.toSet()
            } finally { r.recycle() }
            active=true; extended=false; emptyNotified=false; theme=labelTheme; retryUsed=false; dirtySince=0L
            launchMonitor(); startedAt=SystemClock.uptimeMillis(); firstDraw=false; reference=false; allowReassign=true
            if(action=="stories" && android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
            val discovery=if(pkg=="com.whatsapp" && action=="attach") 2500L else PersonalFlowPolicy.DISCOVERY_MS
            initiator=trigger
            continuation=Continuation(action,before,startedAt+discovery)
            events(true)
            displays?.let { it.registerDisplayListener(displayListener,main); displayRegistered=true }
            arm(discovery)
            invalidate(0L)
            Log.i(TAG,"FLOW start "+action)
        } catch(e:RuntimeException) { stop("flow start error "+e.javaClass.simpleName) }
    }
    fun stop(reason:String) {
        if(!active) return
        teaching=0;fav=null;picked="";scope=""
        main.removeCallbacks(fadeOut)
        main.removeCallbacks(watch); epoch++
        BlackBox.metric(origin,"sessions")
        if(!firstDraw)BlackBox.metric(origin,"noDraw")
        val safeReason=reason.substringBefore(" code=")
        val outcome=Delivery.outcome(safeReason,firstDraw,sampled,drawn==generation,
            overlay?.healthy(targets.size)==true,gaps)
        BlackBox.add("stop $safeReason outcome=$outcome sampled=$sampled gaps=$gaps")
        if(outcome=="NO_DRAW" || outcome=="TIMEOUT_UNVERIFIED" ||
            (outcome=="ENDED" && safeReason !in setOf("editor selected","interrupted","typing resumed")))
            BlackBox.flag("unverified exit")
        active=false
        continuation=null; reference=false; allowReassign=true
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
    private fun renew(resetAlpha:Boolean=true) {
        if (continuation != null) return
        val prefs = service.getSharedPreferences(FocusService.PREFS,0)
        val seconds = if(teaching!=0 || reference) 30L else prefs.getString("manual_idle_seconds","8")?.toLongOrNull()?.coerceIn(5L,15L) ?: 8L
        main.removeCallbacks(fadeOut)
        if (resetAlpha) {
            overlay?.animate()?.cancel()
            overlay?.alpha = 1f
        }
        arm(seconds * 1000L)
        main.postAtTime(fadeOut, timerEnd - 150L)
    }
    private fun invalidate(delay:Long,hide:Boolean=true) {
        if(!active) return
        val now=SystemClock.uptimeMillis()
        if(dirtySince==0L) dirtySince=now
        generation++; drawn=-1L
        if (hide) {
            if (continuation == null || moving) overlay?.pauseLabels(generation)
            else overlay?.setLabels(emptyList(),generation)
        }
        main.removeCallbacks(refresh)
        // Coalesce event bursts without allowing continuous content updates to starve refresh.
        main.postDelayed(refresh,minOf(delay,(dirtySince+100L-now).coerceAtLeast(0L)))
    }
    fun onEvent(e:AccessibilityEvent) {
        if(!active) return
        if(locked) { stop("locked"); return }
        if(e.eventType==AccessibilityEvent.TYPE_VIEW_FOCUSED && e.windowId==windowId) {
            val source=e.source
            if(source!=null)try { if(editable(source))return stop("editor selected") } finally { source.recycle() }
        }
        // Our own non-interactive overlay never participates in target discovery.
        if(e.packageName?.toString()==service.packageName && origin!=service.packageName) return
        when(e.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                invalidate(24L)
            AccessibilityEvent.TYPE_VIEW_SCROLLED,AccessibilityEvent.TYPE_VIEW_CLICKED ->
                if(e.windowId==windowId) {
                    BlackBox.add("interaction type="+e.eventType+" eventOffset="+(e.eventTime-startedAt)+" shown="+continuation?.shown+" drawn="+firstDraw)
                    val flow=continuation
                    if (flow == null && e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                        if(teaching>=2)return stop("teaching list changed")
                        // Wait for motion to stop. The session deadline bounds continuous scroll.
                        manualScrollUntil = SystemClock.uptimeMillis() + 32L
                        allowReassign = true
                        renew(false);invalidate(32L)
                        return
                    }
                    when {
                        movable() && e.eventType==AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                            if (!moving) BlackBox.add("scroll recheck")
                            settle()
                        }
                        flow==null || !flow.shown || transitioning && e.eventTime<=startedAt -> invalidate(16L)
                        else -> stop("flow manual interaction")
                    }
                }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,AccessibilityEvent.TYPE_VIEW_FOCUSED ->
                if(e.windowId==windowId) invalidate(24L,true)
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
                    // Conversation row identity includes descendant semantics, in memory only.
                    if(continuation?.action in setOf("inbox","stories") && !editable(n) && ancestors.isNotEmpty()) {
                        val row=kept.lastOrNull { it.index in ancestors && it.menuRole in setOf("conversation","directCandidate","story") }
                        if(row!=null) {
                            val part=n.contentDescription?.toString().orEmpty()+"|"+n.text?.toString().orEmpty()
                            if(part!="|")row.rowIdentity=31*row.rowIdentity+part.hashCode()
                        }
                    }
                    if(isTarget) {
                        val edit=editable(n)
                        val functional=XRayContext.functional(id,if(edit) "" else n.contentDescription?.toString().orEmpty(),clazz,edit)
                        val context=XRayContext.Item(visited,path,edit,functional)
                        val menuRole=continuation?.let { flow ->
                            if(edit)null
                            else if(flow.action=="stories" && id=="outer_container") "story"
                            else if(flow.action=="inbox") {
                                val row=PersonalFlowPolicy.conversationRow(id)
                                val scope=path.dropLast(1).any { PersonalFlowPolicy.conversationScope(it.id,it.collection) }
                                val blocked=path.any { it.tokens.any { t-> t in setOf("bubble","composer","avatar","call") } ||
                                    "message" in it.tokens && "row" in it.tokens }
                                if((row || scope && !functional && n.childCount>0) && !blocked &&
                                    raw.width()>=clip.width()*0.60f && raw.height() in dp(36f).toInt()..dp(150f).toInt() &&
                                    !PersonalCatalog.riskyControl(id,n.contentDescription?.toString().orEmpty())) "conversation"
                                else if (origin=="com.instagram.android" && !blocked && id.isBlank() &&
                                    clazz=="android.view.View" && raw.width()>=clip.width()*0.90f &&
                                    !PersonalCatalog.riskyControl(id,n.contentDescription?.toString().orEmpty())) "directCandidate"
                                else null
                            } else PersonalFlowPolicy.role(flow.action,id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
                        }
                        kept.add(Candidate(Node.obtain(n),raw,visible,depth,fingerprint(n),visited,ancestors,parentIndex,named,context,menuRole=menuRole,
                            rowIdentity=if(menuRole in setOf("conversation","directCandidate","story") && named) (n.contentDescription?.toString().orEmpty()+"|"+n.text?.toString().orEmpty()).hashCode() else 0))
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
                                if(parent.visible.contains(visible) && parent.visible.height()<=dp(120f) &&
                                    parent.visible.width()<=clip.width() &&
                                    depth-parent.depth<=3 && !PersonalCatalog.riskyControl(parent.stamp.id,parent.node.contentDescription?.toString().orEmpty()))
                                    kept[index]=parent.copy(menuRole=if(parent.menuRole==null || parent.menuRole==role) role else "!ambiguous").also {
                                        if(it.anchors.size<12)it.anchors.add(Rect(visible))
                                    }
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
            if (complete && !sensitive && origin == "com.instagram.android" && continuation?.action == "inbox")
                recognizeDirectRows(kept, clip)
            return Scan(kept,complete,sensitive,visited,longOnly,disabled)
        } catch(e:RuntimeException) {
            kept.forEach { it.node.recycle() }; throw e
        } finally { queue.forEach { it.node.recycle() } }
    }
    // The Direct inbox on the Titan exposes generic rows with a clickable avatar.
    // Require the selected tab, title, several consistent siblings and distinct identities.
    private fun recognizeDirectRows(nodes:MutableList<Candidate>, clip:Rect) {
        if (nodes.none { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected } ||
            nodes.none { it.stamp.id.endsWith("/igds_action_bar_title") }) return
        val rows = nodes.filter { row ->
            val b = row.visible
            row.menuRole == "directCandidate" && row.rowIdentity != 0 &&
                b.width() >= clip.width()*0.9f && b.height() in dp(40f).toInt()..dp(90f).toInt() &&
                nodes.any { child ->
                    val icon = child.visible
                    child.parentIndex == row.index && b.contains(icon) &&
                        icon.centerX() < b.left+b.width()*0.22f &&
                        icon.height() >= b.height()*0.55f && kotlin.math.abs(icon.width()-icon.height()) <= dp(4f)
                }
        }.groupBy { it.parentIndex }.values.singleOrNull { it.size >= 2 } ?: return
        if (rows.distinctBy { it.rowIdentity }.size != rows.size) return
        val ids=rows.map { it.index }.toSet()
        for (i in nodes.indices) if (nodes[i].index in ids)
            nodes[i] = nodes[i].copy(menuRole="directRow")
    }

    private val prefs get()=service.getSharedPreferences(FocusService.PREFS,0)
    private var teaching=0
    private var learned=""
    private var learnKey=' '
    private var directKeys=emptySet<Char>()
    private var storyChecks=0
    private var lostAt=0L
    private var transitioning=false
    private var initiator=""
    fun sameFlow(pkg:String,id:String)=active && origin==pkg && continuation!=null && initiator==id
    private fun safe(c:Candidate):Boolean {
        if(c.stamp.editable || !c.node.isEnabled || !c.node.isVisibleToUser)return false
        val label=c.node.contentDescription?.toString().orEmpty()+" "+c.node.text?.toString().orEmpty()
        return !PersonalCatalog.riskyControl(c.stamp.id,label) &&
            !Regex("\\b(send|submit|confirm|order|checkout|post now|publish|payment|approve|uninstall)\\b")
                .containsMatchIn(PersonalCatalog.norm(c.stamp.id.substringAfterLast('/')+" "+label))
    }
    private fun signature(c:Candidate):String? {
        if(!safe(c))return null
        val desc=c.node.contentDescription?.toString().orEmpty().trim()
        val shortText=c.node.text?.toString().orEmpty().trim()
        if(c.stamp.id.isBlank() && desc.isBlank() && shortText.isBlank())return null
        if(desc.length>100 || shortText.length>80)return null
        return KeyDictionary.token(listOf(origin,c.stamp.clazz,c.stamp.id,desc,shortText)+
            c.context.path.dropLast(1).map { it.id }.filter { it.isNotBlank() }.takeLast(2))
    }
    private fun listRows(nodes:List<Candidate>,clip:Rect):List<Candidate> {
        if(origin=="com.phonepe.app")return emptyList()
        val dm=origin=="com.instagram.android" && nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected }
        val groups=nodes.filter { c ->
            val b=c.visible
            !c.stamp.editable && c.bounds==b && b.width()>=clip.width()*0.72f &&
            b.height() in dp(36f).toInt()..dp(148f).toInt() &&
            when(origin) {
                "com.whatsapp" -> c.stamp.id.endsWith("/contact_row_container") || c.stamp.id.endsWith("/contact_row")
                "com.instagram.android" -> dm && c.stamp.id.isBlank() && nodes.any { child ->
                    child.parentIndex==c.index && b.contains(child.visible) &&
                    child.visible.centerX()<b.left+b.width()*0.23f && child.visible.height()>=b.height()*0.5f
                }
                "com.android.settings" -> !c.stamp.id.contains("search")
                else -> c.context.path.dropLast(1).any { it.collection || PersonalFlowPolicy.conversationScope(it.id,false) }
            }
        }.groupBy { it.parentIndex }.values.filter { it.size>=2 }
        val rows=groups.singleOrNull()?.sortedBy { it.visible.top }.orEmpty()
        return if(rows.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top })rows else emptyList()
    }
    private var headingSurface=""
    private var headingCount=0
    private fun spatial(nodes:List<Candidate>,clip:Rect,blocked:Set<Char>):Map<Int,Char> {
        val rows=listRows(nodes,clip)
        val out=linkedMapOf<Int,Char>()
        val small=nodes.filter { c->c.bounds==c.visible && !c.stamp.editable &&
            c.visible.width() in dp(32f).toInt()..(clip.width()*.55f).toInt() && c.visible.height()>=dp(26f) }
        val lines=small.groupBy { it.parentIndex to (it.visible.centerY()/dp(6f)).toInt() }.values
            .filter { it.size>=2 }.map { it.sortedBy { c->c.visible.left } }
            .filter { it.zipWithNext().all { (a,b)->a.visible.right<=b.visible.left } }
        val grid=lines.groupBy { it.first().parentIndex }.values.singleOrNull { group->
            group.size>=2 && group.all { line->line.all { c->c.visible.height()>=dp(50f) &&
                c.context.path.dropLast(1).any { it.collection } } &&
                line.map { it.visible.left }==group.first().map { it.visible.left } }
        }
        if(rows.isEmpty() && grid!=null) {
            grid.sortedBy { it.first().visible.top }.forEachIndexed { i,line->line.forEachIndexed { j,c->
                Spatial.grid(i,j)?.takeUnless { it in blocked }?.let { out[c.index]=it }
            } }
            return out
        }
        val header=lines.filter { line->line.all { c->
            c.visible.bottom <= (rows.firstOrNull()?.visible?.top ?: clip.centerY()) &&
            (storyTile(c) || c.stamp.id.contains("tab",true) || c.stamp.clazz.endsWith("Tab") ||
                rows.isNotEmpty() && c.visible.width()>=clip.width()/7 && c.visible.height()<=dp(62f)) }
        }.maxByOrNull { it.first().visible.top }.orEmpty()
        header.take(26).forEachIndexed { i,c->if('A'+i !in blocked)out[c.index]='A'+i }
        val surface=rows.firstOrNull()?.let { row->
            origin+"/"+row.node.windowId+"/"+row.stamp.id+"/"+row.context.path.dropLast(1).takeLast(2).joinToString { it.id }
        }.orEmpty()
        if(surface.isNotEmpty() && (headingSurface!=surface || header.isNotEmpty())) {
            headingSurface=surface;headingCount=header.size
        }
        val letters=Spatial.vertical(if(surface.isEmpty())header.size else headingCount,blocked)
        rows.forEachIndexed { i,c-> letters.getOrNull(i)?.let { out[c.index]=it } }
        return out
    }
    private fun screen(nodes:List<Candidate>):String {
        val marker=nodes.map { it.stamp.id.substringAfterLast('/') }.filter {
            it in setOf("contact_row","contact_row_container","entry","conversation_contact","outer_container","direct_inbox_recycler_view")
        }.distinct().sorted()
        return KeyDictionary.token(listOf(origin,if(nodes.any { it.stamp.editable })"editor" else "browse")+
            nodes.filter { it.node.isSelected && it.stamp.id.contains("tab") }.map { it.stamp.id }.sorted()+marker)
    }
    private fun savedHere(nodes:List<Candidate>):Map<Char,String> {
        val prefix="scope/"+origin+"/"+screen(nodes)+"/"
        return KeyDictionary.saved(prefs,origin)+prefs.all.filterKeys { it.startsWith(prefix) }.entries.associate { it.key.last() to it.value.toString() }
    }
    private fun favorite(c:Candidate):String? {
        if(origin!="com.whatsapp" || c.stamp.id.substringAfterLast('/') !in setOf("contact_row","contact_row_container"))return null
        val q=arrayListOf(Node.obtain(c.node))
        try {
            var i=0
            while(i<q.size && i<48) {
                val n=q[i++]
                if(n.isPassword || n.isEditable || !n.isVisibleToUser)continue
                if(n.viewIdResourceName.orEmpty().substringAfterLast('/') in setOf("conversations_row_contact_name","contact_name","conversation_contact_name","contact_row_name")) {
                    val name=n.text?.toString()?.trim().orEmpty()
                    if(name.isNotEmpty())return KeyDictionary.token(listOf(origin,"visible favorite",name))
                }
                for(j in 0 until n.childCount)if(q.size<48)n.getChild(j)?.let { q.add(it) }
            }
        } finally { q.forEach { it.recycle() } }
        return null
    }
    private fun matchesSaved(c:Candidate,value:String)=
        (if(value.endsWith(":favorite"))favorite(c) else signature(c))==value.substringBefore(':')
    private fun dictionary(nodes:List<Candidate>,clip:Rect):Map<Char,Candidate> {
        if(teaching!=0 && active || !KeyDictionary.enabled(prefs,origin) || !prefs.getBoolean(PersonalSettings.ENABLED,false) ||
            origin=="com.phonepe.app")return emptyMap()
        val used=KeyDictionary.blocked(prefs,origin)
        val saved=savedHere(nodes)
        val result=mutableMapOf<Char,Candidate>()
        val tiles=nodes.filter { origin=="com.whatsapp" && PersonalFlowPolicy.attachmentTile(it.stamp.id) }
        val pool=tiles.ifEmpty { nodes }
        if(saved.isNotEmpty()) {
            for((key,value) in saved) if(key !in used)
                pool.singleOrNull { matchesSaved(it,value) }?.let { result[key]=it }
        }
        val unavailable=used+saved.keys
        val rows=listRows(pool,clip)
        val layout=if(tiles.isEmpty())spatial(pool,clip,saved.keys) else emptyMap()
        for(c in pool) {
            val k=layout[c.index] ?: continue
            if(k !in unavailable && safe(c) && c !in result.values && c !in tiles && (c in rows || storyTile(c) || c.visible.bottom<=clip.centerY() && c.stamp.id.contains("tab")))result[k]=c
        }
        for((key,names) in mapOf('G' to setOf("conversation contact"),'S' to setOf("search","search button","search tab"),
            'M' to setOf("more options","overflow button"),'H' to setOf("home","home tab"),
            'B' to setOf("navigate up","back button"),'F' to setOf("attach","attachments","attachment button"))) {
            if(key in unavailable || key in result)continue
            pool.singleOrNull { c -> c !in rows && c !in result.values &&
                (PersonalCatalog.norm(c.stamp.id.substringAfterLast('/')) in names ||
                PersonalCatalog.norm(c.node.contentDescription?.toString().orEmpty()) in names) && safe(c)
            }?.let { result[key]=it }
        }
        return result
    }
    fun direct(pkg:String,key:Char,blocked:Set<String>,style:String):Boolean {
        if(pkg in blocked || pkg=="com.phonepe.app" || !KeyDictionary.enabled(prefs,pkg))return false
        if(key !in 'A'..'Z')return false
        if(active)stop("new shortcut")
        origin=pkg
        val r=root() ?: return false
        try {
            if(r.packageName?.toString()!=pkg)return false
            val geo=geometry(r)
            val clip=Rect(geo.root)
            if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport))return false
            val s=scan(r,clip)
            try {
                if(s.protected || !s.complete)return false
                val saved=savedHere(s.nodes)[key]
                val c=dictionary(s.nodes,clip)[key] ?: return if(saved!=null) {
                    feedback("Shortcut unavailable here");true
                } else false
                BlackBox.begin(pkg,"dictionary")
                val before=s.nodes.map { controlKey(it) }.toSet()
                val current=root() ?: return true
                try {
                    val n=c.node
                    if(!sameWindow(n,current) || !n.refresh() || !clickable(n) || !safe(c) ||
                        bounds(n)!=c.bounds || fingerprint(n)!=c.stamp ||
                        saved!=null && !matchesSaved(c,saved)) {
                        BlackBox.flag("target changed");return true
                    }
                    val ok=activate(c,n,storyTile(c))
                    BlackBox.add("native request accepted=$ok")
                    if(ok) {
                        haptic()
                        val mode=saved?.substringAfter(':') ?: when {
                            storyTile(c) || c in listRows(s.nodes,clip)->"finish"
                            key=='M' && c.stamp.id.contains("overflow")->"menu"
                            key=='F' && c.stamp.id.contains("attach")->"attach"
                            else->"finish"
                        }
                        when(mode) {
                            "type"->(service as? FocusService)?.typeAfter(pkg)
                            "favorite","finish"->Unit
                            else->startContinuation(pkg,mode,before,blocked,style)
                        }
                    } else feedback("Control rejected shortcut")
                } finally { current.recycle() }
                return true
            } finally { s.nodes.forEach { it.node.recycle() } }
        } catch(_:RuntimeException) { return true } finally { r.recycle() }
    }
    private var scope=""
    private var fav:String?=null
    private var picked=""
    private fun choose(x:Int,y:Int,badge:Candidate?=null) {
        if(!active || teaching!=1 || drawn!=generation || locked)return
        val r=root() ?: return
        try {
            if(r.windowId!=windowId || r.packageName?.toString()!=origin || geometry(r)!=geometry)return
            val clip=bounds(r)
            val s=scan(r,clip)
            try {
                if(s.protected || !s.complete)return feedback("Screen changed. Try again")
                val hits=s.nodes.filter { c->if(badge!=null)c.node==badge.node && c.stamp==badge.stamp else c.visible.contains(x,y) }
                val c=hits.minByOrNull { area(it.visible) } ?:return feedback("No accessible button here")
                if(hits.count { area(it.visible)==area(c.visible) }!=1 || !safe(c))return feedback("Ambiguous or protected control")
                val sig=signature(c)
                val row=favorite(c)
                fav=row?.takeIf { id->s.nodes.count { favorite(it)==id }==1 }
                picked=if(sig!=null && s.nodes.count { signature(it)==sig }==1)sig else ""
                if(picked.isEmpty() && fav==null)return feedback("Choose a unique named control")
                scope="scope/"+origin+"/"+screen(s.nodes)+"/"
                teaching=4;renew();overlay?.invalidate()
            } finally { s.nodes.forEach { it.node.recycle() } }
        } finally { r.recycle() }
    }
    private fun visibleRule(c:Candidate):String? {
        if(teaching!=0 || !customVisibility)return null
        val id=signature(c) ?:return null
        return prefs.getString("visibility/"+origin+"/"+id,null)
    }
    private var customVisibility=false
    private fun saveTeaching(mode:String) {
        val edit=prefs.edit()
        val prefix=if(scope.isEmpty())KeyDictionary.base(origin) else scope
        prefs.all.filter { it.key.startsWith(prefix) && it.value.toString().substringBefore(':')==learned }.keys.forEach { edit.remove(it) }
        edit.putStringSet(KeyDictionary.ENABLE,prefs.getStringSet(KeyDictionary.ENABLE,emptySet()).orEmpty()+origin)
        edit.putString(prefix+learnKey,learned+":"+mode).apply()
        feedback("Saved Fn + "+learnKey);stop("taught")
    }
    private fun teach(e:KeyEvent):Boolean {
        if(e.keyCode==KeyEvent.KEYCODE_ESCAPE || e.keyCode==KeyEvent.KEYCODE_BACK) {stop("cancel teach");return true}
        if(KeyEvent.isModifierKey(e.keyCode))return false
        if(e.isCtrlPressed || e.isMetaPressed || e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {stop("cancel teach");return true}
        val k=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
        renew()
        when(teaching) {
            1->targets.singleOrNull { it.key==k }?.let { choose(0,0,it.candidate) } ?: feedback("Tap a control or choose its badge")
            4->{
                if(k=='P' && fav==null)return true.also { feedback("Needs a unique visible WhatsApp name") }
                if(k!='P' && picked.isEmpty())return true.also { feedback("Only pinning is available here") }
                when(k) {
                    'E','X','H','R'->{
                        val path="visibility/"+origin+"/"+picked
                        val edit=prefs.edit()
                        if(k=='R')edit.remove(path) else edit.putString(path,k.toString())
                        edit.apply();stop("visibility");feedback("Badge preference saved")
                    }
                    'A','G','P'->{
                        if(k!='A')scope=""
                        learned=if(k=='P')fav.orEmpty() else picked
                        if(k!='P')fav=null
                        teaching=2;overlay?.invalidate()
                    }
                }
            }
            2->{
                if(k in KeyDictionary.blocked(prefs,origin) || k in KeyDictionary.saved(prefs,origin) ||
                    scope.isNotEmpty() && prefs.contains(scope+k) || scope.isEmpty() && prefs.all.keys.any { it.startsWith("scope/"+origin+"/") && it.endsWith("/"+k) }) {
                    feedback("Key already used. Try another");return true
                }
                learnKey=k
                if(fav!=null)saveTeaching("favorite") else {teaching=3;overlay?.invalidate()}
            }
            3->{
                val mode=mapOf('F' to "finish",'M' to "menu",'A' to "attach",'L' to "choices",'T' to "type")[k] ?: return true
                saveTeaching(mode)
            }
        }
        return true
    }
    private fun storyTile(c:Candidate):Boolean =
        c.node.packageName?.toString()=="com.instagram.android" && c.stamp.id.endsWith("/outer_container") &&
            c.visible.width() >= dp(44f) && c.visible.height() >= dp(55f) &&
            c.visible.width() >= c.bounds.width()*0.9f && c.visible.top < (geometry?.display?.height() ?: service.resources.displayMetrics.heightPixels)*0.4f

    // One dispatch per key. Never tap again after an accepted accessibility click.
    private fun activate(c:Candidate,node:Node,story:Boolean):Boolean {
        BlackBox.metric(origin.ifEmpty { node.packageName?.toString().orEmpty() },"selections")
        if(!story)return node.performAction(Node.ACTION_CLICK)
        val command=nativeAction(c)
        val pkg="com.instagram.android"
        val box=c.visible
        val useTap=command==Node.ACTION_CLICK && prefs.getBoolean("story_tap",false)
        if(useTap) {
            val r=root() ?: return false
            try {
                if(r.packageName?.toString()!=pkg || !sameWindow(node,r) || !node.refresh() ||
                    bounds(node)!=box || fingerprint(node)!=c.stamp || !clickable(node))return false
                val clip=bounds(r)
                val fresh=scan(r,clip)
                try {
                    val siblings=fresh.nodes.filter { it.stamp.id.endsWith("/outer_container") &&
                        it.visible.top==box.top && it.visible.height()==box.height() &&
                        it.visible.width()>=box.width()*0.9f && it.stamp.clazz.endsWith("LinearLayout") }
                    val target=siblings.singleOrNull { it.node==node && it.bounds==box } ?: return false
                    if(!fresh.complete || fresh.protected || siblings.count { it.parentIndex==target.parentIndex }<2 ||
                        fresh.nodes.none { it.stamp.id.endsWith("/feed_tab") } ||
                        fresh.nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected } ||
                        !safe(target) || locked)return false
                } finally { fresh.nodes.forEach { it.node.recycle() } }
            } finally { r.recycle() }
        }
        val accepted=if(useTap) {
            val path=android.graphics.Path().apply { moveTo(box.exactCenterX(),box.top+box.height()*0.39f) }
            val stroke=android.accessibilityservice.GestureDescription.StrokeDescription(path,0L,55L)
            service.dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(),null,null)
        } else node.performAction(command)
        BlackBox.add("story tap=$useTap request=$accepted")
        if(accepted)observe(pkg,"story")
        return accepted
    }

    fun observe(pkg:String,goal:String) {
        val token=BlackBox.session()
        main.postDelayed({
            if(BlackBox.session()!=token || locked)return@postDelayed
            try {
                val r=root() ?: return@postDelayed
                try {
                    if(r.packageName?.toString()!=pkg)return@postDelayed
                    val result=scan(r,bounds(r))
                    try {
                        if(!result.complete || result.protected)return@postDelayed
                        val ids=result.nodes.map { it.stamp.id.substringAfterLast('/') }
                        val state=when(goal) {
                            "story"->when {
                                ids.any { it.startsWith("reel_viewer_") || it.startsWith("story_viewer_") } -> "viewer controls observed"
                                "feed_tab" in ids && "outer_container" in ids -> "feed still present"
                                else -> "transition unverified"
                            }
                            "play"->result.nodes.map { PersonalCatalog.norm(it.node.contentDescription?.toString().orEmpty()) }
                                .filter { it in setOf("play","pause","pause music","play music") }.singleOrNull()?.let { "control "+it } ?: "ambiguous playback"
                            "inbox"->if(result.nodes.any { it.stamp.editable })"editor present" else "destination unverified"
                            else -> "destination unverified"
                        }
                        BlackBox.add("after "+goal+" "+state)
                    } finally { result.nodes.forEach { it.node.recycle() } }
                } finally { r.recycle() }
            } catch(_:RuntimeException) { BlackBox.add("observation unavailable") }
        },650L)
    }
    private fun nativeAction(c:Candidate):Int {
        if (!storyTile(c)) return Node.ACTION_CLICK
        val explicit = c.node.actionList.singleOrNull {
            PersonalCatalog.norm(it.label?.toString().orEmpty()) in setOf("view story","open story","watch story","view stories")
        }
        return explicit?.id ?: Node.ACTION_CLICK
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
    private fun compactControl(c: Candidate): Boolean =
        !c.stamp.editable && c.visible.width() in dp(26f).toInt()..dp(64f).toInt() &&
            c.visible.height() in dp(26f).toInt()..dp(64f).toInt()

    private fun essentialOmissions(nodes: List<Candidate>, clip: Rect): Set<Int> {
        if (extended || teaching!=0 || continuation != null || !prefs.getBoolean("tf_clean",true)) return emptySet()
        if(origin=="com.whatsapp" && nodes.any { it.stamp.editable && it.visible.top>clip.centerY() }) {
            val entry=nodes.last { it.stamp.editable && it.visible.top>clip.centerY() }
            return nodes.filter { c-> c.stamp.editable || c.visible.bottom<entry.visible.top &&
                (c.visible.top<clip.top+dp(84f) || c.stamp.id.substringAfterLast('/') in setOf("forward","forward_button","message_forward","media_card","document_layout","encryption_info","conversation_contact_photo","back")) ||
                c.stamp.id.substringAfterLast('/') in setOf("payment","payment_button") }.map { it.index }.toSet()
        }
        if (origin == "com.openbubbles.messaging") {
            val editor = nodes.firstOrNull { it.stamp.editable && it.visible.centerY() > clip.top + clip.height()*0.65f }
                ?: return emptySet()
            return nodes.filter {
                it.stamp.id.isBlank() && it.stamp.clazz == "android.view.View" &&
                    !it.stamp.editable && it.visible.bottom <= editor.visible.top &&
                    it.visible.bottom > clip.top + clip.height()*0.2f && it.visible.width() > dp(75f) &&
                    !it.context.functional
            }.map { it.index }.toSet()
        }
        if (origin == "com.lastwave.app") {
            val rows = nodes.filter { it.visible.width() > clip.width()*0.75f }
                .groupBy { it.parentIndex }.values.filter { it.size >= 3 }.flatten().map { it.index }.toSet()
            return nodes.filter { c -> c.ancestors.any { it in rows } && compactControl(c) }
                .map { it.index }.toSet()
        }
        return emptySet()
    }

    private fun role(c:Candidate):Int {
        if (continuation == null && compactControl(c) &&
            origin in setOf("com.openbubbles.messaging","com.lastwave.app")) return -1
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
        val p=XRayPlacement.precise(box(anchor(c)),box(c.visible),box(clip),obstacles,placed.map { box(it) },density)
        if (p == null && continuation == null && compactControl(c)) {
            // Compact Compose controls often expose the whole padded button as the glyph.
            val side = dp(15f)
            val owner = c.visible
            for (x in listOf(owner.right-side,owner.left.toFloat())) {
                val badge = RectF(x,owner.top.toFloat(),x+side,owner.top+side)
                if (box(clip).contains(box(badge)) && placed.none { RectF.intersects(it,badge) } &&
                    obstacles.none { it != box(anchor(c)) && it.core().overlaps(box(badge)) }) return badge
            }
        }
        if (p == null) return null
        return RectF(p.left,p.top,p.right,p.bottom)
    }
    /** Scope automatic labels to a single newly appeared coherent group.
     * Never use a background call, message bubble or arbitrary feed item. */
    private fun controlKey(c:Candidate)=PersonalFlowPolicy.controlKey(c.node.windowId,c.stamp.id,c.stamp.clazz,
        c.bounds.left,c.bounds.top,c.bounds.right,c.bounds.bottom)
    private fun flowCandidates(nodes:List<Candidate>,flow:Continuation):List<Candidate> {
        if(flow.action=="choices") {
            if(nodes.any { it.stamp.editable && it.node.isFocused })return emptyList()
            val groups=nodes.filter { c -> safe(c) && !c.stamp.editable && controlKey(c) !in flow.before &&
                c.visible==c.bounds && c.visible.height() in dp(28f).toInt()..dp(140f).toInt() &&
                c.context.path.dropLast(1).any { it.collection } }
                .groupBy { it.parentIndex }.values.filter { it.size>=2 }
            return groups.singleOrNull().orEmpty()
        }
        if (flow.action=="choosePlay") {
            val profile = PersonalSettings.profile(service.getSharedPreferences(FocusService.PREFS,0),origin)
                ?: return emptyList()
            if (profile.id !in setOf("lastwave","ytmusic")) return emptyList()
            val play = profile.actions.first { it.id=="play" }
            val choices = nodes.filter { c ->
                !c.stamp.editable && controlKey(c) in flow.before &&
                    PersonalCatalog.matches(play,c.stamp.id,c.node.contentDescription?.toString().orEmpty(),
                        c.node.text?.toString().orEmpty())
            }
            if (choices.size != flow.before.size || choices.map { controlKey(it) }.toSet()!=flow.before)
                return emptyList()
            return choices
        }
        if (flow.action=="stories") {
            BlackBox.add("story tiles="+nodes.count { storyTile(it) }+" named="+nodes.count { storyTile(it) && it.rowIdentity!=0 })
            if (nodes.none { it.stamp.id.endsWith("/feed_tab") } || nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected }) return emptyList()
            return nodes.filter { storyTile(it) && it.stamp.clazz.endsWith("LinearLayout") && it.visible==it.bounds &&
                !PersonalCatalog.riskyControl(it.stamp.id,it.node.contentDescription?.toString().orEmpty()) }
                .groupBy { it.parentIndex }.values.singleOrNull { it.size >= 2 }.orEmpty()
                .sortedBy { it.visible.left }
        }
        val pool=nodes.filter {
            it.menuRole!="directCandidate" &&
            (origin!="com.openbubbles.messaging" || flow.action!="attach" || it.visible.height()>=dp(32f)) &&
            it.menuRole!=null && it.menuRole!="!ambiguous" && !it.stamp.editable &&
            it.visible.height()<=dp(if(flow.action=="inbox")150f else 120f) &&
            !PersonalCatalog.riskyControl(it.stamp.id,it.node.contentDescription?.toString().orEmpty()) &&
            (it.menuRole=="directRow" || PersonalFlowPolicy.isNew(controlKey(it),flow.before)) &&
            (flow.action!="inbox" || it.rowIdentity!=0) }
        if(origin=="com.openbubbles.messaging" && flow.action=="attach") {
            val sheets=pool.filter { it.visible.width()>=service.resources.displayMetrics.widthPixels*0.70f }
                .groupBy { it.parentIndex }.values.map { group ->group.sortedBy { it.visible.top } }
                .filter { rows-> rows.size>=3 && rows.distinctBy { it.menuRole }.size==rows.size &&
                    rows.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top+dp(2f) } }
            sheets.singleOrNull()?.let { return it }
        }
        val groups=linkedMapOf<Int,MutableList<Candidate>>()
        val parts=hashMapOf<Int,XRayContext.Part>()
        for(c in pool) for(part in c.context.path.dropLast(1)) {
            if(flow.action=="inbox" && c.menuRole!="directRow" && !PersonalFlowPolicy.conversationScope(part.id,part.collection) &&
                !PersonalFlowPolicy.conversationRow(c.stamp.id.substringAfterLast('/')))continue
            groups.getOrPut(part.index){arrayListOf()}.add(c); parts[part.index]=part
        }
        val valid=groups.entries.mapNotNull { (idx,members)->
            val part=parts.getValue(idx)
            val native=members.distinctBy { it.index }.filter { c ->
                members.none { other -> other.index!=c.index && other.index in c.ancestors && other.menuRole==c.menuRole }
            }
            // Anonymous bottom sheets may expose menu tiles directly under the root.
            // Demand at least three distinct known attachment roles there.
            val rootGroup=native.firstOrNull()?.context?.path?.firstOrNull()?.index==idx
            val minimum=if(flow.action=="inbox")1 else if(rootGroup)3 else 2
            val distinct=if(flow.action=="inbox")native else native.groupBy { it.menuRole }.values.mapNotNull { it.singleOrNull() }
            if(distinct.size<minimum)return@mapNotNull null
            val branches=distinct.mapNotNull { c ->
                val pos=c.context.path.indexOfFirst { it.index==idx }
                c.context.path.getOrNull(pos+1)?.index
            }.distinct()
            if(branches.size<minimum)return@mapNotNull null
            if(distinct.indices.any { i -> (i+1 until distinct.size).any { j -> Rect.intersects(distinct[i].visible,distinct[j].visible) } })return@mapNotNull null
            if(rootGroup && flow.action!="inbox") {
                val union=Rect(distinct.first().visible)
                distinct.drop(1).forEach { union.union(it.visible) }
                if(origin!="com.openbubbles.messaging" && union.height()>part.box.height*0.80f)return@mapNotNull null
            }
            Triple(part,distinct,distinct.size)
        }
        val chosen=valid.sortedWith(compareByDescending<Triple<XRayContext.Part,List<Candidate>,Int>> { it.third }
            .thenBy { it.first.box.width*it.first.box.height }).firstOrNull() ?: return emptyList()
        if(valid.any { it.third==chosen.third && it.second.map { c->c.index }.toSet()!=chosen.second.map { c->c.index }.toSet() })return emptyList()
        return chosen.second
    }
    private fun expired(flow:Continuation)=SystemClock.uptimeMillis()>=
        (if(flow.visibleUntil>0)flow.visibleUntil else flow.discoveryUntil)
    private fun markDrawn(v:Long) {
        if(!active || v!=generation)return
        drawn=v
        if(!firstDraw) {
            if (continuation == null) renew(resetAlpha=false)
            BlackBox.metric(origin,"draws");BlackBox.metric(origin,"elapsed",SystemClock.uptimeMillis()-startedAt)
            firstDraw=true; BlackBox.add("first draw labels="+targets.size)
            Log.i("TypeFocusPerf","overlay first_draw_ms="+(SystemClock.uptimeMillis()-startedAt)+" flow="+(continuation!=null))
        }
        continuation?.let { flow ->
            if(flow.visibleUntil==0L) {
                flow.firstFrameAt = SystemClock.uptimeMillis()
                flow.visibleUntil = Long.MAX_VALUE
                main.removeCallbacks(timeout);epoch++;timerEnd=Long.MAX_VALUE;BlackBox.add("choices visible until exit")
                Log.i(TAG,"FLOW choices visible")
            }
        }
    }
    private fun recover(reason:String) {
        val now=SystemClock.uptimeMillis()
        if(lostAt==0L) {lostAt=now;BlackBox.add("recover "+reason)}
        if(now-lostAt>=360L)return stop(reason)
        invalidate(40L)
    }
    private fun rebuild() {
        if(!active) return
        dirtySince=0L
        val scanStartedAt = SystemClock.uptimeMillis()
        if (scanStartedAt < manualScrollUntil) {
            main.postAtTime(refresh, manualScrollUntil)
            return
        }
        var scanned:Scan?=null
        try {
            val r=root() ?: run {
                val flow=continuation
                if(flow!=null && !flow.shown && !expired(flow) && flow.attempts++<5) { invalidate(60L);return }
                return recover("active window unavailable")
            }
            try {
                if(r.packageName?.toString()!=origin || origin in excluded) return stop("app changed")
                val newWindow=r.windowId
                val sameSurface=newWindow==windowId
                val geo=geometry(r)
                val clip=Rect(geo.root)
                if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport)) return recover("empty viewport")
                lostAt=0L
                val result=scan(r,clip); scanned=result
                if(teaching>=2 && !sameSurface)return stop("teaching window changed")
                Log.i(TAG,"SCAN window="+newWindow+" visited="+result.visited+" clickable="+result.nodes.size+
                    " longOnly="+result.longOnly+" disabled="+result.disabled+" complete="+result.complete)
                if(result.protected) { feedback("X-Ray paused on protected input"); return stop("protected input") }
                if(!result.complete) {
                    BlackBox.add("incomplete visited="+result.visited+" elapsed="+(SystemClock.uptimeMillis()-scanStartedAt))
                    if (retryUsed && !slowRetry && origin=="com.whatsapp" && continuation?.action=="attach" &&
                        !firstDraw && result.visited<MAX_NODES && timerEnd-SystemClock.uptimeMillis()>100L) {
                        slowRetry=true
                        BlackBox.add("final attachment scan")
                        invalidate(55L)
                        return
                    }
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
                if(flow!=null && expired(flow)) {
                    if(!firstDraw && prefs.getBoolean("tf_feedback",true))
                        feedback(if(flow.action=="stories")"Instagram did not expose a Story row" else "No safe choices found")
                    return stop("flow timeout")
                }
                if(flow?.shown==true && !sameSurface) return stop("flow window changed")
                val tiles=if(flow==null && origin=="com.whatsapp") result.nodes.filter {
                    PersonalFlowPolicy.attachmentTile(it.stamp.id) && !it.stamp.editable
                }.distinctBy { it.stamp.id } else emptyList()
                if(sheetOnly!=tiles.isNotEmpty()) {
                    sheetOnly=tiles.isNotEmpty()
                    allowReassign=true
                    BlackBox.add("attachment tiles="+tiles.size)
                }
                customVisibility=prefs.all.keys.any { it.startsWith("visibility/"+origin+"/") }
                val contextual=if(teaching!=0 || extended || flow!=null) emptyMap<Int,String>() else XRayContext.hidden(result.nodes.map { it.context },density)
                val omit = essentialOmissions(result.nodes,clip)
                val list=if(flow==null && !sheetOnly)listRows(result.nodes,clip) else emptyList()
                val slots=if(flow==null && !sheetOnly)spatial(result.nodes,clip,if(KeyDictionary.enabled(prefs,origin))savedHere(result.nodes).keys else emptySet()) else emptyMap()
                val eligible=if(sheetOnly)tiles else if(flow==null)result.nodes.filter { c ->
                    val rule=visibleRule(c)
                    if(rule!=null)rule=="E" || rule=="X" && extended
                    else teaching!=0 || c.index in slots || !(
                        !extended && list.isNotEmpty() && (c.ancestors.any { it in slots } ||
                            list.any { it.visible.contains(c.visible) && it.index!=c.index } ||
                            c.stamp.id.endsWith("/contact_selector") ||
                            c.stamp.id.endsWith("/contact_row_container") && c.visible.height()<dp(36f)) ||
                        c.index in omit || c.index in contextual || redundant(c,result.nodes))
                } else {
                    val candidates=flowCandidates(result.nodes,flow)
                    Log.i(TAG,"FLOW DISCOVERY action="+flow.action+" roles="+result.nodes.mapNotNull { it.menuRole }.groupingBy { it }.eachCount()+
                        " before_count="+flow.before.size+" group="+candidates.size)
                    BlackBox.add("group="+candidates.size+" roles="+result.nodes.mapNotNull { it.menuRole }.groupingBy { it }.eachCount())
                    if (origin=="com.openbubbles.messaging" && flow.action=="attach") {
                        // The sheet enters in stages. Only freeze a stable set of complete rows.
                        val rows = candidates.sortedBy { it.visible.top }
                        val snapshot = rows.map { it.menuRole to Rect(it.visible) }
                        val now = SystemClock.uptimeMillis()
                        if (snapshot != sheetSnapshot) {
                            sheetSnapshot = snapshot
                            sheetSince = now
                            if(flow.shown) {
                                moving=true
                                BlackBox.add("sheet resizing count="+rows.size)
                            }
                        }
                        if (rows.size < 3 || now-sheetSince < 32L) {
                            if (expired(flow) || flow.shown && rows.size<3 && flow.attempts++>=8) return stop("attachment sheet unavailable")
                            invalidate(32L)
                            return
                        }
                    }
                    if (flow.action=="inbox" && candidates.isEmpty() && flow.attempts==3) {
                        BlackBox.add("inbox rows="+result.nodes.count { it.menuRole=="directCandidate" }+
                            " tabSelected="+result.nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected })
                    }
                    if(candidates.isEmpty()) {
                        if((!flow.shown || flow.attempts<6 && movable()) && (flow.attempts<6 ||
                            !flow.shown && (flow.action=="attach" || flow.action in setOf("stories","inbox") && origin=="com.instagram.android")) && !expired(flow)) {
                            flow.attempts++
                            if(flow.action=="stories" && flow.attempts in setOf(3,7) && android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
                            invalidate(if(flow.action=="stories" || flow.attempts>4)90L else 32L); return
                        }
                        return stop("flow menu not confirmed")
                    }
                    candidates
                }
                if(!inspected && (flow==null || eligible.isNotEmpty() || flow.attempts>=3)) {
                inspected=true
                BlackBox.add("inspect visited="+result.visited+" native="+result.nodes.size+" eligible="+eligible.size+" longOnly="+result.longOnly+" disabled="+result.disabled)
                result.nodes.filterNot { it.stamp.editable }.take(32).forEach { c ->
                    val id=SmartSendObserver.safeId(c.node).substringAfterLast('/').take(50)
                    BlackBox.add("node "+c.index+" parent="+c.parentIndex+" "+id+" "+SmartSendObserver.safeClass(c.node).substringAfterLast('/')+" "+c.bounds.toShortString()+
                        " "+(contextual[c.index] ?: c.menuRole ?: if(c in eligible)"eligible" else "filtered"))
                }
            }
            val priorityBindings=if(flow==null)dictionary(result.nodes,clip) else emptyMap()
            val sorted=eligible.sortedWith(compareBy<Candidate>(
                    { if(it.index in slots || it in priorityBindings.values)0 else 1 },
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
                    val aligned=if(c.index in slots || flow?.action=="inbox") {
                        val right=c.visible.right-dp(10f)
                        val y=c.visible.exactCenterY()
                        RectF(right-dp(16f),y-dp(8f),right,y+dp(8f)).takeIf { rect -> positions.none { RectF.intersects(it,rect) } }
                    } else null
                    val p=aligned ?: chip(c,positions,clip,obstacles) ?: if((flow!=null || compactControl(c)) && c.visible.width()>=dp(28f) && c.visible.height()>=dp(25f)) {
                        // Large verified row: anchor the badge inside its far edge, never in the background.
                        val side=dp(16f)
                        val fallback=RectF(c.visible.right-dp(3f)-side,c.visible.top+dp(3f),
                            c.visible.right-dp(3f),c.visible.top+dp(3f)+side)
                        fallback.takeIf { box(clip).contains(box(it)) && box(c.visible).contains(box(it)) &&
                            positions.none { p -> RectF.intersects(p,it) } }
                    } else null
                    if(p==null) {
                        if (compactControl(c)) BlackBox.add("compact placement skipped node="+c.index)
                        if(flow!=null)Log.i(TAG,"FLOW placement omitted role="+c.menuRole)
                        continue
                    }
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
                if (allowReassign || !sameSurface) retired.clear()
                else if (flow == null) retired.addAll(old.map { it.key }.filterNot { it in prior })
                val bindings=priorityBindings
                directKeys=emptySet()
                val keys=if(flow==null) {
                    // Known unique app actions use their configured keys on initial discovery.
                    // Existing assignments take priority, then preferred keys, then free letters.
                    val app=PersonalSettings.profile(service.getSharedPreferences(FocusService.PREFS,0),origin)
                    val prefs=service.getSharedPreferences(FocusService.PREFS,0)
                    val preferred=ordered.map { i ->
                        val c=distinct[i]
                        val matches=app?.actions?.filter { a -> PersonalSettings.enabled(prefs,app!!,a) &&
                            PersonalCatalog.matches(a,c.stamp.id,c.node.contentDescription?.toString().orEmpty(),
                                if(c.stamp.editable)"" else c.node.text?.toString().orEmpty())
                        }.orEmpty()
                        matches.singleOrNull()?.let { action -> app?.let { PersonalSettings.key(prefs,it,action) } }
                    }
                    val fixed=ordered.mapIndexed { j,i ->
                        bindings.entries.singleOrNull { it.value.index==distinct[i].index }?.key ?:
                            preferred[j]?.takeIf { k->preferred.count { it==k }==1 && k !in bindings &&
                            k !in PersonalSettings.reserved(prefs) && prefs.getBoolean(PersonalSettings.ENABLED,false) &&
                            origin!="com.phonepe.app" && safe(distinct[i]) }
                    }
                    directKeys=fixed.filterNotNull().toSet()
                    retired.removeAll(directKeys)
                    val position=ordered.mapIndexed { j,i -> fixed[j] ?: slots[distinct[i].index]?.takeUnless { it in directKeys } }
                    retired.removeAll(position.filterNotNull().toSet())
                    val assigned = XRayPolicy.keysWithPreferences(position,prior.mapIndexed { j,k -> k ?: preferred[j] })
                    val available = ('A'..'Z').filter { it !in retired && it !in assigned }.iterator()
                    assigned.map { key ->
                        when {
                            key !in retired -> key
                            available.hasNext() -> available.next()
                            else -> Char.MIN_VALUE
                        }
                    }
                } else {
                    val previous=ordered.map { i ->
                        val c=distinct[i]
                        old.singleOrNull { t -> val o=t.candidate
                            if(c.rowIdentity!=0) o.rowIdentity==c.rowIdentity && o.menuRole==c.menuRole
                            else c.menuRole!=null && c.menuRole==o.menuRole && flow.action!="choosePlay"
                        }?.key
                    }
                    val positional=flow.action=="inbox" || flow.action=="choices" &&
                        ordered.all { distinct[it].visible.width()>=clip.width()*0.72f }
                    if(positional) {
                        val shared=spatial(result.nodes,clip,emptySet())
                        val rowKeys=ordered.map { shared[distinct[it].index] }
                        XRayPolicy.keysWithPreferences(if(rowKeys.all { it!=null })rowKeys else ordered.indices.map { Spatial.vertical(0).getOrNull(it) },previous)
                    } else if(flow.action=="choices") {
                        val grid=spatial(eligible,clip,emptySet())
                        XRayPolicy.keysWithPreferences(ordered.map { grid[distinct[it].index] },previous)
                    } else if(flow.action=="stories") XRayPolicy.keysWithPreferences(ordered.indices.map { 'A'+it },previous)
                    else if(flow.action=="attach" && origin=="com.whatsapp")XRayPolicy.keysWithPreferences(ordered.map { if(distinct[it].menuRole=="gallery")'A' else null },previous)
                    else XRayPolicy.keysWithPreferences(previous,List(previous.size){null})
                }
                allowReassign=false
                if(flow!=null) {
                    if(ordered.size!=minOf(eligible.size,capacity) || ordered.size<(if(flow.action=="inbox")1 else 2))
                        return stop("flow incomplete placement")
                    if(flow.shown && !moving && flow.action !in setOf("choices","attach","inbox","stories") && (old.size!=ordered.size || ordered.indices.any { i ->
                        val c=distinct[ordered[i]]
                        val previous=old[i].candidate
                        previous.menuRole!=c.menuRole || previous.stamp!=c.stamp || previous.bounds!=c.bounds ||
                            previous.node!=c.node || previous.rowIdentity!=c.rowIdentity
                    }))return stop("flow menu changed")
                    if(moving) BlackBox.add("remapped count="+ordered.size)
                    moving=false
                    flow.attempts=0
                    flow.shown=true
                }
                val next=ordered.mapIndexedNotNull { index,i ->
                    if (keys[index] == Char.MIN_VALUE) return@mapIndexedNotNull null
                    val c=distinct[i]
                    Target(keys[index],c.copy(node=Node.obtain(c.node)),positions[i])
                }
                targets=next
                old.forEach { it.candidate.node.recycle() }
                windowId=newWindow
                geometry=geo
                generation++; drawn=-1L
                if(targets.isEmpty()) {
                    if(extended || teaching!=0) { feedback("No exposed clickable controls"); return stop("no targets") }
                    overlay?.setLabels(emptyList(),generation)
                    if(!emptyNotified) { feedback("No essential controls. Tab for Extended"); emptyNotified=true }
                    return
                }
                emptyNotified=false
                if(flow==null && origin=="com.instagram.android" && storyChecks<3 &&
                    result.nodes.any { it.stamp.id.endsWith("/feed_tab") && it.node.isSelected } &&
                    result.nodes.none { storyTile(it) } && android.os.Build.VERSION.SDK_INT>=33) {
                    storyChecks++
                    service.clearCache()
                    main.removeCallbacks(refresh)
                    main.postDelayed(refresh,180L*storyChecks)
                }
                val view=overlay ?: attachOverlay()
                val assignment=targets.joinToString { it.key.toString()+"="+it.candidate.index }
                if(assignment!=lastAssignment) { BlackBox.add("assigned "+assignment); lastAssignment=assignment }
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
        if(teaching!=0)lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        manager.addView(view,lp)
        overlay=view
        BlackBox.add("view added")
        view.addOnLayoutChangeListener { _,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom ->
            if(left!=oldLeft || top!=oldTop || right!=oldRight || bottom!=oldBottom) geometryChanged()
        }
        return view
    }
    private inner class LabelsView:View(service) {
        private var sx=0f
        private var sy=0f
        override fun onTouchEvent(e:android.view.MotionEvent):Boolean {
            if(teaching==0)return false
            if(e.action==0){sx=e.rawX;sy=e.rawY}
            if(e.action==1 && kotlin.math.abs(e.rawX-sx)<dp(10f) && kotlin.math.abs(e.rawY-sy)<dp(10f)) {
                runCatching { choose(e.rawX.toInt(),e.rawY.toInt()) }.onFailure { stop("touch changed") }
            }
            return true
        }
        private var labels=emptyList<Pair<Char,RectF>>()
        private var version=-1L
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; isFocusable=false }
        private var rendered=false
        private var entrance=-1L
        private var previousLayout=emptyList<Pair<Char,RectF>>()
        fun healthy(count:Int)=isAttachedToWindow && isShown && windowVisibility==View.VISIBLE &&
            width>0 && height>0 && alpha>0f && rendered && labels.size==count && count>0 && getGlobalVisibleRect(Rect())
        private var paused = false
        private val waiting = Runnable {
            if (paused && active && this@XRayController.overlay === this && !reference) {
                // A small moving line replaces expired badges while the screen settles.
                labels = emptyList()
                alpha = 1f
                invalidate()
            }
        }
        override fun onDetachedFromWindow() {
            removeCallbacks(waiting)
            animate().cancel()
            super.onDetachedFromWindow()
        }
        fun pauseLabels(v:Long) {
            version = v
            if (paused) return
            paused = true
            animate().cancel()
            animate().alpha(0f).setDuration(65L).start()
            postDelayed(waiting,130L)
        }
        fun setLabels(next:List<Pair<Char,RectF>>,v:Long) {
            removeCallbacks(waiting)
            val resume = paused || labels.isEmpty()
            if (next.isNotEmpty()) {
                if (previousLayout.isEmpty() || resume && next!=previousLayout)
                    entrance=if(android.animation.ValueAnimator.areAnimatorsEnabled()) SystemClock.uptimeMillis() else -1L
                previousLayout=next
            }
            paused = false
            if (resume && next.isNotEmpty()) {
                animate().cancel()
                if (labels.isEmpty() && !firstDraw) alpha=0.60f
                animate().alpha(1f).setDuration(95L).start()
            }
            val unchanged=!resume && labels==next && rendered && isAttachedToWindow
            labels=next; version=v
            if(unchanged) {
                if(active && next.isNotEmpty() && v==generation) markDrawn(v)
            } else { rendered=false; invalidate() }
        }
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            if (paused && labels.isEmpty() && !reference) {
                if(!prefs.getBoolean("tf_feedback",true))return
                val phase = (SystemClock.uptimeMillis() % 1100L) / 1100.0
                val center = width/2f + dp(14f)*kotlin.math.sin(phase*2*Math.PI).toFloat()
                paint.style=Paint.Style.FILL
                paint.color=Color.rgb(252,247,234)
                canvas.drawRoundRect(width/2f-dp(26f),dp(5f),width/2f+dp(26f),dp(10f),dp(3f),dp(3f),paint)
                paint.color=Color.rgb(45,84,78)
                canvas.drawRoundRect(center-dp(9f),dp(6f),center+dp(9f),dp(9f),dp(2f),dp(2f),paint)
                postInvalidateOnAnimation()
                return
            }
            val xy=IntArray(2); getLocationOnScreen(xy)
            if(reference) {
                val prefs=service.getSharedPreferences(FocusService.PREFS,0)
                val app=PersonalSettings.profile(prefs,origin)
                val actions=app?.actions?.filter { PersonalSettings.enabled(prefs,requireNotNull(app),it) &&
                    !PersonalSettings.conflict(prefs,requireNotNull(app),it,PersonalSettings.key(prefs,requireNotNull(app),it)) }.orEmpty()
                val lines=listOf(app?.title ?: "TypeFocus",ShortcutConfig.get(prefs).label+"  Focus",
                    "T  Teach a shortcut","Space  Return to labels")+
                    (if(prefs.getBoolean(FocusService.SMART_SEND,false))listOf(ShortcutConfig.getSend(prefs).label+"  Send") else emptyList())+
                    (if(KeyDictionary.enabled(prefs,origin) && origin=="com.whatsapp")listOf("Fn + G  Profile when available").filter { 'G' !in KeyDictionary.blocked(prefs,origin) && 'G' !in KeyDictionary.saved(prefs,origin) } else emptyList())+
                    actions.map { "Fn + "+PersonalSettings.key(prefs,requireNotNull(app),it)+"  "+it.title }
                val left=dp(12f);val right=width-dp(12f);val top=dp(12f)
                val line=dp(23f);val shown=lines.take(((height-top*2)/line).toInt().coerceAtLeast(1))
                paint.color=Color.rgb(29,30,34);paint.style=Paint.Style.FILL
                canvas.drawRoundRect(RectF(left,top,right,top+line*shown.size+dp(12f)),dp(9f),dp(9f),paint)
                paint.color=Color.WHITE;paint.textAlign=Paint.Align.LEFT;paint.textSize=dp(12f);paint.typeface=Typeface.DEFAULT_BOLD
                shown.forEachIndexed { i,s -> canvas.drawText(s,left+dp(12f),top+dp(18f)+i*line,paint) }
                return
            }
            val dark=service.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK==android.content.res.Configuration.UI_MODE_NIGHT_YES
            val lightChip=theme!="auto" || dark
            val app=if(theme=="app") PersonalSettings.profile(service.getSharedPreferences(FocusService.PREFS,0),origin) else null
            val colors=when(app?.id) {
                "whatsapp"->"#147952" to "#FFF4D9"
                "openbubbles"->"#164FAD" to "#EAF4FF"
                "instagram"->"#8F205D" to "#FFE1F3"
                "reddit"->"#A73512" to "#FFF0E5"
                "chrome"->"#174B9E" to "#EEF5FF"
                "chatgpt"->"#34343B" to "#F4F3EF"
                "lastwave"->"#284E16" to "#B9F970"
                "ytmusic"->"#990E20" to "#FFE9EA"
                "phonepe"->"#542489" to "#F4E9FF"
                else->null
            }
            val fill=if(theme=="app") Color.rgb(249,247,239) else when(theme) {
                "peach" -> Color.rgb(255,187,145)
                "mono" -> Color.rgb(225,228,232)
                else -> if(dark) Color.rgb(225,228,232) else Color.rgb(43,47,52)
            }
            val ink=if(colors!=null) Color.parseColor(colors.first) else if(theme=="app") {
                Color.rgb(42,49,56)
            } else if(lightChip) Color.rgb(24,27,31) else Color.WHITE
            val border=ink
            val elapsed=if(entrance<0L) 400L else SystemClock.uptimeMillis()-entrance
            if(elapsed<310L && !paused) postInvalidateOnAnimation()
            for((order,item) in labels.withIndex()) {
                val (key,screen)=item
                val rect=RectF(screen).apply { offset(-xy[0].toFloat(),-xy[1].toFloat()) }
                if(elapsed<310L) {
                    // A small lift with one soft overshoot. Only the paint moves.
                    val t=((elapsed-minOf(order*7,49))/260f).coerceIn(0f,1f)-1f
                    val lift=t*t*(3.45f*t+2.45f)
                    canvas.save()
                    canvas.translate(0f,-dp(4f)*lift)
                    canvas.scale(1f+0.25f*lift,1f+0.25f*lift,rect.centerX(),rect.centerY())
                }
                // Opposite-tone outer border preserves contrast over mixed photos.
                paint.style=Paint.Style.FILL; paint.color=border
                val radius=if(theme=="app")dp(5f) else dp(3f)
                canvas.drawRoundRect(rect,radius,radius,paint)
                val edge=if(theme=="app")dp(1f) else dp(0.55f)
                rect.inset(edge,edge)
                paint.color=fill
                canvas.drawRoundRect(rect,radius-edge,radius-edge,paint)
                paint.color=ink; paint.typeface=Typeface.DEFAULT_BOLD
                paint.textSize=minOf(dp(12.5f),rect.height()*0.84f); paint.textAlign=Paint.Align.CENTER
                canvas.drawText(key.toString(),rect.centerX(),rect.centerY()-(paint.ascent()+paint.descent())/2,paint)
                if(key in directKeys) canvas.drawCircle(rect.right-dp(1.2f),rect.bottom-dp(1.2f),dp(1.45f),paint)
                if(elapsed<310L) canvas.restore()
            }
            if(teaching!=0) {
                val lines=when(teaching) {
                    1->listOf("Teach  ·  Tap a control or press its badge")
                    2->listOf("Press a new letter without Fn")
                    4->listOf("A  This screen     G  This app     P  Pin","E  Show     X  Extended     H  Hide     R  Reset")
                    else->listOf("F  Finish     M  Menu     A  Attach","L  List     T  Focus search")
                }
                paint.style=Paint.Style.FILL;paint.textSize=dp(12f);paint.textAlign=Paint.Align.CENTER
                val widest=lines.maxOf { paint.measureText(it) }
                if(widest>width-dp(28f))paint.textSize*=((width-dp(28f))/widest)
                val w=lines.maxOf { paint.measureText(it) }/2+dp(10f)
                paint.color=Color.rgb(25,45,43)
                canvas.drawRoundRect(width/2f-w,dp(4f),width/2f+w,dp(12f+20f*lines.size),dp(12f),dp(12f),paint)
                paint.color=Color.WHITE
                lines.forEachIndexed { i,line->canvas.drawText(line,width/2f,dp(22f+20f*i),paint) }
            }
            rendered=true
            if(!paused && active && labels.isNotEmpty() && version==generation) markDrawn(version)
        }
    }
    fun key(e:KeyEvent):Boolean {
        if(!active) return false
        if(locked) {stop("locked");return false}
        val flow=continuation
        if(flow!=null) {
            if(expired(flow)) { stop("flow timeout");return false }
            if(e.keyCode==KeyEvent.KEYCODE_ESCAPE || e.keyCode==KeyEvent.KEYCODE_BACK) {stop("dismissed");return true}
            // Modifier-only events from the initiating Fn chord are not a new choice.
            if(KeyEvent.isModifierKey(e.keyCode) || e.scanCode==251 || e.scanCode==56)return false
            if (drawn!=generation && (moving || firstDraw || flow.shown) && e.hasNoModifiers() &&
                e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                BlackBox.add("ignored during refresh")
                return true
            }
            if(!e.hasNoModifiers() || e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ||
                drawn!=generation) { stop("flow dismissed by key");return false }
            val letter=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
            val hit=targets.firstOrNull { it.key==letter } ?: run { stop("flow unassigned key");return true }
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
                        val confirmed=if(fresh.complete && !fresh.protected)flowCandidates(fresh.nodes,flow) else emptyList()
                        if(!fresh.complete || fresh.protected || targets.any { target ->
                            val c=target.candidate
                            confirmed.count { it.node==c.node && it.menuRole==c.menuRole && it.stamp==c.stamp && it.bounds==c.bounds && it.rowIdentity==c.rowIdentity }!=1
                        }) { stop("flow menu no longer confirmed");return false }
                        val node=Node.obtain(hit.candidate.node)
                        try {
                            val isStory=flow.action=="stories"
                            val app=origin
                            val follow=flow.action=="attach" && hit.candidate.menuRole in setOf("gallery","document","contact")
                            val priorControls=if(follow)fresh.nodes.map { controlKey(it) }.toSet() else emptySet()
                            val exclusions=excluded
                            stop("flow selection")
                            val selectionStart=SystemClock.uptimeMillis()
                            val accepted=try { activate(hit.candidate.copy(node=node),node,isStory) } catch(_:RuntimeException) { false }
                            Log.i("TypeFocusPerf","flow click_ms="+(SystemClock.uptimeMillis()-selectionStart))
                            BlackBox.add("selection accepted=$accepted"); if(!accepted)BlackBox.flag("rejected")
                            Log.i(TAG,"FLOW CLICK "+letter+" accepted="+accepted)
                            if(accepted) {
                                haptic()
                                if(flow.action=="inbox")observe(app,"inbox")
                                if(follow) {startContinuation(app,"choices",priorControls,exclusions,theme);transitioning=true}
                            } else feedback("Control rejected native click")
                        } finally { node.recycle() }
                        return true
                    } finally { fresh.nodes.forEach { it.node.recycle() } }
                } finally { r.recycle() }
            } catch(_:RuntimeException) { stop("flow click error");return false }
        }
        if(teaching!=0)return teach(e)
        if(reference && e.keyCode==KeyEvent.KEYCODE_T && !e.isCtrlPressed && !e.isMetaPressed) {
            if(origin=="com.phonepe.app" || !prefs.getBoolean(PersonalSettings.ENABLED,false)) {
                feedback(if(origin=="com.phonepe.app")"PhonePe uses built-in shortcuts" else "Enable Personal shortcuts in App profiles");return true
            }
            teaching=1;reference=false;renew()
            overlay?.let { v->
                val lp=v.layoutParams as WindowManager.LayoutParams
                lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                try { wm?.updateViewLayout(v,lp);invalidate(0L) } catch(_:RuntimeException){ stop("touch unavailable") }
            };return true
        }
        // Preserve the physical symbol layer even when manual X-Ray is visible.
        if(e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && !e.hasNoModifiers()) {
            stop("modified letter"); return false
        }
        if(e.keyCode==KeyEvent.KEYCODE_SPACE && e.hasNoModifiers()) {
            reference=!reference
            renew()
            if(reference)drawn=-1L
            overlay?.invalidate()
            return true
        }
        if(reference && !KeyEvent.isModifierKey(e.keyCode)) { stop("reference dismissed");return false }
        if(e.keyCode==KeyEvent.KEYCODE_TAB && e.hasNoModifiers()) {
            extended=!extended
            allowReassign=true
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
                allowReassign=true
                invalidate(30L)
                val clickStart=SystemClock.uptimeMillis()
                val isStory=storyTile(c)
                val isAttachment = if (origin in setOf("com.openbubbles.messaging","com.whatsapp") && !c.stamp.editable) {
                    val profile = PersonalCatalog.profiles.first { it.id==if(origin=="com.whatsapp")"whatsapp" else "openbubbles" }
                    val attach = profile.actions.first { it.id=="attach" }
                    PersonalCatalog.matches(attach,c.stamp.id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
                } else false
                val accepted=activate(c,n,isStory)
                if(isStory && accepted) {haptic();stop("story requested");return true}
                Log.i("TypeFocusPerf","manual click_ms="+(SystemClock.uptimeMillis()-clickStart))
                BlackBox.add("manual selection accepted=$accepted")
                Log.i(TAG,"CLICK "+letter+" accepted="+accepted)
                if(accepted)haptic()
                if (accepted && isAttachment) {
                    val before=targets.map { controlKey(it.candidate) }.toSet()
                    val app=origin
                    val blocked=excluded
                    val style=theme
                    stop("attachment selected")
                    BlackBox.begin(app,"attach")
                    startContinuation(app,"attach",before,blocked,style)
                    return true
                }
                if(c.stamp.editable && accepted) stop("editor selected")
                else if(!accepted) feedback("Control rejected native click")
            } finally { r.recycle() }
        } catch(ex:RuntimeException) { stop("click error "+ex.javaClass.simpleName) }
        return true
    }
}
