package com.typefocus.app

import android.content.SharedPreferences
import kotlin.math.roundToInt

internal object Unbound {
    const val ONLY="only_selected"
    const val IN="included_apps"
    const val AUTO="universal_fn"
    fun isolate(p:SharedPreferences)=p.getBoolean("alt_isolation",true)
    fun allows(p:SharedPreferences,pkg:String?):Boolean {
        if(p.getBoolean(ONLY,false))return pkg!=null && pkg in p.getStringSet(IN,emptySet()).orEmpty()
        val skip=p.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
        return skip.isEmpty() || pkg!=null && pkg !in skip
    }
    fun bulk(initial:Set<String>,visible:Set<String>,op:Int)=when(op){
        0->initial+visible
        1->initial-visible
        else->(initial-visible)+(visible-initial)
    }
    val actions=linkedMapOf(
        'S' to listOf("search","search button","search tab","open search","action search","search bar","search mail","search in mail","search mail box","search emails","search input","search box","search view","search field","search action","search view container","search bar inner layout"),
        'F' to listOf("attach","attachments","attachment","add attachment","attach file","attachment button","attach files","add files","add attachment button","upload attachment","open attachment menu","add attachments","add photos and files","add photos or files","add photo or file","add photos and documents"),
        'N' to listOf("new chat","new message","compose","compose email","new note","new conversation","new post","new tab","create post","compose message","compose mail","new email","new document"),
        'P' to listOf("play","pause","play pause","play pause button","play video","pause video","play music","pause music","play song","pause song","play track","pause track","resume playback"),
        'B' to listOf("back","navigate up","back button","go back"),
        'H' to listOf("home","home tab","go home"),
        'D' to listOf("inbox","messages","direct messages","direct inbox"),
        'G' to listOf("gallery","photo library","open gallery"),
         'L' to listOf("library","your library","music library","like","unlike","like button","unlike button"),
        'M' to listOf("microphone","voice input","voice search","mic","more options","overflow menu","menu button","overflow button"),
        'I' to listOf("information","info button","details","view details","conversation info","contact info"),
        'U' to listOf("bookmark","bookmark button","save bookmark","saved items","bookmarks"),
        'O' to listOf("now playing","open player","expand player","open now playing"))
    fun match(id:String,desc:String,text:String):Char? {
        val raw=listOf(id.substringAfterLast('/'),desc,text).filter { it.length in 1..75 }.map(PersonalCatalog::norm)
        return actions.entries.singleOrNull { it.value.any(raw::contains) }?.key
    }
    fun free(used:Set<Char>,old:Char?)=old?.takeUnless { it in used } ?: ('A'..'Z').firstOrNull { it !in used }
    const val WORLD="world/"
    fun global(p:SharedPreferences,pkg:String,k:Char):String? {
        if(lockedApp(pkg) || !allows(p,pkg) || k in KeyDictionary.blocked(p,pkg) ||
            p.contains(chain(pkg)+k) || p.contains(KeyDictionary.base(pkg)+k) ||
            p.all.keys.any { it.startsWith("scope/$pkg/") && it.endsWith("/$k") })return null
        return p.getString(WORLD+k,null)?.takeIf { it.startsWith("pt,") && validSaved(it) }
    }
    fun chain(pkg:String)="chain/$pkg/"
    fun macros(p:SharedPreferences,pkg:String)=p.all.filterKeys { it.startsWith(chain(pkg)) }.mapKeys { it.key.last() }.mapValues { it.value.toString() }
    fun validSteps(s:String)=s.split(',').let { steps->steps.size in 1..12 && steps.all { it in listOf("up","down","left","right","back","map","end") || it.matches(Regex("(tap|wait)[A-Z]")) } && steps.dropLast(1).none { it=="end" || it=="map" } }
    fun gridLetters(rows:List<Int>):List<Char> {
        val reserved=mutableSetOf<Char>()
        val grid=rows.flatMapIndexed { i,n->(0 until n).map { col->Spatial.grid(i,col)?.also { reserved.add(it) } } }
        val extra=Spatial.vertical(0,reserved).iterator()
        return grid.take(26).map { it ?: extra.next() }
    }
    fun validSaved(v:String)=v.matches(Regex("[a-f0-9]{64}:(finish|menu|choices|attach|type|auto|favorite|focus|double|long|hold)")) ||
        v.count { it==':' }==1 && v.substringAfter(':') in setOf("finish","double","long","hold") && Spot.read(v.substringBefore(':'))!=null
    fun lockedApp(pkg:String)=pkg in setOf("com.android.systemui","com.android.settings","com.phonepe.app","com.google.android.permissioncontroller","com.android.permissioncontroller","com.android.packageinstaller","com.typefocus.app.blackbox") ||
        pkg.contains(Regex("(^|[.])(bank|banking|paytm|payments|wallet|gpay|tez)([.]|$)"))
}
internal data class Spot(val mode:String,val x:Int,val y:Int,val w:Int,val h:Int) {
    fun encoded()="pt,$mode,$x,$y,$w,$h"
    fun position(width:Int,height:Int):Pair<Int,Int>? {
        fun scale(v:Int,b:Int,t:Int)=when(mode){
            "E"->v
            "R"->(v.toDouble()*t/b).roundToInt()
            else->if(v*2<b)v else t-(b-v)
        }
        val px=scale(x,w,width);val py=scale(y,h,height)
        return if(px in 0 until width && py in 0 until height)px to py else null
    }
    companion object {
        fun read(s:String):Spot? {
            val a=s.split(',')
            if(a.size!=6 || a[0]!="pt" || a[1] !in setOf("E","R","A"))return null
            val (x,y,w,h)=a.drop(2).map { it.toIntOrNull() ?:return null }
            return if(w in 1..32768 && h in 1..32768 && x in 0 until w && y in 0 until h)Spot(a[1],x,y,w,h) else null
        }
    }
}
internal object BindingEdit {
    private var beforeEnabled:Set<String> = emptySet()
    private var afterEnabled:Set<String> = emptySet()
    private var undo:Map<String,String?> = emptyMap()
    private var latest:Map<String,String?> = emptyMap()
    fun undo(p:SharedPreferences):Boolean {
        if(undo.isEmpty() || latest.any { (k,v)->p.all[k]!=v })return false
        val e=p.edit();if(p.getStringSet(KeyDictionary.ENABLE,emptySet())==afterEnabled)e.putStringSet(KeyDictionary.ENABLE,beforeEnabled);undo.forEach { (k,v)->e.putString(k,v) };e.apply();undo=emptyMap();return true
    }
    fun save(p:SharedPreferences,pkg:String,prefix:String,k:Char,value:String,visible:Set<Char> = emptySet(),old:Char?=null):String? {
        val reserved=PersonalSettings.reserved(p)+p.getString(BlackBox.MARK,"K").orEmpty().toSet()
        if(k in reserved || k !in 'A'..'Z')return null
        val app=PersonalSettings.profile(p,pkg)
        val curated=app?.actions.orEmpty().filter { PersonalSettings.enabled(p,app!!,it) }.associateBy { PersonalSettings.key(p,app!!,it) }
        val base=KeyDictionary.base(pkg);val chain=Unbound.chain(pkg)
        val assigned=p.all.keys.filter { it.startsWith(base)||it.startsWith(chain)||it.startsWith("scope/$pkg/") }
        val target=prefix+k
        val steps=prefix==chain
        val changes=linkedMapOf<String,String?>()
        if(!steps)assigned.filter { it.startsWith(prefix) && it!=target && p.getString(it,"")?.substringBefore(':')==value.substringBefore(':') }.forEach { changes[it]=null }
        val rekey=changes.keys.map { it.last() }
        val conflicts=assigned.filter { it.last()==k && (it!=target || !steps && p.getString(it,"")?.substringBefore(':')!=value.substringBefore(':')) &&
            (prefix==base || steps || it.startsWith(prefix) || it.startsWith(chain)) }
        val occupied=reserved+curated.keys+(assigned-changes.keys).map { it.last() }
        val free=Unbound.free(occupied+(visible-k-listOfNotNull(old)),old) ?: Unbound.free(occupied,old)
        val move=conflicts.isNotEmpty() || k in curated
        if(move && free==null)return null
        if(move){
            for(path in conflicts){changes[path.dropLast(1)+free]=p.getString(path,null);changes[path]=null}
            if(k in curated && app!=null){
                val action=curated.getValue(k)
                changes[PersonalSettings.path(app,action,"key")]=free.toString()
                changes[PersonalSettings.path(app,action,"moved")]=free.toString()
            }
            // References follow a moved taught action, never the replacement.
            val transfers=mutableMapOf<Char,Char>()
            if(conflicts.any { !it.startsWith(chain) })transfers[k]=free!!
            for(path in assigned.filter { it.startsWith(chain) }) {
                val before=p.getString(path,"").orEmpty()
                val after=before.split(',').joinToString(","){ if((it.startsWith("tap") || it.startsWith("wait")) && it.last() in transfers)it.dropLast(1)+transfers[it.last()] else it }
                if(before!=after)changes[if(path in conflicts)path.dropLast(1)+free else path]=after
            }
        }
        // Keep macro steps bound to a control when its letter is changed.
        val moved=rekey
        if(!steps && moved.isNotEmpty())for(path in assigned.filter { it.startsWith(chain) }){
            val dest=if(path in conflicts)path.dropLast(1)+free else path
            val oldSteps=p.getString(path,"").orEmpty().split(',')
            val updated=(changes[dest] ?: p.getString(path,"").orEmpty()).split(',')
            changes[dest]=updated.mapIndexed { i,token->if((oldSteps[i].startsWith("tap") || oldSteps[i].startsWith("wait")) && oldSteps[i].last() in moved)token.dropLast(1)+k else token }.joinToString(",")
        }
        changes[target]=value
        undo=changes.mapValues { p.getString(it.key,null) };latest=changes
        val edit=p.edit()
        changes.forEach { (path,v)->edit.putString(path,v) }
        beforeEnabled=p.getStringSet(KeyDictionary.ENABLE,emptySet()).orEmpty().toSet()
        afterEnabled=beforeEnabled+pkg
        edit.putStringSet(KeyDictionary.ENABLE,afterEnabled).apply()
        return "Fn + $k saved"+when {move->"  ·  $k → $free"; k in visible && old!=k->"  ·  badge reassigned";else->""}
    }
}
