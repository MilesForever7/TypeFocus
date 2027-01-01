package com.typefocus.app

import android.content.Context
import android.content.SharedPreferences
import android.os.*
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import android.widget.Toast
import com.typefocus.app.SemanticClassifier as SC
import org.json.JSONObject
import java.util.concurrent.Executors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ScanStore {
    const val ENABLE="private_inspector_manual"
    const val LIMIT=InspectionPolicy.CAP
    private fun db(c:Context)=c.getSharedPreferences("local_structural_scans",Context.MODE_PRIVATE)
    fun version(c:Context)=db(c).getLong("revision",0)
    fun erase(c:Context,id:Long?=null){
        val e=db(c).edit()
        if(id==null)e.clear() else e.remove("s$id")
        e.putLong("revision",version(c)+1).apply()
    }
    fun list(c:Context)=db(c).all.filterKeys { it.startsWith("s") }.values.mapNotNull {
        runCatching { JSONObject(it as String) }.getOrNull()
    }.sortedByDescending { it.getLong("time") }
    fun save(c:Context,scan:JSONObject){
        val e=db(c).edit()
        list(c).drop(LIMIT-1).forEach { e.remove("s"+it.getLong("time")) }
        e.putString("s"+scan.getLong("time"),scan.toString()).apply()
    }
    fun delete(c:Context,ids:Set<Long>){
        val e=db(c).edit()
        ids.forEach {e.remove("s$it")}
        e.putLong("revision",version(c)+1).apply()
    }
    fun rename(c:Context,id:Long,text:String){
        val o=db(c).getString("s$id",null)?.let { JSONObject(it) } ?:return
        o.put("alias",InspectionPolicy.name(text))
        db(c).edit().putString("s$id",o.toString()).apply()
    }
    fun grouped(reports:List<JSONObject>)=InspectionPolicy.group(reports,{it.getString("app")},{it.getLong("time")})
    fun writeBatch(out:java.io.Writer,scans:List<JSONObject>){
        val groups=grouped(scans)
        out.write("TypeFocus Inspector · ${groups.values.sumOf {it.size}} scans · ${groups.size} apps\n")
        for((pkg,items) in groups){
            out.write("\n=== $pkg · ${items.size} ===\n")
            for(scan in items)out.write("\n"+report(scan)+"\n")
        }
    }
    fun title(o:JSONObject)=o.optString("alias").let {if(it.isBlank())"" else "$it · "}+SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(Date(o.getLong("time")))+"  ·  "+o.getString("app")
    private fun counts(o:JSONObject)=o.getJSONObject("counts").let { m->m.keys().asSequence().associateWith { m.getInt(it) } }
    fun compare(a:JSONObject,b:JSONObject):String {
        require(a.getString("app")==b.getString("app"))
        val old=counts(a);val now=counts(b)
        val warning=if(a.getBoolean("partial") || b.getBoolean("partial"))"\nPartial capture. Missing nodes may be outside the sample.\n" else ""
        return "A  "+title(a)+"\nB  "+title(b)+"\n"+warning+"\n"+FlowRules.delta(old,now)+
            "\n\nA  "+a.getString("decision")+"\nB  "+b.getString("decision")+
            "\n\nCandidate changes\nA  "+a.getString("rank")+"\nB  "+b.getString("rank")
    }
    fun report(o:JSONObject,full:Boolean=true)=buildString {
        appendLine("TypeFocus ${o.optString("build","unknown legacy build")} • manual, read-only snapshot")
        appendLine(title(o))
        appendLine(o.getString("status"));appendLine(o.getString("decision"))
        appendLine(counts(o).map{"${it.key}=${it.value}"}.joinToString("  "))
        appendLine("Focus candidates · "+o.getString("rank"))
        if(o.has("viewer"))appendLine("Screen assessment · "+o.getString("viewer"))
        if(o.has("recent"))appendLine("Prior commands in this window, possibly on a different screen\n"+o.getString("recent"))
        appendLine("Read-only snapshot. A draw callback cannot prove user visibility.")
        if(full){
            appendLine("Boxes use 0–1000 relative to the app. #node <parent, role, ID category, bounds, actions, flags, focus assessment.")
            append(o.getString("rows"))
        }
    }
}

