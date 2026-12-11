package com.typefocus.app

import android.accessibilityservice.AccessibilityService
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
    private val engine by lazy { InputFocusEngine(this,main) { result ->
        Log.i(TAG,"Focus: $result")
        prefs.edit().putString(FOCUS_RESULT,result).apply()
        FocusActivityStore.record(prefs,origin,result,SystemClock.elapsedRealtime()-started)
    } }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key == ShortcutConfig.KEY || key == ShortcutConfig.MODS) cachedChord=ShortcutConfig.get(prefs)
        if(key == CONSUME || key == TOGGLE_FOCUS || key == ShortcutConfig.EXCLUDED || key == ShortcutConfig.KEY || key == ShortcutConfig.MODS) onInterrupt()
    }
    override fun onServiceConnected() {
        super.onServiceConnected(); ShortcutConfig.migrate(prefs); consumed.clear(); onInterrupt()
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        cachedChord=ShortcutConfig.get(prefs)
        connected = true
        prefs.edit().putLong(CONNECTION_CHANGED,SystemClock.elapsedRealtime()).apply()
        Log.i(TAG,"Service connected; v0.5.0; configurable key filtering requested")
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* on-demand only */ }
    override fun onInterrupt() { pendingFocus?.let { main.removeCallbacks(it) }; pendingFocus=null; pendingHaptic?.let { main.removeCallbacks(it) }; pendingHaptic=null; engine.cancel() }
    override fun onDestroy() {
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
        // During recording, route deliberate chords to the visible TypeFocus activity only.
        if(ShortcutRecorder.visible) {
            if(ShortcutRecorder.armed && ShortcutConfig.fromEvent(event)!=null && activePackage()==packageName && ShortcutRecorder.offer(event)) {
                consumed.consume(event); return true
            }
            return false
        }
        val chord=cachedChord
        if(!chord.matches(event)) return false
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
                        engine.start(prefs.getBoolean(OPENERS,false),prefs.getBoolean(TOGGLE_FOCUS,true))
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
        const val TOGGLE_FOCUS="toggle_input_focus_v05"
        const val FOCUS_RESULT="focus_result"
        const val LAST_RESULT="last_result"
        const val HITS="shortcut_hits"
        const val PROBE_UNTIL="probe_until_elapsed"
        const val PROBE_DURATION_MS=60_000L
    }
}
