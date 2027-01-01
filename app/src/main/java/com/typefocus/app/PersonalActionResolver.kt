package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import java.util.ArrayDeque

/** One explicit key press, one bounded foreground scan, at most one native click.
 * No gestures, coordinate clicks, queued retries, draft reads, or screen content logging.
 */
@Suppress("DEPRECATION")
internal class PersonalActionResolver(private val service:AccessibilityService) {
    private data class Entry(val node:Node,val depth:Int,val parent:Int?)
    private data class Target(val node:Node,val bounds:Rect,val depth:Int,val id:String,val desc:String,val clazz:String,val parent:Int?)
    private data class Match(val index:Int,val evidence:Node,val bounds:Rect,val id:String,val desc:String,val text:String)
    private val density get()=service.resources.displayMetrics.density
    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    private fun edit(n:Node)=n.isEditable || n.actionList.any { it.id==Node.ACTION_SET_TEXT }
    private fun safeClick(n:Node)=n.isVisibleToUser && n.isEnabled && !n.isPassword &&
        n.actionList.any { it.id==Node.ACTION_CLICK }
    private fun id(n:Node)=n.viewIdResourceName.orEmpty()
    private fun desc(n:Node)=if(edit(n)) "" else n.contentDescription?.toString().orEmpty()
    private fun clazz(n:Node)=n.className?.toString().orEmpty()
    private fun label(n:Node)=if(!edit(n) && (clazz(n).endsWith("Button") || clazz(n).endsWith("Tab") ||
        clazz(n).endsWith("TextView") && (n.isClickable || n.parent?.let { p -> try { safeClick(p) && bounds(p).width()<=160f*density && bounds(p).height()<=120f*density } finally { p.recycle() } }==true))) n.text?.toString().orEmpty() else ""
    private fun sensitive(n:Node)=n.isPassword || (edit(n) && Resolution.sensitive(n.hintText?.toString().orEmpty(),id(n)))
    private fun locked()=service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false
    private fun root(pkg:String):Node? {
        if(locked())return null
        val r=service.rootInActiveWindow ?: return null
        val w=r.window
        val ok=try { w!=null && w.type==Window.TYPE_APPLICATION && w.isActive && w.displayId==0 && r.packageName?.toString()==pkg }
        finally { w?.recycle() }
        if(ok)return r
        r.recycle(); return null
    }
    private fun same(n:Node,r:Node)=n.windowId==r.windowId && n.packageName==r.packageName
    private fun compact(parent:Rect,child:Rect):Boolean =
        !parent.isEmpty && !child.isEmpty && parent.contains(child) &&
        parent.width()<=160f*density && parent.height()<=120f*density
    private fun stillUnder(child:Node,target:Node):Boolean {
        if(child==target)return true
        var cursor=child.parent
        repeat(3) {
            val n=cursor ?: return false
            if(n==target) { n.recycle(); return true }
            cursor=n.parent; n.recycle()
        }
        cursor?.recycle();return false
    }
    private val transportLabels = setOf("next", "next track", "next song", "skip next",
        "skip to next", "skip to next track", "previous track", "previous song", "skip previous")
    private val scopedSearch = setOf("search library","search your library","search downloads",
        "search downloaded music","search in library","search in downloads","search in playlist",
        "search this playlist","find in playlist","find in library","filter downloads","filter songs")
    private fun searchEditor(n:Node):Boolean {
        val hint = PersonalCatalog.norm(n.hintText?.toString().orEmpty())
        val resource = PersonalCatalog.norm(id(n).substringAfterLast('/'))
        return edit(n) && n.isEnabled && !sensitive(n) &&
            n.actionList.any { it.id==Node.ACTION_FOCUS } &&
            (hint=="search" || hint.startsWith("search ") || hint in scopedSearch ||
                resource.split(" ").contains("search") || SearchEvidence.embedded(n))
    }

    private fun playerBar(targets:List<Target>, clip:Rect, playback:Set<Int>, skip:Set<Int>):Int? =
        targets.indices.singleOrNull { index ->
            val t=targets[index]
            val b=t.bounds
            b.width() >= clip.width()*0.65f && b.height() in (32*density).toInt()..(104*density).toInt() &&
                b.centerY() > clip.top + clip.height()*0.55f && clip.contains(b) &&
                !PersonalCatalog.riskyControl(t.id,t.desc) && !edit(t.node) &&
                playback.any { targets[it].parent==index && b.contains(targets[it].bounds) } &&
                skip.any { targets[it].parent==index && b.contains(targets[it].bounds) }
        }

