package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.InputMethod
import android.os.Build
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/** Configurable shortcut triggering and acknowledgement, separate from focus verification. */
@Suppress("DEPRECATION")
class FocusService : AccessibilityService() {
    private val prefs: SharedPreferences by lazy { getSharedPreferences(PREFS,Context.MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val consumed = ConsumedKeys()
    private val titan=TitanChord()
    private val recall by lazy { RecallBridge(this,main) }
    private var pendingFocus: Runnable? = null
    private var pendingHaptic: Runnable? = null
    private var started = 0L
    private var origin = ""
    private var cachedChord=ShortcutConfig.default
    internal val personal by lazy { PersonalActionResolver(this) }
    private val inputContinuation by lazy { PersonalInputContinuation(this,main) }
    private val scrolling:ScrollMode by lazy { ScrollMode(this,prefs,main) { pkg -> allowed(pkg) && !Unbound.lockedApp(pkg) } }
    private val inspector:Inspector by lazy { Inspector(this,prefs,main,{ n,i,parent->engine.item(n,i,parent) },{ allowed(it) },{vibrate()}) }
    internal val overlayBusy:Boolean get()=xray.active || replies.active || recall.active
    private var observingOverlay=false
    internal fun recallClosed(){scrolling.overlay(false)}
    internal fun scrollListening(){updateXRayEvents(observingOverlay)}
    private var lastVibration=0L
    private val xray by lazy { XRayController(this,{ active -> updateXRayEvents(active) },{ vibrate() }) }
    internal val studio:Studio by lazy { Studio(this,prefs,xray) }
    private fun updateXRayEvents(active:Boolean) {
        val info=serviceInfo ?: return
        val mask=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_FOCUSED
        if(observingOverlay!=active)scrolling.overlay(active)
        observingOverlay=active
        val scrollMask=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or
            AccessibilityEvent.TYPE_VIEW_FOCUSED or AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        val wanted=when { active->mask; scrolling.active->scrollMask; else->AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED }
        val delay=if(active || scrolling.active)16L else 100L
        if(info.eventTypes!=wanted || info.notificationTimeout!=delay) {
            info.eventTypes=wanted;info.notificationTimeout=delay;serviceInfo=info
        }
    }
    private val smart by lazy { SmartSendEngine(this) { result,pkg,send ->
        // Enter can be handled long after a previous shortcut. Give it its own
        // redacted session, only when intercepted, never on native typing.
        if(!send)BlackBox.begin(pkg,"Smart newline")
        else if(pkg!="unknown")BlackBox.add("resolved package="+pkg)
        prefs.edit().putString(SEND_RESULT,result).apply()
        BlackBox.add("Smart Send outcome="+result.substringBefore("|").take(120))
        if(result.startsWith("SEND REQUESTED"))scrolling.sent()
        Log.i(TAG,"Smart Send: $result")
    } }
    private fun updateInputMethodFlag() {
        if(Build.VERSION.SDK_INT<33) return
        val info=serviceInfo ?: return
        val wanted=if(prefs.getBoolean(SMART_SEND,false) || prefs.getBoolean("clear_modifiers",true)) info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            else info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR.inv()
        if(info.flags!=wanted) { info.flags=wanted; serviceInfo=info }
    }
    @android.annotation.TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = SmartInputMethod(this)
    private val engine by lazy { InputFocusEngine(this,main) { result ->
        if(result.startsWith("FOCUSED") || result.startsWith("ALREADY FOCUSED"))vibrate()
        Log.i(TAG,"Focus: $result")
        BlackBox.add("Focus outcome="+result.substringBefore("|").take(120))
        prefs.edit().putString(FOCUS_RESULT,result).apply()
        FocusActivityStore.record(prefs,origin,result,SystemClock.elapsedRealtime()-started)
    } }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key==Resolution.KEY){xray.resetResolution();inputContinuation.cancel()}
        if(key == ShortcutConfig.KEY || key == ShortcutConfig.MODS) cachedChord=ShortcutConfig.get(prefs)
        if(key==Unbound.ONLY || key==Unbound.IN || key == CONSUME || key == ShortcutConfig.EXCLUDED || key == ShortcutConfig.KEY || key == ShortcutConfig.MODS || key == SMART_SEND || key == ShortcutConfig.SEND_KEY || key == ShortcutConfig.SEND_MODS) onInterrupt()
        if(key=="shade_reply")replies.cancel()
        if(key=="recall_enabled" && !prefs.getBoolean("recall_enabled",true))recall.cancel()
        if(key==ScanStore.ENABLE || key==BlackBox.MARK){
            xray.stop("preference changed")
            inspector.interrupt()
            Insights.enabled=prefs.getBoolean(ScanStore.ENABLE,true) && prefs.getString(BlackBox.MARK,"K")!="Off"
        }
        if(key=="scroll_on" && !prefs.getBoolean("scroll_on",true))scrolling.stop()
        if(key == SMART_SEND || key=="clear_modifiers") updateInputMethodFlag()
        if(key == Resolution.KEY || key==Unbound.AUTO || key == XRAY_ENABLED || key == XRAY_THEME || key==PersonalSettings.ENABLED || key?.startsWith(PersonalSettings.PREFIX)==true) xray.stop("preference changed")
    }
    override fun onServiceConnected() {
        super.onServiceConnected(); ShortcutConfig.firstInstall(prefs); BlackBox.init(this); if(!prefs.contains(ShortcutConfig.HAPTIC))prefs.edit().putString(ShortcutConfig.HAPTIC,"subtle").apply()
        ShortcutConfig.migrate(prefs); PersonalSettings.migrate(prefs); consumed.clear(); onInterrupt()
        if(!prefs.getBoolean("personal_flow_theme_migrated_v071",false)) {
            prefs.edit().putString(XRAY_THEME,"app").putBoolean("personal_flow_theme_migrated_v071",true).apply()
        }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        cachedChord=ShortcutConfig.get(prefs)
        Insights.enabled=prefs.getBoolean(ScanStore.ENABLE,true) && prefs.getString(BlackBox.MARK,"K")!="Off"
        connected = true
        updateInputMethodFlag()
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        Log.i(TAG,"Service connected; v${BuildIdentity.name(this)} Private; configurable key filtering requested")
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); recall.cancel(); scrolling.interruptMotion(); xray.geometryChanged()
    }
    private val replies by lazy { ShadeReply(this,prefs,main,{updateXRayEvents(it || xray.active)}){vibrate()} }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if(event!=null) {runCatching { studio.check() };runCatching { scrolling.event(event) }.onFailure { scrolling.suspendNow() };runCatching { inspector.check() }; xray.onEvent(event); runCatching { recall.changed() }; runCatching { replies.check() }.onFailure { replies.cancel() }} }
    override fun onInterrupt() { inspector.interrupt(); scrolling.stop(); recall.cancel(); titan.clear(); cancelActions() }
    private fun cancelActions() { xray.cancelRow(); studio.cancel(); replies.cancel(); scrolling.interruptMotion(); inputContinuation.cancel(); xray.stop("interrupted"); pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null; pendingHaptic?.let { main.removeCallbacks(it) }; pendingHaptic=null; engine.cancel() }
    override fun onDestroy() {
        Insights.enabled=false; inspector.close(); XRayKeyProbe.disarm("service stopped")
        connected=false; prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        onInterrupt(); main.removeCallbacksAndMessages(null); consumed.clear(); BlackBox.flush(); super.onDestroy()
    }
    private fun activePackage(): String? = try {
        val root = rootInActiveWindow
        if(root!=null) {
            try { val w=root.window; try { if(w==null || w.type==AccessibilityWindowInfo.TYPE_APPLICATION) root.packageName?.toString() else null } finally { w?.recycle() } }
            finally { root.recycle() }
        } else {
            val all=windows
            try { val active=all.filter { it.isActive && it.type==AccessibilityWindowInfo.TYPE_APPLICATION }
                if(active.size==1) { val r=active[0].root; try { r?.packageName?.toString() } finally { r?.recycle() } } else null
            } finally { all.forEach { it.recycle() } }
        }
    } catch(_: RuntimeException) { null }
    private fun allowed(pkg:String?)=Unbound.allows(prefs,pkg)
    private fun vibrate(soft:Boolean=false) {
        val mode = prefs.getString(ShortcutConfig.HAPTIC,"subtle")
        if(mode=="off") return
        val now=SystemClock.uptimeMillis()
        if(now-lastVibration<65L)return
        lastVibration=now
        try {
            val v=getSystemService(Vibrator::class.java) ?: return
            if(v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(if(soft)10L else 20L,
                if(v.hasAmplitudeControl()) (if(soft)55 else if(mode=="standard") 180 else 100) else VibrationEffect.DEFAULT_AMPLITUDE))
        } catch(_: RuntimeException) { /* feedback is optional */ }
    }
    // Only run on a claimed shortcut. Pass real modifier key-up events through.
    private var releaseDevice=-1
    private var releasePackage=""
    private var releaseUntil=0L
    private var sequence=0L
    private fun claimShortcut(e:KeyEvent, knownPackage:String?=null) {
        consumed.consume(e)
        if(Build.VERSION.SDK_INT<33 || !prefs.getBoolean("clear_modifiers",true)) return
        try {
            val mask=e.metaState and (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_ALT_RIGHT_ON or
                KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON or KeyEvent.META_SHIFT_RIGHT_ON or
                KeyEvent.META_CTRL_ON or KeyEvent.META_META_ON or KeyEvent.META_SYM_ON or
                KeyEvent.META_FUNCTION_ON)
            if(mask==0) return
            val method=inputMethod as? SmartInputMethod ?: return
            val pkg=knownPackage ?: activePackage() ?: return
            if(allowed(pkg)) {
                method.clearShortcutModifiers(pkg,mask)
                if(e.isAltPressed) {
                    releaseDevice=e.deviceId
                    releasePackage=pkg
                    releaseUntil=SystemClock.uptimeMillis()+10000L
                }
            }
        } catch(_:RuntimeException) {
            Log.i(TAG,"Shortcut modifier cleanup unavailable")
        }
    }
    fun typeAfter(pkg:String)=inputContinuation.start(pkg,"search")
    internal fun softMiss()=vibrate(true)
    private var xrayAlt=-1
    override fun onKeyEvent(raw: KeyEvent): Boolean {
        val run=KeyRun(SystemClock.uptimeMillis(),raw.eventTime,prefs.getBoolean(Resolution.KEY,true))
        val session=BlackBox.session()
        xray.run=run
        var handled=false
        try {
            handled=routeKey(raw,run)
            return handled
        }finally{
            xray.run=null
            BlackBox.timing(run,session,handled)
            run.close()
        }
    }
    private fun routeKey(raw:KeyEvent,run:KeyRun):Boolean {
        val event=titan.normalize(raw)
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !KeyEvent.isModifierKey(event.keyCode) && event.scanCode!=251)
            xray.input(event)
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !KeyEvent.isModifierKey(event.keyCode))recall.userInput()
        // Recall is the current key owner. Route its physical shortcuts before scroll,
        // X-Ray or native editing. Unclaimed keys go only to the focused search field.
        if(recall.active){
            consumed.continuation(event){_,_->}?.let{return it}
            if(recall.key(event)){consumed.consume(event);return true}
            return false
        }
        if(PlaygroundActivity.visible) {
            xray.cancelRow()
            // Route before the IME can turn a chord into an editor action.
            // Never invoke real shortcuts while rehearsing.
            return activePackage()==packageName && PlaygroundActivity.intercept(event)
        }
        if(event.action==KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_ALT_LEFT,KeyEvent.KEYCODE_ALT_RIGHT))xrayAlt=-1
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && event.scanCode!=251)xrayAlt=-1
        xray.rowEvent(event)
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
            sequence++
            if(!KeyEvent.isModifierKey(event.keyCode) || event.isAltPressed)releaseDevice=-1
        }
        if(Build.VERSION.SDK_INT>=33 && releaseDevice==event.deviceId &&
            event.action==KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_ALT_LEFT,KeyEvent.KEYCODE_ALT_RIGHT)) {
            releaseDevice=-1
            val token=sequence
            val pkg=releasePackage
            if(SystemClock.uptimeMillis()<releaseUntil)for(delay in listOf(12L,72L,155L))main.postDelayed({
                if(token==sequence && prefs.getBoolean("clear_modifiers",true) && allowed(pkg))
                    try { (inputMethod as? SmartInputMethod)?.clearShortcutModifiers(pkg,
                        KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_ALT_RIGHT_ON) }
                    catch(_:RuntimeException) {}
            },delay)
        }
        runCatching { inspector.event(event) }.onFailure { inspector.cancel() }
        scrolling.release(event)
        val reportKey = when(prefs.getString(BlackBox.MARK,"K")) {
            "K" -> KeyEvent.KEYCODE_K
            "J" -> KeyEvent.KEYCODE_J
            else -> KeyEvent.KEYCODE_UNKNOWN
        }
        // Report is a system-owned chord; never let a temporary badge steal it.
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !ShortcutRecorder.visible && !RecallActivity.visible && !RecallShareActivity.visible && reportKey!=KeyEvent.KEYCODE_UNKNOWN && event.keyCode==reportKey &&
            event.hasModifiers(KeyEvent.META_CTRL_ON) &&
            event.device?.let { !it.isExternal && it.name=="TitanKey" }==true &&
            !cachedChord.matches(event) &&
            !(prefs.getBoolean(SMART_SEND,false) && ShortcutConfig.getSend(prefs).matches(event))) {
            val app=activePackage()
            if(app!=null && !allowed(app))return false
            if(app==null){
                android.widget.Toast.makeText(this,"Report unavailable on this screen",android.widget.Toast.LENGTH_SHORT).show()
                consumed.consume(event)
                return true
            }
            if(!studio.holding)studio.cancel()
            xray.stop("diagnostic report")
            if(!runCatching { inspector.begin(event) }.getOrDefault(false)){
                val marked=FlowRules.scanAllowed(app) && BlackBox.mark(app)
                if(marked)vibrate()
                android.widget.Toast.makeText(this,if(marked)"Marked · Inspector unavailable" else "Report unavailable · check Diagnostics",android.widget.Toast.LENGTH_SHORT).show()
            }
            claimShortcut(event,app)
            return true
        }
        if(studio.event(event)){consumed.consume(event);return true}
        consumed.continuation(event) { id,at->scrolling.releaseAlt(id,at) }?.let {
            if(it && scrolling.active)runCatching { scrolling.repeat(event) }
            return it
        }
        // Explicit management and share activities retain their native input.
        if(RecallActivity.visible || RecallShareActivity.visible)return false
        // Explicit, time-limited diagnostic in our own visible activity only.
        if(XRayKeyProbe.handle(event) { activePackage()==packageName }) {
            consumed.consume(event); return true
        }
        // During recording, route deliberate chords to the visible TypeFocus activity only.
        if(ShortcutRecorder.visible) {
            if(ShortcutRecorder.armed && ShortcutConfig.fromEvent(event)!=null && activePackage()==packageName && ShortcutRecorder.offer(event)) {
                consumed.consume(event); return true
            }
            return false
        }
        if(runCatching { replies.key(event) }.getOrElse { replies.cancel();false }) {
            consumed.consume(event);return true
        }
        val deliberate=event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0
        val titanFn=event.device?.let { !it.isExternal && it.name=="TitanKey" }==true && event.hasModifiers(KeyEvent.META_CTRL_ON)
        val recallChord=deliberate && titanFn && event.keyCode==KeyEvent.KEYCODE_SPACE
        if(recallChord && prefs.getBoolean("recall_enabled",true) &&
            !cachedChord.matches(event) && !(prefs.getBoolean(SMART_SEND,false) && ShortcutConfig.getSend(prefs).matches(event))) {
            val pkg=activePackage()
            if(pkg!=null && allowed(pkg) && FlowRules.scanAllowed(pkg)) {
                cancelActions()
                scrolling.suspendNow()
                BlackBox.begin(pkg,"recall");BlackBox.add("in-place overlay requested");BlackBox.route("Recall")
                if(runCatching { recall.show(pkg) }.getOrElse { recall.cancel();false }) {
                    consumed.consume(event);return true
                }
                recallClosed()
            }
            // Unavailable/protected app: preserve its native shortcut.
            return false
        }
        val wasScrolling=scrolling.active
        if(runCatching { scrolling.handle(event) }.getOrDefault(false)) {
            BlackBox.route("Scroll")
            if(!wasScrolling && scrolling.active) {
                xray.stop("scroll mode");inputContinuation.cancel();engine.cancel()
                pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null
                claimShortcut(event)
            } else if(event.scanCode==251 || event.isAltPressed)claimShortcut(event) else consumed.consume(event)
            return true
        }
        if(event.keyCode in setOf(KeyEvent.KEYCODE_ALT_LEFT,KeyEvent.KEYCODE_ALT_RIGHT)) {
            if(event.action==KeyEvent.ACTION_DOWN) {
                if(event.device?.let { !it.isExternal && it.name.startsWith("Titan",true) }==true &&
                    (Unbound.isolate(prefs) || prefs.getBoolean("isolate_ob",false))) {
                    val current=activePackage()
                    if(current!=null && current!=packageName && allowed(current) &&
                        (prefs.getBoolean(CONSUME,false) || prefs.getBoolean(XRAY_ENABLED,false) || prefs.getBoolean(SMART_SEND,false) || prefs.getBoolean("scroll_on",true)) &&
                        (Unbound.isolate(prefs) || current==RefinedPolicy.OB)){
                        consumed.consume(event);return true
                    }
                }
            }
        }
        val chord=cachedChord
        val down=event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0
        if(down && !KeyEvent.isModifierKey(event.keyCode) && event.scanCode!=251){
            inputContinuation.cancel()
            engine.userInput()
        }
        if(down && titanFn && run.unified && event.keyCode==KeyEvent.KEYCODE_A &&
            !chord.matches(event) && !(prefs.getBoolean(SMART_SEND,false) && ShortcutConfig.getSend(prefs).matches(event)) &&
            prefs.getBoolean(PersonalSettings.ENABLED,false) && xray.gallery()){
            claimShortcut(event);return true
        }
        if(down && xray.inMenu && event.device?.isExternal==false &&
            event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z &&
            (event.hasNoModifiers() || event.hasModifiers(KeyEvent.META_CTRL_ON) && event.device?.name=="TitanKey")) {
            if(xray.key(event,event.hasModifiers(KeyEvent.META_CTRL_ON))) {
                consumed.consume(event)
                return true
            }
        }
        if(down && event.device?.let { !it.isExternal && it.name=="TitanKey" }==true &&
            event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
            PersonalFlowPolicy.protectEditing(('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar())) {
            if(event.keyCode in setOf(KeyEvent.KEYCODE_C,KeyEvent.KEYCODE_X) &&
                RecallStore.settings(this).getBoolean("keyboard_selection",false)) {
                val pkg=activePackage()
                if(pkg!=null && allowed(pkg))runCatching { recall.rememberSelection(pkg) }
            }
            xray.stop("native editing shortcut")
            return false
        }
        val sendChord=prefs.getBoolean(SMART_SEND,false) && ShortcutConfig.getSend(prefs).matches(event)
        // Preserve configured Focus/Send chords even inside X-Ray.
        if(down && (chord.matches(event) || sendChord)) xray.stop("existing shortcut")
        else if(down && prefs.getBoolean(XRAY_ENABLED,false) &&
            XRayPolicy.trigger(event.scanCode,event.keyCode,event.isAltPressed,event.isShiftPressed,event.isMetaPressed) &&
            event.device?.isExternal==false) {
            claimShortcut(event)
            if(event.deviceId==xrayAlt && xray.promote())return true
            val wasActive=xray.active
            xrayAlt=if(wasActive)-1 else event.deviceId
            cancelActions()
            if(!wasActive && allowed(activePackage())) xray.start(if(prefs.getBoolean(Unbound.ONLY,false))emptySet() else prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),prefs.getString(XRAY_THEME,"app") ?: "app")
            return true
        } else if(down) {
            if(titanFn && event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z &&
                xray.visibleFn(('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar(),event)) {
                BlackBox.add("key owner=X-Ray visible");BlackBox.route("X-Ray visible")
                claimShortcut(event);return true
            }
            if(prefs.getBoolean(PersonalSettings.ENABLED,false) &&
                event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
                event.device?.let { !it.isExternal && it.name=="TitanKey" }==true) {
                val pkg=activePackage()
                val profile=PersonalSettings.profile(prefs,pkg)
                if(run.expected!=null && (pkg!=run.expectedPackage || !allowed(pkg))){
                    claimShortcut(event);xray.miss(Miss.CHANGED);return true
                }
                run.profile=run.unified && profile!=null && PersonalSettings.action(prefs,profile,event)!=null
                val directKey=('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar()
                if(pkg!=null && allowed(pkg) && directKey !in PersonalSettings.reserved(prefs) && KeyDictionary.enabled(prefs,pkg)){
                    val macro=prefs.getString(Unbound.chain(pkg)+directKey,null)
                    if(macro!=null && run.expected==null){
                        cancelActions();claimShortcut(event,pkg)
                        return studio.start(pkg,event,macro)
                    }
                }
                if(pkg!=null && allowed(pkg) && (directKey !in KeyDictionary.blocked(prefs,pkg) ||
                    run.unified && directKey !in PersonalSettings.reserved(prefs) && prefs.getBoolean(Unbound.AUTO,true) ||
                    directKey in "QWERTY" && directKey !in PersonalSettings.reserved(prefs) && prefs.getBoolean(Unbound.AUTO,true) ||
                    directKey !in PersonalSettings.reserved(prefs) && KeyDictionary.enabled(prefs,pkg) &&
                    (prefs.contains(KeyDictionary.base(pkg)+directKey) || prefs.all.keys.any { it.startsWith("scope/$pkg/") && it.endsWith("/$directKey") })) &&
                    xray.direct(event,pkg,directKey,prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),
                        prefs.getString(XRAY_THEME,"app") ?: "app")) {
                    BlackBox.route("Universal Fn");claimShortcut(event,pkg)
                    return true
                }
                if(pkg!=null && profile!=null && allowed(pkg)) {
                    val action=PersonalSettings.action(prefs,profile,event)
                    if(action!=null) {
                        val letter=('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar()
                        if(!PersonalFlowPolicy.allowFn(true,true,letter,true,false))return false
                        Log.i("TypeFocusPersonal","Fn chord "+letter+" code="+event.keyCode+" meta=0x"+Integer.toHexString(event.metaState))
                        claimShortcut(event,pkg)
                        if(xray.sameFlow(pkg,action.id)) { xray.stop("dismissed");return true }
                        cancelActions()
                        BlackBox.begin(profile.id,action.id);BlackBox.route("Personal Fn")
                        BlackBox.add("profile key=$letter manual="+PersonalSettings.manual(prefs,profile,action)+" factory="+action.key)
                        val result=try {
                            val blocked=if(prefs.getBoolean(Unbound.ONLY,false))emptySet() else prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
                            val style=prefs.getString(XRAY_THEME,"app") ?: "app"
                            if (profile.id=="instagram" && action.id=="stories") {
                                xray.startContinuation(pkg,"stories",emptySet(),blocked,style)
                                if (xray.active) "Action requested" else "Stories unavailable"
                            } else {
                                val snapshot=if(run.unified)xray.snapshotFor(pkg,run) else null
                                personal.run(pkg,profile,action,snapshot,run) { before ->
                                    val next=if(action.id=="play") "choosePlay" else PersonalFlowPolicy.continuation(action.id,profile.id)
                                    xray.startContinuation(pkg,next,before,blocked,style,action.id)
                                }
                            }
                        } catch(e:RuntimeException) {
                            Log.i("TypeFocusPersonal","Dispatch error "+e.javaClass.simpleName)
                            "Action unavailable"
                        }
                        prefs.edit().putString("personal_last_"+profile.id+"_"+action.id,result).apply()
                        BlackBox.add("dispatch "+result)
                        if(result=="Choose a playback control" && xray.active) {
                            vibrate()
                            return true
                        }
                        if(result!="Action requested")BlackBox.flag("dispatch unavailable")
                            else if(PersonalFlowPolicy.supports(action.id) && profile.id!="phonepe" &&
                                (action.id!="inbox" || profile.id in setOf("instagram","whatsapp","openbubbles")) && !xray.active)
                                BlackBox.flag("no overlay session")
                            Log.i("TypeFocusPersonal",profile.id+" "+action.id+" "+result)
                        if(result=="Action requested") {
                            if(action.id=="play")xray.observe(pkg,"play")
                            vibrate()
                            if(profile.id!="phonepe" && (action.id=="search" ||
                                action.id=="new" && profile.id in setOf("whatsapp","openbubbles")))inputContinuation.start(pkg,action.id)
                        }
                        else {
                            val reason=Resolution.profileMiss(result)
                            if(reason.teach)xray.rememberProfile(pkg,letter,run.snapshot,reason)
                            xray.miss(reason,action.title+": "+result)
                        }
                        return true
                    }
                }
            }
            if(run.expected!=null){claimShortcut(event);xray.miss(Miss.CHANGED);return true}
            if(xray.active) {
                val handled=xray.key(event)
                if(handled) { consumed.consume(event); return true }
            }
        }
        // Focus keeps its original precedence, timing and implementation.
        if(!chord.matches(event)) {
            if(!prefs.getBoolean(SMART_SEND,false) || event.action!=KeyEvent.ACTION_DOWN || event.repeatCount!=0) return false
            val send=ShortcutConfig.getSend(prefs).matches(event)
            val enter=(event.keyCode==KeyEvent.KEYCODE_ENTER || event.keyCode==KeyEvent.KEYCODE_NUMPAD_ENTER) && event.hasNoModifiers()
            if(!send && !enter) return false
            val excluded=prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
            // Do not queue a destructive action for later. Resolve and act on this key-down only.
            if(send) {cancelActions();BlackBox.begin(activePackage().orEmpty(),"Smart Send")}
            val sendPackage=if(send) activePackage() else null
            if(prefs.getBoolean(Unbound.ONLY,false) && !allowed(activePackage()))return false
            val handled=smart.handle(send,if(prefs.getBoolean(Unbound.ONLY,false))setOf("com.android.systemui") else excluded)
            if(handled) {
                if(send && sendPackage!=null) claimShortcut(event,sendPackage) else consumed.consume(event)
                if(send) vibrate()
            }
            return handled
        }
        val intercept=prefs.getBoolean(CONSUME,false)
        val pressedAt=SystemClock.elapsedRealtime()
        val pkg=activePackage()
        if(!allowed(pkg)) return false
        if(intercept && (pkg==null || pkg=="com.android.systemui") && prefs.getBoolean("shade_reply",true)) {
            cancelActions()
            if(replies.start()){ claimShortcut(event,"com.android.systemui");return true }
        }
        if(intercept) { BlackBox.route("Focus");scrolling.writing(); claimShortcut(event,pkg) }
        // Copy values, not the framework-owned event.
        main.post {
            val result="${chord.label} ${if(intercept) "consumed" else "observed"}"
            Log.i(TAG,"Shortcut: $result")
            prefs.edit().putString(LAST_RESULT,result).putInt(HITS,prefs.getInt(HITS,0)+1).apply()
            cancelActions()
            if(intercept) {
                prefs.edit().putString(FOCUS_RESULT,"Scanning...").apply()
                val task=Runnable {
                    pendingFocus=null
                    val current=activePackage()
                    if(prefs.getBoolean(CONSUME,false) && allowed(current) && (pkg==null || current==pkg) && !ShortcutRecorder.visible && ShortcutConfig.get(prefs)==chord) {
                        started=pressedAt; origin=current.orEmpty();BlackBox.begin(origin,"Focus")
                        engine.start(prefs.getBoolean(OPENERS,false))
                    } else prefs.edit().putString(FOCUS_RESULT,"Cancelled: shortcut or foreground changed").apply()
                }
                pendingFocus=task; main.postDelayed(task,16L)
            } else prefs.edit().putString(FOCUS_RESULT,"Observe only: no focus action").apply()
        }
        return intercept
    }
    companion object {
        var connected=false; private set
        private const val CONNECTION_CHANGED="v04_service_connection_changed"
        const val TAG="TypeFocus"
        const val PREFS="typefocus_diagnostics"
        const val CONSUME="consume_shortcut"
        const val ALT_ENTER="enable_alt_enter"
        const val OPENERS="experimental_openers"
        const val SMART_SEND="smart_send_v05"
        const val XRAY_ENABLED="xray_enabled_v061"
        const val XRAY_THEME="xray_theme_v063"
        const val SEND_RESULT="smart_send_result_v05"
        const val FOCUS_RESULT="focus_result"
        const val LAST_RESULT="last_result"
        const val HITS="shortcut_hits"
        const val PROBE_UNTIL="probe_until_elapsed"
        const val PROBE_DURATION_MS=60_000L
    }
}
