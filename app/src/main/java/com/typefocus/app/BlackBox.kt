package com.typefocus.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Main looper only. Store structural signals, never event text or typed keys. */
internal object BlackBox {
    const val ENABLE="bb_enabled"
    const val MARK="bb_mark"
    private lateinit var db:SharedPreferences
    private val main=Handler(Looper.getMainLooper())
    private var id=0L
    private var start=0L
    private var lines=""
    private var enabled=true
    private var flagged=false
    private var dirty=false
    private val save=Runnable { flush() }
    fun init(c:Context) {
        if(::db.isInitialized)return
        db=c.getSharedPreferences("overlay_history",0)
        enabled=c.getSharedPreferences(FocusService.PREFS,0).getBoolean(ENABLE,true)
        id=db.getLong("last",0)
        lines=db.getString("r"+id,"").orEmpty()
        flagged=db.contains("f"+id)
    }
    fun enable(on:Boolean) { flush(); enabled=on }
    fun clear() {
        main.removeCallbacks(save); dirty=false; id=0; lines=""; flagged=false; start=0
        db.edit().clear().apply()
    }
    fun begin(app:String,action:String) {
        if(!enabled)return
        flush()
        id++; start=SystemClock.uptimeMillis(); flagged=false
        lines="#$id "+FocusActivityStore.time(System.currentTimeMillis())+" $app $action"
        add("trigger")
    }
    fun add(s:String) {
        if(!enabled || lines.isEmpty())return
        if(lines.length>7200)lines=lines.take(3200)+"\n…\n"+lines.takeLast(3000)
        lines+="\n+"+(SystemClock.uptimeMillis()-start)+"ms "+s
        if(!dirty) { dirty=true; main.postDelayed(save,450) }
    }
    fun flag(s:String) {
        if(!enabled || lines.isEmpty())return
        flagged=true; add("CHECK $s")
    }
    fun mark():Boolean {
        if(!enabled || lines.isEmpty())return false
        if(start==0L)start=SystemClock.uptimeMillis()
        flag("USER REPORTED FAILURE "+FocusActivityStore.time(System.currentTimeMillis()))
        flush(); return true
    }
    fun flush() {
        if(!dirty)return
        main.removeCallbacks(save); dirty=false
        val edit=db.edit().putLong("last",id).putString("r$id",lines).remove("r"+(id-200))
        if(flagged) {
            edit.putString("f$id",lines)
            db.all.keys.filter { it.startsWith("f") && it!="f$id" }
                .sortedByDescending { it.drop(1).toLongOrNull() ?: 0L }.drop(29).forEach { edit.remove(it) }
        }
        edit.apply()
    }
    fun session()=id
    fun latest()=lines.lineSequence().first().ifBlank { "No overlay sessions yet" }
    fun report():String {
        flush()
        val all=db.all
        val ids=all.keys.mapNotNull { it.drop(1).toLongOrNull() }.distinct().sortedDescending()
        return "TypeFocus 0.8.0 • internal observations only. Unfinished sessions are unverified.\n\n"+
            ids.joinToString("\n\n") { (all["r$it"] ?: all["f$it"]).toString() }
    }
}