    private fun freshTarget(t:Target, root:Node):Boolean {
        val n=t.node
        return n.refresh() && same(n,root) && safeClick(n) && !sensitive(n) && bounds(n)==t.bounds &&
            id(n)==t.id && desc(n)==t.desc && clazz(n)==t.clazz && !PersonalCatalog.riskyControl(t.id,t.desc)
    }

    // The centre tab encloses a second clickable square in the captured PhonePe tree.
    // Require a scan label or ID on that branch, never dispatch by coordinates.
    private fun scanner(targets:List<Target>, matches:List<Match>, clip:Rect, r:Node,run:KeyRun?):String {
        fun center(b:Rect)=clip.contains(b) && b.bottom>=clip.bottom-clip.height()*0.12f &&
            b.top>=clip.top+clip.height()*0.75f && b.width()<=clip.width()*0.26f &&
            kotlin.math.abs(b.centerX()-clip.centerX())<=clip.width()*0.045f
        val branch=targets.indices.filter { center(targets[it].bounds) }
        val matched=matches.filter { it.index in branch }
        BlackBox.add("scanner center="+branch.size+" semantic="+matched.size)
        val index=matched.map { it.index }.distinct().filter { i ->
            matched.none { targets[it.index].parent==i }
        }.singleOrNull() ?: return "Scanner not confirmed"
        val target=targets[index]
        val evidence=matched.first { it.index==index }
        val current=root("com.phonepe.app") ?: return "App changed"
        try {
            val n=evidence.evidence
            if (current.windowId!=r.windowId || bounds(current)!=clip || !freshTarget(target,current) ||
                edit(target.node) || !n.refresh() || !same(n,current) || sensitive(n) || edit(n) ||
                !n.isEnabled || !n.isVisibleToUser || bounds(n)!=evidence.bounds || !stillUnder(n,target.node) ||
                id(n)!=evidence.id || desc(n)!=evidence.desc ||
                (if(n.childCount==0)n.text?.toString().orEmpty() else label(n))!=evidence.text ||
                PersonalCatalog.riskyControl("",target.node.text?.toString().orEmpty()) || locked()) return "Scanner changed"
            if(run?.expired()==true)return "Screen scan incomplete"
            val accepted=target.node.performAction(Node.ACTION_CLICK)
            BlackBox.add("scanner requested="+accepted)
            return if(accepted)"Action requested" else "Scanner unavailable"
        } finally { current.recycle() }
    }