internal object ScanFormat {
    fun reason(n:SC.Item,c:SC.Candidate?,openers:Boolean):String=when{
        !n.visible->"hidden"
        !n.enabled->"disabled"
        !n.safe->"invalid-bounds"
        c!=null->"candidate-${c.intent}-${c.score}"
        n.real || n.editorClass->"no-focus-path"
        n.selected->"selected"
        n.scrollable->"scroll-container"
        SC.intent(n)==SC.Intent.OTHER->"no-search-or-compose-signal"
        !openers->"openers-disabled"
        else->"not-ranked-by-opener-rules"
    }
    fun role(n:SC.Item)=when{
        n.real->"editor"
        n.editorClass->"proxy"
        n.clazz.endsWith("WebView")->"web"
        n.clazz.contains("ComposeView")->"compose"
        n.clazz.endsWith("RecyclerView") || n.clazz.endsWith("ListView")->"list"
        n.clazz.endsWith("Button")->"button"
        n.clazz.endsWith("TextView")->"label"
        n.clazz.endsWith("ImageView")->"image"
        n.scrollable->"scroll"
        n.click->"control"
        else->"group"
    }
    fun describe(items:List<SC.Item>,actions:List<String>,partial:Boolean,openers:Boolean):Triple<String,String,Map<String,Int>>{
        val r=SC.classify(items,openers)
        val candidates=(r.fields+r.openers).associateBy { it.index }
        val rank=candidates.values.sortedByDescending { it.score }.take(8).joinToString { "#${it.index} from #${it.source} ${it.intent} ${it.score}" }.ifEmpty { "none" }
        val counts=linkedMapOf("nodes" to items.size, "editors" to items.count { it.real }, "focused editors" to items.count { it.real&&it.focused },
            "action only" to actions.count { it.startsWith("xr=action-only") },
            "hidden" to items.count { !it.visible }, "disabled" to items.count { !it.enabled },
            "indexed scroll" to actions.count { "indexed" in it }, "collections" to actions.count { "collection" in it },
            "clickable" to items.count { it.click }, "scrollable" to items.count { it.scrollable }, "openers" to r.openers.size,
            "search candidates" to candidates.values.count { it.intent==SC.Intent.SEARCH },
            "search signals" to items.count { SC.intent(it)==SC.Intent.SEARCH })
        val bounds=items.first().box
        fun unit(v:Int,start:Int,end:Int)=((v-start)*1000L/(end-start).coerceAtLeast(1)).coerceIn(0,1000)
        val controls=items.filter { it.click && it.visible && it.safe }
        val rows=buildString {
            for(n in items){
                val b=n.box
                val overlaps=if(n in controls)controls.asSequence().filter { it.index!=n.index && it.box.overlaps(b) }.take(3).map { it.index }.joinToString(",") else ""
                val flags=listOfNotNull(if(!n.visible)"hidden" else null,if(!n.enabled)"disabled" else null,
                    if(n.focused)"focused" else null,if(n.focusable)"focusable" else null,
                    if(n.selected)"selected" else null,if(n.scrollable)"scroll" else null,if(n.click)"click" else null,if(n.setText)"setText" else null,
                    if(n.focusAction)"focus" else null,if(overlaps.isNotBlank())"overlap=$overlaps" else null).joinToString(",")
                if(overlaps.isNotEmpty())counts["overlap controls"]=(counts["overlap controls"]?:0)+1
                val role=role(n)
                counts["role $role"]=(counts["role $role"]?:0)+1
                val box="${unit(b.l,bounds.l,bounds.r)},${unit(b.t,bounds.t,bounds.b)},${unit(b.r,bounds.l,bounds.r)},${unit(b.b,bounds.t,bounds.b)}"
                appendLine("#${n.index} <${n.parent} $role ${FlowRules.category(n.id)} $box ${actions[n.index]} $flags ${SC.intent(n)} ${reason(n,candidates[n.index],openers)}")
            }
        }
        val decision=when{
            partial->"Partial tree. No reliable conclusion about absent controls."
            SC.ambiguousNative(r.fields)->"Multiple competing editors."
            r.fields.any { it.native }->"Native input candidate present."
            r.openers.isNotEmpty()->"Opener present without a native editor."
            r.fields.isNotEmpty()->"Proxy field only. Activation needs verification."
            !openers->"No eligible field. Smart activation disabled."
            else->"No eligible field or opener in this tree."
        }
        return Triple(rows,decision+"\n"+rank,counts)
    }
}

