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
    private val xray by lazy { XRayController(this) { active -> updateXRayEvents(active) } }
    private fun updateXRayEvents(active:Boolean) {
        val info=serviceInfo ?: return
        val mask=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_FOCUSED
        val wanted=if(active) info.eventTypes or mask else AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if(info.eventTypes!=wanted) { info.eventTypes=wanted; serviceInfo=info }
    }
    private val smart by lazy { SmartSendEngine(this) { result ->
        prefs.edit().putString(SEND_RESULT,result).apply()
        Log.i(TAG,"Smart Send: $result")
    } }
    private fun updateInputMethodFlag() {
        if(Build.VERSION.SDK_INT<33) return
        val info=serviceInfo ?: return
        val wanted=if(prefs.getBoolean(SMART_SEND,false)) info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            else info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR.inv()
        if(info.flags!=wanted) { info.flags=wanted; serviceInfo=info }
    }
    @android.annotation.TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = SmartInputMethod(this)
    private val engine by lazy { InputFocusEngine(this,main) { result ->
        Log.i(TAG,"Focus: $result")
        prefs.edit().putString(FOCUS_RESULT,result).apply()
        FocusActivityStore.record(prefs,origin,result,SystemClock.elapsedRealtime()-started)
    } }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key == ShortcutConfig.KEY || key == ShortcutConfig.MODS) cachedChord=ShortcutConfig.get(prefs)
        if(key == CONSUME || key == ShortcutConfig.EXCLUDED || key == ShortcutConfig.KEY || key == ShortcutConfig.MODS || key == SMART_SEND || key == ShortcutConfig.SEND_KEY || key == ShortcutConfig.SEND_MODS) onInterrupt()
        if(key == SMART_SEND) updateInputMethodFlag()
        if(key == XRAY_ENABLED || key == XRAY_THEME || key==PersonalSettings.ENABLED || key?.startsWith(PersonalSettings.PREFIX)==true) xray.stop("preference changed")
    }
    override fun onServiceConnected() {
        super.onServiceConnected(); ShortcutConfig.migrate(prefs); consumed.clear(); onInterrupt()
        if(!prefs.getBoolean("personal_flow_theme_migrated_v071",false)) {
            prefs.edit().putString(XRAY_THEME,"app").putBoolean("personal_flow_theme_migrated_v071",true).apply()
        }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        cachedChord=ShortcutConfig.get(prefs)
        connected = true
        updateInputMethodFlag()
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        Log.i(TAG,"Service connected; v0.7.1 Contextual Flow; configurable key filtering requested")
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); xray.geometryChanged()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if(event!=null) xray.onEvent(event) }
    override fun onInterrupt() { xray.stop("interrupted"); pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null; pendingHaptic?.let { main.removeCallbacks(it) }; pendingHaptic=null; engine.cancel() }
    override fun onDestroy() {
        XRayKeyProbe.disarm("service stopped")
        connected=false; prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        onInterrupt(); main.removeCallbacksAndMessages(null); consumed.clear(); super.onDestroy()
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
    // Return null when window/focus ownership cannot be established.
    private fun editingFocus(pkg:String):Boolean? {
        try {
            val root=rootInActiveWindow ?: return null
            try {
                val w=root.window
                val valid=try { w!=null && w.isActive && w.type==AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.displayId==0 && root.packageName?.toString()==pkg } finally { w?.recycle() }
                if(!valid)return null
                val focus=root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                if(focus==null) {
                    val all=windows
                    try {
                        if(all.any { it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD && (it.isActive || it.isFocused) })return null
                    } finally { all.forEach { it.recycle() } }
                    // A complete bounded scan distinguishes absence of input focus from a failed lookup.
                    val queue=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                    queue.add(android.view.accessibility.AccessibilityNodeInfo.obtain(root))
                    val deadline=SystemClock.uptimeMillis()+120L
                    var visited=0
                    try {
                        while(queue.isNotEmpty()) {
                            if(visited>=700 || SystemClock.uptimeMillis()>=deadline)return null
                            val n=queue.removeFirst()
                            try {
                                visited++
                                if(n.windowId!=root.windowId || n.packageName!=root.packageName || !n.isVisibleToUser)continue
                                if(n.isFocused && (n.isPassword || n.isEditable ||
                                    n.actionList.any { it.id==android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT } ||
                                    n.className?.toString()?.endsWith("EditText")==true))return true
                                for(i in 0 until n.childCount) {
                                    if(visited+queue.size>=700 || SystemClock.uptimeMillis()>=deadline)return null
                                    n.getChild(i)?.let { queue.add(it) }
                                }
                            } finally { n.recycle() }
                        }
                        return false
                    } finally { queue.forEach { it.recycle() } }
                }
                try {
                    if(!focus.isFocused || focus.windowId!=root.windowId || focus.packageName!=root.packageName)return null
                    return focus.isPassword || focus.isEditable || focus.actionList.any { it.id==android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT } ||
                        focus.className?.toString()?.endsWith("EditText")==true
                } finally { focus.recycle() }
            } finally { root.recycle() }
        } catch(_:RuntimeException) { return null }
    }
    private fun vibrate() {
        val mode = prefs.getString(ShortcutConfig.HAPTIC,"off")
        if(mode=="off") return
        try {
            val v=getSystemService(Vibrator::class.java) ?: return
            if(v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(20L,
                if(v.hasAmplitudeControl()) (if(mode=="standard") 180 else 100) else VibrationEffect.DEFAULT_AMPLITUDE))
        } catch(_: RuntimeException) { /* feedback is optional */ }
    }
    override fun onKeyEvent(event: KeyEvent): Boolean {
        consumed.continuation(event)?.let { return it }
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
        val chord=cachedChord
        val down=event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0
        val sendChord=prefs.getBoolean(SMART_SEND,false) && ShortcutConfig.getSend(prefs).matches(event)
        // Preserve configured Focus/Send chords even inside X-Ray.
        if(down && (chord.matches(event) || sendChord)) xray.stop("existing shortcut")
        else if(down && prefs.getBoolean(XRAY_ENABLED,false) &&
            XRayPolicy.trigger(event.scanCode,event.keyCode,event.isAltPressed,event.isShiftPressed,event.isMetaPressed) &&
            event.device?.isExternal==false) {
            val wasActive=xray.active
            onInterrupt()
            if(!wasActive) xray.start(prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),prefs.getString(XRAY_THEME,"app") ?: "app")
            consumed.consume(event)
            return true
        } else if(down) {
            if(prefs.getBoolean(PersonalSettings.ENABLED,false) &&
                event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z && event.hasModifiers(KeyEvent.META_CTRL_ON) &&
                event.device?.let { !it.isExternal && it.name=="TitanKey" }==true) {
                val pkg=activePackage()
                val profile=PersonalSettings.profile(prefs,pkg)
                if(pkg!=null && profile!=null && allowed(pkg)) {
                    val action=PersonalSettings.action(prefs,profile,event)
                    if(action!=null) {
                        val letter=('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar()
                        val editing=if(PersonalFlowPolicy.protectEditing(letter)) editingFocus(pkg) else false
                        if(!PersonalFlowPolicy.allowFn(true,true,letter,editing!=null,editing==true)) {
                            xray.stop("native editing shortcut")
                            Log.i("TypeFocusPersonal","Native editing preserved "+letter+" focus="+(if(editing==null) "unknown" else "editing"))
                            return false
                        }
                        Log.i("TypeFocusPersonal","Fn chord "+letter+" code="+event.keyCode+" meta=0x"+Integer.toHexString(event.metaState))
                        consumed.consume(event)
                        onInterrupt()
                        val result=try { personal.run(pkg,profile,action) { before ->
                            xray.startContinuation(pkg,action.id,before,
                                prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),
                                prefs.getString(XRAY_THEME,"app") ?: "app")
                        } } catch(e:RuntimeException) {
                            Log.i("TypeFocusPersonal","Dispatch error "+e.javaClass.simpleName)
                            "Action unavailable"
                        }
                        prefs.edit().putString("personal_last_"+profile.id+"_"+action.id,result).apply()
                        Log.i("TypeFocusPersonal",profile.id+" "+action.id+" "+result)
                        if(result=="Action requested") vibrate()
                        else android.widget.Toast.makeText(this,action.title+": "+result,android.widget.Toast.LENGTH_SHORT).show()
                        return true
                    }
                }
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
            val handled=smart.handle(send,excluded)
            if(handled) {
                consumed.consume(event)
                if(send) vibrate()
            }
            return handled
        }
        val intercept=prefs.getBoolean(CONSUME,false)
        val pressedAt=SystemClock.elapsedRealtime()
        val pkg=activePackage()
        if(!allowed(pkg)) return false
        if(intercept) consumed.consume(event)
        // Copy values, not the framework-owned event.
        main.post {
            val result="${chord.label} ${if(intercept) "consumed" else "observed"}"
            Log.i(TAG,"Shortcut: $result")
            prefs.edit().putString(LAST_RESULT,result).putInt(HITS,prefs.getInt(HITS,0)+1).apply()
            onInterrupt()
            if(intercept) {
                val feedback=Runnable {
                    pendingHaptic=null
                    if(connected && prefs.getBoolean(CONSUME,false) && !ShortcutRecorder.visible && ShortcutConfig.get(prefs)==chord) vibrate()
                }
                pendingHaptic=feedback
                main.postDelayed(feedback,(20L-(SystemClock.elapsedRealtime()-pressedAt)).coerceAtLeast(0L))
                prefs.edit().putString(FOCUS_RESULT,"Scanning...").apply()
                val task=Runnable {
                    pendingFocus=null
                    val current=activePackage()
                    if(prefs.getBoolean(CONSUME,false) && allowed(current) && (pkg==null || current==pkg) && !ShortcutRecorder.visible && ShortcutConfig.get(prefs)==chord) {
                        started=pressedAt; origin=current.orEmpty()
                        engine.start(prefs.getBoolean(OPENERS,false))
                    } else prefs.edit().putString(FOCUS_RESULT,"Cancelled: shortcut or foreground changed").apply()
                }
                pendingFocus=task; main.postDelayed(task,60L)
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
