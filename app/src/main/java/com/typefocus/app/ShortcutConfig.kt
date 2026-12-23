package com.typefocus.app

import android.content.SharedPreferences
import android.view.KeyEvent

/** Only explicit modifier chords are eligible. Shift alone would break ordinary typing. */
internal object ShortcutConfig {
    const val KEY = "shortcut_key_v04"
    const val MODS = "shortcut_mods_v04"
    const val SEND_KEY = "send_key_v05"
    const val SEND_MODS = "send_mods_v05"
    const val MIGRATED = "product_v04_migrated"
    const val EXCLUDED = "excluded_apps_v04"
    const val HAPTIC = "haptic_v04"
    const val THEME = "theme_v04"
    private const val MASK = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_META_ON or KeyEvent.META_SHIFT_ON
    data class Chord(val key: Int, val mods: Int) {
        val keys: List<String> get() = buildList {
            if (mods and KeyEvent.META_CTRL_ON != 0) add("Ctrl")
            if (mods and KeyEvent.META_ALT_ON != 0) add("Alt")
            if (mods and KeyEvent.META_SHIFT_ON != 0) add("Shift")
            if (mods and KeyEvent.META_META_ON != 0) add("Meta")
            add(when(key) {
                KeyEvent.KEYCODE_SPACE -> "Space"
                KeyEvent.KEYCODE_ENTER -> "Enter"
                KeyEvent.KEYCODE_TAB -> "Tab"
                KeyEvent.KEYCODE_SLASH -> "/"
                KeyEvent.KEYCODE_PERIOD -> "."
                KeyEvent.KEYCODE_COMMA -> ","
                KeyEvent.KEYCODE_SEMICOLON -> ";"
                KeyEvent.KEYCODE_MINUS -> "-"
                KeyEvent.KEYCODE_EQUALS -> "="
                else -> KeyEvent.keyCodeToString(key).removePrefix("KEYCODE_")
            })
        }
        val label get() = keys.joinToString(" + ")
        fun matches(e: KeyEvent) = e.keyCode == key && e.hasModifiers(mods)
    }
    val default = Chord(KeyEvent.KEYCODE_SPACE, KeyEvent.META_ALT_ON)
    val sendDefault = Chord(KeyEvent.KEYCODE_ENTER, KeyEvent.META_ALT_ON)
    fun valid(c: Chord): Boolean {
        val k = c.key
        val supported = k in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || k in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
            k in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 || k in setOf(KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_SLASH, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_COMMA,
            KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS)
        // Alt+Tab and Meta+Tab are common OS window switching shortcuts; reserve them.
        return supported && !(c.mods==KeyEvent.META_CTRL_ON && k in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z &&
            PersonalFlowPolicy.protectEditing(('A'.code+k-KeyEvent.KEYCODE_A).toChar())) && c.mods and MASK == c.mods &&
            c.mods and (KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_META_ON) != 0 &&
            !(k == KeyEvent.KEYCODE_TAB && c.mods and (KeyEvent.META_ALT_ON or KeyEvent.META_META_ON) != 0)
    }
    fun fromEvent(e: KeyEvent): Chord? {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0) return null
        val c = Chord(e.keyCode, KeyEvent.normalizeMetaState(e.metaState) and MASK)
        return c.takeIf { valid(it) && it.matches(e) }
    }
    fun get(p: SharedPreferences): Chord = Chord(p.getInt(KEY,default.key),p.getInt(MODS,default.mods)).let { if(valid(it)) it else default }
    fun getSend(p: SharedPreferences): Chord = Chord(p.getInt(SEND_KEY,sendDefault.key),p.getInt(SEND_MODS,sendDefault.mods)).let { if(valid(it)) it else sendDefault }
    fun save(p: SharedPreferences, c: Chord) { require(valid(c) && c!=getSend(p)); p.edit().putInt(KEY,c.key).putInt(MODS,c.mods).apply() }
    fun saveSend(p: SharedPreferences, c: Chord) { require(valid(c) && c!=get(p)); p.edit().putInt(SEND_KEY,c.key).putInt(SEND_MODS,c.mods).apply() }
    fun firstInstall(p:SharedPreferences) {
        if(p.all.isNotEmpty())return
        p.edit().putBoolean(FocusService.CONSUME,true).putBoolean(FocusService.OPENERS,true)
            .putBoolean(FocusService.XRAY_ENABLED,true).putBoolean(PersonalSettings.ENABLED,true)
            .putBoolean(FocusService.SMART_SEND,true).putBoolean(BlackBox.ENABLE,false)
            .putBoolean(Unbound.AUTO,true).putString(HAPTIC,"subtle").apply()
    }
    fun migrate(p: SharedPreferences) {
        firstInstall(p)
        if (!p.getBoolean(MIGRATED,false)) {
            // Preserve v0.3 activation settings; deliberately retire the old secondary chord.
            p.edit().putBoolean(FocusService.ALT_ENTER,false).putBoolean(MIGRATED,true)
                .remove(FocusService.PROBE_UNTIL).apply()
        }
    }
}

/** In-memory, visible-activity-only recording. No ordinary keystrokes are persisted. */
internal object ShortcutRecorder {
    var visible = false
    var armed = false
    var candidate: ShortcutConfig.Chord? = null
    var onChange: (() -> Unit)? = null
    fun offer(event: KeyEvent): Boolean {
        if (!visible || !armed) return false
        val chord = ShortcutConfig.fromEvent(event) ?: return false
        candidate = chord; armed = false; onChange?.invoke(); return true
    }
    fun clear() { visible = false; armed = false; candidate = null; onChange = null }
}

/** Paired consumption survives modifier release, repeat events, or changing preferences. */
internal class ConsumedKeys {
    private data class Identity(val device: Int,val code: Int)
    private val down = mutableMapOf<Identity,Long>()
    fun continuation(e:KeyEvent,onAltRelease:((Int,Long)->Unit)?=null)=
        route(e.deviceId,e.keyCode,e.downTime,e.action,e.repeatCount,e.eventTime,onAltRelease)
    fun route(device:Int,code:Int,press:Long,action:Int,repeats:Int,at:Long,onAltRelease:((Int,Long)->Unit)?):Boolean? {
        val id=Identity(device,code)
        val matched=down[id]==press
        if(action==KeyEvent.ACTION_UP) {
            // Deliver the release even for an unclaimed Alt. Key-up is terminal here.
            if(code==KeyEvent.KEYCODE_ALT_LEFT || code==KeyEvent.KEYCODE_ALT_RIGHT)onAltRelease?.invoke(device,at)
            if(matched)down.remove(id)
            return matched
        }
        if(action!=KeyEvent.ACTION_DOWN)return false
        if(repeats>0)return matched
        down.remove(id);return null
    }
    fun consume(e:KeyEvent)=claim(e.deviceId,e.keyCode,e.downTime)
    fun claim(device:Int,code:Int,press:Long) { down[Identity(device,code)]=press }
    fun clear() = down.clear()
}
