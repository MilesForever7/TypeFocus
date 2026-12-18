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
    private var pendingFocus: Runnable? = null
    private var pendingHaptic: Runnable? = null
    private var started = 0L
    private var origin = ""
    private var cachedChord=ShortcutConfig.default
    private val personal by lazy { PersonalActionResolver(this) }
    private val inputContinuation by lazy { PersonalInputContinuation(this,main) }
    private val scrolling by lazy { ScrollMode(this,prefs,main) { pkg -> allowed(pkg) && pkg!="com.phonepe.app" } }
    private var lastVibration=0L
    private val xray by lazy { XRayController(this,{ active -> updateXRayEvents(active) },{ vibrate() }) }
    private fun updateXRayEvents(active:Boolean) {
        val info=serviceInfo ?: return
        val mask=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_FOCUSED
        val wanted=if(active) info.eventTypes or mask else AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val delay=if(active)16L else 100L
        if(info.eventTypes!=wanted || info.notificationTimeout!=delay) {
            info.eventTypes=wanted;info.notificationTimeout=delay;serviceInfo=info
        }
    }
    private val smart by lazy { SmartSendEngine(this) { result ->
        prefs.edit().putString(SEND_RESULT,result).apply()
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
        prefs.edit().putString(FOCUS_RESULT,result).apply()
        FocusActivityStore.record(prefs,origin,result,SystemClock.elapsedRealtime()-started)
    } }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key == ShortcutConfig.KEY || key == ShortcutConfig.MODS) cachedChord=ShortcutConfig.get(prefs)
        if(key == CONSUME || key == ShortcutConfig.EXCLUDED || key == ShortcutConfig.KEY || key == ShortcutConfig.MODS || key == SMART_SEND || key == ShortcutConfig.SEND_KEY || key == ShortcutConfig.SEND_MODS) onInterrupt()
        if(key=="scroll_on" && !prefs.getBoolean("scroll_on",true))scrolling.stop()
        if(key == SMART_SEND || key=="clear_modifiers") updateInputMethodFlag()
        if(key == XRAY_ENABLED || key == XRAY_THEME || key==PersonalSettings.ENABLED || key?.startsWith(PersonalSettings.PREFIX)==true) xray.stop("preference changed")
    }
    override fun onServiceConnected() {
        super.onServiceConnected(); BlackBox.init(this); if(!prefs.contains(ShortcutConfig.HAPTIC))prefs.edit().putString(ShortcutConfig.HAPTIC,"subtle").apply()
        ShortcutConfig.migrate(prefs); PersonalSettings.migrate(prefs); consumed.clear(); onInterrupt()
        if(!prefs.getBoolean("personal_flow_theme_migrated_v071",false)) {
            prefs.edit().putString(XRAY_THEME,"app").putBoolean("personal_flow_theme_migrated_v071",true).apply()
        }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        cachedChord=ShortcutConfig.get(prefs)
        connected = true
        updateInputMethodFlag()
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        Log.i(TAG,"Service connected; v0.9.0 Black Box; configurable key filtering requested")
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); xray.geometryChanged()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if(event!=null) {scrolling.check(); xray.onEvent(event)} }
    override fun onInterrupt() { scrolling.stop(); inputContinuation.cancel(); xray.stop("interrupted"); pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null; pendingHaptic?.let { main.removeCallbacks(it) }; pendingHaptic=null; engine.cancel() }
    override fun onDestroy() {
        XRayKeyProbe.disarm("service stopped")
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
    private fun allowed(pkg: String?): Boolean {
        val blocked = prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
        return blocked.isEmpty() || (pkg!=null && pkg !in blocked)
    }
    private fun vibrate() {
        val mode = prefs.getString(ShortcutConfig.HAPTIC,"subtle")
        if(mode=="off") return
        val now=SystemClock.uptimeMillis()
        if(now-lastVibration<65L)return
        lastVibration=now
        try {
            val v=getSystemService(Vibrator::class.java) ?: return
            if(v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(20L,
                if(v.hasAmplitudeControl()) (if(mode=="standard") 180 else 100) else VibrationEffect.DEFAULT_AMPLITUDE))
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
            val mask=e.metaState and (KeyEvent.META_ALT_ON or KeyEvent.META_SHIFT_ON or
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
                    releaseUntil=SystemClock.uptimeMillis()+1800L
                }
            }
        } catch(_:RuntimeException) {
            Log.i(TAG,"Shortcut modifier cleanup unavailable")
        }
    }
    fun typeAfter(pkg:String)=inputContinuation.start(pkg,"search")
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
            sequence++
            if(!KeyEvent.isModifierKey(event.keyCode) || event.isAltPressed)releaseDevice=-1
        }
        if(Build.VERSION.SDK_INT>=33 && releaseDevice==event.deviceId &&
            event.action==KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_ALT_LEFT,KeyEvent.KEYCODE_ALT_RIGHT)) {
            releaseDevice=-1
            val token=sequence
            val pkg=releasePackage
            if(SystemClock.uptimeMillis()<releaseUntil)main.postDelayed({
                if(token==sequence && prefs.getBoolean("clear_modifiers",true) && allowed(pkg))
                    try { (inputMethod as? SmartInputMethod)?.clearShortcutModifiers(pkg,
                        KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_ALT_RIGHT_ON) }
                    catch(_:RuntimeException) {}
            },24L)
        }
        consumed.continuation(event)?.let {
            if(it && scrolling.active)runCatching { scrolling.repeat(event) }
            return it
        }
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
        val wasScrolling=scrolling.active
        if(runCatching { scrolling.handle(event) }.getOrDefault(false)) {
            if(!wasScrolling && scrolling.active) {
                xray.stop("scroll mode");inputContinuation.cancel();engine.cancel()
                pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null
                claimShortcut(event)
            } else consumed.consume(event)
            return true
        }
        if(event.keyCode in setOf(KeyEvent.KEYCODE_ALT_LEFT,KeyEvent.KEYCODE_ALT_RIGHT) && prefs.getBoolean("alt_isolation",false) && event.device?.let { !it.isExternal && it.name=="TitanKey" }==true && allowed(activePackage()))return true
        if(scrolling.active)return false
        val chord=cachedChord
        val down=event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0
        if(down && !KeyEvent.isModifierKey(event.keyCode) && event.scanCode!=251)inputContinuation.cancel()
        if(down && event.device?.let { !it.isExternal && it.name=="TitanKey" }==true &&
            event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
            PersonalFlowPolicy.protectEditing(('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar())) {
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
            val wasActive=xray.active
            onInterrupt()
            if(!wasActive) xray.start(prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),prefs.getString(XRAY_THEME,"app") ?: "app")
            return true
        } else if(down) {
            if(prefs.getBoolean(PersonalSettings.ENABLED,false) &&
                event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
                event.device?.let { !it.isExternal && it.name=="TitanKey" }==true) {
                val pkg=activePackage()
                val profile=PersonalSettings.profile(prefs,pkg)
                val directKey=('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar()
                if(pkg!=null && allowed(pkg) && directKey !in KeyDictionary.blocked(prefs,pkg) &&
                    xray.direct(pkg,directKey,prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),
                        prefs.getString(XRAY_THEME,"app") ?: "app")) {
                    claimShortcut(event,pkg)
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
                        onInterrupt()
                        BlackBox.begin(profile.id,action.id)
                        val result=try {
                            val blocked=prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
                            val style=prefs.getString(XRAY_THEME,"app") ?: "app"
                            if (profile.id=="instagram" && action.id=="stories") {
                                xray.startContinuation(pkg,"stories",emptySet(),blocked,style)
                                if (xray.active) "Action requested" else "Stories unavailable"
                            } else {
                                personal.run(pkg,profile,action) { before ->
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
                        else android.widget.Toast.makeText(this,action.title+": "+result,android.widget.Toast.LENGTH_SHORT).show()
                        return true
                    }
                }
            }
            val reportKey = when(prefs.getString(BlackBox.MARK,"K")) {
                "K" -> KeyEvent.KEYCODE_K
                "J" -> KeyEvent.KEYCODE_J
                else -> KeyEvent.KEYCODE_UNKNOWN
            }
            // Run after configured Focus, Send and per-app actions get their chance.
            if(reportKey!=KeyEvent.KEYCODE_UNKNOWN && event.keyCode==reportKey &&
                event.hasModifiers(KeyEvent.META_CTRL_ON) &&
                event.device?.let { !it.isExternal && it.name=="TitanKey" }==true &&
                allowed(activePackage()) && BlackBox.mark()) {
                claimShortcut(event)
                vibrate()
                return true
            }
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
            if(send) onInterrupt()
            val sendPackage=if(send) activePackage() else null
            val handled=smart.handle(send,excluded)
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
        if(intercept) claimShortcut(event,pkg)
        // Copy values, not the framework-owned event.
        main.post {
            val result="${chord.label} ${if(intercept) "consumed" else "observed"}"
            Log.i(TAG,"Shortcut: $result")
            prefs.edit().putString(LAST_RESULT,result).putInt(HITS,prefs.getInt(HITS,0)+1).apply()
            onInterrupt()
            if(intercept) {
                prefs.edit().putString(FOCUS_RESULT,"Scanning...").apply()
                val task=Runnable {
                    pendingFocus=null
                    val current=activePackage()
                    if(prefs.getBoolean(CONSUME,false) && allowed(current) && (pkg==null || current==pkg) && !ShortcutRecorder.visible && ShortcutConfig.get(prefs)==chord) {
                        started=pressedAt; origin=current.orEmpty()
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