    fun run(pkg:String,profile:PersonalCatalog.Profile,action:PersonalCatalog.Action,snapshot:ScreenSnapshot?=null,run:KeyRun?=null,
        preview:((Node)->Unit)?=null,onMenu:(Set<String>)->Unit):String {
        val music = profile.id=="lastwave" || profile.id=="ytmusic"
        val playAction = if(music) profile.actions.firstOrNull { it.id=="play" } else null
        val playback = mutableSetOf<Int>()
        val skip = mutableSetOf<Int>()
        val searchFields = ArrayList<Node>()
        val started=SystemClock.uptimeMillis()
        val r=root(pkg) ?: return "No active app"
        val queue=ArrayDeque<Entry>()
        val targets=ArrayList<Target>()
        val matches=ArrayList<Match>()
        val hasActionChild=hashSetOf<Int>()
        var visited=0
        var chat=false
        var homeList=false
        val editors=ArrayList<Rect>()
        val before=hashSetOf<String>()
        val diagnostic=ArrayList<String>()
        val debug=service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE!=0
        val deadline=minOf(SystemClock.uptimeMillis()+300L,run?.end ?: Long.MAX_VALUE)
        val owners=HashMap<Int,Int?>()
        var cursor=0
        try {
            if(snapshot==null)queue.add(Entry(Node.obtain(r),0,null))
            else {
                if(snapshot.protected)return "Protected input"
                if(!snapshot.complete)return "Screen scan incomplete"
                if(snapshot.window!=r.windowId || snapshot.pkg!=pkg || snapshot.rootBounds!=bounds(r))return "Screen changed"
            }
            val clip=bounds(r)
            while(queue.isNotEmpty() || snapshot!=null && cursor<snapshot.entries.size) {
                if(visited>=700 || SystemClock.uptimeMillis()>=deadline)return "Screen scan incomplete"
                val item=snapshot?.entries?.get(cursor++)
                val (n,depth,parent)=if(item==null)queue.removeFirst() else
                    Entry(Node.obtain(item.node),item.depth,owners[item.parent])
                try {
                    visited++
                    if(!same(n,r) || !n.isVisibleToUser)continue
                    if(sensitive(n))return "Protected input"
                    val b=bounds(n)
                    val visible=!b.isEmpty && Rect.intersects(clip,b)
                    val nodeId=id(n); val description=desc(n); val kind=clazz(n)
                    if(visible && profile.id=="whatsapp" && action.id=="back"){
                        when(nodeId.substringAfterLast('/')){
                            "contact_row_container","contact_row","conversations_row"->homeList=true
                            "entry","conversation_contact","input_attach_button","voice_note_btn","conversation_panel"->chat=true
                        }
                    }
                    if(visible && edit(n) && !SmartSendPolicy.searchOrSensitive(n.hintText?.toString().orEmpty(),nodeId))editors.add(Rect(b))
                    val clickable=visible && safeClick(n)
                    var targetIndex=parent
                    if(clickable) {
                        parent?.let { hasActionChild.add(it) }
                        targetIndex=targets.size
                        targets.add(Target(Node.obtain(n),b,depth,nodeId,description,kind,parent))
                    }
                    if(item!=null)owners[item.index]=targetIndex
                    // Read only bounded, non-editor control labels; generic Compose nodes can
                    // expose semantics as text rather than native Button/TextView classes.
                    val text=if(!edit(n) && n.childCount==0)
                        n.text?.toString()?.takeIf { it.length<=80 }.orEmpty() else label(n)
                    if (visible && action.id=="search" && searchEditor(n))
                        searchFields.add(Node.obtain(n))
                    if (music && visible && targetIndex!=null && !edit(n) && n.isEnabled) {
                        val owner = targets[targetIndex]
                        if (clickable || compact(owner.bounds,b)) {
                            if (playAction!=null && PersonalCatalog.matches(playAction,nodeId,description,text))
                                playback.add(targetIndex)
                            if (PersonalCatalog.norm(description) in transportLabels ||
                                PersonalCatalog.norm(text) in transportLabels ||
                                PersonalCatalog.norm(nodeId.substringAfterLast('/')) in setOf("next button","player next","skip next"))
                                skip.add(targetIndex)
                        }
                    }
                    if(clickable && PersonalFlowPolicy.supports(PersonalFlowPolicy.continuation(action.id,profile.id))) {
                        before.add(PersonalFlowPolicy.controlKey(r.windowId,nodeId,kind,b.left,b.top,b.right,b.bottom))
                    }
                    if(debug && visible && diagnostic.size<24 && (clickable || nodeId.isNotBlank()) && !edit(n)) {
                        diagnostic.add("class="+SmartSendObserver.safeClass(n)+" id="+SmartSendObserver.safeId(n)+
                            " click="+clickable+" desc="+description.isNotBlank()+" label="+text.isNotBlank()+
                            " matched="+PersonalCatalog.matches(action,nodeId,description,text)+" bounds="+b.flattenToString())
                    }
                    if(visible && n.isEnabled && PersonalCatalog.matches(action,nodeId,description,text)) {
                        if(clickable && targetIndex!=null)matches.add(Match(targetIndex,Node.obtain(n),b,nodeId,description,text))
                        else if((profile.id!="phonepe" || action.id=="scan") && targetIndex!=null) {
                            val t=targets[targetIndex]
                            if(depth-t.depth<=3 && (compact(t.bounds,b) ||
                                action.id=="search" && t.bounds.contains(b) && t.bounds.height()<=100f*density && t.bounds.width()<=clip.width()) &&
                                !PersonalCatalog.riskyControl(t.id,t.desc))
                                matches.add(Match(targetIndex,Node.obtain(n),b,nodeId,description,text))
                        }
                    }
                    if(snapshot==null)for(i in 0 until n.childCount) {
                        if(visited+queue.size>=700 || SystemClock.uptimeMillis()>=deadline)return "Screen scan incomplete"
                        n.getChild(i)?.let { queue.add(Entry(it,depth+1,targetIndex)) }
                    }
                } finally { n.recycle() }
            }
            if(run?.expired()==true)return "Screen scan incomplete"
            if (action.id=="scan" && preview!=null)return "Special"
            if (action.id=="scan") return if(pkg=="com.phonepe.app" && profile.id=="phonepe")
                scanner(targets,matches,clip,r,run) else "Scanner unavailable"
            if(action.editor && editors.isEmpty())return "Open a composer first"
            if (searchFields.size==1) {
                val field=searchFields.first()
                if(preview!=null){preview(field);return "Preview"}
                if(run?.valid(field)==false)return "Search changed"
                val current=root(pkg) ?: return "App changed"
                try {
                    if (current.windowId!=r.windowId || !field.refresh() || !same(field,current) ||
                        !field.isVisibleToUser || !searchEditor(field) || locked()) return "Search changed"
                    if(run?.expired()==true)return "Screen scan incomplete"
                    val ok=field.isFocused || field.performAction(Node.ACTION_FOCUS)
                    BlackBox.add("search editor accepted=$ok")
                    return if(ok) "Action requested" else "Search field unavailable"
                } finally { current.recycle() }
            }
            val bar = if(music) playerBar(targets,clip,playback,skip) else null
            if(music && preview==null) BlackBox.add("music playback="+playback.size+" transport="+skip.size+
                " miniPlayer="+(bar!=null)+" searchFields="+searchFields.size)
            if (action.id=="now" && bar!=null && matches.isEmpty()) {
                val current=root(pkg) ?: return "App changed"
                try {
                    val t=targets[bar]
                    if(preview!=null){preview(t.node);return "Preview"}
                    if(run?.valid(t.node)==false)return "Player changed"
                    val play=playback.singleOrNull { targets[it].parent==bar } ?: return "Ambiguous player"
                    val next=skip.firstOrNull { targets[it].parent==bar && it!=play } ?: return "Player unavailable"
                    if(current.windowId!=r.windowId || !freshTarget(t,current) ||
                        !freshTarget(targets[play],current) || !freshTarget(targets[next],current) ||
                        !stillUnder(targets[play].node,t.node) || !stillUnder(targets[next].node,t.node) ||
                        locked())return "Player changed"
                    if(run?.expired()==true)return "Screen scan incomplete"
                    val ok=t.node.performAction(Node.ACTION_CLICK)
                    BlackBox.add("mini player accepted=$ok")
                    return if(ok)"Action requested" else "Player rejected action"
                } finally { current.recycle() }
            }
            val rawUsable=matches.filter { m ->
                val t=targets[m.index]
                val native=m.evidence==t.node
                val closeToEditor=action.id=="search" || !action.editor || editors.any { editor ->
                    val near=Rect(editor).apply { inset(-(120f*density).toInt(),-(100f*density).toInt()) }
                    Rect.intersects(near,t.bounds)
                }
                val evidencedSearchWrapper=action.id=="search" && !native && t.node.isClickable && t.bounds.contains(m.bounds) &&
                    t.bounds.height()<=100f*density && !PersonalCatalog.riskyControl(t.id,t.desc) &&
                    targets.none { child->child.parent==m.index && Rect.intersects(child.bounds,m.bounds) } &&
                    targets.filter { it.parent==m.index }.none { child->PersonalCatalog.riskyControl(child.id,child.desc) }
                closeToEditor && (native || m.index !in hasActionChild || evidencedSearchWrapper)
            }
            val usable=if(action.id in setOf("search","attach"))rawUsable.filter { match->
                // If both the wrapper and nested native control advertise the same
                // search action, prefer the inner control. Separate controls stay ambiguous.
                rawUsable.none { child->child.index!=match.index && child.evidence==targets[child.index].node &&
                    targets[match.index].bounds.contains(targets[child.index].bounds) &&
                    stillUnder(targets[child.index].node,targets[match.index].node) }
            } else rawUsable
            if(preview==null)BlackBox.add("visited=$visited targets="+targets.size+" matches="+matches.size+" usable="+usable.map { it.index }.distinct().size)
            val preferred = when {
                !music -> emptyList()
                action.id=="play" && bar!=null -> usable.filter { targets[it.index].parent==bar }
                action.id=="play" -> usable.filter {
                    val name=PersonalCatalog.norm(it.id.substringAfterLast('/'))
                    name in setOf("player play pause","play pause button","player play button") ||
                        PersonalCatalog.norm(it.desc) in setOf("pause","pause music","pause playback")
                }
                action.id=="search" -> usable.filter {
                    PersonalCatalog.norm(it.desc) in scopedSearch || PersonalCatalog.norm(it.text) in scopedSearch
                }
                else -> emptyList()
            }
            val index=PersonalCatalog.unique(preferred.map { it.index }) ?: PersonalCatalog.unique(usable.map { it.index }) ?: run {
                if(preview!=null || run?.expected!=null)return "Control changed"
                if (music) {
                    usable.distinctBy { it.index }.take(4).forEach {
                        val t=targets[it.index]
                        BlackBox.add("music candidate "+SmartSendObserver.safeId(t.node)+" "+t.bounds.toShortString()+
                            " parent="+t.parent+" playerChild="+(bar!=null && t.parent==bar))
                    }
                    if (action.id=="play") {
                        val choices=usable.distinctBy { it.index }.map { targets[it.index] }
                        if (choices.size in 2..3 && choices.all { t ->
                            !edit(t.node) && t.node.isClickable && clip.contains(t.bounds) &&
                                PersonalCatalog.matches(action,t.id,t.desc,t.node.text?.toString().orEmpty()) &&
                                choices.none { other -> other !== t && Rect.intersects(t.bounds,other.bounds) }
                        }) {
                            val controls=choices.map { t ->
                                val b=t.bounds
                                PersonalFlowPolicy.controlKey(r.windowId,t.id,t.clazz,b.left,b.top,b.right,b.bottom)
                            }.toSet()
                            if (controls.size==choices.size) {
                                if(run?.expired()==true)return "Screen scan incomplete"
                                onMenu(controls)
                                return "Choose a playback control"
                            }
                        }
                    }
                    if (usable.isEmpty() && action.id=="search") return "No search control on this screen"
                }
                Log.i("TypeFocusPersonal","DISCOVERY "+profile.id+" "+action.id+" visited="+visited+
                    " native="+targets.size+" matches="+matches.size+" eligible="+usable.size)
                if(service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE!=0)
                    diagnostic.forEach { Log.i("TypeFocusPersonal","NODE "+it) }
                if(action.id=="back" && profile.id=="whatsapp" && matches.isEmpty() &&
                    chat && !homeList){
                    val current=root(pkg) ?:return "No active app"
                    try {
                        if(run?.expired()==true)return "Screen scan incomplete"
                        if(same(r,current) && service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)){
                            BlackBox.add("native Back requested")
                            return "Action requested"
                        }
                    }finally{current.recycle()}
                }
                if(action.id=="back")BlackBox.add("Back blocked chat=$chat list=$homeList matches="+matches.size)
                return if(usable.isEmpty()) "Not available here" else "Ambiguous control"
            }
            val t=targets[index]
            if(preview!=null){preview(t.node);return "Preview"}
            if(run?.valid(t.node)==false)return "Control changed"
            val chosen=usable.firstOrNull { it.index==index && it.evidence==t.node } ?: usable.first { it.index==index }
            val current=root(pkg) ?: return "App changed"
            try {
                val n=t.node; val evidence=chosen.evidence
                if (music && action.id=="play" && bar!=null && t.parent==bar &&
                    (!freshTarget(targets[bar],current) || !stillUnder(n,targets[bar].node))) return "Player changed"
                if(current.windowId!=r.windowId || !n.refresh() || !evidence.refresh() ||
                    !same(n,current) || !same(evidence,current) || !safeClick(n) ||
                    !evidence.isVisibleToUser || !evidence.isEnabled || sensitive(n) || sensitive(evidence) ||
                    bounds(n)!=t.bounds || id(n)!=t.id || desc(n)!=t.desc || clazz(n)!=t.clazz ||
                    bounds(evidence)!=chosen.bounds || id(evidence)!=chosen.id || desc(evidence)!=chosen.desc ||
                    (if(!edit(evidence) && evidence.childCount==0) evidence.text?.toString()?.takeIf { it.length<=80 }.orEmpty() else label(evidence))!=chosen.text || !PersonalCatalog.matches(action,chosen.id,chosen.desc,chosen.text) ||
                    !stillUnder(evidence,n) || locked())return "Control changed"
                if(run?.expired()==true)return "Screen scan incomplete"
                val accepted=if(action.id=="search" && edit(n) && n.actionList.any { it.id==Node.ACTION_FOCUS })
                    n.performAction(Node.ACTION_FOCUS) else n.performAction(Node.ACTION_CLICK)
                Log.i("TypeFocusPerf","personal "+profile.id+" "+action.id+" dispatch_ms="+(SystemClock.uptimeMillis()-started)+" accepted="+accepted)
                BlackBox.add("native request accepted=$accepted")
                if(accepted && PersonalFlowPolicy.supports(PersonalFlowPolicy.continuation(action.id,profile.id)) && profile.id!="phonepe" &&
                    (action.id!="inbox" || profile.id in setOf("whatsapp","openbubbles","instagram","reddit")))onMenu(before.toSet())
                return if(accepted)"Action requested" else "App rejected action"
            } finally { current.recycle() }
        } catch(e:RuntimeException) {
            Log.i("TypeFocusPersonal","Resolver error "+e.javaClass.simpleName)
            return "Action unavailable"
        } finally {
            if(snapshot==null && run!=null){run.scans++;run.nodes+=visited}
            Log.i("TypeFocusPerf","personal scan nodes="+visited+" total_ms="+(SystemClock.uptimeMillis()-started))
            searchFields.forEach { it.recycle() }
            queue.forEach { it.node.recycle() }
            targets.forEach { it.node.recycle() }
            matches.forEach { it.evidence.recycle() }
            r.recycle()
        }
    }
}
