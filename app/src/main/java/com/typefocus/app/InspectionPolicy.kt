package com.typefocus.app

/** Only structural decisions, scoped to one foreground package/window. Never pass app labels here. */
internal object InspectionPolicy {
    const val CAP=30
    const val FRESH=90_000L
    fun name(input:String)=input.replace(Regex("[\\p{C}\\r\\n]+")," ").trim().take(40)
    fun <T> group(scans:List<T>,app:(T)->String,time:(T)->Long)=
        scans.distinctBy { app(it) to time(it) }.sortedWith(compareBy(app).thenBy(time)).groupBy(app)
    fun toggleGroup(selection:Set<Long>,ids:Set<Long>)=
        if(selection.containsAll(ids))selection-ids else selection+ids
    fun recent(now:Long,at:Long)=now-at in 0L..FRESH
    fun fieldDrilldown(pkg:String,search:Boolean,clickable:Boolean,empty:Boolean,wide:Boolean,top:Boolean,
                       alreadyExpanded:Boolean,protected:Boolean) =
        pkg==FlowRules.IG && search && clickable && empty && wide && top && !alreadyExpanded && !protected
    fun actionTile(click:Boolean,enabled:Boolean,visible:Boolean,ordinary:Boolean,usableBounds:Boolean)=
        click && enabled && visible && ordinary && usableBounds
}
internal class DecisionHistory {
    private data class Note(val pkg:String,val window:Int,val at:Long,val detail:String)
    private val byKind=mutableMapOf<String,Note>()
    @Synchronized fun clear()=byKind.clear()
    @Synchronized fun put(kind:String,pkg:String,window:Int,time:Long,detail:String) {
        if(pkg.isBlank() || window<0)return
        byKind[kind]=Note(pkg,window,time,detail.take(280))
    }
    @Synchronized fun report(pkg:String,window:Int,now:Long)=byKind.entries
        .filter { (_,n)->n.pkg==pkg && n.window==window && InspectionPolicy.recent(now,n.at) }
        .sortedByDescending { it.value.at }.joinToString("\n"){(k,n)->"$k · ${(now-n.at)/1000}s ago · ${n.detail}"}
        .ifEmpty { "No recent command recorded for this window." }
}
internal object Insights {
    private val history=DecisionHistory()
    var enabled=false
        set(v){field=v;if(!v)history.clear()}
    fun note(kind:String,pkg:String,window:Int,detail:String) {
        if(enabled)history.put(kind,pkg,window,android.os.SystemClock.elapsedRealtime(),detail)
    }
    fun report(pkg:String,window:Int)=history.report(pkg,window,android.os.SystemClock.elapsedRealtime())
}
