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
    private var build="unknown"
    private var lastIssue=""
    private var issueTime=0L
    private var issueSession=-1L
    private var flagged=false
    private var dirty=false
    private val save=Runnable { flush() }
    fun init(c:Context) {
        build=BuildIdentity.name(c)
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
        add("trigger");add("build=$build")
    }
    fun add(s:String) {
        if(!enabled || lines.isEmpty())return
        if(lines.length>7200)lines=lines.take(3200)+"\n…\n"+lines.takeLast(3000)
        lines+="\n+"+(SystemClock.uptimeMillis()-start)+"ms "+s
        if(!dirty) { dirty=true; main.postDelayed(save,450) }
    }
    fun flag(s:String) {
        if(!enabled || lines.isEmpty())return
        val now=SystemClock.uptimeMillis()
        val issue=lines.substringBefore('\n').substringAfter(' ').substringAfter(' ').substringAfter(' ').substringAfter(' ')+" "+s
        if(issueSession!=id && issue==lastIssue && now-issueTime<30000L)add("repeated issue within 30s")
        issueSession=id;issueTime=now;lastIssue=issue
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
    fun metric(pkg:String,key:String,value:Long=1) {
        if(!enabled || pkg.isEmpty())return
        val k="metric/"+pkg+"/"+key
        db.edit().putLong(k,db.getLong(k,0L)+value).apply()
    }
    fun summary():String {
        val data=db.all
        return data.keys.filter { it.startsWith("metric/") }.map { it.split('/')[1] }.distinct().sorted().joinToString("\n\n") { pkg->
            fun count(k:String)=data["metric/"+pkg+"/"+k] as? Long ?: 0L
            val avg=count("elapsed")/count("draws").coerceAtLeast(1)
            pkg+"\n"+count("draws")+" drawn · "+count("noDraw")+" without draw\n"+avg+" ms average · "+count("selections")+" attempts"
        }.ifEmpty { "No sessions recorded yet" }
    }
    /** Bounded ownership trace, independent of the last action session. No typed text,
     * clipboard content or editor contents; only claimed command categories. */
    fun route(owner:String) {
        if(!enabled || !::db.isInitialized)return
        val old=db.getString("route","").orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
        db.edit().putString("route",(old+(FocusActivityStore.time(System.currentTimeMillis())+" "+owner)).takeLast(20).joinToString("\n")).apply()
    }
    fun session()=id
    fun latest()=lines.lineSequence().first().ifBlank { "No overlay sessions yet" }
    fun report():String {
        flush()
        val all=db.all
        val ids=all.keys.mapNotNull { it.drop(1).toLongOrNull() }.distinct().sortedDescending()
        return "TypeFocus $build • internal observations only. Earlier sessions may predate this build. Unfinished sessions are unverified.\n\n"+
            db.getString("route","").orEmpty().takeIf { it.isNotBlank() }?.let { "Recent claimed command owners:\n$it\n\n" }.orEmpty()+
            ids.joinToString("\n\n") { (all["r$it"] ?: all["f$it"]).toString() }
    }
}
