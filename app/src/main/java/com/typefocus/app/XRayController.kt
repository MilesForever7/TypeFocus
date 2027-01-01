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
    internal var run:KeyRun?=null
    private val unified get()=prefs.getBoolean(Resolution.KEY,true)
    private var recentMiss:TeachMiss?=null
    private var suggestion:TeachMiss?=null
    private var teachingFrom:TeachMiss?=null
    private var lastMissAt=-1000L
    private var lastMiss:Miss?=null
    private var expectedWitness:Int?=null
    private var rowKeys=emptySet<Char>()
    private var lastStage=""
    private val main=Handler(service.mainLooper)
    private val density get()=service.resources.displayMetrics.density
    private val wm get()=service.getSystemService(WindowManager::class.java)
    private val locked get()=service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false
    private fun dp(n:Float)=n*density
    private val badgeDp get()=prefs.getString("badge_size","16")?.toFloatOrNull()?.coerceIn(16f,20f) ?:16f
    private val motion get()=prefs.getBoolean("motion",true) && android.animation.ValueAnimator.areAnimatorsEnabled()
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
    private data class Continuation(val action:String,val before:Set<String>,val discoveryUntil:Long,var visibleUntil:Long=0L,var shown:Boolean=false,var attempts:Int=0,var firstFrameAt:Long=0L,
        var horizontal:Boolean=false,var letters:List<Char> = emptyList(),var parent:MenuParent?=null,var restore:List<Pair<Fingerprint,Rect>>?=null,
        var sourceWindow:Int=-1,var sourcePkg:String="",var handoff:Boolean=false)
    private data class MenuParent(val before:Set<String>,val expected:List<Pair<Fingerprint,Rect>>,val prior:MenuParent?)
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
    private fun attaching()=continuation?.action=="attach"
    private fun pickerHandoff(pkg:String)=pkg in setOf("com.android.documentsui","com.google.android.documentsui","com.android.providers.media.module","com.google.android.providers.media.module")
    private fun recoverSelection(reason:String):Boolean {
        if(active && attaching()) {
            BlackBox.add("selection withheld "+reason)
            moving=true;invalidate(0L)
        } else stop(reason)
        return miss(if(run?.expired()==true)Miss.INCOMPLETE else Miss.CHANGED)
    }
    private fun movable() = PersonalFlowPolicy.remappable(continuation?.action)
    private fun settle() {
        moving=true
        manualScrollUntil=SystemClock.uptimeMillis()+32L
        invalidate(32L)
    }
    private val fadeOut = Runnable {
        if (active && continuation == null) overlay?.animate()?.alpha(0.12f)?.setDuration(if(motion)145L else 0L)?.start()
    }
    private var continuation:Continuation?=null
    private var retryUsed=false
    private var dirtySince=0L
    private var structuralDirty=false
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
    private var lastGrammar=""
    private fun arm(ms:Long) {
        main.removeCallbacks(timeout)
        val token=++epoch
        timerEnd=SystemClock.uptimeMillis()+ms
        timeout=Runnable {
            if(Delivery.timerApplies(active,token,epoch)) {
                if(continuation!=null && !inMenu && !firstDraw && prefs.getBoolean("tf_feedback",true))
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
        structuralDirty=false; gaps=0; sampled=false; inspected=false; lastHealth=""; lastAssignment=""; lastGrammar=""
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
                drawn!=generation && !structuralDirty && overlay?.healthy(labelCount())==true -> "validating visible labels"
                drawn!=generation -> "refreshing"
                labelCount()==0 || overlay?.healthy(labelCount())!=true -> "view unavailable"
                else -> "drawn and attached"
            }
            if(state!=lastHealth) {
                BlackBox.add("sample $state remaining="+if(timerEnd==Long.MAX_VALUE)"until exit" else (timerEnd-now).toString())
                lastHealth=state
            }
            if(state=="drawn and attached")sampled=true
            if(firstDraw && !reference && state !in setOf("drawn and attached","validating visible labels"))gaps++
            if(locked) {stop("locked");return}
            if(timerEnd!=Long.MAX_VALUE && now>timerEnd+500)BlackBox.flag("timer overdue")
            main.postDelayed(this,if(firstDraw)750L else 250L)
        }
    }
    private data class Fingerprint(val clazz:String,val id:String,val description:Int,val content:Int,val editable:Boolean)
    private data class Candidate(val node:Node,val bounds:Rect,val visible:Rect,val depth:Int,val stamp:Fingerprint,
        val index:Int,val ancestors:List<Int>,val parentIndex:Int,val named:Boolean,
        val context:XRayContext.Item,val anchors:MutableList<Rect> = mutableListOf(),val menuRole:String?=null,
        val visual:Fingerprint=stamp,var childCountLabel:Boolean=false,var childCommand:Boolean=false,var witness:Int=0,var rowIdentity:Int=0,var heading:String?=null,var searchChild:Boolean=false,var hasSwitch:Boolean=false, var structuralSlot:Int?=null,var structuralMember:Boolean=false,var structuralClipped:Boolean=false,var structuralWitness:Int=0)
    private data class Target(val key:Char,val candidate:Candidate,val chip:RectF)
    private data class PointBadge(val key:Char,val value:String,val x:Int,val y:Int,val chip:RectF)
    private var pointBadges=emptyList<PointBadge>()
    private var taughtVisible=emptyMap<Char,String>()
    private fun labelCount()=targets.size+pointBadges.size
    private data class ExpectedTeach(val value:String,val window:Int,val bounds:Rect?,val witness:Int?,val point:Pair<Int,Int>?)
    private data class Scan(val nodes:List<Candidate>,val complete:Boolean,val protected:Boolean,val visited:Int,val longOnly:Int,val disabled:Int,val panel:XRayBox?=null,val movingRegions:List<XRayBox> = emptyList())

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
    // Some virtual tiles expose ACTION_CLICK without isClickable. Make these
    // available to a deliberate X-Ray selection only, never direct Fn or Send.
    private fun virtualTile(n:Node):Boolean {
        if((!unified && (!active || continuation!=null || origin!="in.swiggy.android")) || n.packageName?.toString()!=origin ||
            n.isClickable || n.isScrollable || n.isCheckable || editable(n) || !action(n,Node.ACTION_CLICK))return false
        val b=bounds(n)
        val id=n.viewIdResourceName.orEmpty()
        val label=n.contentDescription?.toString().orEmpty()+" "+n.text?.toString().orEmpty()
        return InspectionPolicy.actionTile(true,n.isEnabled,n.isVisibleToUser,
            !n.isPassword && !PersonalCatalog.riskyControl(id,label) && !FlowRules.risk(id) &&
            !Regex("\\b(pay|order|submit|checkout|confirm|approve|purchase|buy|delete|place order)\\b").containsMatchIn(PersonalCatalog.norm(label)),
            b.width()>=dp(16f) && b.height()>=dp(16f))
    }
    private fun clickable(n:Node)=n.isVisibleToUser && n.isEnabled && !n.isPassword &&
        (n.isClickable && action(n,Node.ACTION_CLICK) || virtualTile(n) ||
            n.packageName?.toString()=="com.instagram.android" && prefs.getBoolean("story_tap",false) &&
            n.viewIdResourceName.orEmpty().endsWith("/outer_container") && n.className.toString().endsWith("LinearLayout"))
    private fun protected(n:Node):Boolean {
        if(n.isPassword)return true
        if(!editable(n))return false
        val hint=n.hintText?.toString().orEmpty()
        val id=n.viewIdResourceName.orEmpty()
        if(Resolution.sensitive(hint,id))return true
        // Browser chrome may surround a valid tab shortcut. Keep URL fields out of automatic editor picks.
        return !unified && SmartSendPolicy.searchOrSensitive(hint,id) && !(hint+" "+id).contains("search",true)
    }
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
                if(!Unbound.allows(prefs,pkg) || pkg in blocked && !prefs.getBoolean(Unbound.ONLY,false)) return feedback("X-Ray unavailable in excluded app")
                BlackBox.begin(pkg,"manual")
                val editor=r.findFocus(Node.FOCUS_INPUT)
                if(editor!=null)try {
                    if(editable(editor) && !protected(editor) && sameWindow(editor,r)){
                        val cleared=editor.performAction(Node.ACTION_CLEAR_FOCUS)
                        BlackBox.add("clear editor request="+cleared)
                    }
                } finally {editor.recycle()}
                origin=pkg; windowId=r.windowId; excluded=if(prefs.getBoolean(Unbound.ONLY,false))emptySet() else blocked.toSet()
            } finally { r.recycle() }
            active=true
            launchMonitor(); startedAt=SystemClock.uptimeMillis(); firstDraw=false; reference=false; allowReassign=true
            continuation=null
            if(origin in setOf(FlowRules.IG,"in.swiggy.android") && android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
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
            // The overlay chord already owns the key. Return it before doing display discovery.
            if(unified)main.post(refresh) else rebuild()
        } catch(e:RuntimeException) { stop("start error "+e.javaClass.simpleName) }
    }
    fun startContinuation(pkg:String,action:String,before:Set<String>,blocked:Set<String>,labelTheme:String,trigger:String=action) {
        if (active || !Unbound.allows(prefs,pkg) || (!PersonalFlowPolicy.supports(action) && action!="choosePlay")) return
        try {
            val r=root()
            if(r==null){
                // A cross-window handoff may briefly have no active root. Start discovery
                // without a target and let rebuild verify the foreground before drawing.
                if(!unified || action !in setOf("attach","choices") || locked)return
                origin=pkg;windowId=-1
                excluded=if(prefs.getBoolean(Unbound.ONLY,false))emptySet() else blocked.toSet()
            } else try {
                val actual=r.packageName?.toString().orEmpty()
                if(actual!=pkg && !(unified && action in setOf("attach","choices") && pickerHandoff(actual) && Unbound.allows(prefs,actual)))return
                origin=actual; windowId=r.windowId; excluded=if(prefs.getBoolean(Unbound.ONLY,false))emptySet() else blocked.toSet()
            } finally { r.recycle() }
            active=true; extended=false; emptyNotified=false; theme=labelTheme; retryUsed=false; dirtySince=0L
            launchMonitor(); startedAt=SystemClock.uptimeMillis(); firstDraw=false; reference=false; allowReassign=true
            if(action=="stories" && android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
            val discovery=if(action=="precision")1500L else if(pkg=="com.whatsapp" && action=="attach") 2500L else PersonalFlowPolicy.DISCOVERY_MS
            initiator=trigger
            continuation=Continuation(action,before,startedAt+discovery,sourceWindow=before.firstOrNull()?.substringBefore(':')?.toIntOrNull() ?: windowId,sourcePkg=pkg,handoff=origin!=pkg)
            events(true)
            displays?.let { it.registerDisplayListener(displayListener,main); displayRegistered=true }
            arm(discovery)
            invalidate(0L)
            Log.i(TAG,"FLOW start "+action)
        } catch(e:RuntimeException) { stop("flow start error "+e.javaClass.simpleName) }
    }
    fun stop(reason:String) {
        if(!active) return
        suggestion=null;teachingFrom=null;rowKeys=emptySet();patternKeys=emptySet();lastStage=""
        focusRetries=0;emptyScans=0;queued=null;ready=-1L;asVoice=false
        teaching=0;verifying=false;outline=null;fav=null;picked="";scope="";pointMode="";promptHidden=false;asEditor=false;oldKey=null
        main.removeCallbacks(fadeOut)
        main.removeCallbacks(watch); epoch++
        BlackBox.metric(origin,"sessions")
        if(!firstDraw)BlackBox.metric(origin,"noDraw")
        val safeReason=reason.substringBefore(" code=")
        val stopClass=when(safeReason){
            "scan budget"->"scan incomplete"
            "protected input"->"protected input"
            "idle timeout","flow timeout"->"timer expired"
            else->if(firstDraw)"session ended" else "ended before first draw"
        }
        Insights.note("Overlay",origin,windowId,"$stopClass · draw callback=$firstDraw · labels=${labelCount()}")
        val outcome=Delivery.outcome(safeReason,firstDraw,sampled,drawn==generation,
            overlay?.healthy(labelCount())==true,gaps)
        BlackBox.add("stop $safeReason outcome=$outcome sampled=$sampled gaps=$gaps")
        if(!Resolution.normalExit(safeReason) && outcome in setOf("NO_DRAW","TIMEOUT_UNVERIFIED","ENDED"))
            BlackBox.flag("unverified exit")
        active=false
        structuralDirty=false
        continuation=null; reference=false; allowReassign=true
        if(displayRegistered) { try { displays?.unregisterDisplayListener(displayListener) } catch(_:RuntimeException) {} }
        displayRegistered=false; geometry=null; dirtySince=0L; retryUsed=false
        main.removeCallbacks(refresh); main.removeCallbacks(timeout)
        outline=null;generation++; drawn=-1L
        val view=overlay; overlay=null
        if(view!=null) try { wm?.removeViewImmediate(view) } catch(_:RuntimeException) {}
        targets.forEach { it.candidate.node.recycle() }; targets=emptyList(); pointBadges=emptyList(); taughtVisible=emptyMap()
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
        // Cosmetic events retain the drawn generation. Selection still rechecks the live tree.
        if(!hide && Resolution.stableRefresh(drawn==generation,structuralDirty,continuation!=null,moving)){
            if(!main.hasCallbacks(refresh))main.postDelayed(refresh,delay)
            return
        }
        outline=null;generation++; drawn=-1L
        structuralDirty=structuralDirty || hide
        if (hide) {
            if (continuation == null || moving) overlay?.pauseLabels(generation)
            else overlay?.setLabels(emptyList(),generation)
        }
        main.removeCallbacks(refresh)
        // Coalesce event bursts without allowing continuous content updates to starve refresh.
        main.postDelayed(refresh,minOf(delay,(dirtySince+100L-now).coerceAtLeast(0L)))
    }
    fun onEvent(e:AccessibilityEvent) {
        if(e.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.packageName!=null &&
            e.packageName.toString()!=recentMiss?.pkg)recentMiss=null
        if(!active) return
        if(locked) { stop("locked"); return }
        if(e.eventType==AccessibilityEvent.TYPE_VIEW_FOCUSED && e.windowId==windowId) {
            val source=e.source
            if(source!=null)try { if(editable(source)) {
                if(origin=="com.whatsapp" && source.packageName?.toString()==origin && !protected(source) &&
                    (teaching!=0 || verifying || reference || attaching() || inMenu || source.viewIdResourceName.orEmpty().endsWith("/entry"))) {
                    if(focusRetries++<2)BlackBox.add("composer refocus cleared="+source.performAction(Node.ACTION_CLEAR_FOCUS))
                    return
                }
                if(continuation==null && e.eventTime<=startedAt+280L){invalidate(0);return}
                if(attaching()) { BlackBox.add("composer focus during attachments"); settle();return }
                return stop("editor selected")
            } } finally { source.recycle() }
        }
        // Our own non-interactive overlay never participates in target discovery.
        if(e.packageName?.toString()==service.packageName && origin!=service.packageName) return
        when(e.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                {
                    val current=root()
                    val changed=try { current==null || current.windowId!=windowId || current.packageName?.toString()!=origin } finally { current?.recycle() }
                    invalidate(24L,changed)
                }
            AccessibilityEvent.TYPE_VIEW_SCROLLED,AccessibilityEvent.TYPE_VIEW_CLICKED ->
                if(e.windowId==windowId) {
                    BlackBox.add("interaction type="+e.eventType+" eventOffset="+(e.eventTime-startedAt)+" shown="+continuation?.shown+" drawn="+firstDraw)
                    val flow=continuation
                    if (flow == null && e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                        if(teaching>=2)return stop("teaching list changed")
                        // Progress widgets and stationary pagers also emit scroll events.
                        // Refresh their nodes without blanking labels or extending the timeout.
                        if(XRayPolicy.stationary(e.scrollDeltaX,e.scrollDeltaY,e.className?.toString().orEmpty(),e.fromIndex,e.toIndex)){
                            invalidate(24L,false);return
                        }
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
                        attaching() -> { BlackBox.add("sheet click recheck");settle() }
                        flow==null || !flow.shown || transitioning && e.eventTime<=startedAt -> invalidate(16L)
                        else -> stop("flow manual interaction")
                    }
                }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,AccessibilityEvent.TYPE_VIEW_FOCUSED ->
                if(e.windowId==windowId) invalidate(24L,false)
        }
    }

    private data class Entry(val node:Node,val depth:Int,val ancestors:List<Int>,val parentIndex:Int,
        val path:List<XRayContext.Part>)
    private fun scan(r:Node,clip:Rect,capture:ScreenSnapshot?=null):Scan {
        run?.let { it.scans++ }
        capture?.apply { window=r.windowId; pkg=r.packageName.toString(); rootBounds=bounds(r) }
        val queue=ArrayDeque<Entry>()
        val kept=ArrayList<Candidate>()
        val structure=ArrayList<StructureTree.Part>()
        val movingRegions=ArrayList<XRayBox>()
        val deadline=minOf(SystemClock.uptimeMillis()+(if(retryUsed) RETRY_MS else SCAN_MS),run?.end ?: Long.MAX_VALUE)
        var foregroundPanel:XRayBox?=null
        var visited=0; var longOnly=0; var disabled=0; var complete=true; var sensitive=false
        queue.add(Entry(Node.obtain(r),0,emptyList(),-1,emptyList()))
        try {
            while(queue.isNotEmpty()) {
                if(visited>=MAX_NODES || SystemClock.uptimeMillis()>=deadline) { complete=false; break }
                val (n,depth,ancestors,parentIndex,parentPath)=queue.removeFirst()
                try {
                    visited++
                    if(!sameWindow(n,r))continue
                    // Some pickers expose a hidden layout wrapper around visible children.
                    // Only traverse it during explicit picker discovery. A hidden node
                    // itself must never become a target, label, or action owner.
                    if(!n.isVisibleToUser && !origin.contains("swiggy",true)){
                        if(!unified || continuation?.action !in setOf("attach","choices") ||
                            n.childCount==0 || n.isPassword || editable(n) ||
                            FlowRules.risk(n.viewIdResourceName.orEmpty()) ||
                            android.os.Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive)continue
                    }
                    if(n.isVisibleToUser && editable(n) && n.isFocused)capture?.editor=true
                    if(n.isVisibleToUser && protected(n)) { sensitive=true; break }
                    if(n.isVisibleToUser)capture?.record(n,depth,visited,parentIndex)
                    val raw=bounds(n)
                    val visible=Rect(raw)
                    val inView=n.isVisibleToUser && !raw.isEmpty && !clip.isEmpty && visible.intersect(clip)
                    val click=action(n,Node.ACTION_CLICK)
                    if(inView && n.isClickable && !n.isEnabled) disabled++
                    val holdOnly=inView && !click && (n.isClickable || n.isLongClickable || action(n,Node.ACTION_LONG_CLICK))
                    if(holdOnly){
                        longOnly++
                        if(teaching==1 && longOnly<=8)BlackBox.add("teach long-only "+SmartSendObserver.safeId(n).substringAfterLast('/').take(42)+" "+visible.toShortString()+" enabled="+n.isEnabled)
                    }
                    val isTarget=inView && (voice(n) || clickable(n) || editable(n) && !protected(n) && action(n,Node.ACTION_FOCUS))
                    val clazz=n.className?.toString().orEmpty()
                    val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
                    val collection=n.collectionInfo!=null || clazz.endsWith("RecyclerView") ||
                        clazz.endsWith("ListView") || clazz.endsWith("GridView")
                    if(inView && (collection || n.isScrollable && !editable(n)))movingRegions.add(box(visible))
                    val path=parentPath+XRayContext.Part(visited,id,clazz,collection,box(if(inView) visible else raw))
                    val named=!n.contentDescription.isNullOrBlank() || (!editable(n) && !n.text.isNullOrBlank())
                    if(unified && inView){
                        val desc=if(editable(n))"" else n.contentDescription?.toString().orEmpty()
                        val label=if(editable(n))"" else n.text?.toString().orEmpty()
                        val eligible=isTarget && click && !editable(n) && !n.isCheckable && !n.isScrollable &&
                            !PersonalCatalog.riskyControl(id,desc+" "+label) && !FlowRules.risk(id)
                        structure.add(StructureTree.Part(visited,parentIndex,box(visible),clazz+"|"+id,collection,
                            isTarget && click,eligible,StructureTree.openIntent(desc) || StructureTree.openIntent(label) || click && n.actionList.any { it.id==Node.ACTION_CLICK && StructureTree.openIntent(it.label?.toString().orEmpty()) },
                            if(!editable(n) && named)fingerprint(n).hashCode() else (31*clazz.hashCode()+id.hashCode()),raw.height().toFloat()))
                    }
                    if(inView && named && !editable(n) && ancestors.isNotEmpty() && continuation==null){
                        val hash=fingerprint(n).hashCode()
                        for(row in kept)if(row.index in ancestors &&
                            (row.visible.width()>=(row.context.path.dropLast(1).lastOrNull { it.collection }?.box?.width ?: clip.width().toFloat())*.72f ||
                                unified && (row.context.path.last().tokens.any { it in setOf("item","card","cell","tile","row") } ||
                                    row.context.path.dropLast(1).any { it.collection })))
                            row.witness=31*row.witness+hash
                    }
                    // Conversation row identity includes descendant semantics, in memory only.
                    if(continuation?.action in setOf("inbox","stories") && !editable(n) && ancestors.isNotEmpty()) {
                        val row=kept.lastOrNull { it.index in ancestors && it.menuRole in setOf("conversation","directCandidate","story") }
                        if(row!=null) {
                            val part=n.contentDescription?.toString().orEmpty()+"|"+n.text?.toString().orEmpty()
                            if(part!="|")row.rowIdentity=31*row.rowIdentity+part.hashCode()
                        }
                    }
                    if(n.isCheckable || clazz.endsWith("Switch") || clazz.endsWith("CheckBox")){
                        kept.filter { it.index in ancestors }.forEach { it.hasSwitch=true }
                    }
                    if(inView && named && !isTarget && !editable(n) && ancestors.isNotEmpty()){
                        val owner=kept.lastOrNull { it.index==ancestors.last() && !it.named && !it.stamp.editable &&
                            it.visible.contains(visible) && it.visible.height()<=dp(60f) && it.visible.width()<=dp(96f) }
                        if(owner!=null){
                            if(XRayContext.countOnly(n.text?.toString().orEmpty(),n.contentDescription?.toString().orEmpty()))
                                owner.childCountLabel=true
                            else owner.childCommand=true
                        }
                    }
                    if(isTarget) {
                        val edit=editable(n)
                        val functional=XRayContext.functional(id,if(edit) "" else n.contentDescription?.toString().orEmpty(),clazz,edit)
                        val context=XRayContext.Item(visited,path,edit,functional,!edit && XRayContext.primaryReply(id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty()))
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
                        } ?: if(unified && (continuation==null || continuation?.action=="choices") && !edit)PersonalFlowPolicy.role("attach",id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty()) else null
                        val exact=fingerprint(n)
                        val visual=if(!edit && named && functional)exact.copy(
                            description=XRayContext.visualLabel(n.contentDescription?.toString().orEmpty()),
                            content=XRayContext.visualLabel(n.text?.toString().orEmpty())) else exact
                        kept.add(Candidate(Node.obtain(n),raw,visible,depth,exact,visited,ancestors,parentIndex,named,context,menuRole=menuRole,visual=visual,
                            rowIdentity=if(menuRole in setOf("conversation","directCandidate","story") && named) (n.contentDescription?.toString().orEmpty()+"|"+n.text?.toString().orEmpty()).hashCode() else 0))
                    }
                    if(inView && !editable(n) && origin=="com.instagram.android" &&
                        visible.centerY()<clip.top+clip.height()*.65f && visible.width()<clip.width()*.60f) {
                        val tag=RefinedPolicy.headings(n.contentDescription?.toString().orEmpty())
                            ?: RefinedPolicy.headings(n.text?.toString().orEmpty())
                        if(tag!=null) {
                            val owner=if(isTarget)kept.lastOrNull() else kept.lastOrNull { it.index in ancestors && it.visible.width()<clip.width()*.6f }
                            if(owner!=null && owner.visible.contains(visible) && owner.visible.width()<clip.width()*.6f &&
                                owner.visible.height()<=dp(76f) && !owner.stamp.editable) {
                                owner.heading=if(owner.heading==null || owner.heading==tag)tag else "!"
                            }
                        }
                    }
                    // A small clickable wrapper may carry a non-clickable Reply text.
                    // Promote only the direct wrapper with matching geometry, not the entire row.
                    if(inView && !isTarget && !editable(n) && named &&
                        XRayContext.primaryReply(id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())){
                        val ownerIndex=kept.indexOfLast { it.index==ancestors.lastOrNull() && !it.stamp.editable &&
                            it.visible.contains(visible) && it.visible.height()<=dp(64f) && it.visible.width()<=clip.width()*.48f &&
                            area(visible)*100>=area(it.visible)*25 }
                        if(ownerIndex>=0){
                            val owner=kept[ownerIndex]
                            kept[ownerIndex]=owner.copy(context=owner.context.copy(functional=true,primaryReply=true))
                        }
                    }
                    if(inView && !isTarget && !editable(n) && named && ancestors.isNotEmpty() &&
                        Unbound.match(id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())=='S'){
                        kept.lastOrNull { it.index==ancestors.last() && !it.stamp.editable &&
                            it.visible.contains(visible) && it.visible.height()<=dp(84f) &&
                            it.context.path.none { part->part.collection } }?.searchChild=true
                    }
                    // Visible noninteractive descendants may anchor a large click row visually.
                    // They are never substitute action targets.
                    // Menu tile labels may be non-clickable children of a compact native target.
                    if(inView && !isTarget && !editable(n) && ancestors.isNotEmpty() && (continuation!=null || unified)) {
                        val role=PersonalFlowPolicy.role(continuation?.action?.takeUnless { unified && it=="choices" } ?: "attach",id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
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
            if(complete && !sensitive) {
                val attachmentTiles=if(unified && origin=="com.whatsapp")verifiedAttachmentTiles(kept,clip) else emptyList()
                val generic=if(unified && attachmentTiles.isEmpty())attachmentPanel(kept,clip) else null
                val modal=if(attachmentTiles.isEmpty())XRayContext.modal(kept.map { it.context },box(clip),density) ?: generic else null
                if(attachmentTiles.isNotEmpty()) {
                    val ids=attachmentTiles.map { it.index }.toSet()
                    val region=Rect(attachmentTiles.first().visible)
                    attachmentTiles.drop(1).forEach { region.union(it.visible) }
                    foregroundPanel=box(region)
                    val outside=kept.filter { c->c.index !in ids && c.ancestors.none { it in ids } }
                    kept.removeAll(outside.toSet())
                    outside.forEach { it.node.recycle() }
                    capture?.branches(ids)
                    if(active)BlackBox.add("foreground attachments • background targets suppressed="+outside.size)
                } else if(modal!=null) {
                    capture?.foreground(modal)
                    foregroundPanel=kept.firstNotNullOfOrNull { c->c.context.path.firstOrNull { it.index==modal }?.box }
                    val outside=kept.filter { c->c.context.path.none { it.index==modal } || c.index==modal }
                    kept.removeAll(outside.toSet())
                    outside.forEach { it.node.recycle() }
                    if(active)BlackBox.add("foreground panel • background targets suppressed="+outside.size)
                }
            }
            if(unified && complete && !sensitive){
                val scoped=if(foregroundPanel==null)structure else structure.filter { foregroundPanel!!.contains(it.box) &&
                    (kept.any { c->c.index==it.id || c.context.path.any { part->part.index==it.id } }) }
                val pattern=StructureTree.rows(scoped,density)
                if(pattern!=null){
                    for(c in kept){
                        val row=pattern.rows.firstOrNull { c.index in it.members }
                        if(row!=null){
                            c.structuralMember=true
                            if(row.target==c.index){
                                c.structuralSlot=row.slot
                                c.structuralWitness=row.witness
                                c.witness=row.witness
                            }
                        }
                        c.structuralClipped=c.index in pattern.clipped
                    }
                    if(active && !inspected)BlackBox.add("native structure rows="+pattern.rows.size+" verified="+pattern.rows.count { it.target!=null }+" clipped="+pattern.clipped.size)
                }
            }
            capture?.let { snap->
                snap.complete=complete && !sensitive
                snap.protected=sensitive
                if(snap.complete)snap.screen=pointScreen(kept)
            }
            return Scan(kept,complete,sensitive,visited,longOnly,disabled,foregroundPanel,movingRegions)
        } catch(e:RuntimeException) {
            kept.forEach { it.node.recycle() }; throw e
        } finally { run?.let { it.nodes+=visited };queue.forEach { it.node.recycle() } }
    }
    private fun attachmentPanel(nodes:List<Candidate>,clip:Rect):Int? {
        val options=nodes.filter { it.menuRole in setOf("camera","gallery","document","video","audio","contact","plugins") &&
            !it.stamp.editable && safe(it) && it.bounds==it.visible && it.visible.height()<=dp(140f) }
        val branches=options.flatMap { c->c.context.path.drop(1).dropLast(1).map { it.index to it } }.distinctBy { it.first }
        val possible=branches.mapNotNull { (id,part)->
            val members=options.filter { c->c.context.path.any { it.index==id } }
                .distinctBy { it.menuRole }
            if(members.size<2 || members.count { it.menuRole in setOf("camera","gallery","document") }<2 ||
                part.box.width<clip.width()*.38f || part.box.height>clip.height()*.85f ||
                members.any { a->members.any { b->a!==b && Rect.intersects(a.visible,b.visible) } })return@mapNotNull null
            val named=part.tokens.any { it in setOf("sheet","dialog","popup","menu","attachment","picker") } ||
                part.clazz.contains("Dialog") || part.clazz.contains("Popup")
            val new=continuation?.takeIf { it.action=="attach" }?.let { flow->members.all { controlKey(it) !in flow.before } }==true
            if(!named && !new || members.size==2 && !(named && new))return@mapNotNull null
            val union=Rect(members.first().visible);members.drop(1).forEach { union.union(it.visible) }
            if(union.width()<part.box.width*.45f || union.height()<part.box.height*.25f)return@mapNotNull null
            part
        }
        // Nested wrappers around the same group: use the innermost proven panel.
        val inner=possible.minByOrNull { it.box.width*it.box.height } ?:return null
        if(possible.any { !it.box.contains(inner.box) })return null
        return inner.index
    }
    private fun verifiedAttachmentTiles(nodes:List<Candidate>,clip:Rect):List<Candidate> {
        val tiles=nodes.filter { PersonalFlowPolicy.attachmentTile(it.stamp.id) && it.bounds==it.visible &&
            !it.stamp.editable && it.visible.height()>=dp(28f) && it.visible.top>=clip.top+clip.height()*.35f }
        if(tiles.size<2 || tiles.distinctBy { it.stamp.id }.size!=tiles.size ||
            tiles.none { it.stamp.id.endsWith("/pickfiletype_gallery_holder") } ||
            tiles.any { a->tiles.any { b->a!==b && Rect.intersects(a.visible,b.visible) } })return emptyList()
        return tiles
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
                    (child.parentIndex == row.index || unified && row.index in child.ancestors) && b.contains(icon) &&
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
    private fun safeRow(c:Candidate):Boolean {
        if(safe(c))return true
        // Gmail exposes the entire subject/snippet as the row description, not as a command.
        return origin=="com.google.android.gm" && c.stamp.id.isBlank() && c.stamp.clazz.endsWith("FrameLayout") &&
            c.context.path.dropLast(1).any { it.collection } && !c.stamp.editable && !c.node.isPassword &&
            c.node.isEnabled && c.node.isVisibleToUser && !c.node.isCheckable && !c.hasSwitch
    }
    private fun voice(n:Node):Boolean {
        if(!n.isVisibleToUser || editable(n) || !n.isEnabled || n.isPassword ||
            !(n.isLongClickable || action(n,Node.ACTION_LONG_CLICK)))return false
        if(n.packageName?.toString()=="com.whatsapp" && n.viewIdResourceName.orEmpty()=="com.whatsapp:id/voice_note_btn")return true
        if(!unified)return false
        val id=PersonalCatalog.norm(n.viewIdResourceName.orEmpty().substringAfterLast('/'))
        val desc=PersonalCatalog.norm(n.contentDescription?.toString().orEmpty())
        return id in setOf("voice note btn","voice note button","hold to record","record voice button","record audio button","voice message button","voice note","voice record button") ||
            desc in setOf("hold to record","hold to record audio","hold to record voice message","record voice message","hold to record a voice message","press and hold to record")
    }
    private fun signature(c:Candidate):String? {
        if(voice(c.node))return KeyDictionary.token(listOf(origin,"mic",c.stamp.id))
        if(editableSafe(c)){
            val hint=c.node.hintText?.toString().orEmpty()
            if(c.stamp.id.isBlank() && hint.isBlank())return null
            return KeyDictionary.token(listOf(origin,"editor",c.stamp.id,c.stamp.clazz,hint))
        }
        if(!safe(c))return null
        val desc=c.node.contentDescription?.toString().orEmpty().trim()
        val shortText=c.node.text?.toString().orEmpty().trim()
        if(c.stamp.id.isBlank() && desc.isBlank() && shortText.isBlank())return null
        if(desc.length>100 || shortText.length>80)return null
        return KeyDictionary.token(listOf(origin,c.stamp.clazz,c.stamp.id,desc,shortText)+
            c.context.path.dropLast(1).map { it.id }.filter { it.isNotBlank() }.takeLast(2))
    }
    private fun reportReservation()=prefs.getString(BlackBox.MARK,"K")?.singleOrNull()?.takeIf { it in "KJ" }?.let { setOf(it) }.orEmpty()
    private fun explicitKeys():Set<Char>{
        val p=PersonalSettings.profile(prefs,origin) ?: return emptySet()
        return p.actions.filter { PersonalSettings.enabled(prefs,p,it) && PersonalSettings.manual(prefs,p,it) }
            .map { PersonalSettings.key(prefs,p,it) }.toSet()
    }
    private fun pickerEnabled()=prefs.getBoolean(Unbound.AUTO,true) && (automatic() || origin=="com.android.settings")
    private fun listRows(nodes:List<Candidate>,clip:Rect,includeEdges:Boolean=false):List<Candidate> {
        if(origin=="com.phonepe.app")return emptyList()
        // Start with complete native rows, across all Android widget types.
        // A structural subset cannot pre-empt a longer, verified native list.
        val verified=if(unified)nodes.filter { it.structuralSlot!=null && !it.structuralClipped }
            .sortedBy { it.structuralSlot } else emptyList()
        val dm=origin=="com.instagram.android" && (inboxTabs(nodes).isNotEmpty() || nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected })
        val groups=nodes.filter { c ->
            val b=c.visible
            val collection=c.context.path.dropLast(1).lastOrNull { it.collection }
            val collectionWidth=collection?.box?.width ?: clip.width().toFloat()
            val commentRow=c.context.path.any { it.tokens.any { token->token in setOf("comment","comments") } } ||
                nodes.any { child->c.index in child.ancestors && child.context.primaryReply }
            val collectionRow=collection!=null && !commentRow && c.context.path.size-c.context.path.indexOf(collection)<=3 && collection.box.contains(box(b)) &&
                b.width()>=collectionWidth*.80f && b.height() in dp(32f).toInt()..dp(150f).toInt() &&
                c.context.path.last().index!=collection.index
            !c.structuralClipped && !commentRow && !c.stamp.editable && c.bounds.width()==b.width() && MenuShape.visible(c.bounds.height(),b.height()) &&
            b.width()>=collectionWidth*.72f &&
            b.height()>=dp(16f) && (collection!=null || b.height()<=maxOf(dp(148f).toInt(),(clip.height()*.64f).toInt())) &&
            !c.node.isCheckable && (origin!="com.android.settings" || !c.hasSwitch) && !c.node.isScrollable && !c.stamp.id.contains(Regex("search|toolbar|navigation_bar|header|footer|banner|composer|floating|_fab|compose_button",RegexOption.IGNORE_CASE)) &&
            (collectionRow || when(origin) {
                "com.whatsapp" -> c.stamp.id.endsWith("/contact_row_container") || c.stamp.id.endsWith("/contact_row")
                "com.instagram.android" -> dm && (c.stamp.id.contains("thread") || c.stamp.id.isBlank()) && nodes.any { child ->
                    c.index in child.ancestors && b.contains(child.visible) &&
                    child.visible.centerX()<b.left+b.width()*0.23f && child.visible.height()>=b.height()*0.5f
                }
                "com.android.settings" -> !c.stamp.id.contains("search")
                else -> c.context.path.dropLast(1).any { it.collection || PersonalFlowPolicy.conversationScope(it.id,false) } ||
                    c.node.collectionItemInfo!=null || c.node.childCount>0 && (c.stamp.id.isNotBlank() || c.stamp.clazz.endsWith("Layout"))
            })
        }.groupBy { c->c.context.path.dropLast(1).lastOrNull { it.collection }?.index ?: c.parentIndex }
            .values.map { group->group.filter { c->group.none { it.index in c.ancestors } } }
            .filter { group->group.size>=2 && group.all { kotlin.math.abs(it.visible.left-group.first().visible.left)<dp(12f) } &&
                (origin in setOf("com.whatsapp","com.android.settings") || dm ||
                    group.all { it.context.path.dropLast(1).any { part->part.collection } || it.node.collectionItemInfo!=null } ||
                    group.size>=3 && group.map { it.stamp.id to it.stamp.clazz }.distinct().size==1) }
        // Ignore a smaller collection only when one list is clearly dominant.
        val bySize=groups.filter { g->!unified || g.sortedBy { it.visible.top }.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top } }
            .sortedByDescending { it.size }
        val native=bySize.firstOrNull()?.takeIf { MenuShape.dominant(it.size,bySize.getOrNull(1)?.size ?:0) }
            ?.sortedBy { it.visible.top }.orEmpty()
        // Keep structural holes for unsafe or unproven objects. Never substitute
        // a smaller secondary control when a row owner has no valid action.
        val rows=StructureTree.reconcile(native,verified,bySize.isNotEmpty()) {
            it.structuralMember && it.structuralSlot==null
        }
        if(!rows.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top })return emptyList()
        if(includeEdges)return rows
        // A separate playback bar can cover rows which the provider still calls visible.
        val bar=nodes.singleOrNull { bar->
            bar !in rows && bar.visible.width()>=clip.width()*.65f && bar.visible.height() in dp(32f).toInt()..dp(104f).toInt() &&
            bar.visible.top>clip.centerY() && rows.none { it.index in bar.ancestors } &&
            nodes.any { child->bar.index in child.ancestors && PersonalCatalog.norm(child.node.contentDescription?.toString().orEmpty()) in setOf("play","pause","play music","pause music") } &&
            nodes.any { child->bar.index in child.ancestors && PersonalCatalog.norm(child.node.contentDescription?.toString().orEmpty()) in setOf("next","next track","next song","skip next") }
        }
        val heights=rows.map { row->if(bar!=null && Rect.intersects(row.visible,bar.visible))maxOf(0,bar.visible.top-row.visible.top) else row.visible.height() }
        return RowVisibility.slots(heights).filter { MenuShape.visible(rows[it].bounds.height(),heights[it]) }.map { rows[it] }
    }
    private fun inboxTabs(nodes:List<Candidate>):List<Candidate> {
        if(origin!="com.instagram.android")return emptyList()
        val hits=nodes.filter { it.heading!=null && it.heading!="!" && it.visible==it.bounds && it.visible.height()>=dp(18f) }
        val first=hits.singleOrNull { it.heading=="primary" } ?:return emptyList()
        val line=hits.filter { kotlin.math.abs(it.visible.centerY()-first.visible.centerY())<=dp(12f) }
            .sortedBy { it.visible.left }
        if(line.any { PersonalCatalog.riskyControl(it.stamp.id,it.node.contentDescription?.toString().orEmpty()) } ||
            line.size !in 2..5 || line.none { it.heading in setOf("general","requests","message requests") } ||
            line.distinctBy { it.heading }.size!=line.size || line.zipWithNext().any { (a,b)->a.visible.right>b.visible.left+dp(3f) })return emptyList()
        return line
    }
    private var headingSurface=""
    private var headingCount=0
    private val chromeMemory=MappingEngine.ChromeMemory()
    private var patternKeys=emptySet<Char>()
    private fun spatial(nodes:List<Candidate>,clip:Rect,blocked:Set<Char>,rows:List<Candidate> = listRows(nodes,clip)):Map<Int,Char> {
        if(unified)return patternSlots(nodes,clip,blocked,rows)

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
        val directTabs=inboxTabs(nodes)
        if(rows.isEmpty() && grid!=null && directTabs.isEmpty()) {
            grid.sortedBy { it.first().visible.top }.forEachIndexed { i,line->line.forEachIndexed { j,c->
                Spatial.grid(i,j)?.takeUnless { it in blocked }?.let { out[c.index]=it }
            } }
            return out
        }
        val header=if(directTabs.isNotEmpty())directTabs else lines.filter { line->line.all { c->
            c.visible.bottom <= (rows.firstOrNull()?.visible?.top ?: clip.centerY()) &&
            (storyTile(c) || c.stamp.id.contains("tab",true) || c.stamp.clazz.endsWith("Tab") ||
                rows.isNotEmpty() && c.visible.width()>=clip.width()/7 && c.visible.height()<=dp(62f)) }
        }.maxByOrNull { it.first().visible.top }.orEmpty()
        header.take(Spatial.headers.length).forEachIndexed { i,c->if(Spatial.headers[i] !in blocked)out[c.index]=Spatial.headers[i] }
        val surface=rows.firstOrNull()?.let { row->
            origin+"/"+row.node.windowId+"/"+row.stamp.id+"/"+row.context.path.dropLast(1).takeLast(2).joinToString { it.id }
        }.orEmpty()
        if(surface.isNotEmpty() && (headingSurface!=surface || header.isNotEmpty())) {
            headingSurface=surface;headingCount=header.size
        }
        val letters=Spatial.positions(if(surface.isEmpty())header.size else headingCount)
        rows.forEachIndexed { i,c-> letters.getOrNull(i)?.takeUnless { it in blocked }?.let { out[c.index]=it } }
        return out
    }
    private fun rowSlot(rows:List<Candidate>,c:Candidate)=if(unified && rows.all { it.structuralSlot!=null })c.structuralSlot ?: rows.indexOf(c) else rows.indexOf(c)
    private fun rowAt(rows:List<Candidate>,slot:Int)=rows.singleOrNull { rowSlot(rows,it)==slot }
    private fun verticalMenu(nodes:List<Candidate>,panel:XRayBox?=null):List<Candidate>{
        val pool=nodes.filter { c->!c.stamp.editable && !c.node.isScrollable && !c.node.isCheckable &&
            c.bounds==c.visible && (panel!=null || c.menuRole!=null && c.menuRole!="!ambiguous" ||
                c.context.path.any { it.tokens.any { t->t in setOf("menu","dialog","popup","sheet") } }) }
        val outer=pool.filter { c->pool.none { it.index in c.ancestors && it.visible.contains(c.visible) } }
        val ids=StructureTree.vertical(outer.map { c->
            val b=c.visible;MenuShape.Item(c.index,c.parentIndex,b.left,b.top,b.right,b.bottom,true)
        },density)
        return ids.mapNotNull { id->outer.firstOrNull { it.index==id } }
    }
    private fun patternSlots(nodes:List<Candidate>,clip:Rect,blocked:Set<Char>,rows:List<Candidate>,gridOnly:Boolean=false):Map<Int,Char>{
        val out=linkedMapOf<Int,Char>()
        if(rows.isEmpty())verticalMenu(nodes).take(6).forEachIndexed { i,c->if(Spatial.picker[i] !in blocked)out[c.index]=Spatial.picker[i] }
        // List slots are position-based; do not shift around a conflict.
        rows.forEach { c->Spatial.picker.getOrNull(rowSlot(rows,c))?.takeUnless { it in blocked }?.let { out[c.index]=it } }
        val small=nodes.filter { c->!c.stamp.editable && c.visible.width()>=dp(28f) && c.visible.height()>=dp(24f) &&
            c.bounds==c.visible && c.visible.width()<=clip.width()*.60f && c !in rows && !c.structuralMember &&
            rows.none { it.index in c.ancestors } }
        // Groups may be wrapped, but never group by proximity alone. Grid candidates
        // require large same-type native siblings or a shared collection.
        val gridCells=nodes.filter { c->!c.stamp.editable && !c.hasSwitch && !c.node.isScrollable &&
            c.visible.width() in dp(40f).toInt()..(clip.width()*.58f).toInt() &&
            c.visible.height()>dp(25f) && c !in rows && !c.structuralMember && rows.none { it.index in c.ancestors } &&
            c.context.path.last().tokens.none { it in setOf("preview","icon","avatar","button","toolbar","tab") } &&
            c.context.path.dropLast(1).none { it.tokens.any { token->token in setOf("toolbar","navigation","tabs","composer") } } &&
            (c.stamp.clazz.endsWith("CardView") || c.context.path.dropLast(1).any { it.collection } ||
                c.context.path.last().tokens.any { it in setOf("card","tile","item","cell") }) }
        val outer=gridCells.filter { c->gridCells.none { it.index in c.ancestors } }
        val grid=if(rows.isEmpty() && out.isEmpty())MappingEngine.grid(outer.map { c->
            val collection=c.context.path.dropLast(1).lastOrNull { it.collection }
            MappingEngine.Cell(c.index,collection?.index ?: c.parentIndex,c.stamp.id+"|"+c.stamp.clazz,box(c.visible),
                c.bounds.width()==c.visible.width() && MenuShape.visible(c.bounds.height(),c.visible.height()),collection!=null,c.stamp.clazz.endsWith("CardView") ||
                    c.context.path.last().tokens.any { it in setOf("card","tile","item","cell") })
        },density) else null
        grid?.slots?.forEach { (id,k)->if(k !in blocked && k !in MappingEngine.verbs)out[id]=k }
        if(gridOnly)return if(grid==null)emptyMap() else out
        // Horizontal runs can coexist with the main list or grid. A true tab/chip
        // group has a native shared parent and alignment, not a random line of icons.
        val known=inboxTabs(nodes)
        val lines=small.groupBy { it.parentIndex }.values.flatMap { siblings->
            val lines=mutableListOf<MutableList<Candidate>>()
            for(c in siblings.sortedBy { it.visible.centerY() }){
                val last=lines.lastOrNull()
                if(last!=null && kotlin.math.abs(last.first().visible.centerY()-c.visible.centerY())<=dp(6f))last.add(c)
                else lines.add(mutableListOf(c))
            }
            lines.map { it.sortedBy { c->c.visible.left } }
        }.filter { line->
            line.size in 2..10 && line.all { c->c.index !in out && c.visible.height()<=dp(76f) &&
                c.visible.height()>=dp(24f) && !c.node.isScrollable &&
                (c.heading!=null && c.heading!="!" || c.context.path.last().tokens.any { it in setOf("tab","chip","filter") } ||
                    c.stamp.clazz.endsWith("Tab") || storyTile(c) || c.context.path.dropLast(1).any { it.tokens.any { t->t in setOf("tabs","navigation","filter","filters","chips","tabbar") } } ||
                    line.size>=3 && line.all { it.stamp.clazz==c.stamp.clazz && it.stamp.clazz.endsWith("Button") &&
                        kotlin.math.abs(it.visible.height()-c.visible.height())<=dp(8f) }) } &&
                line.zipWithNext().all { (a,b)->a.visible.right<=b.visible.left+dp(2f) }
        }
        val header=known.ifEmpty { lines.filter { line-> line.all { c->c.visible.bottom<=(rows.firstOrNull()?.visible?.top ?: clip.top+(clip.height()*.45f).toInt()) || c.visible.top>=clip.top+clip.height()*.80f } }
            .maxByOrNull { it.size }.orEmpty() }
        val occupied=out.values.toSet()+blocked+if(rows.isNotEmpty())MappingEngine.rowKeys else emptySet()
        MappingEngine.horizontal(header.map { it.index },occupied).forEach { (id,k)->out[id]=k }
        // A repeated, native reply run is useful discovery without promising that
        // a letter identifies the enclosing post or comment.
        if(rows.isEmpty() && grid==null){
            val replies=nodes.filter { it.context.primaryReply && !it.stamp.editable && it.bounds==it.visible && safe(it) }
                .groupBy { c->c.context.path.dropLast(1).lastOrNull { it.collection }?.index ?: c.parentIndex }.values
                .map { it.sortedBy { c->c.visible.top } }
                .filter { group->group.size>=3 && group.all { kotlin.math.abs(it.visible.left-group.first().visible.left)<=dp(12f) } &&
                    group.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top } }
            replies.singleOrNull()?.take(6)?.forEachIndexed { i,c->
                val k=Spatial.picker[i]
                if(k !in blocked && k !in out.values)out[c.index]=k
            }
        }
        return out
    }

    private fun chromeIdentity(c:Candidate):String? {
        if(!MappingEngine.eligibleChrome(c.context.path,c.context.functional,c.stamp.editable) &&
            !(unified && c.stamp.id.isNotBlank() && !c.stamp.editable && !c.structuralMember &&
                c.context.path.none { it.collection } && (c.named || c.context.functional)))return null
        return KeyDictionary.token(c.context.path.takeLast(5).map { it.clazz+"|"+it.id })
    }
    private fun screen(nodes:List<Candidate>):String {
        val marker=nodes.map { it.stamp.id.substringAfterLast('/') }.filter {
            it in setOf("contact_row","contact_row_container","entry","conversation_contact","outer_container","direct_inbox_recycler_view")
        }.distinct().sorted()
        return KeyDictionary.token(listOf(origin,if(nodes.any { it.stamp.editable })"editor" else "browse")+
            nodes.filter { it.node.isSelected && it.stamp.id.contains("tab") }.map { it.stamp.id }.sorted()+marker)
    }
    private fun pointScreen(nodes:List<Candidate>):String {
        val roots=nodes.flatMap { it.context.path.take(4) }.map { it.id }.filter { it.isNotBlank() }.distinct().sorted().take(20)
        return KeyDictionary.token(listOf("point",screen(nodes))+roots)
    }
    private fun savedHere(nodes:List<Candidate>):Map<Char,String> {
        val prefix="scope/"+origin+"/"+screen(nodes)+"/"
        val points="scope/"+origin+"/"+pointScreen(nodes)+"/"
        val saved=prefs.all
        fun scoped(path:String)=saved.filterKeys { it.startsWith(path) }.entries.associate { it.key.last() to it.value.toString() }
        return KeyDictionary.saved(prefs,origin)+scoped(prefix)+scoped(points)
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
    private fun editableSafe(c:Candidate)=c.stamp.editable && !protected(c.node) && c.node.isEnabled &&
        !PersonalCatalog.riskyControl(c.stamp.id,c.node.hintText?.toString().orEmpty())
    private fun usable(c:Candidate)=voice(c.node) || safe(c) || editableSafe(c)
    private fun searchControl(n:Node):Boolean {
        val hint=n.hintText?.toString().orEmpty()
        return hint.startsWith("search",true) || n.viewIdResourceName.orEmpty().substringAfterLast('/').contains("search",true) ||
            Unbound.match("",n.contentDescription?.toString().orEmpty(),"")=='S'
    }
    private fun focusEditor(n:Node):Boolean {
        val search=searchControl(n)
        if(search && clickable(n) && !n.isFocused && n.performAction(Node.ACTION_CLICK))return true
        return n.isFocused || n.performAction(Node.ACTION_FOCUS)
    }
    private fun automatic()=prefs.getBoolean(Unbound.AUTO,true) && !Unbound.lockedApp(origin)
    private fun taughtBindings(nodes:List<Candidate>,saved:Map<Char,String>):Map<Char,Candidate> {
        val blocked=PersonalSettings.reserved(prefs)+Unbound.macros(prefs,origin).keys
        val matches=saved.filterKeys { it !in blocked }.filterValues { !it.startsWith("pt,") }.mapNotNull { (key,value)->
            nodes.singleOrNull { matchesSaved(it,value) }?.let { key to it }
        }
        // Deterministic order for the one-badge-per-target presentation.
        // Direct shortcuts may intentionally use different modes for the same control.
        return matches.sortedBy { it.first }.toMap()
    }
    private fun validPoint(value:String,root:Rect,clip:Rect,scan:Scan):Pair<Int,Int>? {
        if(Unbound.lockedApp(origin))return null
        val pos=Spot.read(value.substringBefore(':'))?.position(root.width(),root.height()) ?:return null
        val x=root.left+pos.first;val y=root.top+pos.second
        val mic=scan.nodes.singleOrNull { voice(it.node) && it.visible.contains(x,y) }
        if(MappingEngine.movingPoint(x,y,scan.movingRegions) && !(mic!=null && value.endsWith(":hold")))return null
        if(!clip.contains(x,y) || scan.panel?.let { x<it.left || x>=it.right || y<it.top || y>=it.bottom }==true ||
            scan.nodes.any { it.visible.contains(x,y) && !usable(it) &&
                !(mic!=null && value.endsWith(":hold") && it.index in mic.ancestors && !it.node.isPassword && !it.stamp.editable) })return null
        if(scan.nodes.any { voice(it.node) && it.visible.contains(x,y) } && !value.endsWith(":hold"))return null
        if(origin=="com.whatsapp" && value.endsWith(":hold") && scan.nodes.none { voice(it.node) && it.visible.contains(x,y) } &&
            (x>root.left+root.width()*.82f && y>root.top+root.height()*.8f ||
             scan.nodes.any { it.stamp.editable && !it.node.isShowingHintText && !it.node.text.isNullOrBlank() }))return null
        return x to y
    }
    private fun contextOmissions(nodes:List<Candidate>):Map<Int,String> {
        if(!prefs.getBoolean("tf_clean",true))return emptyMap()
        val actions=nodes.map { c->
            val text=if(c.stamp.editable)"" else c.node.text?.toString().orEmpty()
            val desc=if(c.stamp.editable)"" else c.node.contentDescription?.toString().orEmpty()
            val role=c.context.path.last().tokens
            val profile=if(role.any { it in setOf("avatar","portrait","pic","photo","picture","username","author","handle","name") })
                XRayContext.profileKey(text,desc) else ""
            XRayContext.SurfaceAction(c.context,c.node.isScrollable,
                XRayContext.countOnly(text,desc) || c.childCountLabel && !c.childCommand,c.named,
                c.node.isCheckable,profile,XRayContext.statistic(text,desc))
        }
        val hidden=(XRayContext.hidden(nodes.map { it.context },density)+XRayContext.secondary(actions,density)).toMutableMap()
        if(unified)nodes.filter { it.structuralClipped }.forEach { hidden[it.index]="clipped native row" }
        // A proven primary native action may be a narrow descendant, not
        // the wide wrapper. Do not let cosmetic pruning erase it.
        if(unified)nodes.filter { it.structuralSlot!=null }.forEach { hidden.remove(it.index) }
        val viewport=nodes.firstOrNull()?.context?.path?.firstOrNull()?.box
        if(viewport!=null){
            val clip=Rect(viewport.left.toInt(),viewport.top.toInt(),viewport.right.toInt(),viewport.bottom.toInt())
            val full=listRows(nodes,clip,true)
            val kept=listRows(nodes,clip).map { it.index }.toSet()
            val dropped=full.filter { it.index !in kept }.map { it.index }.toSet()
            nodes.filter { it.index in dropped || it.ancestors.any { a->a in dropped } }.forEach { hidden[it.index]="clipped list row" }
        }
        return hidden
    }
    // A press and a manual overlay use the same row list, omissions and key owners.
    private data class Assignment(val rows:List<Candidate>,val bindings:Map<Char,Candidate>,
        val saved:Map<Char,String> = emptyMap(),val learned:Map<Char,Candidate> = emptyMap())
    private fun assignment(nodes:List<Candidate>,clip:Rect,hidden:Set<Int>,
        saved:Map<Char,String> = if(KeyDictionary.enabled(prefs,origin))savedHere(nodes) else emptyMap()):Assignment {
        val learned=taughtBindings(nodes,saved)
        val pool=nodes.filter { it.index !in hidden || it in learned.values || visibleRule(it)=="E" }
        val rows=listRows(pool,clip)
        return Assignment(rows,dictionary(nodes,clip,pool,rows,saved,learned),saved,learned)
    }
    private fun dictionary(nodes:List<Candidate>,clip:Rect,pool:List<Candidate>,rows:List<Candidate>,
        saved:Map<Char,String>,learned:Map<Char,Candidate>):Map<Char,Candidate> {
        val taught=KeyDictionary.enabled(prefs,origin)
        if(teaching!=0 && active || !taught && !automatic() && !pickerEnabled() || !prefs.getBoolean(PersonalSettings.ENABLED,false) ||
            origin=="com.phonepe.app")return emptyMap()
        val shared=prefs.all.keys.filter { it.startsWith(Unbound.WORLD) }.map { it.last() }.filter { Unbound.global(prefs,origin,it)!=null }
        val used=(if(unified)PersonalSettings.reserved(prefs)+explicitKeys() else KeyDictionary.blocked(prefs,origin))+
            Unbound.macros(prefs,origin).keys+shared
        val result=learned.toMutableMap()
        val microphones=nodes.filter { voice(it.node) }
        if(automatic() && microphones.isNotEmpty()){
            val mic=microphones.singleOrNull()?.takeIf { it.visible==it.bounds }
            val reason=when {
                mic==null->"ambiguous or clipped"
                mic in result.values->"learned"
                'M' in used->"manual or system owner"
                'M' in saved->"saved binding"
                else->{result['M']=mic;"hold"}
            }
            if(!active || !inspected)BlackBox.add("microphone owner=$reason")
        }
        val tiles=nodes.filter { origin=="com.whatsapp" && PersonalFlowPolicy.attachmentTile(it.stamp.id) }
        val grid=mediaGrid(nodes,clip)
        if(grid.isNotEmpty() || tiles.isNotEmpty()){
            if(unified && automatic() && origin=="com.whatsapp" &&
                grid.isNotEmpty() && grid.all { it.stamp.id.endsWith("/media_item_view") } &&
                nodes.none { it.stamp.editable && it.node.isFocused }){
                grid.zip(Resolution.gridKeys(grid.map { it.bounds.top },dp(6f).toInt())).forEach { (item,k)->
                        if(k !in PersonalSettings.reserved(prefs) && k !in shared && k !in Unbound.macros(prefs,origin) && k !in saved && k.toString()!=prefs.getString(BlackBox.MARK,"K") && item !in result.values && safe(item))result[k]=item
                    }
            }
            return result
        }
        val picker=rows.isNotEmpty() && pickerEnabled()
        val protected=PersonalSettings.reserved(prefs)+explicitKeys()+Unbound.macros(prefs,origin).keys+shared+saved.keys
        val unavailable=used+saved.keys+if(picker || unified && nodes.any { it.structuralMember })Spatial.picker.toSet() else emptySet()
        if(picker)rows.forEach { c->
            val k=Spatial.picker.getOrNull(rowSlot(rows,c)) ?:return@forEach
            if(k !in protected && safeRow(c) && c !in result.values &&
                (origin!="com.android.settings" || nodes.none { it.node.isCheckable && c.visible.contains(it.visible) }))result[k]=c
        }
        if(origin=="com.android.settings")return result
        if(unified && automatic() && rows.isEmpty()){
            val menus=verticalMenu(pool).filter { it.context.path.any { part->part.tokens.any { t->t in setOf("menu","dialog","popup","sheet") } } || it.menuRole!=null }
            // preserve order including blocked or unsafe options.
            if(menus.size>=2)menus.take(6).forEachIndexed { i,c->
                val k=Spatial.picker[i]
                if(k !in protected && k !in saved && safe(c) && c !in result.values)result[k]=c
            }
        }
        if(unified && pickerEnabled() && rows.isEmpty() && !nodes.any { it.structuralMember }){
            val slots=patternSlots(pool,clip,protected+result.keys,rows,gridOnly=true)
            for(c in pool){
                val k=slots[c.index] ?:continue
                if(k in Spatial.picker && k !in result && k !in protected && c !in result.values &&
                    !c.node.isCheckable && !c.hasSwitch && safe(c) && c.node.isClickable && clickable(c.node) &&
                    c.context.path.dropLast(1).any { it.collection } && c.visible.width()<clip.width()*.59f)
                    result[k]=c
            }
        }
        val layout=if(!unified || pool.any { storyTile(it) })spatial(pool,clip,saved.keys+explicitKeys()) else emptyMap()
        val tabs=inboxTabs(pool)
        val entries=mutableMapOf<Char,MutableList<Candidate>>()
        for(c in pool){
            if(c in rows || c in result.values || storyTile(c) || c in tabs || voice(c.node) || unified && c.structuralMember)continue
            val id=c.stamp.id
            val desc=if(c.stamp.editable)c.node.hintText else c.node.contentDescription
            val text=if(c.stamp.editable)"" else c.node.text?.toString().orEmpty()
            val k=when {
                origin=="com.whatsapp" && id.endsWith("/conversation_contact")->'G'
                (id.endsWith("/overflow_button") || desc?.toString()?.equals("More options",true)==true) && taught->'M'
                automatic() && c.searchChild->'S'
                automatic()->Unbound.match(id,desc?.toString().orEmpty(),text) ?:
                    if(unified && MappingEngine.searchId(id) && (desc.isNullOrBlank() && text.isBlank() ||
                        c.stamp.editable && PersonalCatalog.norm(desc?.toString().orEmpty()).startsWith("search"))) 'S' else null
                taught->Unbound.match(id,desc?.toString().orEmpty(),"")?.takeIf { it in "SHBF" }
                else->null
            } ?:continue
            if(c.stamp.editable && Resolution.address(c.stamp.id))continue
            if(unified && !c.stamp.editable && !c.node.isClickable && !voice(c.node) && !storyTile(c) && !c.context.functional)continue
            val profile=if(unified)PersonalSettings.profile(prefs,origin) else null
            val owner=profile?.actions?.singleOrNull { a->PersonalSettings.enabled(prefs,profile,a) && PersonalSettings.key(prefs,profile,a)==k }
            if(owner!=null && !PersonalCatalog.matches(owner,id,desc?.toString().orEmpty(),text) && !c.searchChild)continue
            if(k=='M' && microphones.isNotEmpty())continue
            if(k in unavailable || !unified && tabs.any { layout[it.index]==k } || !usable(c) || c.stamp.editable && k!='S')continue
            if(c.context.path.dropLast(1).any { it.collection } && (c.stamp.id.isBlank() && c.node.contentDescription.isNullOrBlank() || c.visible.width()>=clip.width()*.70f))continue
            entries.getOrPut(k){mutableListOf()}.add(c)
        }
        for((k,choices) in entries)if(k !in result)choices.singleOrNull()?.let { result[k]=it }
        for(c in pool) {
            val k=layout[c.index] ?:continue
            if(k !in unavailable && k !in result && safe(c) && c !in result.values &&
                (!unified || k !in MappingEngine.verbs && storyTile(c)) &&
                (c in rows || storyTile(c) || c in tabs || c.visible.bottom<=clip.centerY() && c.stamp.id.contains("tab")))result[k]=c
        }
        return result
    }
    // Macro steps use the current window only. Zero means no matching witness yet.
    fun macroSpot(pkg:String,key:Char):Triple<Int,Rect,Pair<Int,Int>>? {
        if(active || !Unbound.allows(prefs,pkg) || Unbound.lockedApp(pkg))return null
        origin=pkg
        val r=root() ?:return null
        try {
            if(r.packageName?.toString()!=pkg)return null
            val b=bounds(r)
            val snap=scan(r,b)
            try {
                if(!snap.complete || snap.protected)return null
                val item=savedHere(snap.nodes)[key] ?:return null
                if(!item.endsWith(":finish"))return null
                val pos=validPoint(item,b,b,snap) ?:return null
                return Triple(r.windowId,b,pos)
            } finally {snap.nodes.forEach {it.node.recycle()}}
        } finally {r.recycle()}
    }
    fun checkMacro(pkg:String)=macroControl(pkg,null,true)>0
    fun macroControl(pkg:String,key:Char?,wait:Boolean):Int {
        if(active || !Unbound.allows(prefs,pkg) || Unbound.lockedApp(pkg))return -1
        origin=pkg
        val r=root() ?:return -1
        try {
            if(r.packageName?.toString()!=pkg)return -1
            val clip=bounds(r)
            val s=scan(r,clip)
            try {
                if(!s.complete || s.protected)return -1
                if(key==null)return 1
                val item=savedHere(s.nodes)[key] ?:return 0
                if(item.startsWith("pt,"))return if(wait)-1 else 2
                if(item.endsWith(":hold") || item.endsWith(":double") || item.endsWith(":long"))return -1
                val hits=s.nodes.filter { matchesSaved(it,item) }
                if(hits.isEmpty())return 0
                val c=hits.singleOrNull() ?:return -1
                val n=c.node
                if(!n.refresh() || !sameWindow(n,r) || !n.isVisibleToUser || !usable(c) || bounds(n)!=c.bounds || !matchesSaved(c,item))return -1
                if(wait)return 1
                val fresh=root() ?:return -1
                try { if(!sameWindow(n,fresh))return -1 } finally {fresh.recycle()}
                return if(if(c.stamp.editable)focusEditor(n) else n.performAction(Node.ACTION_CLICK))1 else -1
            } finally { s.nodes.forEach { it.node.recycle() } }
        } finally { r.recycle() }
    }
    private fun mediaGrid(nodes:List<Candidate>,clip:Rect):List<Candidate> {
        val cells=nodes.filter { c->
            val b=c.bounds
            !c.stamp.editable && b.width() in (clip.width()*.12f).toInt()..(clip.width()*.36f).toInt() &&
                b.height() in (b.width()*.65f).toInt()..(b.width()*1.4f).toInt() && c.visible.width()>=b.width()*.9f &&
                MenuShape.visible(b.height(),c.visible.height())
        }
        val unique=cells.sortedByDescending { area(it.bounds) }.fold(mutableListOf<Candidate>()){ acc,c->
            if(acc.none { kotlin.math.abs(it.bounds.centerX()-c.bounds.centerX())<dp(8f) &&
                    kotlin.math.abs(it.bounds.centerY()-c.bounds.centerY())<dp(8f) })acc.add(c)
            acc
        }
        val groups=unique.groupBy { it.parentIndex }.values+listOf(unique)
        for(group in groups.sortedByDescending { it.size }){
            if(group.size<6)continue
            val rows=group.sortedBy { it.bounds.top }.fold(mutableListOf<MutableList<Candidate>>()){ acc,c->
                if(acc.isEmpty() || c.bounds.top-acc.last().first().bounds.top>dp(6f))acc.add(mutableListOf())
                acc.last().add(c);acc
            }.map { it.sortedBy { c->c.bounds.left } }.filter { line->
                line.size in 3..7 && line.last().bounds.right-line.first().bounds.left>=clip.width()*.80f &&
                    line.zipWithNext().all { (a,b)->kotlin.math.abs(a.bounds.right-b.bounds.left)<=dp(10f) } }
            val first=rows.firstOrNull() ?:continue
            val common=rows.filter { line->line.size==first.size && line.indices.all { i->kotlin.math.abs(line[i].bounds.left-first[i].bounds.left)<dp(5f) } }
            if(common.size<2 || common.zipWithNext().any { (a,b)->a.first().bounds.bottom>b.first().bounds.top+dp(3f) })continue
            val media=group.any { c->c.context.path.any { path->path.id.contains(Regex("gallery|media|photo|thumbnail|picker",RegexOption.IGNORE_CASE)) } }
            if(media || origin=="com.whatsapp" || group.all { it.context.path.any { item->item.collection } }){
                return common.flatten()
            }
        }
        return emptyList()
    }
    fun resetResolution(){
        cancelRow();stop("engine changed");recentMiss=null;suggestion=null;teachingFrom=null
        expectedWitness=null;headingSurface="";headingCount=0;chromeMemory.clear()
    }
    fun input(event:KeyEvent){
        if(event.keyCode!=KeyEvent.KEYCODE_SPACE || !active)recentMiss=null
        if(active && teaching==0 && !reference && event.keyCode!=KeyEvent.KEYCODE_SPACE)suggestion=null
    }
    fun miss(reason:Miss,detail:String=reason.label):Boolean {
        val now=SystemClock.uptimeMillis()
        if(lastMiss==reason && now-lastMissAt<650L)return true
        lastMiss=reason;lastMissAt=now
        (service as? FocusService)?.softMiss()
        if(prefs.getBoolean("tf_feedback",true) && (reason!=Miss.INCOMPLETE || prefs.getString(ShortcutConfig.HAPTIC,"subtle")=="off"))feedback(detail)
        return true
    }
    private fun remember(pkg:String,key:Char,id:Int,sig:String,reason:Miss){
        val reserved=PersonalSettings.reserved(prefs)+prefs.getString(BlackBox.MARK,"K").orEmpty().toSet()
        if(sig.isNotEmpty() && Resolution.hintAllowed(key,reserved,Unbound.lockedApp(pkg) ||
            !Unbound.allows(prefs,pkg) || pkg==service.packageName,reason))
            recentMiss=TeachMiss(pkg,id,sig,key,SystemClock.uptimeMillis())
    }
    fun rememberProfile(pkg:String,key:Char,s:ScreenSnapshot?,reason:Miss){
        if(s!=null && s.complete && !s.protected && s.pkg==pkg && !s.editor)
            remember(pkg,key,s.window,s.screen,reason)
    }
    fun snapshotFor(pkg:String,press:KeyRun):ScreenSnapshot {
        press.snapshot?.let { return it }
        val snap=ScreenSnapshot()
        press.snapshot=snap
        if(press.expired())return snap
        val r=root() ?:return snap
        try {
            if(r.packageName?.toString()!=pkg)return snap
            origin=pkg
            val g=geometry(r);val clip=Rect(g.root)
            if(clip.intersect(g.display) && clip.intersect(g.viewport))
                scan(r,clip,snap).nodes.forEach { it.node.recycle() }
        }finally{r.recycle()}
        return snap
    }
    private fun pickerRows(nodes:List<Candidate>,clip:Rect,hide:Set<Int> = contextOmissions(nodes).keys):List<Candidate>{
        val taught=if(KeyDictionary.enabled(prefs,origin))taughtBindings(nodes,savedHere(nodes)).values else emptyList()
        return listRows(nodes.filter { it.index !in hide || it in taught || visibleRule(it)=="E" },clip)
    }
    // The system Select All chord belongs to editors. Only a proven Gallery sheet can override it.
    fun gallery():Boolean {
        if(locked || !Unbound.allows(prefs,"com.whatsapp") || !prefs.getBoolean(Unbound.AUTO,true) ||
            active && (origin!="com.whatsapp" || reference || teaching!=0 || verifying ||
                continuation!=null && !attaching()))return false
        val r=root() ?:return false
        try {
            if(r.packageName?.toString()!="com.whatsapp")return false
            val focus=r.findFocus(Node.FOCUS_INPUT)
            if(focus!=null)try { if(editable(focus))return false }finally{focus.recycle()}
            val check=r.findAccessibilityNodeInfosByViewId("com.whatsapp:id/pickfiletype_gallery_holder")
            val present=try { check.count { it.isVisibleToUser && it.isEnabled }==1 }finally{check.forEach { it.recycle() }}
            if(!present)return false
            origin="com.whatsapp"
            val geo=geometry(r);val clip=Rect(geo.root)
            if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport))return false
            val s=scan(r,clip)
            try {
                val tiles=s.nodes.filter { PersonalFlowPolicy.attachmentTile(it.stamp.id) && it.visible==it.bounds && safe(it) }
                val gallery=tiles.singleOrNull { it.stamp.id.endsWith("/pickfiletype_gallery_holder") }
                if(!Resolution.galleryAllowed(origin=="com.whatsapp",s.nodes.any { it.stamp.editable && it.node.isFocused },
                    tiles.size,gallery!=null,!s.complete || s.protected || s.nodes.any { it.stamp.id.endsWith("/media_item_view") }))return false
                val g=gallery ?:return false
                val current=root() ?:return miss(Miss.CHANGED)
                try {
                    if(!sameWindow(r,current) || !g.node.refresh() || !clickable(g.node) ||
                        bounds(g.node)!=g.bounds || fingerprint(g.node)!=g.stamp || run?.expired()==true)return miss(Miss.CHANGED)
                    val before=s.nodes.map { controlKey(it) }.toSet()
                    if(run?.expired()==true)return miss(Miss.INCOMPLETE)
                    val blocked=prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
                    val style=prefs.getString(FocusService.XRAY_THEME,"app") ?: "app"
                    stop("flow selection")
                    BlackBox.begin("com.whatsapp","gallery")
                    if(!g.node.performAction(Node.ACTION_CLICK))return miss(Miss.UNAVAILABLE)
                    haptic();startContinuation("com.whatsapp","choices",before,blocked,style)
                    transitioning=true;return true
                }finally{current.recycle()}
            }finally{s.nodes.forEach { it.node.recycle() }}
        }catch(_:RuntimeException){return false}finally{r.recycle()}
    }
    fun direct(event:KeyEvent,pkg:String,key:Char,blocked:Set<String>,style:String):Boolean =
        directChecked(event,pkg,key,blocked,style,null)
    private fun directChecked(event:KeyEvent,pkg:String,key:Char,blocked:Set<String>,style:String,expected:ExpectedTeach?):Boolean {
        if(!Unbound.allows(prefs,pkg) || pkg=="com.phonepe.app")return false
        val shared=if(prefs.contains(Unbound.WORLD+key))Unbound.global(prefs,pkg,key) else null
        if(!(pkg=="com.android.settings" && key in Spatial.picker && prefs.getBoolean(Unbound.AUTO,true)) && shared==null && !KeyDictionary.enabled(prefs,pkg) && (!prefs.getBoolean(Unbound.AUTO,true) || Unbound.lockedApp(pkg)))return false
        if(key !in 'A'..'Z')return false
        if(active)stop("new shortcut")
        origin=pkg
        val r=root() ?: return false
        try {
            if(r.packageName?.toString()!=pkg)return false
            val geo=geometry(r)
            val clip=Rect(geo.root)
            if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport))return false
            val press=run
            val snap=if(press?.profile==true)ScreenSnapshot().also { press.snapshot=it } else null
            val s=scan(r,clip,snap)
            try {
                if(s.protected || !s.complete){
                    if(expected!=null){feedback("Learned target refreshing • try again");return true}
                    if(key in Spatial.picker && pickerEnabled() && key !in explicitKeys()){
                        BlackBox.begin(pkg,"picker");BlackBox.flag(if(s.protected)"protected input" else "scan incomplete");return miss(if(s.protected)Miss.PROTECTED else Miss.INCOMPLETE)
                    }
                    val claimed=press?.expected!=null || shared!=null || KeyDictionary.enabled(prefs,pkg) && (prefs.contains(KeyDictionary.base(pkg)+key) || prefs.all.keys.any { it.startsWith("scope/$pkg/") && it.endsWith("/$key") })
                    return claimed && miss(if(s.protected)Miss.PROTECTED else Miss.INCOMPLETE)
                }
                val savedKeys=if(KeyDictionary.enabled(prefs,pkg))savedHere(s.nodes) else emptyMap()
                val saved=savedKeys[key] ?: shared
                if(expected!=null && (saved!=expected.value || r.windowId!=expected.window)){
                    BlackBox.add("taught selection withheld • context changed");feedback("Learned target changed");return true
                }
                if(press?.expected!=null && saved!=null)return miss(Miss.CHANGED)
                if(saved!=null && saved.startsWith("pt,")){
                    BlackBox.begin(pkg,"point")
                    val b=bounds(r)
                    val pos=validPoint(saved,b,clip,s) ?:return true.also { BlackBox.flag("point blocked • moving or protected");feedback("Point unavailable • moving or protected area") }
                    if(expected!=null && expected.point!=pos)return true.also{feedback("Point moved • open X-Ray again")}
                    val (x,y)=pos
                    if(press?.expired()==true)return miss(Miss.INCOMPLETE)
                    (service as? FocusService)?.studio?.touch(pkg,r.windowId,event,x,y,saved.substringAfter(':'),b)
                    return true
                }
                customVisibility=prefs.all.keys.any { it.startsWith("visibility/"+origin+"/") }
                val hidden=contextOmissions(s.nodes).keys
                val plan=assignment(s.nodes,clip,hidden,savedKeys)
                val picks=if(key in Spatial.picker && s.nodes.none { it.stamp.id.endsWith("/media_item_view") } && pickerEnabled() && key !in explicitKeys() && saved==null)
                    plan.rows else emptyList()
                val local=plan.bindings[key]
                if(unified && origin=="com.whatsapp" && local==null && key in Spatial.picker &&
                    s.nodes.any { it.stamp.id.endsWith("/media_item_view") } && saved==null && key !in explicitKeys())
                    return miss(Miss.INCOMPLETE)
                if(expected!=null && (local==null || local.bounds!=expected.bounds || local.witness!=expected.witness)){
                    BlackBox.add("taught selection withheld • target changed");feedback("Learned target changed");return true
                }
                if(MenuShape.localFirst(local!=null || picks.isNotEmpty() || saved!=null,
                    KeyDictionary.enabled(prefs,pkg) && key !in KeyDictionary.blocked(prefs,pkg) &&
                    prefs.all.keys.any { it.startsWith("scope/$pkg/") && it.endsWith("/$key") })){
                    BlackBox.begin(pkg,"dictionary");BlackBox.flag("key=$key reason=no local match")
                    remember(pkg,key,r.windowId,pointScreen(s.nodes),Miss.ELSEWHERE)
                    return miss(Miss.ELSEWHERE)
                }
                val c=local ?: return if(picks.isNotEmpty() || unified && key in Spatial.picker && key !in explicitKeys() && s.nodes.any { it.structuralMember }){
                    BlackBox.begin(pkg,"picker");val slot=Spatial.picker.indexOf(key)
                    val row=rowAt(picks,slot)
                    val why=when {
                        row==null->"outside visible list"
                        !safeRow(row)->"protected row"
                        row.hasSwitch->"toggle"
                        else->"reserved or remapped"
                    }
                    BlackBox.add("key=$key rows="+picks.size+" slot="+(slot+1)+" reason="+why);BlackBox.flag("slot unavailable")
                    miss(Miss.UNAVAILABLE,"No available row for this key")
                } else if(saved!=null) {
                    remember(pkg,key,r.windowId,pointScreen(s.nodes),Miss.MISSING)
                    miss(Miss.MISSING,"Shortcut unavailable here")
                } else {
                    if(press?.profile!=true && s.nodes.none { it.stamp.editable && it.node.isFocused } &&
                        key !in KeyDictionary.blocked(prefs,pkg))remember(pkg,key,r.windowId,pointScreen(s.nodes),Miss.MISSING)
                    false
                }
                BlackBox.begin(pkg,"dictionary")
                BlackBox.add("key=$key saved="+(saved!=null))
                if(picks.isNotEmpty())BlackBox.add("picker rows="+picks.size+" key="+key+" slot="+(picks.indexOf(c)+1))
                val before=s.nodes.map { controlKey(it) }.toSet()
                // The release/hold path acquires a fresh tree and verifies the same row.
                // Refreshing this copy before arming discards the original witness.
                if(press?.expired()==true)return miss(Miss.INCOMPLETE)
                if(press?.valid(c.node)==false || press?.expected!=null && expectedWitness!=c.witness)return miss(Miss.CHANGED)
                if(c in picks){
                    armRow(event,c,before,blocked,style,rowSlot(picks,c))
                    return true
                }
                val current=root() ?: return miss(Miss.CHANGED)
                try {
                    val n=c.node
                    if(!sameWindow(n,current) || !n.refresh() || !clickable(n) && !editableSafe(c) && !voice(n) || !usable(c) ||
                        bounds(n)!=c.bounds || fingerprint(n)!=c.stamp ||
                        saved!=null && !matchesSaved(c,saved)) {
                        BlackBox.flag("target changed");return miss(Miss.CHANGED)
                    }
                    if(press?.expired()==true)return miss(Miss.INCOMPLETE)
                    val kind=saved?.substringAfter(':') ?: if(voice(n))"hold" else null
                    if(voice(n) && kind!="hold"){BlackBox.flag("mic requires Hold");return miss(Miss.UNAVAILABLE,"Hold the microphone shortcut")}
                    if(kind in setOf("long","hold","double")) {
                        (service as? FocusService)?.studio?.touch(pkg,r.windowId,event,c.visible.centerX(),c.visible.centerY(),kind!!,bounds(r))
                        return true
                    }
                    val ok=if(c.stamp.editable)focusEditor(n) else activate(c,n,storyTile(c))
                    BlackBox.add("native request accepted=$ok")
                    if(ok) {
                        haptic()
                        val mode=saved?.substringAfter(':') ?: when {
                            storyTile(c) || c.stamp.id.endsWith("/media_item_view") || c in plan.rows->"finish"
                            unified && c.menuRole in setOf("gallery","document","contact","audio","video")->"choices"
                            key=='M' && c.stamp.id.contains("overflow")->"menu"
                            key=='F'->"attach"
                            key=='D'->"inbox"
                            key=='S' && !c.stamp.editable->"type"
                            else->"finish"
                        }
                        when {
                            mode=="type" || mode in setOf("focus","finish") && c !in picks && (searchControl(n) || c.searchChild)->(service as? FocusService)?.typeAfter(pkg)
                            mode in setOf("favorite","finish","focus")->watchChange(pkg,n)
                            else->startContinuation(pkg,mode,before,blocked,style)
                        }
                    } else miss(Miss.UNAVAILABLE,"Control rejected shortcut")
                } finally { current.recycle() }
                return true
            } finally { s.nodes.forEach { it.node.recycle() } }
        } catch(_:RuntimeException) { return miss(Miss.CHANGED) } finally { r.recycle() }
    }
    private var verifying=false
    private var outline:Rect?=null
    private fun preview(key:Char){
        val r=root() ?:return stop("missing preview window")
        try {
            if(!Unbound.allows(prefs,origin) || r.packageName?.toString()!=origin || r.windowId!=windowId)return stop("preview changed")
            val box=bounds(r)
            val snap=scan(r,box)
            try {
                if(!snap.complete || snap.protected)return stop("preview blocked")
                val saved=savedHere(snap.nodes)[key] ?: Unbound.global(prefs,origin,key)
                val point=saved?.takeIf { it.startsWith("pt,") }?.let { validPoint(it,box,box,snap) }
                val c=assignment(snap.nodes,box,contextOmissions(snap.nodes).keys).bindings[key]
                val chain=Unbound.macros(prefs,origin)[key]
                if(chain!=null){
                    feedback("Preview only · "+chain.replace(",", " → "));return
                }
                outline=if(point==null)c?.visible?.let { Rect(it) } else {
                    val x=point.first;val y=point.second;val d=dp(13f).toInt()
                    if(snap.nodes.any { it.visible.contains(x,y) && !usable(it) })null else Rect(x-d,y-d,x+d,y+d)
                }
                if(outline==null)feedback("No unique target here")
                else {feedback("Preview only · Fn + $key");haptic()}
                overlay?.invalidate()
            } finally {snap.nodes.forEach { it.node.recycle() }}
        } finally {r.recycle()}
    }
    private var pointMode=""
    private var promptHidden=false
    private var retryPoint=Pair(0,0)
    private fun touchable(on:Boolean) {
        overlay?.let { v->
            val lp=v.layoutParams as WindowManager.LayoutParams
            lp.flags=if(on)lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { wm?.updateViewLayout(v,lp) } catch(_:RuntimeException){ stop("touch unavailable") }
        }
    }
    private fun offerPoint(x:Int,y:Int){
        if(Unbound.lockedApp(origin))return feedback("Point unavailable here")
        retryPoint=x to y
        teaching=7;promptHidden=false;renew();overlay?.invalidate()
        BlackBox.add("teach no unique target • point offered")
    }
    private var oldKey:Char?=null
    private var asEditor=false
    private var asVoice=false
    private var scope=""
    private var fav:String?=null
    private var picked=""
    private fun choose(x:Int,y:Int,badge:Candidate?=null) {
        if(!active || teaching!=1 || locked)return
        if(drawn!=generation){BlackBox.add("teach touch during refresh");return feedback("Screen refreshing • tap again")}
        val r=root() ?: return
        try {
            if(r.windowId!=windowId || r.packageName?.toString()!=origin || geometry(r)!=geometry)return
            val clip=bounds(r)
            val s=scan(r,clip)
            try {
                if(s.protected || !s.complete){BlackBox.flag("teach protected="+s.protected+" complete="+s.complete);return feedback("Screen changed. Try again")}
                BlackBox.add("teach capture complete longOnly="+s.longOnly)
                val hits=s.nodes.filter { c->if(badge!=null)c.node==badge.node && c.stamp==badge.stamp else c.visible.contains(x,y) }
                val mic=hits.singleOrNull { voice(it.node) }
                if(mic!=null && hits.none { it!==mic && (!usable(it) || it.visible==mic.visible && clickable(it.node)) }){
                    picked=signature(mic) ?:return
                    scope="scope/"+origin+"/"+screen(s.nodes)+"/"
                    learned=picked;asVoice=true;asEditor=false;fav=null;oldKey=null;pointMode=""
                    BlackBox.add("teach verified microphone • identity required")
                    teaching=2;promptHidden=false;renew();overlay?.invalidate();haptic();return
                }
                if(badge==null && MappingEngine.movingPoint(x,y,s.movingRegions) &&
                    (pointMode.isNotEmpty() || hits.isEmpty()))return feedback("Moving list • teach a control instead")
                if(pointMode.isNotEmpty() && badge==null){
                    if(Unbound.lockedApp(origin) || !clip.contains(x,y) || hits.any { !usable(it) }){
                        BlackBox.flag("point rejected reason="+when { Unbound.lockedApp(origin)->"locked app";!clip.contains(x,y)->"outside";else->"protected" })
                        return feedback("Protected location")
                    }
                    picked=Spot(pointMode,x-clip.left,y-clip.top,clip.width(),clip.height()).encoded()
                    scope="scope/"+origin+"/"+pointScreen(s.nodes)+"/"
                    learned=picked;asEditor=false;asVoice=false;fav=null;oldKey=null
                    BlackBox.add("teach point captured mode=$pointMode")
                    teaching=2;promptHidden=false;renew();overlay?.invalidate();haptic();return
                }
                val c=hits.minByOrNull { area(it.visible) } ?:return if(badge==null)offerPoint(x,y) else feedback("Target moved • choose again")
                if(hits.count { area(it.visible)==area(c.visible) }!=1 || !usable(c)){
                    BlackBox.flag(if(!usable(c))"teach blocked • protected" else "teach blocked • equal bounds")
                    return feedback("Ambiguous or protected control")
                }
                oldKey=targets.singleOrNull { it.candidate.node==c.node }?.key
                asEditor=c.stamp.editable;asVoice=voice(c.node);promptHidden=false
                val sig=signature(c)
                val row=favorite(c)
                fav=row?.takeIf { id->s.nodes.count { favorite(it)==id }==1 }
                picked=if(sig!=null && s.nodes.count { signature(it)==sig }==1)sig else ""
                if(picked.isEmpty() && fav==null)return if(badge==null)offerPoint(x,y) else feedback("Tap the target to save a point")
                scope="scope/"+origin+"/"+screen(s.nodes)+"/"
                val preset=teachingFrom
                teachingFrom=null
                if(preset!=null && picked.isNotEmpty() && preset.pkg==origin && preset.window==r.windowId &&
                    preset.screen==pointScreen(s.nodes) && preset.key !in PersonalSettings.reserved(prefs) &&
                    preset.key.toString()!=prefs.getString(BlackBox.MARK,"K")){
                    scope="scope/"+origin+"/"+preset.screen+"/"
                    learned=picked;learnKey=preset.key;fav=null
                    if(asEditor)saveTeaching("focus") else {teaching=3;renew();overlay?.invalidate()}
                    return
                }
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
    private var recentKeys=setOf<Char>()
    private var recentPkg=""
    private var recentUntil=0L
    private var pendingMode=""
    private fun saveTeaching(mode:String,confirmed:Boolean=false) {
        val prefix=if(scope.isEmpty())KeyDictionary.base(origin) else scope
        val conflict=prefs.contains(prefix+learnKey) || prefs.contains(Unbound.chain(origin)+learnKey) ||
            learnKey in KeyDictionary.blocked(prefs,origin) || learnKey in KeyDictionary.saved(prefs,origin) ||
            prefs.all.keys.any { it.startsWith("scope/$origin/") && it.endsWith("/$learnKey") }
        if(!confirmed && conflict){pendingMode=mode;teaching=6;overlay?.invalidate();return}
        val result=BindingEdit.save(prefs,origin,prefix,learnKey,"$learned:$mode",targets.map { it.key }.toSet(),oldKey)
        if(result==null){feedback("No spare letter. Choose another");teaching=2;overlay?.invalidate();return}
        recentKeys=setOfNotNull(learnKey,oldKey,result.substringAfter("→ ","").singleOrNull())
        recentPkg=origin;recentUntil=SystemClock.uptimeMillis()+30000
        feedback(result+"  ·  Undo in My actions")
        haptic();stop("taught")
    }
    private fun teach(e:KeyEvent):Boolean {
        if(e.keyCode==KeyEvent.KEYCODE_ESCAPE || e.keyCode==KeyEvent.KEYCODE_BACK) {stop("cancel teach");return true}
        if(KeyEvent.isModifierKey(e.keyCode))return false
        if(e.keyCode==KeyEvent.KEYCODE_SPACE){promptHidden=!promptHidden;overlay?.invalidate();renew();return true}
        if(e.keyCode in setOf(KeyEvent.KEYCODE_TAB,KeyEvent.KEYCODE_ENTER) && teaching==1){teaching=5;promptHidden=false;overlay?.invalidate();return true}
        if(e.isCtrlPressed || e.isMetaPressed || e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {stop("cancel teach");return true}
        val k=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
        renew()
        when(teaching) {
            7->{
                teaching=1
                if(k=='Y'){pointMode="A";choose(retryPoint.first,retryPoint.second)}
                overlay?.invalidate()
            }
            6->{if(k=='Y')saveTeaching(pendingMode,true) else {teaching=2;overlay?.invalidate()}}
            5->{if(k in "EAR"){pointMode=k.toString();teaching=1;overlay?.invalidate()}}
            1->if(pointMode.isEmpty())targets.singleOrNull { it.key==k }?.let { choose(0,0,it.candidate) } ?: feedback("Tap a control or choose its badge")
            4->{
                if(pointMode.isNotEmpty() && k !in "AG")return true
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
                if(k in PersonalSettings.reserved(prefs) || k.toString()==prefs.getString(BlackBox.MARK,"K")){
                    feedback("Reserved for editing or a global shortcut");return true
                }
                learnKey=k
                if(asEditor)saveTeaching("focus") else if(fav!=null)saveTeaching("favorite") else {teaching=3;overlay?.invalidate()}
            }
            3->{
                if(asVoice && k!='H'){feedback("Voice note • press H for Hold");return true}
                if(pointMode.isNotEmpty() && k !in "FDHO")return true
                val mode=mapOf('D' to "double",'H' to "hold",'O' to "long",'F' to "finish" ,'M' to "menu",'A' to "attach",'L' to "choices",'T' to "type")[k] ?: return true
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
    private fun watchChange(pkg:String,node:Node){
        val session=BlackBox.session()
        val copy=Node.obtain(node)
        val old=fingerprint(node);val box=bounds(node);val selected=node.isSelected
        main.postDelayed({
            try {
                if(session==BlackBox.session()) {
                    val r=root()
                    try {
                        val changed=r==null || !sameWindow(copy,r) || !copy.refresh() || !copy.isVisibleToUser ||
                            bounds(copy)!=box || fingerprint(copy)!=old || copy.isSelected!=selected || old.editable && copy.isFocused
                        BlackBox.add(if(changed)"post-action change observed • outcome unverified" else "unchanged target • unverified")
                    } finally {r?.recycle()}
                }
            }catch(_:RuntimeException){ }finally {copy.recycle()}
        },440L)
    }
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
        if(a.visible==b.visible && a.stamp==b.stamp && a.parentIndex==b.parentIndex &&
            a.stamp.id.isNotBlank() && a.witness==b.witness && a.named && b.named)return true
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
    private fun independentChild(c:Candidate):Boolean {
        val leaf=c.context.path.last()
        return c.stamp.editable || c.node.isCheckable || c.context.primaryReply ||
            c.context.functional && (leaf.tokens.any { it in setOf("menu","more","overflow","call","follow","send","play","pause","delete","remove","add","toggle","star","save","bookmark","download","options","switch") } ||
            leaf.clazz.endsWith("Switch") || leaf.clazz.endsWith("CheckBox") || leaf.clazz.endsWith("ImageButton"))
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
        val p=XRayPlacement.precise(box(anchor(c)),box(c.visible),box(clip),obstacles,placed.map { box(it) },density,badgeDp)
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
    private var emptyScans=0
    private var focusRetries=0
    private var ready=-1L
    private var queued:Pair<Int,Long>?=null
    val inMenu get()=active && continuation?.action=="precision"
    fun promote():Boolean {
        if(!active || continuation!=null || teaching!=0 || verifying || extended)return false
        reference=false;touchable(false);extended=true;allowReassign=true;emptyNotified=false
        renew();invalidate(0L);BlackBox.add("extended • second Fn")
        return true
    }
    private data class RowPress(val code:Int,val device:Int,val due:Long,val start:Long,val pkg:String,
        val row:Candidate,val slot:Int,val before:Set<String>,val blocked:Set<String>,val style:String)
    private var pendingRow:RowPress?=null
    private val longRow=Runnable { pendingRow?.let { finishRow(it,true) } }
    fun cancelRow(){
        main.removeCallbacks(longRow)
        pendingRow?.row?.node?.recycle()
        pendingRow=null
    }
    private fun armRow(e:KeyEvent,row:Candidate,before:Set<String>,blocked:Set<String>,style:String,slot:Int){
        cancelRow()
        val due=e.downTime+android.view.ViewConfiguration.getLongPressTimeout()
        pendingRow=RowPress(e.keyCode,e.deviceId,due,e.downTime,origin,row.copy(node=Node.obtain(row.node)),slot,before,blocked.toSet(),style)
        main.postAtTime(longRow,due)
    }
    fun rowEvent(e:KeyEvent){
        val job=pendingRow ?:return
        if(e.deviceId==job.device && e.keyCode==job.code && e.action==KeyEvent.ACTION_UP){
            Resolution.hold(job.start,e.downTime,e.isCanceled,e.eventTime,job.due)?.let { finishRow(job,it) } ?:cancelRow()
        } else if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0)cancelRow()
    }
    private fun finishRow(job:RowPress,hold:Boolean){
        if(pendingRow!==job)return
        pendingRow=null;main.removeCallbacks(longRow)
        var accepted=false;var reported=false
        try {
            if(active || job.pkg!=origin || !Unbound.allows(prefs,origin))return
            if(android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
            val root=root() ?:return
            try {
                val old=job.row
                if(root.packageName?.toString()!=job.pkg || !sameWindow(old.node,root))return
                val g=geometry(root)
                val clip=Rect(g.root)
                if(!clip.intersect(g.display) || !clip.intersect(g.viewport))return
                val fresh=scan(root,clip)
                try {
                    if(fresh.protected || !fresh.complete){
                        BlackBox.add(if(fresh.protected)"row blocked reason=protected" else "row blocked reason=incomplete")
                        miss(if(fresh.protected)Miss.PROTECTED else Miss.INCOMPLETE);reported=true
                        return
                    }
                    val c=rowAt(pickerRows(fresh.nodes,clip),job.slot) ?:run {BlackBox.add("row blocked reason=missing slot");return}
                    val n=c.node
                    fun drift(a:Rect,b:Rect)=maxOf(kotlin.math.abs(a.left-b.left),kotlin.math.abs(a.top-b.top),
                        kotlin.math.abs(a.right-b.right),kotlin.math.abs(a.bottom-b.bottom))
                    val tolerance=minOf(dp(6f).toInt(),old.visible.height()/8)
                    val delta=maxOf(drift(c.bounds,old.bounds),drift(c.visible,old.visible))
                    val same=MenuShape.stableRow(n==old.node,c.stamp==old.stamp,c.witness==old.witness,delta,tolerance)
                    val reason=when {
                        !same && n!=old.node -> "different row"
                        !same && c.stamp!=old.stamp -> "identity"
                        !same && c.witness!=old.witness -> "row contents"
                        !same -> "movement"
                        !clickable(n) || !safeRow(c) -> "protected"
                        n.isSelected!=old.node.isSelected -> "selection"
                        else -> null
                    }
                    if(reason!=null){BlackBox.add("row blocked reason=$reason delta=$delta");return}
                    val liveRoot=root() ?:return
                    try { if(!sameWindow(n,liveRoot) || geometry(liveRoot)!=g){
                        BlackBox.add("row blocked reason=window");return
                    } } finally {liveRoot.recycle()}
                    BlackBox.add("row verified delta=$delta")
                    if(run?.expired()==true){miss(Miss.INCOMPLETE);reported=true;return}
                    if(!hold)accepted=n.performAction(Node.ACTION_CLICK)
                    else if(action(n,Node.ACTION_LONG_CLICK) || n.isLongClickable)
                        accepted=n.performAction(Node.ACTION_LONG_CLICK)
                    else {
                        if(Unbound.lockedApp(origin) || c.structuralSlot!=null && c.visible.width()<clip.width()*.72f)return
                        val y=c.visible.centerY()
                        val x=MenuShape.xPositions(c.visible.left,c.visible.right).firstOrNull { px->
                            fresh.nodes.none { it.index!=c.index && it.index !in c.ancestors && it.visible.contains(px,y) }
                        } ?:return
                        if(x!=c.visible.centerX())BlackBox.add("overlay avoidance • clear row segment")
                        val live=root() ?:return
                        try { if(!sameWindow(n,live) || geometry(live)!=g)return } finally {live.recycle()}
                        val path=android.graphics.Path().apply { moveTo(x.toFloat(),y.toFloat()) }
                        val stroke=android.accessibilityservice.GestureDescription.StrokeDescription(path,0L,
                            android.view.ViewConfiguration.getLongPressTimeout()+120L)
                        val gesture=android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
                        accepted=service.dispatchGesture(gesture,null,null)
                    }
                    if(accepted){
                        haptic()
                        if(hold)startContinuation(job.pkg,"precision",job.before,job.blocked,job.style)
                        else if(unified && (pickerHandoff(job.pkg) || c.menuRole in setOf("gallery","document","contact","audio","video")))
                            startContinuation(job.pkg,"choices",job.before,job.blocked,job.style)
                    }
                }finally{fresh.nodes.forEach { it.node.recycle() }}
            }finally{root.recycle()}
        }catch(_:RuntimeException){ BlackBox.flag("picker unavailable") }
        finally {
            job.row.node.recycle()
            BlackBox.add("row slot="+(job.slot+1)+" hold="+hold+" requested="+accepted)
            if(!accepted){BlackBox.flag("picker changed or rejected");if(!reported)miss(Miss.CHANGED)}
        }
    }

    private val menuHint=Regex("popup|sheet|menu|dialog|context|action_mode|action_bar|selection|toolbar|option",RegexOption.IGNORE_CASE)
    private fun menuChoices(nodes:List<Candidate>,flow:Continuation):List<Candidate>{
        val options=nodes.filter { c->controlKey(c) !in flow.before && c.bounds==c.visible &&
            !c.stamp.editable && !c.node.isScrollable && clickable(c.node) && !c.node.isCheckable &&
            !c.stamp.id.contains("contact_row") && !c.stamp.id.contains("thread_row") }
        val items=options.filter { c->options.none { it.index in c.ancestors && it.visible.contains(c.visible) } }.map { c->
            val path=c.context.path
            val b=c.visible
            val parent=path.dropLast(1).lastOrNull { it.collection }?.index ?: c.parentIndex
            MenuShape.Item(c.index,parent,b.left,b.top,b.right,b.bottom,path.any { menuHint.containsMatchIn(it.id+" "+it.clazz) })
        }
        val display=service.resources.displayMetrics
        val shape=MenuShape.detect(items,display.widthPixels,display.heightPixels,density) ?:return emptyList()
        flow.horizontal=shape.horizontal
        val selected=shape.ids.map { id->options.first { it.index==id } }
        // Only expose safe buttons. Revalidate the complete ordered set at selection.
        val allowed=selected.indices.filter { safe(selected[it]) }
        val choices=allowed.map { selected[it] }
        flow.letters=MappingEngine.display(List(choices.size){null},MenuShape.menuKeys(shape.horizontal,choices.size).let { keys->List(choices.size){keys.getOrNull(it)} },List(choices.size){null},reportReservation(),emptySet())
        if(flow.restore!=null && choices.map { it.stamp to it.bounds }!=flow.restore)return emptyList()
        return choices
    }


    private fun controlKey(c:Candidate)=PersonalFlowPolicy.controlKey(c.node.windowId,c.stamp.id,c.stamp.clazz,
        c.bounds.left,c.bounds.top,c.bounds.right,c.bounds.bottom)
    private fun flowCandidates(nodes:List<Candidate>,flow:Continuation,panel:XRayBox?=null):List<Candidate> {
        if(flow.action=="precision")return menuChoices(nodes,flow)
        val group=flowGroup(nodes,flow)
        if(flow.action=="inbox" && origin=="com.instagram.android") {
            val tabs=inboxTabs(nodes)
            val selected=nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected }
            val rows=group.ifEmpty {
                if(tabs.isNotEmpty() || unified && selected) {
                    val viewport=nodes.firstOrNull()?.context?.path?.firstOrNull()?.box
                    val clip=viewport?.let { Rect(it.left.toInt(),it.top.toInt(),it.right.toInt(),it.bottom.toInt()) }
                        ?: Rect(0,0,service.resources.displayMetrics.widthPixels,service.resources.displayMetrics.heightPixels)
                    listRows(nodes,clip).filter { it.rowIdentity!=0 && safeRow(it) &&
                        (!unified || it.menuRole in setOf("conversation","directRow") ||
                            selected && it.context.path.dropLast(1).any { it.collection && PersonalFlowPolicy.conversationScope(it.id,true) }) }
                        .takeIf { it.distinctBy { c->c.rowIdentity }.size==it.size }.orEmpty()
                } else emptyList()
            }
            return (tabs+rows).distinctBy { it.index }
        }
        if(unified && group.isEmpty() && flow.action=="attach" && panel!=null){
            // Foreground must already have been proven by the scan. Two distinct,
            // recognized new choices suffice; nothing from underneath can leak in.
            val choices=nodes.filter { c->c.menuRole!=null && c.menuRole!="!ambiguous" && !c.stamp.editable &&
                safe(c) && c.bounds==c.visible && panel.contains(box(c.visible)) && c.visible.height()<=dp(120f) &&
                controlKey(c) !in flow.before }
            val outer=choices.filter { c->choices.none { it.index in c.ancestors && it.menuRole==c.menuRole } }
            if(outer.size>=2 && outer.distinctBy { it.menuRole }.size==outer.size &&
                outer.none { a->outer.any { b->a!==b && Rect.intersects(a.visible,b.visible) } })return outer
        }
        if(unified && group.isEmpty() && flow.action in setOf("attach","choices")){
            val new=nodes.filter { controlKey(it) !in flow.before && !it.stamp.editable && it.bounds==it.visible && safe(it) }
            val viewport=nodes.firstOrNull()?.context?.path?.firstOrNull()?.box
            val newWindow=new.isNotEmpty() && new.all { it.node.windowId!=flow.sourceWindow } && flow.sourceWindow>=0
            val scope=panel ?: viewport?.takeIf { newWindow }
            val options=verticalMenu(new,scope)
            if(options.size>=2 && (scope!=null || options.count { it.menuRole!=null && it.menuRole!="!ambiguous" }>=2))return options
        }
        return group
    }
    private fun flowGroup(nodes:List<Candidate>,flow:Continuation):List<Candidate> {
        if(flow.action=="attach" && origin=="com.whatsapp") {
            val holders=nodes.filter { PersonalFlowPolicy.attachmentTile(it.stamp.id) && it.visible==it.bounds &&
                !it.stamp.editable && it.visible.height()>=dp(28f) && it.menuRole !in listOf(null,"!ambiguous") &&
                !PersonalCatalog.riskyControl(it.stamp.id,it.node.contentDescription?.toString().orEmpty()) }
            if(holders.size>=2 && holders.all { controlKey(it) !in flow.before } && holders.distinctBy { it.menuRole }.size==holders.size && holders.any { it.menuRole=="gallery" } &&
                holders.none { a->holders.any { b->a!==b && Rect.intersects(a.visible,b.visible) } })return holders
        }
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
        Insights.note("Overlay",origin,windowId,"Draw callback · ${targets.size} labels")
        if(!firstDraw) {
            if (continuation == null) renew(resetAlpha=false)
            BlackBox.metric(origin,"draws");BlackBox.metric(origin,"elapsed",SystemClock.uptimeMillis()-startedAt)
            firstDraw=true; BlackBox.add("first draw labels="+labelCount())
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
        val projection=if(unified && continuation==null && teaching==0 && origin!="com.phonepe.app" &&
            prefs.getBoolean(PersonalSettings.ENABLED,false) && PersonalSettings.profile(prefs,origin)!=null)ScreenSnapshot() else null
        try {
            val r=root() ?: run {
                val flow=continuation
                if(flow!=null && !flow.shown && !expired(flow) && flow.attempts++<5) { invalidate(60L);return }
                return recover("active window unavailable")
            }
            try {
                val actual=r.packageName?.toString().orEmpty()
                if(actual!=origin){
                    val f=continuation
                    if(!unified || f?.action !in setOf("attach","choices") || !pickerHandoff(actual) ||
                        !Unbound.allows(prefs,actual) || actual in excluded)return stop("app changed")
                    origin=actual;f!!.handoff=true;f.shown=false
                    allowReassign=true;BlackBox.add("system picker handoff")
                }
                if(origin in excluded)return stop("app changed")
                val newWindow=r.windowId
                val sameSurface=newWindow==windowId
                val geo=geometry(r)
                val clip=Rect(geo.root)
                if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport)) return recover("empty viewport")
                lostAt=0L
                val result=scan(r,clip,projection); scanned=result
                if(teaching>=2 && !sameSurface)return stop("teaching window changed")
                Log.i(TAG,"SCAN window="+newWindow+" visited="+result.visited+" clickable="+result.nodes.size+
                    " longOnly="+result.longOnly+" disabled="+result.disabled+" complete="+result.complete)
                Insights.note("X-Ray",origin,newWindow,"visited=${result.visited} · targets=${result.nodes.size} · complete=${result.complete} · disabled=${result.disabled}")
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
                    if(attaching() && firstDraw && continuation!!.attempts++<3) {
                        retryUsed=true;moving=true;invalidate(48L);return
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
                if(result.nodes.isEmpty() && continuation==null && teaching==0 && !reference && savedHere(result.nodes).values.none { it.startsWith("pt,") } &&
                    emptyScans++<3) {
                    if(android.os.Build.VERSION.SDK_INT>=33)service.clearCache()
                    val windows=service.windows.orEmpty()
                    try {
                        val w=windows.firstOrNull { it.isActive && it.type==Window.TYPE_APPLICATION && it.displayId==0 && it.id==r.windowId }
                        val fresh=w?.root
                        try {
                            BlackBox.add("empty retry=$emptyScans visited="+result.visited+" refreshed="+(fresh?.packageName?.toString()==origin && fresh.refresh()))
                        }finally{fresh?.recycle()}
                    }finally{windows.forEach { it.recycle() }}
                    invalidate(50L*emptyScans)
                    return
                }
                if(result.nodes.isNotEmpty())emptyScans=0
                if(continuation==null && teaching==0 && !reference){
                    val pending=recentMiss ?: suggestion
                    recentMiss=null
                    suggestion=pending?.takeIf { it.matches(origin,newWindow,pointScreen(result.nodes),SystemClock.uptimeMillis()) }
                    if(suggestion!=null && overlay==null){
                        val token=suggestion
                        main.postDelayed({ if(token===suggestion){suggestion=null;overlay?.invalidate()} },
                            (token!!.at+Resolution.HINT_MS-SystemClock.uptimeMillis()).coerceAtLeast(0))
                    }
                }
                val flow=continuation
                if(flow!=null && expired(flow)) {
                    if(!firstDraw && !inMenu && prefs.getBoolean("tf_feedback",true))
                        feedback(if(flow.action=="stories")"Instagram did not expose a Story row" else "No safe choices found")
                    return stop("flow timeout")
                }
                if(flow?.shown==true && !sameSurface && !attaching() && !(unified && flow.action=="choices")) return stop("flow window changed")
                if(unified && flow!=null && (flow.action=="choices" || flow.action=="attach" && flow.handoff) && !flow.shown && result.nodes.isNotEmpty()){
                    val fresh=result.nodes.filter { controlKey(it) !in flow.before }
                    val grid=mediaGrid(result.nodes,clip)
                    val newSurface=flow.handoff || flow.before.isNotEmpty() && fresh.size>=2 &&
                        (result.panel!=null || fresh.size*2>=result.nodes.size &&
                        (newWindow!=flow.sourceWindow || grid.size>=3 || listRows(result.nodes,clip).size>=2 || verticalMenu(fresh).size>=2))
                    if(newSurface && result.nodes.none { it.stamp.editable && it.node.isFocused }){
                        // Return to the exact manual mapping engine, not another
                        // restricted app-specific menu. Continue until typing/exit.
                        continuation=null;allowReassign=true;moving=false;renew()
                        BlackBox.add("verified picker transition • continuing X-Ray")
                        invalidate(0L);return
                    }
                }
                val tiles=if(flow==null && origin=="com.whatsapp") result.nodes.filter {
                    PersonalFlowPolicy.attachmentTile(it.stamp.id) && !it.stamp.editable
                }.distinctBy { it.stamp.id } else emptyList()
                if(sheetOnly!=tiles.isNotEmpty()) {
                    sheetOnly=tiles.isNotEmpty()
                    allowReassign=true
                    BlackBox.add("attachment tiles="+tiles.size)
                }
                customVisibility=prefs.all.keys.any { it.startsWith("visibility/"+origin+"/") }
                val canonicalHidden=if(flow!=null)emptyMap() else contextOmissions(result.nodes)
                val contextual=if(teaching!=0 || extended || flow!=null)emptyMap() else canonicalHidden
                val omit = essentialOmissions(result.nodes,clip)
                val plan=if(flow==null)assignment(result.nodes,clip,if(unified)canonicalHidden.keys else contextual.keys) else Assignment(emptyList(),emptyMap())
                val baseBindings=plan.bindings
                val showLearned=flow==null && teaching==0 && prefs.getBoolean(PersonalSettings.ENABLED,false)
                val saved=if(showLearned)plan.saved else emptyMap()
                val taught=if(showLearned)plan.learned else emptyMap()
                val learnedVisible=taught.values.map { it.index }.toSet()
                val taughtKeys=saved.keys
                val nextPoints=if(flow==null && teaching==0) saved.entries.filter { it.value.startsWith("pt,") &&
                    it.key !in PersonalSettings.reserved(prefs) && it.key !in Unbound.macros(prefs,origin) }.mapNotNull { (k,value)->
                    validPoint(value,geo.root,clip,result)?.let { (x,y)->
                        val side=dp(16f)
                        val chip=RectF(x-side/2,y-side/2,x+side/2,y+side/2)
                        if(box(clip).contains(box(chip)))PointBadge(k,value,x,y,chip) else null
                    }
                } else emptyList()
                pointBadges=nextPoints.filter { point->nextPoints.count { RectF.intersects(it.chip,point.chip) }==1 && taught.values.none { c->c.visible.contains(point.x,point.y) } }
                val reservedPoints=pointBadges.map { it.key }.toSet()
                val media=if(teaching==0 && !extended && (flow==null || flow.action=="choices" && origin=="com.whatsapp" && result.nodes.none { it.stamp.editable && it.node.isFocused }))mediaGrid(result.nodes,clip) else emptyList()
                val stage=when {
                    media.isNotEmpty()->"media grid"
                    flow?.action=="attach" || sheetOnly->"attachments"
                    else->flow?.action ?: "manual"
                }
                if(stage!=lastStage){lastStage=stage;BlackBox.add("stage=$stage ready for mapping")}
                val positionalPool=result.nodes.filter { it.index !in (if(unified)canonicalHidden else contextual) || it.index in learnedVisible || visibleRule(it)=="E" }
                val list=if(media.isEmpty() && flow==null && !sheetOnly)plan.rows else emptyList()
                rowKeys=if(flow==null && pickerEnabled())baseBindings.filter { (key,c)->key in Spatial.picker && c in list && key !in taughtKeys }.keys else emptySet()
                val slots=if(media.isNotEmpty()){
                    media.map { it.index }.zip(Resolution.gridKeys(media.map { it.bounds.top },dp(6f).toInt())).toMap()
                } else if(unified && sheetOnly && tiles.size>=2){
                    tiles.filter { it.stamp.id.endsWith("/pickfiletype_gallery_holder") }.associate { it.index to 'A' }
                } else if(flow==null && !sheetOnly)spatial(positionalPool,clip,taughtKeys+if(unified)explicitKeys() else emptySet(),list) else emptyMap()
                val eligibleBase=if(media.isNotEmpty() && (!unified || flow!=null))media else if(sheetOnly)tiles else if(flow==null)result.nodes.filter { c ->
                    val rule=visibleRule(c)
                    if(c.index in learnedVisible || unified && c in baseBindings.values && rule!="X")true
                    else if(rule!=null)rule=="E" || rule=="X" && extended
                    else if(unified && !extended && teaching==0 && voice(c.node))false
                    else if(unified && !extended && teaching==0 && prefs.getBoolean("tf_clean",true) &&
                        (c.structuralMember || c.structuralClipped) && c !in list)false
                    else teaching!=0 || c.index in slots || c.index in learnedVisible || !(
                        !extended && list.isNotEmpty() && !independentChild(c) && (c.ancestors.any { it in slots } ||
                            list.any { it.visible.contains(c.visible) && it.index!=c.index } ||
                            c.stamp.id.endsWith("/contact_selector") ||
                            c.stamp.id.endsWith("/contact_row_container") && c.visible.height()<dp(36f)) ||
                        c.index in omit || c.index in contextual || redundant(c,result.nodes))
                } else {
                    val candidates=flowCandidates(result.nodes,flow,result.panel)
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
                    if(unified && flow.action=="attach" && candidates.isEmpty() && flow.attempts==3)
                        BlackBox.add("attachment discovery foreground="+(result.panel!=null)+" new controls="+result.nodes.count { controlKey(it) !in flow.before }+
                            " recognized roles="+result.nodes.count { it.menuRole!=null && it.menuRole!="!ambiguous" })
                    if (flow.action=="inbox" && candidates.isEmpty() && flow.attempts==3) {
                        BlackBox.add("inbox rows="+result.nodes.count { it.menuRole=="directCandidate" }+
                            " tabSelected="+result.nodes.any { it.stamp.id.endsWith("/direct_tab") && it.node.isSelected })
                    }
                    if(candidates.isEmpty()) {
                        if((!flow.shown || flow.attempts<6 && movable()) && (flow.attempts<6 ||
                            !flow.shown && (inMenu || flow.action=="attach" || unified && flow.action=="choices" || flow.action in setOf("stories","inbox") && origin=="com.instagram.android")) && !expired(flow)) {
                            flow.attempts++
                            if(android.os.Build.VERSION.SDK_INT>=33){
                                if(flow.action=="stories" && flow.attempts in setOf(3,7))service.clearCache()
                                if(unified && FlowRules.refreshPicker(flow.action,flow.shown,flow.attempts)){
                                    // Same-window Compose sheets may arrive without a new root.
                                    // Discard stale evidence; the next pass still has to prove a menu.
                                    val cleared=runCatching { service.clearCache() }.getOrDefault(false)
                                    BlackBox.add("picker refresh=$cleared attempt="+flow.attempts+" windowChanged="+(newWindow!=flow.sourceWindow))
                                }
                            }
                            invalidate(if(flow.action=="stories" || flow.attempts>4)90L else 32L); return
                        }
                        if(unified && !flow.shown && prefs.getBoolean("tf_feedback",true))feedback("No verified choices • open X-Ray manually")
                        return stop("flow menu not confirmed")
                    }
                    candidates
                }
                val eligible=(eligibleBase+if(flow==null)taught.values else emptyList()).distinctBy { it.index }
                    .filter { c->c.index in learnedVisible || pointBadges.none { point->c.visible.contains(point.x,point.y) &&
                        c.visible.width()<=dp(100f) && c.visible.height()<=dp(100f) } }
                if(!inspected && (flow==null || eligible.isNotEmpty() || flow.attempts>=3)) {
                inspected=true
                BlackBox.add("list rows="+list.size+" grid="+media.size+" positional="+slots.size)
                BlackBox.add("taught saved="+saved.size+" unique="+taught.size+" points="+pointBadges.size+" hidden="+contextual.values.groupingBy { it }.eachCount())
                BlackBox.add("inspect visited="+result.visited+" native="+result.nodes.size+" eligible="+eligible.size+" longOnly="+result.longOnly+" disabled="+result.disabled)
                result.nodes.filterNot { it.stamp.editable }.take(32).forEach { c ->
                    val id=SmartSendObserver.safeId(c.node).substringAfterLast('/').take(50)
                    BlackBox.add("node "+c.index+" parent="+c.parentIndex+" "+id+" "+SmartSendObserver.safeClass(c.node).substringAfterLast('/')+" "+c.bounds.toShortString()+
                        " "+(contextual[c.index] ?: c.menuRole ?: if(c in eligible)"eligible" else "filtered"))
                }
            }
            val priorityBindings=baseBindings
            val sorted=eligible.sortedWith(compareBy<Candidate>(
                    { if(it.index in learnedVisible)0 else if(it in priorityBindings.values)1 else if(it.index in slots) (if(unified)2 else 1) else if(unified)3 else 2 },
                    { if(media.isNotEmpty())media.indexOf(it) else 0 },
                    { role(it) },{ it.visible.top },{ it.visible.left },{-it.depth},{area(it.visible)}))
                val reportKeys=reportReservation()
                val capacity=XRayPolicy.CAPACITY-pointBadges.size-reportKeys.size
                if(contextual.isNotEmpty()) Log.i(TAG,"CONTEXT omitted="+contextual.size+" groups="+
                    contextual.values.groupingBy { it }.eachCount())
                val distinct=ArrayList<Candidate>()
                val positions=ArrayList<RectF>()
                val occupied=pointBadges.map { it.chip }
                val obstacles=eligible.map { anchor(it) }.filter { it.width()<=dp(140f) && it.height()<=dp(110f) }.map { box(it) }
                var duplicateCount=0
                var unplaced=0
                for(c in sorted) {
                    if(distinct.size==capacity) break
                    if(distinct.any { duplicate(c,it) }) {duplicateCount++;continue}
                    val aligned=if(c.index in slots || flow?.action=="inbox" || inMenu) {
                        val y=c.visible.exactCenterY()
                        val size=dp(badgeDp)
                        val blockers=result.nodes.filter { n->n.index!=c.index && n.index !in c.ancestors &&
                            n.visible.width()<c.visible.width() && Rect.intersects(n.visible,c.visible) }
                        (0..12).firstNotNullOfOrNull { offset->
                            val right=c.visible.right-dp(10f)-offset*(size+dp(3f))
                            RectF(right-size,y-size/2,right,y+size/2).takeIf { rect->
                                box(c.visible).contains(box(rect)) && positions.none { RectF.intersects(it,rect) } &&
                                    blockers.none { RectF.intersects(RectF(it.visible),rect) }
                            }
                        }
                    } else null
                    val p=aligned?.takeUnless { pos->occupied.any { RectF.intersects(it,pos) } } ?: chip(c,positions+occupied,clip,obstacles) ?: if((flow!=null || c.index in learnedVisible || compactControl(c) || origin=="in.swiggy.android" && safe(c) && clickable(c.node)) && c.visible.width()>=dp(28f) && c.visible.height()>=dp(25f)) {
                        // Large verified row: anchor the badge inside its far edge, never in the background.
                        val side=dp(16f)
                        val fallback=RectF(c.visible.right-dp(3f)-side,c.visible.top+dp(3f),
                            c.visible.right-dp(3f),c.visible.top+dp(3f)+side)
                        fallback.takeIf { box(clip).contains(box(it)) && box(c.visible).contains(box(it)) &&
                            (positions+occupied).none { p -> RectF.intersects(p,it) } }
                    } else null
                    val finalPosition=p ?: if(c.index in learnedVisible) {
                        val side=dp(15f)
                        val fallback=RectF(c.visible.exactCenterX()-side/2,c.visible.exactCenterY()-side/2,
                            c.visible.exactCenterX()+side/2,c.visible.exactCenterY()+side/2)
                        fallback.takeIf { box(clip).contains(box(it)) && box(c.visible).contains(box(it)) &&
                            (positions+occupied).none { old->RectF.intersects(old,it) } }
                    }else null
                    if(finalPosition==null) {
                        unplaced++
                        if (compactControl(c)) BlackBox.add("compact placement skipped node="+c.index)
                        if(flow!=null)Log.i(TAG,"FLOW placement omitted role="+c.menuRole)
                        continue
                    }
                    distinct.add(c); positions.add(finalPosition)
                }
                Insights.note("X-Ray",origin,newWindow,"visited=${result.visited} · targets=${result.nodes.size} · eligible=${eligible.size} · context hidden=${contextual.size} · duplicates=$duplicateCount · no room=$unplaced · placed=${distinct.size}")
                // Reading order for newly assigned keys, while retaining unchanged labels.
                val ordered=if(inMenu)distinct.indices.sortedBy { eligible.indexOf(distinct[it]) }
                    else if(flow==null)distinct.indices.sortedWith(compareBy<Int>({distinct[it].visible.top},{distinct[it].visible.left}))
                    else distinct.indices.sortedWith(compareBy<Int>({(distinct[it].visible.exactCenterY()/dp(24f)).toInt()},{distinct[it].visible.left}))
                val old=targets
                val prior=ordered.map { i ->
                    val c=distinct[i]
                    val exact=if(sameSurface) old.firstOrNull { it.candidate.node==c.node && it.candidate.stamp==c.stamp && it.candidate.witness==c.witness } else null
                    // Across windows retain a key only for a unique resource/semantic
                    // identity at the same visual location. Never reuse its old action node.
                    val sameIdentity:(Candidate)->Boolean = { other ->
                        other.stamp==c.stamp && other.context.path.map { it.clazz to it.id }==c.context.path.map { it.clazz to it.id } &&
                            other.visible==c.visible && other.witness==c.witness
                    }
                    val stable=if(sameSurface && distinct.count(sameIdentity)==1) old.singleOrNull { sameIdentity(it.candidate) } else null
                    val persistent=if(c.stamp.id.isNotBlank() &&
                        eligible.count { it.stamp==c.stamp }==1)
                        old.filter { it.candidate.stamp==c.stamp &&
                            XRayPrecision.near(box(it.candidate.visible),box(c.visible),dp(8f)) &&
                            kotlin.math.abs(it.candidate.visible.exactCenterX()-c.visible.exactCenterX())<=dp(8f) &&
                            kotlin.math.abs(it.candidate.visible.exactCenterY()-c.visible.exactCenterY())<=dp(8f) }.singleOrNull()
                    else null
                    // Soft identity is display-only. Dispatch below still checks the fresh, full fingerprint.
                    val cosmetic=if(sameSurface && flow==null && c.context.functional && !c.stamp.editable &&
                        c.stamp.id.isNotBlank() && distinct.count { it.visual==c.visual }==1)
                        old.singleOrNull { t->val o=t.candidate
                            o.visual==c.visual && o.witness==c.witness &&
                                o.context.path.map { it.id }==c.context.path.map { it.id } &&
                                kotlin.math.abs(o.visible.centerX()-c.visible.centerX())<=dp(4f) &&
                                kotlin.math.abs(o.visible.centerY()-c.visible.centerY())<=dp(4f)
                        } else null
                    (exact ?: stable ?: persistent ?: cosmetic)?.key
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
                        if(media.isNotEmpty() || sheetOnly)null else matches.singleOrNull()?.let { action -> app?.let { PersonalSettings.key(prefs,it,action) } }
                    }
                    // Dry-run profile strategy against the same foreground nodes. Never click during layout.
                    val projected=if(projection!=null && app!=null)preferred.filterNotNull().distinct().mapNotNull { key->
                        val act=app.actions.singleOrNull { PersonalSettings.enabled(prefs,app,it) && PersonalSettings.key(prefs,app,it)==key }
                            ?:return@mapNotNull null
                        if(act.id=="stories" || key in bindings || key in taughtKeys || key in Unbound.macros(prefs,origin))return@mapNotNull null
                        var hit:Int?=null
                        (service as? FocusService)?.personal?.run(origin,app,act,projection,preview={ n->
                            hit=distinct.singleOrNull { it.node==n }?.index
                        }){}
                        hit?.let { key to it }
                    }.toMap() else emptyMap()
                    val tabKeys=inboxTabs(result.nodes).mapNotNull { c-> slots[c.index]?.let { it to c.index } }.toMap()
                    val pinned=explicitKeys()
                    val fixed=ordered.mapIndexed { j,i ->
                        taught.entries.firstOrNull { it.value.index==distinct[i].index }?.key ?:
                            bindings.entries.singleOrNull { it.value.index==distinct[i].index }?.key?.takeUnless { it in taughtKeys } ?:
                            preferred[j]?.takeIf { k->(if(unified)projected[k]==distinct[i].index else preferred.count { it==k }==1) && k !in bindings && k !in taughtKeys &&
                            (list.isEmpty() || k !in Spatial.picker || k in pinned) &&
                            (k in pinned || k !in tabKeys || tabKeys[k]==distinct[i].index) &&
                            k !in PersonalSettings.reserved(prefs) && prefs.getBoolean(PersonalSettings.ENABLED,false) &&
                            origin!="com.phonepe.app" && safe(distinct[i]) }
                    }
                    directKeys=fixed.filterNotNull().toSet()+reservedPoints
                    retired.removeAll(directKeys)
                    val position=ordered.mapIndexed { j,i -> fixed[j] ?: slots[distinct[i].index]?.takeUnless { it in directKeys || it in taughtKeys } }
                    retired.removeAll(position.filterNotNull().toSet())
                    val heldSlots=if((list.isNotEmpty() || unified && result.nodes.any { it.structuralMember }) && pickerEnabled())Spatial.picker.toSet()-position.filterNotNull().toSet() else emptySet()
                    if(unified){
                        val surface=origin+"/"+newWindow+"/"+screen(result.nodes)+"/"+(if(sheetOnly)"attachment" else "page")
                        val ids=ordered.map { chromeIdentity(distinct[it]) }
                        val unique=ids.filterNotNull().groupingBy { it }.eachCount().filterValues { it==1 }.keys
                        val memory=chromeMemory.get(surface)
                        val remembered=ids.map { it?.takeIf { it in unique }?.let(memory::get) }
                        val hard=((retired-remembered.filterNotNull().toSet())+heldSlots+taughtKeys+Unbound.macros(prefs,origin).keys+
                            prefs.all.keys.filter { it.startsWith(Unbound.WORLD) && Unbound.global(prefs,origin,it.last())!=null }.map { it.last() })-
                            fixed.filterNotNull().toSet()+reservedPoints+reportKeys
                        val soft=MappingEngine.verbs+MappingEngine.rowKeys+KeyDictionary.blocked(prefs,origin)+position.filterNotNull()
                        val owned=MappingEngine.reservations(hard,fixed,position,extended || teaching!=0 || sheetOnly || media.isNotEmpty())
                        val assigned=MappingEngine.display(fixed,position,prior,owned,soft,remembered)
                        directKeys=ordered.indices.filter { MappingEngine.ownership(fixed[it],assigned[it]) }.map { assigned[it] }.toSet()+reservedPoints
                        if(teaching==0 && !sheetOnly)chromeMemory.remember(surface,ids.mapIndexedNotNull { j,id->
                            if(id!=null && id in unique && assigned[j]!=Char.MIN_VALUE && assigned[j] !in directKeys && assigned[j] !in soft)id to assigned[j] else null
                        }.toMap())
                        patternKeys=ordered.indices.filter { j->slots[distinct[ordered[j]].index]!=null &&
                            assigned[j]==slots[distinct[ordered[j]].index] && assigned[j]!=Char.MIN_VALUE }
                            .map { assigned[it] }.toSet()
                        val grammar="grammar structural="+patternKeys.size+" direct="+directKeys.sorted().joinToString("")+
                            " discovery="+assigned.count { it!=Char.MIN_VALUE && it !in directKeys }+" chrome retained="+remembered.indices.count { remembered[it]!=null && remembered[it]==assigned[it] }
                        if(grammar!=lastGrammar){BlackBox.add(grammar);lastGrammar=grammar}
                        assigned
                    }else XRayPolicy.assignReserved(position,prior.mapIndexed { j,k->k ?: preferred[j] },
                        (retired+heldSlots+taughtKeys)-fixed.filterNotNull().toSet()+reservedPoints+reportKeys)
                } else {
                    val previous=ordered.map { i ->
                        val c=distinct[i]
                        old.singleOrNull { t -> val o=t.candidate
                            if(c.rowIdentity!=0) o.rowIdentity==c.rowIdentity && o.menuRole==c.menuRole
                            else c.menuRole!=null && c.menuRole==o.menuRole && flow.action!="choosePlay"
                        }?.key
                    }
                    val verticalChoice=unified && flow.action in setOf("attach","choices","menu") &&
                        ordered.size>=2 && ordered.map { distinct[it] }.let { line->
                            line.all { it.visible.width()>=clip.width()*.40f } && line.zipWithNext().all { (a,b)->a.visible.bottom<=b.visible.top } }
                    val positional=flow.action=="inbox" || flow.action=="choices" &&
                        ordered.all { distinct[it].visible.width()>=clip.width()*0.72f }
                    if(inMenu) {
                        if(ordered.size!=flow.letters.size)return stop("menu changed")
                        flow.letters
                    } else if(verticalChoice && flow.action!="inbox") {
                        XRayPolicy.assignReserved(ordered.indices.map { Spatial.picker.getOrNull(it) },previous,reportKeys)
                    } else if(positional) {
                        val shared=spatial(result.nodes,clip,emptySet())
                        val rowKeys=ordered.map { shared[distinct[it].index] }
                        val tabs=inboxTabs(result.nodes)
                        val used=Spatial.positions(tabs.size)
                        var row=0
                        val fallback=ordered.map { i->
                            val n=tabs.indexOfFirst { it.index==distinct[i].index }
                            if(n>=0)Spatial.headers.getOrNull(n) else used.getOrNull(row++)
                        }
                        XRayPolicy.keysWithPreferences(if(rowKeys.all { it!=null })rowKeys else fallback,previous)
                    } else if(flow.action=="choices") {
                        val grid=if(media.isNotEmpty() && unified)slots else spatial(eligible,clip,emptySet())
                        XRayPolicy.keysWithPreferences(ordered.map { grid[distinct[it].index] },previous)
                    } else if(flow.action=="stories") XRayPolicy.keysWithPreferences(ordered.indices.map { 'A'+it },previous)
                    else if(flow.action=="attach" && origin=="com.whatsapp")XRayPolicy.keysWithPreferences(ordered.map { if(distinct[it].menuRole=="gallery")'A' else null },previous)
                    else XRayPolicy.keysWithPreferences(previous,List(previous.size){null})
                }
                allowReassign=false
                if(flow!=null) {
                    if(ordered.size!=minOf(eligible.size,capacity) || ordered.size<(if(flow.action=="inbox")1 else 2))
                        return if(attaching() && !expired(flow) && flow.attempts++<5) { moving=true;invalidate(40L) } else stop("flow incomplete placement")
                    if(flow.shown && !moving && flow.action !in setOf("choices","attach","inbox","stories","precision") && (old.size!=ordered.size || ordered.indices.any { i ->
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
                val safeKeys=if(flow!=null)MappingEngine.display(List(keys.size){null},keys.map { it.takeUnless { k->k==Char.MIN_VALUE || k in reportKeys } },
                    List(keys.size){null},reportKeys,emptySet()) else keys
                if(inMenu && flow!=null)flow.letters=safeKeys
                val next=ordered.mapIndexedNotNull { index,i ->
                    if (safeKeys[index] == Char.MIN_VALUE || safeKeys[index] in reportKeys) return@mapIndexedNotNull null
                    val c=distinct[i]
                    Target(safeKeys[index],c.copy(node=Node.obtain(c.node)),positions[i])
                }
                targets=next
                taughtVisible=next.mapNotNull { t->saved[t.key]?.takeIf { taught[t.key]?.index==t.candidate.index }?.let { t.key to it } }.toMap()
                structuralDirty=false
                Insights.note("Overlay",origin,newWindow,"Assigned ${targets.size} labels · awaiting draw")
                old.forEach { it.candidate.node.recycle() }
                windowId=newWindow
                geometry=geo
                outline=null;generation++; drawn=-1L
                if(inMenu && targets.isNotEmpty()){
                    ready=generation
                    val choice=queued
                    if(choice!=null)main.post {
                        if(continuation===flow && queued===choice && ready==generation){
                            queued=null
                            if(MenuShape.buffered(SystemClock.uptimeMillis()-choice.second))
                                key(KeyEvent(KeyEvent.ACTION_DOWN,choice.first))
                            else BlackBox.add("early choice expired")
                        }
                    }
                }
                if(targets.isEmpty() && pointBadges.isEmpty() && teaching==0 && !verifying && !reference && flow==null) {
                    if(overlay==null)attachOverlay()
                    if(!emptyNotified && (extended || result.nodes.isEmpty())) {
                        feedback(if(result.nodes.isEmpty())"No accessible controls • Space then P for a point" else "Space then P to teach a point")
                        emptyNotified=true
                    }
                    overlay?.setLabels(emptyList(),generation)
                    if(!emptyNotified && result.nodes.isNotEmpty()) { feedback("No essential controls. Space then E for Extended"); emptyNotified=true }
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
                val assignment=targets.joinToString { it.key.toString()+"@"+it.candidate.visible.toShortString() }+pointBadges.joinToString { " point "+it.key+"@"+it.x+","+it.y }
                if(assignment!=lastAssignment) { BlackBox.add("assigned "+assignment+" learned="+taughtVisible.size+" points="+pointBadges.size); lastAssignment=assignment }
                view.setLabels(targets.map { it.key to RectF(it.chip) }+pointBadges.map { it.key to RectF(it.chip) },generation)
                Log.i(TAG,"LABELS count="+targets.size+" omitted="+(result.nodes.size-targets.size)+" mode="+(if(flow!=null) "continuation" else if(extended) "extended" else "essential")+" redundant="+
                    (result.nodes.size-eligible.size)+" window="+windowId+" viewport="+geo.viewport.width()+"x"+geo.viewport.height())
                if(service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    targets.forEach { Log.i(TAG,"LABEL "+it.key+" class="+SmartSendObserver.safeClass(it.candidate.node)+
                        " id="+SmartSendObserver.safeId(it.candidate.node)) }
                }
            } finally { r.recycle() }
        } catch(e:RuntimeException) { stop("scan/overlay error "+e.javaClass.simpleName) }
        finally { projection?.close();scanned?.nodes?.forEach { it.node.recycle() } }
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
        if(teaching!=0 || reference)lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        manager.addView(view,lp)
        overlay=view
        BlackBox.add("view added")
        view.addOnLayoutChangeListener { _,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom ->
            if(left!=oldLeft || top!=oldTop || right!=oldRight || bottom!=oldBottom) geometryChanged()
        }
        return view
    }
    private inner class LabelsView:View(service) {
        private var promptY=-1f
        private val prompt=RectF()
        private var drag=false
        private var offset=0f
        private var collapsed=false
        private var sx=0f
        private var sy=0f
        override fun onTouchEvent(e:android.view.MotionEvent):Boolean {
            if(reference){
                if(e.actionMasked==1){
                    val i=((e.y-dp(18f))/dp(38f)).toInt()
                    val code=listOf(KeyEvent.KEYCODE_T,KeyEvent.KEYCODE_P,KeyEvent.KEYCODE_E,KeyEvent.KEYCODE_V,KeyEvent.KEYCODE_SPACE).getOrNull(i)
                    if(e.y>=dp(18f) && code!=null)key(KeyEvent(KeyEvent.ACTION_DOWN,code))
                }
                return true
            }
            if(teaching==0)return false
            if(e.action==0){sx=e.rawX;sy=e.rawY;drag=!promptHidden && prompt.contains(e.x,e.y);offset=e.y-prompt.top}
            if(drag){
                if(e.action==2){promptY=(e.y-offset).coerceIn(0f,(height-prompt.height()).coerceAtLeast(0f));invalidate()}
                if(e.action==1 && kotlin.math.abs(e.rawY-sy)<dp(5f)){collapsed=!collapsed;invalidate()}
                return true
            }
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
        private var lastDots=emptySet<Char>()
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
            alpha=0f
            postDelayed(waiting,130L)
        }
        fun setLabels(next:List<Pair<Char,RectF>>,v:Long) {
            removeCallbacks(waiting)
            val resume = paused || labels.isEmpty()
            if (next.isNotEmpty()) {
                if (previousLayout.isEmpty() && !firstDraw)
                    entrance=if(motion) SystemClock.uptimeMillis() else -1L
                previousLayout=next
            }
            paused = false
            if (resume && (next.isNotEmpty() || teaching!=0)) {
                animate().cancel()
                alpha=1f
            }
            val dots=directKeys+taughtVisible.keys+pointBadges.map { it.key }
            val unchanged=!resume && labels==next && lastDots==dots && rendered && isAttachedToWindow
            lastDots=dots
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
                if(motion)postInvalidateOnAnimation()
                return
            }
            val xy=IntArray(2); getLocationOnScreen(xy)
            if(reference) {
                val prefs=service.getSharedPreferences(FocusService.PREFS,0)
                val app=PersonalSettings.profile(prefs,origin)
                val actions=app?.actions?.filter { PersonalSettings.enabled(prefs,requireNotNull(app),it) &&
                    !PersonalSettings.conflict(prefs,requireNotNull(app),it,PersonalSettings.key(prefs,requireNotNull(app),it)) }.orEmpty()
                val lines=listOf(suggestion?.let { "T    Teach Fn + "+it.key+" here" } ?: "T    Teach a control","P    Map a point","E    "+(if(extended)"Essential labels" else "Extended labels"),"V    Preview a shortcut","Space    Return to labels")
                val line=dp(38f)
                paint.style=Paint.Style.FILL;paint.textAlign=Paint.Align.LEFT;paint.textSize=dp(14f);paint.typeface=Typeface.DEFAULT_BOLD
                lines.forEachIndexed { i,label->
                    val top=dp(18f)+i*line
                    paint.color=Color.rgb(36,31,29)
                    canvas.drawRoundRect(RectF(dp(12f),top,width-dp(12f),top+line-dp(2f)),dp(10f),dp(10f),paint)
                    paint.color=Color.rgb(255,212,177);canvas.drawText(label,dp(26f),top+dp(24f),paint)
                }
                paint.textSize=dp(11f)
                actions.take(((height-dp(218f))/dp(20f)).toInt().coerceAtLeast(0)).forEachIndexed { i,a->
                    val y=dp(212f)+dp(20f)*i
                    paint.color=Color.rgb(36,31,29);canvas.drawRect(dp(12f),y,width-dp(12f),y+dp(20f),paint)
                    paint.color=Color.WHITE;canvas.drawText("Fn + "+PersonalSettings.key(prefs,requireNotNull(app),a)+"   "+a.title,dp(26f),y+dp(14f),paint)
                }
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
                paint.textSize=minOf(dp(badgeDp*.78f),rect.height()*0.84f); paint.textAlign=Paint.Align.CENTER
                canvas.drawText(key.toString(),rect.centerX(),rect.centerY()-(paint.ascent()+paint.descent())/2,paint)
                if(origin==recentPkg && key in recentKeys && SystemClock.uptimeMillis()<recentUntil){
                    paint.style=Paint.Style.STROKE;paint.color=Color.rgb(245,138,46);paint.strokeWidth=dp(1.6f)
                    canvas.drawRoundRect(rect.left-dp(2f),rect.top-dp(2f),rect.right+dp(2f),rect.bottom+dp(2f),dp(6f),dp(6f),paint)
                    paint.style=Paint.Style.FILL;paint.color=ink
                }
                if(key in taughtVisible || key in pointBadges.map { it.key }) {
                    paint.color=Color.rgb(203,125,69);canvas.drawCircle(rect.right-dp(1.5f),rect.bottom-dp(1.5f),dp(2f),paint);paint.color=ink
                } else if(key in directKeys) canvas.drawCircle(rect.right-dp(1.2f),rect.bottom-dp(1.2f),dp(1.45f),paint)
                if(elapsed<310L) canvas.restore()
            }
            val pending=suggestion
            if(pending!=null && !verifying && !reference && teaching==0 && SystemClock.uptimeMillis()-pending.at in 0 until Resolution.HINT_MS){
                val hint="Space → T   ·   Teach Fn + "+pending.key+"?"
                paint.textSize=dp(12f);paint.textAlign=Paint.Align.CENTER;paint.style=Paint.Style.FILL
                val w=paint.measureText(hint)/2+dp(12f)
                val y=if(labels.any { it.second.top<dp(36f) })height-dp(34f) else dp(4f)
                paint.color=Color.rgb(40,36,34);canvas.drawRoundRect(width/2f-w,y,width/2f+w,y+dp(28f),dp(14f),dp(14f),paint)
                paint.color=Color.rgb(255,213,182);canvas.drawText(hint,width/2f,y+dp(18f),paint)
            }
            if(verifying) {
                paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(3f);paint.color=Color.rgb(255,150,64)
                outline?.let { canvas.drawRect(it.left-xy[0]+0f,it.top-xy[1]+0f,it.right-xy[0]+0f,it.bottom-xy[1]+0f,paint) }
                paint.style=Paint.Style.FILL;paint.textSize=dp(13f);paint.textAlign=Paint.Align.CENTER
                paint.color=Color.rgb(47,36,29);canvas.drawRoundRect(0f,0f,width.toFloat(),dp(31f),0f,0f,paint)
                paint.color=Color.WHITE;canvas.drawText("Preview  ·  Press a letter  ·  Back exits",width/2f,dp(21f),paint)
            }
            if(teaching!=0) {
                val lines=if(collapsed)listOf("Teach") else when(teaching) {
                    7->listOf("Save this position instead?","Y  Save point     N  Try again")
                    6->{
                        val app=PersonalSettings.profile(prefs,origin)
                        val old=app?.actions?.firstOrNull { PersonalSettings.enabled(prefs,app,it) && PersonalSettings.key(prefs,app,it)==learnKey }
                        listOf(if(old!=null)"Move "+old.title+" across this app?" else "Fn + $learnKey in use • may move saved keys",
                            "Y  Confirm   ·   Other letter  Choose again")
                    }
                    5->listOf("Point   E Exact   R Relative   A Anchored")
                    1->if(pointMode.isEmpty())listOf(teachingFrom?.let { "Tap to teach Fn + "+it.key+" on this screen" } ?: "Tap a control  ·  Enter for point options","Drag or tap this tip  ·  Space hides") else listOf("Tap a point  ·  Enter for options  ·  Space hides")
                    2->listOf(if(asVoice)"Mic • choose a letter without Fn" else "Press a new letter without Fn")
                    4->if(pointMode.isNotEmpty())listOf("A  This screen     G  This app") else listOf("A  This screen     G  This app     P  Pin","E  Show     X  Extended     H  Hide     R  Reset")
                    else->if(asVoice)listOf("H  Hold mic  ·  Release may send audio") else listOf("Fn + $learnKey   ·   F Tap   D Double   H Hold   O Long")+
                        if(pointMode.isEmpty())listOf("M Menu   A Attach   L List   T Search") else emptyList()
                }
                paint.style=Paint.Style.FILL;paint.textSize=dp(12f);paint.textAlign=Paint.Align.CENTER
                val widest=lines.maxOf { paint.measureText(it) }
                if(widest>width-dp(28f))paint.textSize*=((width-dp(28f))/widest)
                val w=lines.maxOf { paint.measureText(it) }/2+dp(10f)
                paint.color=Color.rgb(25,45,43)
                val h=dp(8f+20f*lines.size)
                val y=(if(promptY<0)if(teaching==1)height*.35f else height-h-dp(35f) else promptY).coerceIn(0f,(height-h).coerceAtLeast(0f))
                prompt.set(width/2f-w,y,width/2f+w,y+h)
                if(!promptHidden)canvas.drawRoundRect(prompt,dp(12f),dp(12f),paint)
                paint.color=Color.WHITE
                if(!promptHidden)lines.forEachIndexed { i,line->canvas.drawText(line,width/2f,y+dp(18f+20f*i),paint) }
            }
            rendered=true
            if(!paused && active && (labels.isNotEmpty() || teaching!=0) && version==generation) markDrawn(version)
        }
    }
    private fun selectLearned(letter:Char,e:KeyEvent):Boolean {
        val point=pointBadges.firstOrNull { it.key==letter }
        val value=point?.value ?: taughtVisible[letter] ?:return false
        if(drawn!=generation || structuralDirty){feedback("Learned target refreshing");return true}
        val c=targets.firstOrNull { it.key==letter }?.candidate
        if(point==null && c==null)return true
        val expected=ExpectedTeach(value,windowId,c?.bounds?.let { Rect(it) },c?.witness,point?.let { it.x to it.y })
        val app=origin;val blocked=excluded;val style=theme
        return directChecked(e,app,letter,blocked,style,expected) || miss(Miss.CHANGED)
    }
    fun visibleFn(key:Char,event:KeyEvent):Boolean {
        if(!active || reference || teaching!=0 || verifying)return false
        if(unified && continuation?.action in setOf("attach","choices") &&
            key in Spatial.picker && (!firstDraw || moving || structuralDirty || drawn!=generation ||
                attaching() && targets.none { it.key==key }))return miss(Miss.INCOMPLETE)
        if(targets.none { it.key==key } && pointBadges.none { it.key==key })return if(unified && !reference && teaching==0)miss(if(drawn!=generation)Miss.INCOMPLETE else Miss.UNAVAILABLE) else false
        if(continuation!=null && !inMenu && attaching() && !unified)return false
        if(selectLearned(key,event))return true
        if(unified && continuation==null && key !in directKeys && key !in rowKeys){
            BlackBox.add("discovery-only letter=$key • explicit visible selection")
            return this.key(event,true)
        }
        val mic=targets.singleOrNull { it.key==key && voice(it.candidate.node) }
        if(mic!=null && continuation==null){
            if(drawn!=generation || structuralDirty)return miss(Miss.CHANGED)
            val c=mic.candidate;val r=root() ?:return miss(Miss.CHANGED)
            try{
                if(!sameWindow(c.node,r) || !c.node.refresh() || !voice(c.node) || bounds(c.node)!=c.bounds ||
                    fingerprint(c.node)!=c.stamp || geometry(r)!=geometry)return miss(Miss.CHANGED)
                val pkg=origin;val id=r.windowId;val b=bounds(r);val x=c.visible.centerX();val y=c.visible.centerY()
                stop("mic hold")
                (service as? FocusService)?.studio?.touch(pkg,id,event,x,y,"hold",b)
                return true
            }finally{r.recycle()}
        }
        val press=run
        if(continuation==null && press!=null && (key in rowKeys || unified && key in directKeys)){
            if(drawn!=generation || structuralDirty)return miss(Miss.CHANGED)
            val c=targets.singleOrNull { it.key==key }?.candidate ?:return miss(Miss.CHANGED)
            val expected=c.stamp
            val box=Rect(c.bounds)
            val id=windowId
            press.expected=Node.obtain(c.node);press.expectedPackage=origin
            expectedWitness=c.witness
            press.guard={ n->n.windowId==id && fingerprint(n)==expected && bounds(n)==box }
            stop("direct selection")
            return false
        }
        return this.key(event, true)
    }
    fun key(e:KeyEvent,fnSelection:Boolean=false):Boolean {
        if(!active) return false
        if(locked) {stop("locked");return false}
        val flow=continuation
        if(flow!=null) {
            if(expired(flow)) { stop("flow timeout");return e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z }
            if(inMenu && e.keyCode==KeyEvent.KEYCODE_BACK){
                val parent=flow.parent
                val pkg=origin;val blocked=excluded
                stop("context back")
                if(parent!=null){
                    startContinuation(pkg,"precision",parent.before,blocked,theme)
                    continuation?.let { it.parent=parent.prior;it.restore=parent.expected }
                }
                return false
            }
            if(e.keyCode==KeyEvent.KEYCODE_ESCAPE || e.keyCode==KeyEvent.KEYCODE_BACK) {stop("dismissed");return true}
            // Modifier-only events from the initiating Fn chord are not a new choice.
            if(KeyEvent.isModifierKey(e.keyCode) || e.scanCode==251 || e.scanCode==56)return false
            val letterKey=e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z
            val owns=RefinedPolicy.holdChoice(attaching(),letterKey,e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed || e.isSymPressed)
            val usableNow=drawn==generation || inMenu && ready==generation
            if(unified && flow.action=="inbox" && !flow.shown && letterKey && e.hasNoModifiers()){
                BlackBox.add("inbox discovery cancelled • native typing")
                stop("typing resumed");return false
            }
            if(inMenu && !usableNow && letterKey && e.hasNoModifiers()){
                val now=SystemClock.uptimeMillis()
                if(!flow.shown && (queued==null || !MenuShape.buffered(now-queued!!.second))){
                    queued=e.keyCode to now
                    BlackBox.add("early choice queued")
                }
                return true
            }
            if (!usableNow && (owns || e.hasNoModifiers()) &&
                e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                BlackBox.add("ignored during refresh")
                return miss(Miss.INCOMPLETE)
            }
            if(!owns && !e.hasNoModifiers() && !fnSelection || !letterKey ||
                !usableNow) { stop("flow dismissed by key");return false }
            val letter=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
            val hit=targets.firstOrNull { it.key==letter } ?: run { if(!attaching())stop("flow unassigned key");return true }
            try {
                val r=root() ?: run { return recoverSelection("flow window unavailable") }
                try {
                    if(r.packageName?.toString()!=origin || r.windowId!=windowId || origin in excluded || geometry(r)!=geometry ||
                        targets.any { t ->
                            val n=t.candidate.node
                            !n.refresh() || !sameWindow(n,r) || !clickable(n) && !editable(n) || protected(n) ||
                                bounds(n)!=t.candidate.bounds || fingerprint(n)!=t.candidate.stamp
                        }) { return recoverSelection("flow stale menu") }
                    // Re-scan on selection: parent semantics can originate from a child,
                    // so a parent fingerprint alone is insufficient to prove menu identity.
                    val geo=geometry(r)
                    val clip=Rect(geo.root)
                    if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport)) { return recoverSelection("flow empty viewport") }
                    val fresh=scan(r,clip)
                    try {
                        val confirmed=if(fresh.complete && !fresh.protected){
                            val media=if(flow.action=="choices" && origin=="com.whatsapp")mediaGrid(fresh.nodes,clip) else emptyList()
                            media.ifEmpty { flowCandidates(fresh.nodes,flow,fresh.panel) }
                        } else emptyList()
                        if(unified && origin=="com.whatsapp" && flow.action=="choices" &&
                            hit.candidate.stamp.id.endsWith("/media_item_view") && confirmed.none { it.index==hit.candidate.index &&
                                it.node==hit.candidate.node && it.witness==hit.candidate.witness })
                            return recoverSelection("gallery item changed")
                        if(!fresh.complete || fresh.protected || run?.expired()==true ||
                            inMenu && (targets.map { it.key }!=flow.letters || confirmed.map { it.node }!=targets.map { it.candidate.node }) ||
                            targets.any { target ->
                            val c=target.candidate
                            confirmed.count { it.node==c.node && it.menuRole==c.menuRole && it.stamp==c.stamp && it.bounds==c.bounds && it.rowIdentity==c.rowIdentity && it.heading==c.heading }!=1
                        }) { return recoverSelection("flow menu no longer confirmed") }
                        val node=Node.obtain(hit.candidate.node)
                        try {
                            val isStory=flow.action=="stories"
                            val tab=flow.action=="inbox" && inboxTabs(targets.map { it.candidate }).any { it.index==hit.candidate.index }
                            val app=origin
                            val follow=flow.action=="attach" && (hit.candidate.menuRole in setOf("gallery","document","contact","audio","video") || unified && hit.candidate.menuRole==null) || unified && flow.action=="choices" && (hit.candidate.menuRole==null || hit.candidate.menuRole in setOf("gallery","document","contact","audio","video"))
                            val context=inMenu
                            val parent=if(context)MenuParent(flow.before,confirmed.map { it.stamp to it.bounds },flow.parent) else null
                            val priorControls=if(follow || context)fresh.nodes.map { controlKey(it) }.toSet() else emptySet()
                            val exclusions=excluded
                            if(run?.expired()==true)return recoverSelection("selection timed out")
                            stop("flow selection")
                            val selectionStart=SystemClock.uptimeMillis()
                            val accepted=try { activate(hit.candidate.copy(node=node),node,isStory) } catch(_:RuntimeException) { false }
                            Log.i("TypeFocusPerf","flow click_ms="+(SystemClock.uptimeMillis()-selectionStart))
                            BlackBox.add("selection accepted=$accepted"); if(!accepted){BlackBox.flag("rejected");miss(Miss.UNAVAILABLE)}
                            Log.i(TAG,"FLOW CLICK "+letter+" accepted="+accepted)
                            if(accepted) {
                                haptic()
                                if(tab)startContinuation(app,"inbox",emptySet(),exclusions,theme)
                                else if(flow.action=="inbox")observe(app,"inbox")
                                if(context){
                                    startContinuation(app,"precision",priorControls+flow.before,exclusions,theme)
                                    continuation?.let { next->
                                        next.parent=parent
                                        main.postDelayed({if(continuation===next && !next.shown)stop("no submenu")},550L)
                                    }
                                }
                                if(follow) {startContinuation(app,"choices",priorControls,exclusions,theme);transitioning=true}
                            } else feedback("Control rejected native click")
                        } finally { node.recycle() }
                        return true
                    } finally { fresh.nodes.forEach { it.node.recycle() } }
                } finally { r.recycle() }
            } catch(_:RuntimeException) { return recoverSelection("flow click error") }
        }
        if(verifying){
            if(e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z){renew();runCatching { preview('A'+(e.keyCode-KeyEvent.KEYCODE_A)) }.onFailure {stop("preview failed")}}
            else if(!KeyEvent.isModifierKey(e.keyCode))stop("preview dismissed")
            return true
        }
        if(reference && e.keyCode==KeyEvent.KEYCODE_BACK){reference=false;touchable(false);renew();invalidate(0L);return true}
        if(reference && e.keyCode==KeyEvent.KEYCODE_E){
            reference=false;touchable(false);extended=!extended;allowReassign=true;emptyNotified=false;renew();invalidate(0L);return true
        }
        if(reference && e.keyCode==KeyEvent.KEYCODE_V){reference=false;touchable(false);verifying=true;renew();overlay?.invalidate();return true}
        if(teaching!=0)return teach(e)
        if(reference && e.keyCode in setOf(KeyEvent.KEYCODE_T,KeyEvent.KEYCODE_P) && !e.isCtrlPressed && !e.isMetaPressed) {
            if(origin=="com.phonepe.app" || !prefs.getBoolean(PersonalSettings.ENABLED,false)) {
                feedback(if(origin=="com.phonepe.app")"PhonePe uses built-in shortcuts" else "Enable Personal shortcuts under Shortcuts → Universal");return true
            }
            teachingFrom=suggestion?.takeIf { e.keyCode==KeyEvent.KEYCODE_T && SystemClock.uptimeMillis()-it.at in 0 until Resolution.HINT_MS }
            suggestion=null
            teaching=1;reference=false;pointMode=if(e.keyCode==KeyEvent.KEYCODE_P)"A" else "";renew()
            overlay?.let { v->
                val lp=v.layoutParams as WindowManager.LayoutParams
                lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                try { wm?.updateViewLayout(v,lp);invalidate(0L) } catch(_:RuntimeException){ stop("touch unavailable") }
            };return true
        }
        // Preserve the physical symbol layer even when manual X-Ray is visible.
        if(e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && !e.hasNoModifiers() && !fnSelection) {
            stop("modified letter"); return false
        }
        if(e.keyCode==KeyEvent.KEYCODE_SPACE && e.hasNoModifiers()) {
            reference=!reference;touchable(reference)
            renew()
            if(reference){drawn=-1L;overlay?.animate()?.cancel();overlay?.alpha=1f}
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
        if(!e.hasNoModifiers() && !fnSelection) return true
        val letter=('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
        if(selectLearned(letter,e))return true
        val previous=targets.firstOrNull { it.key==letter } ?: return miss(Miss.UNAVAILABLE)
        if(drawn!=generation) {
            if(structuralDirty)return miss(Miss.CHANGED)
            val stamp=previous.candidate.stamp
            val rect=Rect(previous.candidate.visible)
            val witness=previous.candidate.witness
            main.removeCallbacks(refresh)
            rebuild()
            if(!active || drawn!=generation || targets.none { it.key==letter && it.candidate.stamp==stamp &&
                it.candidate.visible==rect && it.candidate.witness==witness }) {
                BlackBox.add("selection withheld • layout changed")
                return miss(Miss.CHANGED)
            }
        }
        val hit=targets.firstOrNull { it.key==letter } ?: return true
        renew()
        try {
            val r=root() ?: run { stop("window unavailable"); return true }
            try {
                val c=hit.candidate; val n=c.node
                if(letter in rowKeys){
                    val g=geometry(r);val clip=Rect(g.root)
                    if(!clip.intersect(g.display) || !clip.intersect(g.viewport))return miss(Miss.CHANGED)
                    val old=Node.obtain(n)
                    try {
                        val fresh=scan(r,clip)
                        try{
                            if(!fresh.complete || fresh.protected)return miss(if(fresh.protected)Miss.PROTECTED else Miss.INCOMPLETE)
                            val rows=pickerRows(fresh.nodes,clip)
                            val slot=rows.indexOfFirst { it.node==old && it.stamp==c.stamp && it.witness==c.witness && it.bounds==c.bounds }
                            if(slot<0 || !safeRow(rows[slot]) || Spatial.picker.getOrNull(rowSlot(rows,rows[slot]))!=letter)
                                return miss(Miss.CHANGED)
                            val before=fresh.nodes.map { controlKey(it) }.toSet()
                            val pkg=origin;val blocked=excluded.toSet();val style=theme
                            stop("row armed");origin=pkg
                            armRow(e,rows[slot],before,blocked,style,rowSlot(rows,rows[slot]));return true
                        }finally{fresh.nodes.forEach { it.node.recycle() }}
                    }finally{old.recycle()}
                }
                if(voice(n)){
                    if(e.device==null || drawn!=generation || geometry(r)!=geometry || !n.refresh() ||
                        !sameWindow(n,r) || !voice(n) || bounds(n)!=c.bounds || fingerprint(n)!=c.stamp)return miss(Miss.CHANGED)
                    val pkg=origin;val id=r.windowId;val b=bounds(r);val x=c.visible.centerX();val y=c.visible.centerY()
                    stop("mic hold")
                    (service as? FocusService)?.studio?.touch(pkg,id,e,x,y,"hold",b)
                    return true
                }
                if(geometry(r)!=geometry) { invalidate(100L); return miss(Miss.CHANGED) }
                if(r.packageName?.toString()!=origin || r.windowId!=windowId || origin in excluded ||
                    !n.refresh() || !sameWindow(n,r) || !clickable(n) && !editable(n) || protected(n) ||
                    bounds(n)!=c.bounds || fingerprint(n)!=c.stamp) {
                    Log.i(TAG,"CLICK BLOCK stale target "+letter)
                    invalidate(120L); return miss(Miss.CHANGED)
                }
                // Anonymous list rows can be recycled after a search without changing their native ID.
                val collection=c.context.path.dropLast(1).lastOrNull { it.collection }
                if(!c.stamp.editable && (collection!=null && c.visible.width()>=collection.box.width*.72f ||
                    unified && (letter in patternKeys || sheetOnly || !n.isClickable || c.menuRole!=null))) {
                    val geo=geometry(r)
                    val clip=Rect(geo.root)
                    if(!clip.intersect(geo.display) || !clip.intersect(geo.viewport))return true
                    val fresh=scan(r,clip)
                    try {
                        if(fresh.protected || !fresh.complete || fresh.nodes.count { it.node==n && it.stamp==c.stamp &&
                            it.bounds==c.bounds && it.witness==c.witness }!=1){
                            BlackBox.add("manual row withheld • ambiguous or changed")
                            invalidate(0L);feedback("List changed • select again");return true
                        }
                    }finally {fresh.nodes.forEach { it.node.recycle() }}
                }
                if(run?.expired()==true)return miss(Miss.INCOMPLETE)
                // Invalidate BEFORE the click; no queued second action or touch fallback.
                allowReassign=true
                invalidate(30L)
                val clickStart=SystemClock.uptimeMillis()
                val isStory=storyTile(c)
                val isAttachment = if (unified && !c.stamp.editable && Unbound.match(c.stamp.id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())=='F') true
                else if (origin in setOf("com.openbubbles.messaging","com.whatsapp") && !c.stamp.editable) {
                    val profile = PersonalCatalog.profiles.first { it.id==if(origin=="com.whatsapp")"whatsapp" else "openbubbles" }
                    val attach = profile.actions.first { it.id=="attach" }
                    PersonalCatalog.matches(attach,c.stamp.id,n.contentDescription?.toString().orEmpty(),n.text?.toString().orEmpty())
                } else false
                val accepted=if(c.stamp.editable)focusEditor(n) else activate(c,n,isStory)
                if(isStory && accepted) {haptic();stop("story requested");return true}
                Log.i("TypeFocusPerf","manual click_ms="+(SystemClock.uptimeMillis()-clickStart))
                BlackBox.add("manual selection accepted=$accepted")
                Log.i(TAG,"CLICK "+letter+" accepted="+accepted)
                if(accepted){
                    haptic()
                    watchChange(origin,n)
                    if(c.searchChild || searchControl(n))(service as? FocusService)?.typeAfter(origin)
                }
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
                if(accepted && unified && !isAttachment && c.menuRole in setOf("gallery","document","contact","audio","video") &&
                    (targets.count { it.candidate.menuRole!=null }>=2 || geometry(r)!=geometry)){
                    val app=origin;val blocked=excluded.toSet();val style=theme
                    val before=targets.map { controlKey(it.candidate) }.toSet()
                    stop("flow selection");startContinuation(app,"choices",before,blocked,style)
                    return true
                }
                if(c.stamp.editable && accepted) stop("editor selected")
                else if(!accepted) feedback("Control rejected native click")
            } finally { r.recycle() }
        } catch(ex:RuntimeException) { stop("click error "+ex.javaClass.simpleName) }
        return true
    }
}
