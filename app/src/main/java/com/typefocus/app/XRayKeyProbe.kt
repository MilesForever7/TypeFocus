package com.typefocus.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

/** Temporary hardware diagnostic, not an X-Ray shortcut implementation.
 * No ordinary key capture, no text extraction, no persistence or network.
 * Activity and service callbacks are on the main thread.
 */
internal object XRayKeyProbe {
    private const val TAG="TypeFocusXRay"
    private const val DURATION=30_000L
    private val main=Handler(Looper.getMainLooper())
    private var until=0L
    private var consumeMode=false
    private val altDevices=mutableSetOf<Int>()
    private val timeout=Runnable { disarm("timeout") }

    fun arm(consume:Boolean) {
        disarm("rearmed")
        consumeMode=consume
        until=SystemClock.uptimeMillis()+DURATION
        altDevices.clear()
        main.postDelayed(timeout,DURATION)
        Log.i(TAG,"ARMED mode="+(if(consume) "consume" else "observe")+" durationMs="+DURATION)
    }
    fun disarm(reason:String) {
        val armed=until!=0L
        until=0L
        consumeMode=false
        altDevices.clear()
        main.removeCallbacks(timeout)
        if(armed) Log.i(TAG,"STOP reason="+reason)
    }
    fun handle(e:KeyEvent,ownActivity:()->Boolean):Boolean {
        if(until==0L) return false
        if(SystemClock.uptimeMillis()>=until) { disarm("timeout"); return false }
        // Hardware evidence: Titan scan 251 maps to vendor FUNC3. Also accept the
        // standard FUNCTION keycode as a diagnostic candidate, never as a global bind.
        val alt=e.keyCode==KeyEvent.KEYCODE_ALT_LEFT || e.keyCode==KeyEvent.KEYCODE_ALT_RIGHT || e.scanCode==56
        val fn=e.scanCode==251 || e.keyCode==KeyEvent.KEYCODE_FUNCTION
        if(!alt && !fn) return false
        if(!ownActivity()) { disarm("foreground changed"); return false }
        if(e.action!=KeyEvent.ACTION_DOWN && e.action!=KeyEvent.ACTION_UP) return false
        if(alt && e.action==KeyEvent.ACTION_DOWN) altDevices.add(e.deviceId)
        if(alt && e.action==KeyEvent.ACTION_UP) altDevices.remove(e.deviceId)
        val observedAlt=e.deviceId in altDevices
        val consume=consumeMode && fn && e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0 &&
            (e.isAltPressed || observedAlt)
        Log.i(TAG,"SERVICE kind="+(if(fn) "FN" else "ALT")+
            " action="+(if(e.action==KeyEvent.ACTION_DOWN) "DOWN" else "UP")+
            " code="+e.keyCode+" name="+KeyEvent.keyCodeToString(e.keyCode)+
            " scan="+e.scanCode+" device="+e.deviceId+
            " meta=0x"+Integer.toHexString(e.metaState)+" altMeta="+e.isAltPressed+
            " altObserved="+observedAlt+" repeat="+e.repeatCount+" consume="+consume)
        // Existing ConsumedKeys handles paired up/repeat after a consumed down.
        return consume
    }
}
