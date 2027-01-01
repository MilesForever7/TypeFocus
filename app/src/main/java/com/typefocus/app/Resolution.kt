package com.typefocus.app

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node

internal enum class Miss(val label:String,val teach:Boolean=false) {
    CHANGED("Screen changed"), INCOMPLETE("Screen still loading"), PROTECTED("Protected screen"),
    UNAVAILABLE("Not available here"), MISSING("No shortcut here",true),
    ELSEWHERE("Shortcut belongs to another screen",true), AMBIGUOUS("More than one match",true)
}

internal object Resolution {
    const val KEY="unified_resolver"
    const val BUDGET=350L
    const val HINT_MS=8000L
    fun deadline(event:Long,entry:Long)=minOf(event,entry)+BUDGET
    fun usable(now:Long,end:Long)=now<end
    fun hintAllowed(k:Char,reserved:Set<Char>,restricted:Boolean,miss:Miss)=
        !restricted && k in 'A'..'Z' && k !in reserved && miss.teach
    fun profileMiss(result:String)=when(result){
        "Not available here","No search control on this screen"->Miss.MISSING
        "Ambiguous control"->Miss.AMBIGUOUS
        "Screen scan incomplete"->Miss.INCOMPLETE
        "Protected input"->Miss.PROTECTED
        else->if(result.endsWith("changed"))Miss.CHANGED else Miss.UNAVAILABLE
    }
    fun galleryAllowed(whatsapp:Boolean,editor:Boolean,count:Int,unique:Boolean,blocked:Boolean)=
        whatsapp && !editor && count>=2 && unique && !blocked
    fun stableRefresh(drawn:Boolean,structural:Boolean,flow:Boolean,moving:Boolean)=
        drawn && !structural && flow && !moving
    fun groupScroll(same:Boolean,age:Long,count:Int,flagged:Boolean)=
        same && age in 0..1300 && count<20 && !flagged
    private val sensitiveTerms=Regex("\\b(password|passcode|otp|pin|verification|credit card|payment|cvv|security code)\\b")
    private val browserTerms=Regex("\\b(url|address bar|omnibox)\\b")
    fun address(id:String)=browserTerms.containsMatchIn(PersonalCatalog.norm(id.substringAfterLast('/')))
    fun sensitive(hint:String,id:String)=sensitiveTerms.containsMatchIn(PersonalCatalog.norm(hint+" "+id.substringAfterLast('/')))
    fun normalExit(reason:String)=reason in setOf("editor selected","interrupted","typing resumed","native editing shortcut",
        "flow selection","attachment selected","dismissed","direct selection","cancel teach","context back","new shortcut",
        "taught","existing shortcut","flow dismissed by key","row armed","mic hold","reference dismissed","app changed","engine changed","scroll mode","preference changed","flow manual interaction","diagnostic report")
    fun gridKeys(tops:List<Int>,tolerance:Int):List<Char>{
        val counts=mutableListOf<Int>()
        var start=0
        for(y in tops){
            if(counts.isEmpty() || kotlin.math.abs(y-start)>tolerance){counts.add(1);start=y}
            else counts[counts.lastIndex]++
        }
        return Unbound.gridLetters(counts)
    }
    fun trimLog(lines:String):String {
        if(lines.length<=7200)return lines
        var nodes=0
        val compact=lines.lineSequence().filter { !it.contains("ms node ") || ++nodes<=3 }.joinToString("\n")
        return if(compact.length<=7200)compact else compact.take(3200)+"\n…\n"+compact.takeLast(3000)
    }
    fun hold(start:Long,down:Long,cancelled:Boolean,at:Long,due:Long):Boolean?=
        if(cancelled || start!=down)null else at>=due
    fun hintCurrent(age:Long,app:Boolean,window:Boolean,screen:Boolean)=
        age in 0 until HINT_MS && app && window && screen
}

// In breadth-first order a child always follows its parent. Exclude the panel wrapper itself.
internal class ForegroundScope(panel:Int) {
    private val inside=hashSetOf(panel)
    fun accept(index:Int,parent:Int):Boolean {
        if(parent !in inside)return false
        inside.add(index)
        return true
    }
}

internal data class TeachMiss(val pkg:String,val window:Int,val screen:String,val key:Char,val at:Long) {
    fun matches(app:String,id:Int,sig:String,now:Long)=
        Resolution.hintCurrent(now-at,pkg==app,window==id,screen==sig)
}

/** One synchronous dispatch only. Copies never survive a return to the looper. */
@Suppress("DEPRECATION")
internal class ScreenSnapshot:AutoCloseable {
    data class Entry(val node:Node,val depth:Int,val index:Int,val parent:Int)
    val entries=ArrayList<Entry>()
    var panel:Int?=null
    var window=-1
    var pkg=""
    var complete=false
    var protected=false
    var screen=""
    var editor=false
    var rootBounds:android.graphics.Rect?=null
    fun record(n:Node,depth:Int,index:Int,parent:Int){
        entries.add(Entry(Node.obtain(n),depth,index,parent))
    }
    fun foreground(id:Int?) {
        panel=id
        if(id==null)return
        val inside=ForegroundScope(id)
        val it=entries.iterator()
        while(it.hasNext()){
            val e=it.next()
            if(!inside.accept(e.index,e.parent)){e.node.recycle();it.remove()}
        }
    }
    // Restrict a same-window native attachment sheet to verified tile subtrees.
    fun branches(roots:Set<Int>) {
        val keep=roots.toMutableSet()
        val it=entries.iterator()
        while(it.hasNext()){
            val e=it.next()
            if(e.index in keep || e.parent in keep)keep.add(e.index)
            else {e.node.recycle();it.remove()}
        }
        editor=entries.any { it.node.isEditable && it.node.isFocused }
    }
    override fun close(){entries.forEach { it.node.recycle() };entries.clear()}
}

internal class KeyRun(val entered:Long,val sent:Long,val unified:Boolean){
    val end=if(unified)Resolution.deadline(sent,entered) else Long.MAX_VALUE
    var scans=0
    var nodes=0
    var profile=false
    var snapshot:ScreenSnapshot?=null
    var expected:Node?=null
    var expectedPackage=""
    var guard:((Node)->Boolean)?=null
    fun valid(n:Node)=expected==null || n==expected && guard?.invoke(n)==true
    fun expired()=!Resolution.usable(SystemClock.uptimeMillis(),end)
    fun close(){snapshot?.close();expected?.recycle();guard=null}
}