@Suppress("DEPRECATION")
internal class Inspector(private val s:FocusService,private val prefs:SharedPreferences,private val main:Handler,
    private val describe:(Node,Int,Int)->SC.Item,private val permitted:(String)->Boolean,private val buzz:()->Unit) {
    private val press=ScanPress()
    private val worker=Executors.newSingleThreadExecutor()
    private var pkg=""
    private var window=-1
    private var busy=false
    private var epoch=0
    private val timer=Runnable { if(press.fire())runCatching { capture() }.onFailure { cancel();notice("Inspector could not start") } }
    private fun unlocked()=s.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked==false
    private fun enabled()=prefs.getBoolean(ScanStore.ENABLE,true)
    private fun allowed(name:String)=permitted(name) && FlowRules.scanAllowed(name) && unlocked()
    private fun notice(text:String)=Toast.makeText(s,text,Toast.LENGTH_SHORT).show()
    private fun foreground(n:Node,name:String,id:Int):Boolean {
        if(n.packageName?.toString()!=name || n.windowId!=id || !allowed(name))return false
        val w=n.window ?: return false
        return try { w.isActive && w.type==Window.TYPE_APPLICATION && w.displayId==0 }finally{w.recycle()}
    }
    private fun same(name:String,id:Int):Boolean {
        val r=s.rootInActiveWindow ?:return false
        return try { foreground(r,name,id) }finally{r.recycle()}
    }
    fun begin(e:KeyEvent):Boolean {
        if(!enabled())return false
        val root=s.rootInActiveWindow ?:return false
        try {
            val name=root.packageName?.toString() ?:return false
            if(!foreground(root,name,root.windowId)){
                if(FlowRules.scanAllowed(name))return false
                notice("Inspector unavailable on protected screens")
                return true
            }
            cancel(); pkg=name;window=root.windowId
            press.start(e.keyCode,e.deviceId,e.downTime)
            main.postAtTime(timer,e.downTime+650)
            return true
        } finally {root.recycle()}
    }
    fun event(e:KeyEvent) {
        if(press.key<0)return
        if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0 && !KeyEvent.isModifierKey(e.keyCode))cancel()
        else if(e.action==KeyEvent.ACTION_UP && press.matches(e.keyCode,e.deviceId,e.downTime)){
            main.removeCallbacks(timer)
            if(!press.fired && !e.isCanceled && enabled() && same(pkg,window)){
                if(e.eventTime-e.downTime>=650){if(press.fire())capture()}
                else if(BlackBox.mark(pkg)){buzz();notice("Marked in Black Box")} else notice("No recorded action to mark")
            }
            press.cancel()
        }
    }
    fun check(){
        if(press.key>=0 && !press.fired && !same(pkg,window)){cancel();notice("Report cancelled · window changed")}
    }
    fun cancel(){press.cancel();main.removeCallbacks(timer)}
    fun interrupt(){cancel();epoch++}
    fun close(){interrupt();worker.shutdownNow()}
    private fun capture(){
        val name=pkg;val id=window
        if(busy)return notice("Inspector already scanning")
        if(!enabled() || !same(name,id))return notice("Inspector unavailable · window changed")
        val root=s.rootInActiveWindow ?:return notice("Inspector unavailable · no window")
        if(!foreground(root,name,id)){root.recycle();return notice("Inspector unavailable · inactive window")}
        val version=ScanStore.version(s)
        val token=epoch
        val openers=prefs.getBoolean(FocusService.OPENERS,false)
        val stamp=System.currentTimeMillis()
        val recent=Insights.report(name,id)
        busy=true
        notice("Inspecting screen…")
        worker.execute {
            val report=runCatching { snapshot(root,name,id,openers,stamp) }.getOrNull()
            main.post {
                busy=false
                if(token!=epoch || !enabled() || version!=ScanStore.version(s))return@post
                if(report==null || !same(name,id)){
                    notice(if(report==null)"Scan withheld · protected or unreadable" else "Scan skipped · window changed")
                    return@post
                }
                report.put("recent",recent)
                if(runCatching { ScanStore.save(s,report) }.isFailure){notice("Inspector could not save scan");return@post}
                if(prefs.getString(ShortcutConfig.HAPTIC,"subtle")!="off")runCatching {
                    s.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0,17,62,17),-1))
                }
                if(report.getBoolean("partial"))notice("Partial scan saved")
                else notice("Scan saved")
            }
        }
    }
    private fun snapshot(root:Node,name:String,id:Int,openers:Boolean,stamp:Long):JSONObject? {
        val nodes=mutableListOf(root to -1)
        val deferred=java.util.ArrayDeque<Pair<Node,Int>>()
        try {
            val start=SystemClock.uptimeMillis()
            val items=mutableListOf<SC.Item>()
            val actions=mutableListOf<String>()
            var partial=false
            var omitted=0
            var i=0
            while(i<nodes.size || deferred.isNotEmpty()){
                if(i==nodes.size)nodes.add(deferred.removeFirst())
                if(Thread.interrupted() || SystemClock.uptimeMillis()-start>1250){partial=true;break}
                val (n,parent)=nodes[i]
                if(n.windowId!=id || n.packageName?.toString()?.let { it!=name }==true || n.isPassword ||
                    Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive ||
                    FlowRules.risk(n.viewIdResourceName.orEmpty()) ||
                    n.inputType and 0xfff in setOf(0x81,0x91,0xe1,0x12))return null
                val item=describe(n,i,parent)
                if((item.real || item.editorClass) && FlowRules.risk(item.hint.replace('/',' ')))return null
                items+=item
                val a=n.actionList.map { it.id }
                val xr=when{
                    !item.visible->"hidden"
                    !item.enabled->"disabled"
                    item.box.area==0L->"no-bounds"
                    item.real && item.focusAction->"editor"
                    item.click && n.isClickable->"click"
                    item.click->"action-only"
                    Node.ACTION_LONG_CLICK in a->"hold-only"
                    else->"no-click"
                }
                actions+=listOfNotNull("xr=$xr",if(n.isClickable)"isClickable" else null,if(Node.ACTION_LONG_CLICK in a)"long" else null,
                    if(Node.ACTION_SCROLL_FORWARD in a)"forward" else null,if(Node.ACTION_SCROLL_BACKWARD in a)"backward" else null,
                    if(Node.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id in a)"indexed" else null,
                    if(Node.AccessibilityAction.ACTION_SCROLL_UP.id in a)"up" else null,if(Node.AccessibilityAction.ACTION_SCROLL_DOWN.id in a)"down" else null,
                    if(n.collectionInfo!=null)"collection" else null).joinToString(",")
                for(k in 0 until n.childCount){
                    if(nodes.size+deferred.size>=750 || SystemClock.uptimeMillis()-start>1250){partial=true;break}
                    val child=n.getChild(k)
                    if(child==null)partial=true
                    else if(child.windowId!=id || child.packageName?.toString()?.let { it!=name }==true){
                        child.recycle()
                        partial=true
                    } else if(FlowRules.omitPaymentIcon(child.viewIdResourceName.orEmpty(),
                        child.className?.toString()?.endsWith("ImageButton")==true,child.isClickable,child.childCount==0,
                        child.isEditable || child.inputType!=0 || child.actionList.any { it.id==Node.ACTION_SET_TEXT },
                        child.isPassword || Build.VERSION.SDK_INT>=34 && child.isAccessibilityDataSensitive)){
                        child.recycle();partial=true;omitted++
                    } else if(!child.isVisibleToUser && (child.isPassword || FlowRules.risk(child.viewIdResourceName.orEmpty()) ||
                        Build.VERSION.SDK_INT>=34 && child.isAccessibilityDataSensitive)){
                        child.recycle();partial=true
                    } else if(!child.isVisibleToUser)deferred.addLast(child to i)
                    else nodes.add(child to i)
                }
                i++
            }
            if(items.isEmpty())return null
            val (rows,summary,counts)=ScanFormat.describe(items,actions,partial,openers)
            val viewport=android.graphics.Rect().also(root::getBoundsInScreen)
            val viewer=Viewer.detect(name,nodes.take(items.size).map {it.first},viewport,!partial)
            val screen=when{
                viewer.scene!=FlowRules.Scene.PAGE->"${viewer.scene} · ${viewer.confidence} confidence · ${viewer.signals} · region ${viewer.rect.toShortString()}"
                items.any {it.visible && it.focused && it.real && SC.intent(it)==SC.Intent.SEARCH}->"Search field focused · destination unverified"
                items.any {it.visible && it.clazz.endsWith("WebView")}->"Web content · web node exposed"
                items.any {it.visible && it.scrollable}->"Scrollable page · visible scroll node"
                else->"Page · limited evidence"
            }
            return JSONObject().put("build",BuildIdentity.name(s)).put("viewer",screen).put("app",name).put("time",stamp).put("rows",rows).put("partial",partial)
                .put("status",(if(partial)"PARTIAL" else "Complete exposed tree")+" · window $id · ${SystemClock.uptimeMillis()-start} ms · redacted icons $omitted")
                .put("counts",JSONObject(counts)).put("decision",summary.substringBefore('\n')).put("rank",summary.substringAfter('\n'))
        } finally { nodes.forEach { it.first.recycle() }; deferred.forEach { it.first.recycle() } }
    }
}
