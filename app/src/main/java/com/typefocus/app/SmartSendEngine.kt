package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import android.view.inputmethod.EditorInfo
import java.util.ArrayDeque
import kotlin.math.max

/** One synchronous key-down transaction. No gestures, synthetic Enter, or second send. */
@Suppress("DEPRECATION")
internal class SmartSendEngine(private val service:AccessibilityService,private val report:(String,String,Boolean)->Unit) {
    private val observer=SmartSendObserver(service)
    private val density get()=service.resources.displayMetrics.density
    private fun action(n:Node,id:Int)=n.actionList.any { it.id==id }
    private fun editor(n:Node)=n.isEditable || action(n,Node.ACTION_SET_TEXT)
    private fun same(n:Node,r:Node)=n.windowId==r.windowId && n.packageName==r.packageName
    private fun surface(type:Int)=when(type) {
        Window.TYPE_APPLICATION -> SendSurface.APPLICATION
        Window.TYPE_SYSTEM -> SendSurface.SYSTEM
        Window.TYPE_INPUT_METHOD -> SendSurface.INPUT_METHOD
        else -> SendSurface.OTHER
    }
    private fun windowSurface(r:Node):SendSurface {
        val w=r.window ?: return SendSurface.OTHER
        return try { if(w.isFocused) surface(w.type) else SendSurface.OTHER } finally { w.recycle() }
    }
    /** Route to the keyboard-focused surface, never to another app behind a visible overlay. */
    private fun root():Node? {
        val active=service.rootInActiveWindow
        if(active!=null) {
            val w=active.window
            val route=try {
                SmartSendPolicy.windowRoute(w?.let { surface(it.type) } ?: SendSurface.OTHER,w?.isFocused==true)
            } finally { w?.recycle() }
            if(route==SendWindowRoute.ACTIVE) return active
            active.recycle()
            if(route!=SendWindowRoute.FOCUSED) return null
        }
        // No active root, or the keyboard itself was touched. Require exactly one
        // input-focused window, not merely an active or accessibility-focused window.
        val all=service.windows
        try {
            val focused=all.filter { it.isFocused }
            if(focused.size!=1) return null
            val w=focused.single()
            if(SmartSendPolicy.windowRoute(surface(w.type),true)!=SendWindowRoute.ACTIVE) return null
            val r=w.root ?: return null
            if(r.windowId==w.id) return r
            r.recycle()
            return null
        } finally { all.forEach { it.recycle() } }
    }
    private fun sensitive(type:Int):Boolean {
        val cls=type and InputType.TYPE_MASK_CLASS
        val variation=type and InputType.TYPE_MASK_VARIATION
        return (cls==InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls==InputType.TYPE_CLASS_NUMBER && variation==InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }
    private fun multiline(type:Int)=type and InputType.TYPE_MASK_CLASS==InputType.TYPE_CLASS_TEXT &&
        type and InputType.TYPE_TEXT_FLAG_MULTI_LINE!=0
    private fun label(n:Node):String {
        val d=n.contentDescription?.toString().orEmpty()
        return if(d.isNotBlank()) d else n.text?.toString().orEmpty()
    }
    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    private fun box(b:Rect)=SendBox(b.left,b.top,b.right,b.bottom)
    private fun near(b:Rect,field:Rect):Boolean {
        if(b.isEmpty || field.isEmpty) return false
        val dx=max(0,max(b.left-field.right,field.left-b.right))
        val dy=max(0,max(b.top-field.bottom,field.top-b.bottom))
        return dx<=120*density && dy<=64*density
    }
    private fun compact(b:Rect)=!b.isEmpty && b.width()<=144*density && b.height()<=112*density
    private fun history(n:Node):Boolean {
        val c=n.className?.toString().orEmpty()
        return n.isScrollable || c.endsWith("ListView") || c.endsWith("RecyclerView") || c.endsWith("ScrollView")
    }
    private var stagedScan=false
    private fun explicitMedia(n:Node)=stagedScan && n.packageName?.toString()==RefinedPolicy.OB &&
        RefinedPolicy.attachmentSend(label(n)) && !SmartSendPolicy.conflictingControl("",n.viewIdResourceName.orEmpty())
    private fun unsafe(n:Node)=!explicitMedia(n) && SmartSendPolicy.conflictingControl(label(n),n.viewIdResourceName.orEmpty())
    private fun signal(n:Node,field:Rect):Boolean =
        n.isVisibleToUser && !editor(n) && !history(n) && !unsafe(n) &&
            compact(bounds(n)) && near(bounds(n),field) &&
            (explicitMedia(n) || SmartSendPolicy.sendControl(label(n),n.viewIdResourceName.orEmpty()))
    private fun clickable(n:Node,field:Rect):Boolean {
        if(!n.isVisibleToUser || !n.isClickable || !action(n,Node.ACTION_CLICK) || editor(n) || history(n) || unsafe(n)) return false
        val b=bounds(n)
        val l=label(n)
        return compact(b) && near(b,field) && (l.isBlank() || explicitMedia(n) || SmartSendPolicy.sendControl(l,n.viewIdResourceName.orEmpty()))
    }
    private fun compatible(a:Node,b:Node)=SmartSendPolicy.sameControl(box(bounds(a)),box(bounds(b)))
    private fun rejection(f:Node,r:Node):List<String> = buildList {
        if(!same(f,r)) add("different_window")
        if(!f.isFocused) add("not_focused")
        if(!f.isVisibleToUser) add("not_visible")
        if(!f.isEnabled) add("disabled_editor")
        if(!editor(f)) add("not_editable")
        if(f.isPassword || sensitive(f.inputType)) add("protected_input_type")
    }
    private fun current(r:Node,f:Node):Boolean {
        val now=root() ?: return false
        try {
            if(!same(now,r)) return false
            val focus=now.findFocus(Node.FOCUS_INPUT) ?: return false
            return try {
                focus==f && rejection(focus,now).isEmpty() &&
                    !SmartSendPolicy.searchOrSensitive(focus.hintText?.toString().orEmpty(),focus.viewIdResourceName.orEmpty())
            } finally { focus.recycle() }
        } finally { now.recycle() }
    }
    private fun nonempty(f:Node)=!f.isShowingHintText && !f.text.isNullOrBlank()

    private data class Entry(val node:Node,val parent:Int,val depth:Int)
    private data class Hit(val node:Node,val witness:Node,val relation:String)
    private data class Scan(val hits:List<Hit>,val complete:Boolean,val rootReached:Boolean,val signals:Int,val unresolved:Int,val limit:String,val stats:String) {
        fun close() { hits.forEach { it.node.recycle(); it.witness.recycle() } }
    }

    /** Check only a compact ancestor/descendant chain; never jump between siblings. */
    private fun linked(entries:List<Entry>,child:Int,ancestor:Int):Boolean {
        var cursor=child
        repeat(3) {
            cursor=entries[cursor].parent
            if(cursor<0) return false
            val n=entries[cursor].node
            if(editor(n) || history(n) || unsafe(n)) return false
            if(cursor==ancestor) return true
        }
        return false
    }

    /**
     * Start at the focused editor, then expand through its ancestors' sibling branches.
     * Scan every relevant branch at a level before deciding; prune history and distant
     * branches. A label and its action may be up to three levels apart in either direction.
     * Stop at the nearest level with exact send evidence, including unresolved evidence.
     */
    private fun scan(r:Node,f:Node,field:Rect,deadline:Long,maxLevels:Int,sharedSurface:Boolean):Scan {
        val started=SystemClock.uptimeMillis()
        val owned=ArrayList<Node>()
        val entries=ArrayList<Entry>()
        val active=ArrayList<Int>()
        val signals=ArrayList<Int>()
        val hits=ArrayList<Hit>()
        val queue=ArrayDeque<Int>()
        var visited=0
        var levels=0
        var unresolved=0
        var limit="none"
        var rootReached=false
        fun budget():Boolean {
            if(SystemClock.uptimeMillis()>=deadline) { limit="time"; return false }
            if(owned.size>=650) { limit="nodes"; return false }
            return true
        }
        fun add(n:Node,parent:Int,depth:Int) {
            owned.add(n); entries.add(Entry(n,parent,depth)); queue.add(entries.lastIndex)
        }
        fun result():Scan = Scan(hits,limit=="none",rootReached,signals.size,unresolved,limit,
            "visited="+visited+" owned="+owned.size+" levels="+levels+" rootReached="+rootReached+
                " complete="+(limit=="none")+" limit="+limit+" signals="+signals.size+
                " unresolved="+unresolved+" hits="+hits.size+" ms="+(SystemClock.uptimeMillis()-started))
        try {
            var branch=Node.obtain(f); owned.add(branch)
            while(levels<maxLevels && budget()) {
                if(branch==r) { rootReached=true; break }
                val parent=branch.parent
                if(parent==null) { limit="hierarchy"; break }
                owned.add(parent)
                if(!same(parent,r) || !parent.isVisibleToUser || parent==branch) { limit="hierarchy"; break }
                // Shared system surfaces may host several unrelated composers. Never
                // expand through a scrollable collection to reach another notification.
                if(sharedSurface && history(parent)) { limit="surface_boundary"; break }
                levels++
                var foundBranch=false
                for(i in 0 until parent.childCount) {
                    if(!budget()) break
                    val child=parent.getChild(i) ?: continue
                    if(child==branch) { foundBranch=true; child.recycle(); continue }
                    add(child,-1,0)
                }
                if(limit!="none") break
                if(!foundBranch) { limit="hierarchy"; break }
                while(queue.isNotEmpty() && budget()) {
                    val index=queue.removeFirst()
                    val entry=entries[index]
                    val n=entry.node
                    visited++
                    if(!same(n,r) || !n.isVisibleToUser) continue
                    val b=bounds(n)
                    if(!b.isEmpty && !near(b,field)) continue
                    if(editor(n)) {
                        if(sharedSurface) { limit="competing_editor"; break }
                        continue
                    }
                    if(history(n)) continue
                    active.add(index)
                    if(signal(n,field)) signals.add(index)
                    for(i in 0 until n.childCount) {
                        if(!budget()) break
                        val child=n.getChild(i) ?: continue
                        add(child,index,entry.depth+1)
                    }
                    if(limit!="none") break
                }
                if(limit!="none") break
                branch=parent
                if(branch==r) rootReached=true
                if(signals.isNotEmpty()) break
                if(rootReached) break
            }
            if(limit=="none" && signals.isNotEmpty()) {
                for(s in signals) {
                    if(!budget()) break
                    val witness=entries[s].node
                    val possible=ArrayList<Pair<Int,String>>()
                    if(clickable(witness,field)) {
                        possible.add(s to "direct")
                    } else {
                        for(a in active) {
                            if(!budget()) break
                            if(a==s) continue
                            val relation=when {
                                linked(entries,s,a) -> "ancestor"
                                linked(entries,a,s) -> "descendant"
                                else -> continue
                            }
                            val n=entries[a].node
                            if(clickable(n,field) && compatible(n,witness) && possible.none { entries[it.first].node==n })
                                possible.add(a to relation)
                        }
                    }
                    if(limit!="none") break
                    if(possible.size!=1) { unresolved++; continue }
                    val (a,relation)=possible.single()
                    val n=entries[a].node
                    if(hits.none { it.node==n }) hits.add(Hit(Node.obtain(n),Node.obtain(witness),relation))
                }
            }
            return result()
        } catch(e:RuntimeException) {
            hits.forEach { it.node.recycle(); it.witness.recycle() }
            throw e
        } finally { owned.forEach { it.recycle() } }
    }

    /** Recheck the actual parent chain after refreshing both nodes, not old node indexes. */
    private fun liveChain(child:Node,ancestor:Node,r:Node,deadline:Long):Boolean {
        var n=Node.obtain(child)
        try {
            repeat(3) {
                if(SystemClock.uptimeMillis()>=deadline) return false
                val parent=n.parent ?: return false
                n.recycle(); n=parent
                if(!same(n,r) || !n.isVisibleToUser || editor(n) || history(n) || unsafe(n)) return false
                if(n==ancestor) return true
            }
            return false
        } finally { n.recycle() }
    }
    private fun liveHit(hit:Hit,r:Node,field:Rect,deadline:Long):Boolean {
        val n=hit.node; val w=hit.witness
        if(!n.refresh() || !w.refresh() || !same(n,r) || !same(w,r) || !n.isEnabled || !w.isEnabled ||
            !clickable(n,field) || !signal(w,field) || !compatible(n,w)) return false
        return when(hit.relation) {
            "direct" -> n==w
            "ancestor" -> liveChain(w,n,r,deadline)
            "descendant" -> liveChain(n,w,r,deadline)
            else -> false
        }
    }

    /** Explicit Send only. Require a staged attachment and a uniquely named live Send.
     * Never use the arrow colour, keyboard Enter or a coordinate as evidence. */
    private fun stagedSend(r:Node):String? {
        if(r.packageName?.toString()!=RefinedPolicy.OB)return null
        val deadline=SystemClock.uptimeMillis()+250
        val owned=arrayListOf<Node>()
        val editors=mutableListOf<Node>()
        val markers=mutableListOf<Node>()
        val screen=bounds(r)
        var blocked=false
        var i=0
        fun marker(n:Node)=RefinedPolicy.pendingMedia(n.viewIdResourceName.orEmpty(),label(n)) ||
            n.isClickable && RefinedPolicy.attachmentSend(label(n))
        fun hint(n:Node)=n.hintText?.toString()?.takeIf { it.isNotBlank() }
            ?: if(n.isShowingHintText)n.text?.toString().orEmpty() else n.contentDescription?.toString().orEmpty()
        val focused=r.findFocus(Node.FOCUS_INPUT)
        try {
            if(focused!=null && (focused.isPassword || sensitive(focused.inputType) ||
                editor(focused) && nonempty(focused)))return null
        } finally {focused?.recycle()}
        if(Build.VERSION.SDK_INT>=33) {
            val ime=(service.inputMethod as? SmartInputMethod)?.currentInputEditorInfo
            if(ime!=null && ime.packageName==RefinedPolicy.OB &&
                (sensitive(ime.inputType) || ime.imeOptions and EditorInfo.IME_MASK_ACTION==EditorInfo.IME_ACTION_SEARCH))return null
        }
        BlackBox.begin(RefinedPolicy.OB,"attachment send")
        owned.add(Node.obtain(r))
        stagedScan=true
        try {
            while(i<owned.size && SystemClock.uptimeMillis()<deadline) {
                val n=owned[i++]
                if(!n.isVisibleToUser || !same(n,r))continue
                if(n.isPassword || editor(n) && sensitive(n.inputType))return null
                if(editor(n)) {
                    val hint=hint(n)
                    val id=n.viewIdResourceName.orEmpty()
                    if(SmartSendPolicy.searchOrSensitive(hint,id))return null
                    if(n.isEnabled)editors.add(n)
                    else if(n.isFocused)blocked=true
                } else if(marker(n))markers.add(n)
                if(history(n) && i>1 && bounds(n).height()>screen.height()*.34f)continue
                for(j in 0 until n.childCount) {
                    if(owned.size>=420)return null
                    n.getChild(j)?.let { owned.add(it) }
                }
            }
            BlackBox.add("editors="+editors.size+" markers="+markers.size+" complete="+(i==owned.size))
            if(i!=owned.size || blocked)return null
            val f=editors.singleOrNull() ?:return null
            val field=bounds(f)
            if(field.isEmpty || field.centerY()<screen.centerY())return null
            if(f.isFocused && nonempty(f))return null
            val mark=markers.firstOrNull {
                val b=bounds(it)
                !b.isEmpty && b.bottom>=field.top-240*density && b.top<field.bottom &&
                    b.centerY()>=screen.top+screen.height()*.36f && screen.contains(b)
            }
            BlackBox.add("focused="+f.isFocused+" marker="+(mark!=null))
            if(mark==null)return null
            val composer=RefinedPolicy.bubbleComposer(hint(f),f.viewIdResourceName.orEmpty())
            if(!composer && (nonempty(f) || field.centerY()<screen.top+screen.height()*.66f || field.width()<screen.width()*.3f))return null
            val initialHint=hint(f)
            val original=bounds(mark)
            val found=scan(r,f,field,deadline,10,false)
            try {
                BlackBox.add("send hits="+found.hits.size+" signals="+found.signals+" unresolved="+found.unresolved+" scan="+found.limit)
                if(!RefinedPolicy.staged(RefinedPolicy.OB,true,editors.size,found.hits.size,true,found.complete,found.unresolved!=0))
                    return "SEND BLOCKED: attachment target unclear"
                val hit=found.hits.single()
                val before=bounds(hit.node)
                val now=root() ?:return "SEND BLOCKED: window changed"
                try {
                    if(!same(now,r) || windowSurface(now)!=SendSurface.APPLICATION || !f.refresh() || !same(f,now) ||
                        !editor(f) || !f.isVisibleToUser || !f.isEnabled || f.isPassword || sensitive(f.inputType) ||
                        hint(f)!=initialHint || !composer && nonempty(f) ||
                        SmartSendPolicy.searchOrSensitive(hint(f),f.viewIdResourceName.orEmpty()) ||
                        bounds(f)!=field || !mark.refresh() || !same(mark,now) || !mark.isVisibleToUser ||
                        bounds(mark)!=original || !marker(mark) || !liveHit(hit,now,field,deadline) || bounds(hit.node)!=before ||
                        SystemClock.uptimeMillis()>=deadline || service.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false)
                        return "SEND BLOCKED: attachment changed"
                    if(!mediaReady(r))return "SEND BLOCKED: previous request pending"
                    val ok=hit.node.performAction(Node.ACTION_CLICK)
                    if(ok)watchMedia(hit.node,mark,RefinedPolicy.OB)
                    BlackBox.add("attachment request=$ok")
                    return if(ok)"SEND REQUESTED: attachment" else "SEND BLOCKED: control rejected"
                } finally { now.recycle() }
            } finally { found.close() }
        } finally { stagedScan=false;owned.forEach { it.recycle() } }
    }

    private var lastMediaAt=-5000L
    private var lastMediaWindow=-1
    private fun caption(n:Node):Boolean {
        val id=PersonalCatalog.norm(n.viewIdResourceName.orEmpty().substringAfterLast('/'))
        val hint=PersonalCatalog.norm(n.hintText?.toString().orEmpty())
        return editor(n) && ("caption" in id.split(" ") || hint.startsWith("add a caption") || hint=="caption")
    }
    private fun mediaMarker(n:Node):Boolean {
        if(editor(n))return caption(n)
        val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
        return id in setOf("media_preview","photo_preview","video_preview","document_preview","attachment_preview","preview_media","media_caption","media_picker_send") ||
            RefinedPolicy.pendingMedia(id,n.contentDescription?.toString().orEmpty())
    }
    private fun sendButton(n:Node,screen:Rect):Boolean {
        if(!n.isVisibleToUser || !n.isEnabled || !n.isClickable || !action(n,Node.ACTION_CLICK) || editor(n) || n.isPassword)return false
        val b=bounds(n)
        if(!compact(b) || !screen.contains(b) || b.centerY()<screen.centerY())return false
        val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
        val l=PersonalCatalog.norm(label(n))
        return (n.packageName?.toString()=="com.whatsapp" && id=="send_media_btn") || RefinedPolicy.attachmentSend(l) || l in setOf("send","send message","send document","send documents") ||
            l.isBlank() && id in setOf("send","send_button","send_media","media_send","send_media_button","send_media_btn")
    }
    private fun watchMedia(button:Node,marker:Node,pkg:String){
        val session=BlackBox.session()
        val a=Node.obtain(button);val b=Node.obtain(marker)
        val handler=android.os.Handler(service.mainLooper)
        fun check(left:Int){
            var again=false
            try {
                if(session!=BlackBox.session())return
                val r=root()
                try {
                    if(r==null || r.packageName?.toString()!=pkg)BlackBox.add("preview left app • unverified")
                    else if(!b.refresh() || !b.isVisibleToUser || !mediaMarker(b))BlackBox.add("preview dismissed")
                    else if(!a.refresh() || !a.isVisibleToUser || !a.isEnabled)BlackBox.add("send control changed • unverified")
                    else if(left>0){again=true;handler.postDelayed({check(left-1)},300)}
                    else BlackBox.flag("preview unchanged after request")
                } finally { r?.recycle() }
            } catch(_:RuntimeException){BlackBox.add("preview check unavailable")}
            finally { if(!again){a.recycle();b.recycle()} }
        }
        handler.postDelayed({check(3)},160)
    }
    /** Exact WhatsApp gallery controls from the Inspector/Black Box evidence.
     * The accessibility provider may omit the caption editor, but the foreground
     * gallery spinner, a visible media grid and the unique enabled send button
     * together establish the intended surface. Never use a guessed coordinate. */
    private fun gallerySend(r:Node):String? {
        if(r.packageName?.toString()!="com.whatsapp" || Unbound.lockedApp("com.whatsapp"))return null
        val deadline=SystemClock.uptimeMillis()+250
        val spinners=r.findAccessibilityNodeInfosByViewId("com.whatsapp:id/gallery_spinner")
        try {
            val spinner=spinners.singleOrNull { it.isVisibleToUser && it.isEnabled && same(it,r) } ?:return null
            val buttons=r.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send_media_btn")
            val tiles=r.findAccessibilityNodeInfosByViewId("com.whatsapp:id/media_item_view")
            try {
                val screen=bounds(r)
                val button=buttons.singleOrNull { same(it,r) && sendButton(it,screen) }
                    ?:return "SEND BLOCKED: no verified gallery send"
                val rect=bounds(button);val header=bounds(spinner)
                if(header.bottom>=rect.top || tiles.count { same(it,r) && it.isVisibleToUser &&
                        bounds(it).let { b->b.top>=header.bottom && b.top<rect.top && Rect.intersects(screen,b) } }<2)
                    return "SEND BLOCKED: gallery not confirmed"
                val focus=r.findFocus(Node.FOCUS_INPUT)
                try {
                    if(focus!=null && (focus.isPassword || sensitive(focus.inputType) ||
                        SmartSendPolicy.searchOrSensitive(focus.hintText?.toString().orEmpty(),focus.viewIdResourceName.orEmpty())))
                        return "SEND BLOCKED: protected gallery field"
                }finally{focus?.recycle()}
                val fresh=root() ?:return "SEND BLOCKED: gallery changed"
                try{
                    if(!same(r,fresh) || windowSurface(fresh)!=SendSurface.APPLICATION ||
                        !button.refresh() || !same(button,fresh) || bounds(button)!=rect || !sendButton(button,screen) ||
                        !spinner.refresh() || !same(spinner,fresh) || !spinner.isVisibleToUser || bounds(spinner)!=header ||
                        service.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false ||
                        SystemClock.uptimeMillis()>deadline)return "SEND BLOCKED: gallery changed"
                    if(!mediaReady(r))return "SEND BLOCKED: previous request pending"
                    BlackBox.begin("com.whatsapp","media gallery")
                    val accepted=button.performAction(Node.ACTION_CLICK)
                    BlackBox.add("gallery send request accepted=$accepted")
                    return if(accepted)"SEND REQUESTED: attachment" else "SEND BLOCKED: control rejected"
                }finally{fresh.recycle()}
            }finally{buttons.forEach { it.recycle() };tiles.forEach { it.recycle() }}
        }finally{spinners.forEach { it.recycle() }}
    }
    private fun previewSend(r:Node,pkg:String):String? {
        if(Unbound.lockedApp(pkg))return null
        val focus=r.findFocus(Node.FOCUS_INPUT)
        val backgroundDraft=try {
            if(focus!=null && (focus.isPassword || sensitive(focus.inputType)))return null
            focus!=null && editor(focus) && !caption(focus) && nonempty(focus)
        } finally {focus?.recycle()}
        val nodes=arrayListOf(Node.obtain(r))
        val screen=bounds(r)
        val deadline=SystemClock.uptimeMillis()+270
        val hits=mutableListOf<Node>()
        val markers=mutableListOf<Node>()
        val fields=mutableListOf<Node>()
        var index=0
        try {
            while(index<nodes.size){
                if(SystemClock.uptimeMillis()>deadline)return null
                val n=nodes[index++]
                if(!same(n,r) || !n.isVisibleToUser)continue
                if(n.isPassword || editor(n) && (sensitive(n.inputType) || SmartSendPolicy.searchOrSensitive(n.hintText?.toString().orEmpty(),n.viewIdResourceName.orEmpty())))return null
                if(editor(n) && n.isEnabled)fields.add(n)
                if(mediaMarker(n))markers.add(n)
                if(sendButton(n,screen))hits.add(n)
                if(index>1 && history(n) && bounds(n).height()>screen.height()*.35f)continue
                for(j in 0 until n.childCount){
                    if(nodes.size>=500)return null
                    nodes.add(n.getChild(j) ?:return null)
                }
            }
            if(markers.isEmpty())return null
            val marker=markers.firstOrNull { caption(it) } ?: markers.first()
            val gallery=pkg=="com.whatsapp" && fields.count { caption(it) }==1 &&
                hits.count { it.viewIdResourceName=="com.whatsapp:id/send_media_btn" }==1 &&
                nodes.any { it.isVisibleToUser && it.viewIdResourceName.orEmpty().endsWith("/media_item_view") } &&
                nodes.count { it.isVisibleToUser && it.viewIdResourceName=="com.whatsapp:id/gallery_spinner" }==1 &&
                bounds(fields.single { caption(it) }).centerY()>screen.centerY() &&
                kotlin.math.abs(bounds(fields.single { caption(it) }).centerY()-bounds(hits.single { it.viewIdResourceName=="com.whatsapp:id/send_media_btn" }).centerY()) <=
                    maxOf(bounds(fields.single { caption(it) }).height(),bounds(hits.single { it.viewIdResourceName=="com.whatsapp:id/send_media_btn" }).height())
            if(backgroundDraft && !gallery)return null
            if(!gallery && (fields.size>1 || fields.any { !caption(it) && !RefinedPolicy.bubbleComposer(it.hintText?.toString().orEmpty(),it.viewIdResourceName.orEmpty()) }))return null
            BlackBox.begin(pkg,"media preview")
            BlackBox.add("markers="+markers.size+" send="+hits.size+" fields="+fields.size)
            val button=(if(gallery)hits.singleOrNull { it.viewIdResourceName=="com.whatsapp:id/send_media_btn" } else hits.singleOrNull()) ?:return "SEND BLOCKED: preview target unclear"
            if(fields.isEmpty() && !RefinedPolicy.attachmentSend(label(button)) && !marker.viewIdResourceName.orEmpty().contains("preview"))return "SEND BLOCKED: preview unclear"
            val rect=bounds(button)
            val fresh=root() ?:return "SEND BLOCKED: preview disappeared"
            try {
                if(!same(fresh,r) || windowSurface(fresh)!=SendSurface.APPLICATION ||
                    !button.refresh() || !same(button,fresh) || !sendButton(button,screen) || bounds(button)!=rect ||
                    !marker.refresh() || !same(marker,fresh) || !marker.isVisibleToUser || !mediaMarker(marker) ||
                    service.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false ||
                    SystemClock.uptimeMillis()>deadline)return "SEND BLOCKED: preview changed"
                if(!mediaReady(r))return "SEND BLOCKED: previous request pending"
                val accepted=button.performAction(Node.ACTION_CLICK)
                BlackBox.add("media request accepted="+accepted)
                if(accepted)watchMedia(button,marker,pkg)
                return if(accepted)"SEND REQUESTED: attachment" else "SEND BLOCKED: control rejected"
            } finally {fresh.recycle()}
        } finally {nodes.forEach { it.recycle() }}
    }
    private fun mediaReady(r:Node):Boolean{
        val now=SystemClock.uptimeMillis()
        if(lastMediaWindow==r.windowId && now-lastMediaAt<1200)return false
        lastMediaAt=now;lastMediaWindow=r.windowId
        return true
    }
    fun handle(send:Boolean,excluded:Set<String>):Boolean {
        val trace=observer.begin(send)
        fun finish(result:String,consume:Boolean=true):Boolean { trace.outcome=result; trace.consumed=consume; report(result,trace.pkg,send); return consume }
        var protect=false
        try {
            val r=root() ?: return if(send) finish("SEND BLOCKED: no verified focused window") else trace.pass("no verified focused window")
            try {
                val surface=windowSurface(r)
                if(surface!=SendSurface.APPLICATION && surface!=SendSurface.SYSTEM)
                    return if(send) finish("SEND BLOCKED: window changed") else trace.pass("window changed")
                val sharedSurface=surface==SendSurface.SYSTEM
                val pkg=r.packageName?.toString().orEmpty()
                trace.pkg=pkg
                if(pkg.isBlank() || pkg in excluded) return trace.pass("excluded or unknown app")
                if(send && !sharedSurface){
                    if(pkg==RefinedPolicy.OB)stagedSend(r)?.let { return finish(it) }
                    if(pkg=="com.whatsapp")gallerySend(r)?.let { return finish(it) }
                    previewSend(r,pkg)?.let { return finish(it) }
                    if(WhatsAppMedia.selectedGallery(r))return finish("SEND BLOCKED: gallery target unverified")
                }
                // A shared system UI may host another app's reply. Without notification
                // access we cannot prove its originating package respects app exclusions.
                if(sharedSurface && excluded.isNotEmpty())
                    return if(send) finish("SEND BLOCKED: hosted editor ownership unverified") else trace.pass("hosted editor ownership unverified")
                val f=r.findFocus(Node.FOCUS_INPUT)
                if(f==null) return if(send) finish("SEND BLOCKED: no focused editor") else trace.pass("no focused editor")
                try {
                    val rejected=rejection(f,r)
                    trace.editor="surface="+surface.name+" class="+SmartSendObserver.safeClass(f)+" id="+SmartSendObserver.safeId(f)+" nodeType="+f.inputType
                    if(rejected.isNotEmpty()) {
                        trace.reasons=rejected.joinToString(",")
                        return if(send) finish("SEND BLOCKED: protected or unsupported editor") else trace.pass("protected or unsupported editor")
                    }
                    val hint=f.hintText?.toString().orEmpty()
                    val id=f.viewIdResourceName.orEmpty()
                    val method=if(Build.VERSION.SDK_INT>=33) service.inputMethod as? SmartInputMethod else null
                    val session=method?.session
                    val info=method?.currentInputEditorInfo?.takeIf { it.packageName==pkg }
                    val imeAction=info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
                    val excludedField=SmartSendPolicy.searchOrSensitive(hint,id) || imeAction==EditorInfo.IME_ACTION_SEARCH || (info!=null && sensitive(info.inputType))
                    if(excludedField) {
                        trace.reasons="search_or_sensitive_editor"
                        return if(send) finish("SEND BLOCKED: search or protected field") else trace.pass("search or protected field")
                    }
                    val multi=multiline(info?.inputType ?: f.inputType)
                    val composer=SmartSendPolicy.composer(hint,id)
                    val explicit=imeAction==EditorInfo.IME_ACTION_SEND
                    val draft=nonempty(f)
                    trace.editor+=" imeType="+info?.inputType+" imeAction="+imeAction+" multi="+multi+" composer="+composer+
                        " explicitSend="+explicit+" imeStarted="+method?.currentInputStarted+" compositionClear="+method?.compositionClear+" draft="+draft
                    val field=bounds(f)
                    // Hardware Enter behavior is not reliably advertised by Android.
                    // Preserve release protection for eligible multiline editors.
                    protect=SmartSendPolicy.interceptEnter(multi,composer,explicit,false)
                    if(!send) {
                        trace.gates="protect="+protect+" multi="+multi+" composer="+composer+" explicitSend="+explicit
                        if(!protect) return trace.pass("native Enter; not a recognized multiline or send editor")
                        if(!multi) return finish("ENTER BLOCKED: single-line composer")
                        if(Build.VERSION.SDK_INT<33 || method==null || info==null || !method.currentInputStarted)
                            return finish("ENTER BLOCKED: input connection unavailable")
                        if(!method.compositionClear) return finish("ENTER BLOCKED: composing or selection state unknown")
                        val connection=method.currentInputConnection ?: return finish("ENTER BLOCKED: no input connection")
                        if(!current(r,f) || method.session!=session || method.currentInputEditorInfo?.packageName!=pkg || !method.compositionClear)
                            return finish("ENTER BLOCKED: editor changed")
                        connection.commitText("\n",1,null)
                        return finish("NEWLINE REQUESTED: native input connection")
                    }

                    if(!draft || field.isEmpty) {
                        trace.reasons="empty_or_hint_draft_or_bounds"
                        return finish("SEND BLOCKED: empty draft or unavailable bounds")
                    }
                    // A single bounded read-only recovery, never a second action. The budget
                    // is cooperative; individual Android IPC calls can exceed it.
                    val hardDeadline=trace.start+350L
                    val localLevels=if(sharedSurface) 4 else 8
                    val recoveryLevels=if(sharedSurface) 4 else 12
                    var found=scan(r,f,field,minOf(SystemClock.uptimeMillis()+180L,hardDeadline),localLevels,sharedSurface)
                    var stats="local "+found.stats
                    try {
                        val recover=found.limit=="time" || (!sharedSurface && found.complete && found.signals==0 && !found.rootReached && !explicit)
                        if(recover && SystemClock.uptimeMillis()<hardDeadline && current(r,f)) {
                            val next=scan(r,f,field,hardDeadline,recoveryLevels,sharedSurface)
                            found.close()
                            found=next
                            stats+=" | recovery "+found.stats
                        }
                        trace.scan=stats
                        val evidence=composer || explicit || multi
                        trace.gates="complete="+found.complete+" targets="+found.hits.size+" signals="+found.signals+
                            " unresolved="+found.unresolved+" draft="+draft+" composerEvidence="+evidence+" explicitSend="+explicit
                        if(!found.complete || found.unresolved>0 || found.hits.size>1) {
                            trace.reasons=buildList {
                                if(!found.complete) add("incomplete_scan")
                                if(found.unresolved>0) add("unresolved_or_conflicting_signal")
                                if(found.hits.size>1) add("ambiguous_targets")
                            }.joinToString(",")
                            if(!sharedSurface) observer.schedule(trace,r,f,field)
                            return finish("SEND BLOCKED: incomplete or ambiguous target")
                        }
                        if(found.hits.size==1) {
                            val hit=found.hits.single()
                            if(!evidence || !hit.node.isEnabled || !hit.witness.isEnabled) {
                                trace.reasons="disabled_target_or_no_composer_evidence"
                                if(!sharedSurface) observer.schedule(trace,r,f,field)
                                return finish("SEND BLOCKED: disabled target or unverified composer")
                            }
                            if(SystemClock.uptimeMillis()>=hardDeadline || !current(r,f) || !f.refresh() || !nonempty(f) ||
                                bounds(f)!=field || (method!=null && session!=method.session) || !liveHit(hit,r,field,hardDeadline) ||
                                SystemClock.uptimeMillis()>=hardDeadline)
                                return finish("SEND BLOCKED: target changed or deadline")
                            trace.gates+=" relation="+hit.relation
                            return finish(if(hit.node.performAction(Node.ACTION_CLICK)) "SEND REQUESTED: "+hit.relation+" native button" else "SEND BLOCKED: action rejected")
                        }
                        // No visible semantic target: only an explicitly advertised native SEND
                        // action is eligible. Never substitute DONE, GO, SEARCH or raw Enter.
                        // Shared surfaces require a verified local control; do not delegate
                        // to a hosted editor action whose recipient cannot be inspected.
                        if(!sharedSurface && found.signals==0 && explicit && Build.VERSION.SDK_INT>=33 && method!=null && info!=null) {
                            if(!method.currentInputStarted || !method.compositionClear || method.session!=session ||
                                SystemClock.uptimeMillis()>=hardDeadline || !current(r,f) || !f.refresh() || !nonempty(f) || bounds(f)!=field)
                                return finish("SEND BLOCKED: native editor state unverified")
                            val latest=method.currentInputEditorInfo
                            if(latest==null || latest.packageName!=pkg || sensitive(latest.inputType) ||
                                latest.imeOptions.and(EditorInfo.IME_MASK_ACTION)!=EditorInfo.IME_ACTION_SEND ||
                                method.session!=session || !method.compositionClear || SystemClock.uptimeMillis()>=hardDeadline)
                                return finish("SEND BLOCKED: native editor changed")
                            val connection=method.currentInputConnection ?: return finish("SEND BLOCKED: no input connection")
                            trace.gates+=" relation=ime_send"
                            connection.performEditorAction(EditorInfo.IME_ACTION_SEND)
                            return finish("SEND REQUESTED: native IME action")
                        }
                        trace.reasons="no_semantic_target"
                        if(!sharedSurface) observer.schedule(trace,r,f,field)
                        return finish("SEND BLOCKED: no verified Send control")
                    } finally { found.close() }
                } finally { f.recycle() }
            } finally { r.recycle() }
        } catch(e:RuntimeException) {
            trace.error=e.javaClass.simpleName
            return if(send || protect) finish(if(send) "SEND BLOCKED: platform error" else "ENTER BLOCKED: platform error") else trace.pass("platform error")
        } finally { observer.end(trace) }
    }
}
