package com.typefocus.app

import android.view.KeyEvent

/** Hardware evidence only. Never guess Fn from an ordinary Q/W/E press.
 * On Titan, explicit Fn+letter chords are exposed as Ctrl; scan 251 is the
 * verified physical Fn key. Preserve all other modifiers and external keyboards. */
internal class TitanChord {
    private var device=-1
    private var since=0L
    fun clear(){device=-1;since=0L}
    fun normalize(e:KeyEvent):KeyEvent {
        if(e.device?.let { !it.isExternal && it.name=="TitanKey" }!=true)return e
        if(e.scanCode==251 || e.keyCode==KeyEvent.KEYCODE_FUNCTION){
            if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0){device=e.deviceId;since=e.eventTime}
            if(e.action==KeyEvent.ACTION_UP && device==e.deviceId)clear()
            return e
        }
        val letter=e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || e.keyCode==KeyEvent.KEYCODE_SPACE
        val physical=device==e.deviceId && e.eventTime-since in 0..5000L
        val normalized=KeyEvent.normalizeMetaState(e.metaState)
        // Lock state bits don't count as modifiers. Never convert Alt/Shift/Sym/Meta.
        if(!letter || (!physical && !e.isFunctionPressed) || normalized and
            (KeyEvent.META_ALT_ON or KeyEvent.META_SHIFT_ON or KeyEvent.META_SYM_ON or KeyEvent.META_META_ON)!=0)return e
        if(e.hasModifiers(KeyEvent.META_CTRL_ON))return e
        if(!e.hasNoModifiers() && !e.isFunctionPressed)return e
        val meta=(e.metaState and KeyEvent.META_FUNCTION_ON.inv()) or KeyEvent.META_CTRL_ON
        return KeyEvent(e.downTime,e.eventTime,e.action,e.keyCode,e.repeatCount,meta,e.deviceId,e.scanCode,e.flags,e.source)
    }
}
