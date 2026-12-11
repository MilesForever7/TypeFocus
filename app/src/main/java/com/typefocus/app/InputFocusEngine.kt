package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import java.util.ArrayDeque
import com.typefocus.app.SemanticClassifier as SC

/** One short, cancellable transaction per consumed shortcut. Never sets text or sends anything. */
@Suppress("DEPRECATION")
internal class InputFocusEngine(
    private val service: AccessibilityService,
    private val main: Handler,
    private val report: (String) -> Unit
) {
    private data class Key(val pkg: String, val window: Int)
    private data class Entry(val node: Node, val parent: Int, val item: SC.Item)
    private class Tree(val key: Key, val entries: List<Entry>, val owned: List<Node>, val limited: Boolean) {
        val items = entries.map { it.item }
        fun close() { owned.forEach { it.recycle() } }
    }
    private data class Attempt(val token: Long, val deadline: Long, val allowOpeners: Boolean, val toggleFocus: Boolean,
        var releasing: Boolean = false,
        var origin: Key? = null, var current: Key? = null, var clicks: Int = 0,
        var lastIntent: SC.Intent = SC.Intent.OTHER, var waiting: Boolean = false,
        var before: String = "", var polls: Int = 0, var lastMethod: String = "native",
        var sparseRetries: Int = 0, var largeRetry: Boolean = false, var staleRetries: Int = 0,
        var transitionPolls: Int = 0, var transitionTarget: Key? = null,
        val used: MutableList<Pair<Key,SC.Item>> = mutableListOf(), val focusTried: MutableSet<String> = mutableSetOf())
    private var generation = 0L
    private var pending: Runnable? = null
    private var retained: Node? = null
    private var retainedAlt: Node? = null

    fun cancel() {
        generation++
        pending?.let { main.removeCallbacks(it) }; pending = null
        release()
    }
    private fun release() {
        retained?.recycle(); retained = null
        retainedAlt?.recycle(); retainedAlt = null
    }
    fun start(allowOpeners: Boolean, toggleFocus: Boolean) {
        cancel()
        val a = Attempt(generation, SystemClock.uptimeMillis()+2000L, allowOpeners, toggleFocus)
        guard(a) { scan(a) }
    }
    private fun guard(a: Attempt, block: () -> Unit) {
        if (a.token != generation) return
        if (SystemClock.uptimeMillis() >= a.deadline) return finish(a,if(a.releasing) "RELEASE NOT VERIFIED (timeout)" else "TIMEOUT | clicks=${a.clicks}")
        try { block() } catch (e: RuntimeException) { finish(a,"ERROR: ${e.javaClass.simpleName}") }
    }
    private fun later(a: Attempt, delay: Long, block: () -> Unit) {
        if (a.token != generation) return
        pending?.let { main.removeCallbacks(it) }
        val task = Runnable { pending = null; guard(a,block) }
        pending = task
        main.postDelayed(task,delay)
    }
    private fun finish(a: Attempt, text: String) {
        if (a.token != generation) return
        cancel()
        report(text)
    }
    private fun key(n: Node) = Key(n.packageName?.toString().orEmpty(),n.windowId)
    private fun action(n: Node, id: Int) = n.actionList.any { it.id == id }
    private fun real(n: Node) = n.isEditable || action(n,Node.ACTION_SET_TEXT)
    private fun visible(n: Node): Boolean {
        val b=Rect(); n.getBoundsInScreen(b)
        return n.isEnabled && n.isVisibleToUser && !n.isPassword && b.width() >= 4 && b.height() >= 4
    }
    private fun short(s: CharSequence?) = if (s != null && s.length <= 80) s.toString() else ""
    private fun item(n: Node, index: Int, parent: Int): SC.Item {
        val rect=Rect(); n.getBoundsInScreen(rect)
        val ed=n.isEditable; val set=action(n,Node.ACTION_SET_TEXT)
        val cls=n.className?.toString().orEmpty(); val password=n.isPassword
        val editor=ed || set || cls.endsWith("EditText") || cls.endsWith("AutoCompleteTextView")
        return SC.Item(index,parent,cls,n.viewIdResourceName.orEmpty(),
            if(password) "" else short(n.hintText),if(password) "" else short(n.contentDescription),
            if(editor || password) "" else short(n.text), SC.Box(rect.left,rect.top,rect.right,rect.bottom),
            n.isEnabled,n.isVisibleToUser,password,ed,set,n.isFocusable,n.isFocused,
            action(n,Node.ACTION_FOCUS),action(n,Node.ACTION_CLICK),n.isSelected,n.isScrollable)
    }
    /** Never choose a background app just because it contains a field. */
    private fun root(): Node? {
        val active=service.rootInActiveWindow
        if(active!=null) {
            val w=active.window
            val allowed=try { w==null || w.type==Window.TYPE_APPLICATION } finally { w?.recycle() }
            if(allowed) return active
            active.recycle(); return null
        }
        val windows=service.windows
        try {
            val candidates=windows.filter { it.isActive && it.type==Window.TYPE_APPLICATION }
            return if(candidates.size==1) candidates[0].root else null
        } finally { windows.forEach { it.recycle() } }
    }
    private fun current(k: Key): Boolean {
        val n=root() ?: return false
        return try { key(n)==k } finally { n.recycle() }
    }
    private fun readTree(root: Node, a: Attempt): Tree {
        val k=key(root); val entries=ArrayList<Entry>(); val owned=ArrayList<Node>(); owned.add(root)
        val queue=ArrayDeque<Pair<Node,Int>>(); queue.add(root to -1)
        val cap=if(a.largeRetry) 1800 else 750
        val end=minOf(a.deadline,SystemClock.uptimeMillis()+if(a.largeRetry) 850L else 500L)
        var limited=false
        try {
            while(queue.isNotEmpty() && entries.size<cap && SystemClock.uptimeMillis()<end) {
                val (n,p)=queue.removeFirst()
                if(key(n)!=k) continue
                val i=entries.size; entries.add(Entry(n,p,item(n,i,p)))
                for(j in 0 until n.childCount) {
                    if(owned.size>=cap || SystemClock.uptimeMillis()>=end) { limited=true; break }
                    val c=n.getChild(j) ?: continue
                    owned.add(c); queue.add(c to i)
                }
            }
            return Tree(k,entries,owned,limited || queue.isNotEmpty())
        } catch(e: RuntimeException) { owned.forEach { it.recycle() }; throw e }
    }
    private fun signature(n: SC.Item): String = "${n.clazz}|${n.id}|${n.box}|${SC.intent(n)}"
    private fun state(t: Tree): String = t.items.joinToString(";") { "${it.parent}:${signature(it)}:${it.focused}:${it.selected}:${it.real}:${it.click}" }.hashCode().toString()
    private fun describe(t: Tree,r: SC.Result) = "${t.key.pkg} | fields=${r.fields.size} | openers=${r.openers.size} | nodes=${t.items.size}${if(t.limited) "+" else ""}"
    private fun focused(root: Node): Node? = root.findFocus(Node.FOCUS_INPUT)
    private fun sameTrustedFamily(old: String, new: String): Boolean {
        // Cross-package transitions are verification-only, never permission to click another app.
        // Require related system packages with matching signatures, or the known OS Settings search pair.
        // This exception is read-only verification; it never authorizes a click in the new package.
        if(!(new.startsWith("$old.") || old.startsWith("$new."))) return false
        return try {
            val pm=service.packageManager
            val system=ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            (pm.getApplicationInfo(old,0).flags and system)!=0 &&
                (pm.getApplicationInfo(new,0).flags and system)!=0 &&
                (pm.checkSignatures(old,new)==PackageManager.SIGNATURE_MATCH ||
                    (old=="com.android.settings" && new=="com.android.settings.intelligence"))
        } catch(_: PackageManager.NameNotFoundException) { false }
    }
    private fun scan(a: Attempt) {
        val root=root() ?: run {
            if(a.waiting && a.polls++<3) { later(a,120){scan(a)}; return }
            finish(a,"NO APPLICATION WINDOW"); return
        }
        val k=key(root)
        if(k.pkg.isBlank()) {root.recycle(); return finish(a,"NO PACKAGE")}
        if(a.origin==null) { a.origin=k; a.current=k }
        val old=a.current!!
        if(a.transitionTarget!=null && k!=a.transitionTarget) { root.recycle(); return finish(a,"CANCELLED: system search window changed") }
        if(k!=old) {
            if(!a.waiting) {root.recycle(); return finish(a,"WINDOW CHANGED")}
            if(k.pkg!=old.pkg) {
                val trusted=a.lastIntent==SC.Intent.SEARCH && sameTrustedFamily(old.pkg,k.pkg)
                if(trusted) a.transitionTarget=k
                val ok=try {
                    if(!trusted) false else {
                        val f=focused(root)
                        try { f!=null && key(f)==k && visible(f) && real(f) && f.isFocused &&
                            (SC.intent(item(f,0,-1))==SC.Intent.SEARCH ||
                                (old.pkg=="com.android.settings" && k.pkg=="com.android.settings.intelligence")) }
                        finally { f?.recycle() }
                    }
                } finally {root.recycle()}
                if(!ok && trusted && a.transitionPolls++<3) { later(a,100){scan(a)}; return }
                return finish(a,if(ok) "FOCUSED (trusted input transition) | ${old.pkg} -> ${k.pkg}" else "CANCELLED: foreground package changed | ${old.pkg} -> ${k.pkg}")
            }
            a.current=k
        }
        // Toggle only on a new shortcut, never while verifying our own focus acquisition.
        val f=focused(root)
        if(f!=null) {
            try {
                val password=f.isPassword
                val isReal=key(f)==k && visible(f) && real(f) && f.isFocused
                val matches= !a.waiting || a.lastIntent==SC.Intent.OTHER || SC.intent(item(f,0,-1))==a.lastIntent ||
                    SC.intent(item(f,0,-1))==SC.Intent.OTHER
                if(password || isReal) {
                    root.recycle()
                    if(!password && shouldRelease(a)) return releaseInput(a,f,k,k.pkg)
                    return finish(a,when { password -> "SKIPPED: password field focused"; !matches -> "ANOTHER FIELD FOCUSED | ${k.pkg}";
                        a.waiting -> "FOCUSED (${a.lastMethod}) | ${k.pkg} | clicks=${a.clicks}"; else -> "ALREADY FOCUSED | ${k.pkg}" })
                }
            } finally { f.recycle() }
        }
        val t=readTree(root,a)
        try {
            if(t.items.any { it.password && it.focused }) return finish(a,"SKIPPED: password field focused")
            val result=SC.classify(t.items,a.allowOpeners)
            val detail=describe(t,result)
            // Breadth-first fast scan first, one larger bounded scan if incomplete.
            // Never activate an opener from an incomplete tree.
            if(t.limited && !a.largeRetry && SystemClock.uptimeMillis()+150<a.deadline) {
                a.largeRetry=true; Log.i(TAG,"Rescan: expanded budget | $detail"); later(a,30){scan(a)}; return
            }
            if(!t.limited && t.items.size<=12 && result.fields.isEmpty() && result.openers.isEmpty() && a.sparseRetries++<2) {
                Log.i(TAG,"Rescan: sparse hierarchy | $detail"); later(a,120){scan(a)}; return
            }
            // Some embedded trees do not implement findFocus correctly; check the actual tree too.
            val already=result.fields.firstOrNull { it.native && t.items[it.index].focused }
            if(already!=null) {
                if(shouldRelease(a)) {
                    if(t.limited || t.items.count { it.focused && (it.real || it.editorClass) }!=1)
                        return finish(a,"RELEASE NOT VERIFIED (ambiguous or incomplete hierarchy) | $detail")
                    return releaseInput(a,t.entries[already.index].node,t.key,detail)
                }
                if(a.waiting && a.lastIntent!=SC.Intent.OTHER && already.intent!=SC.Intent.OTHER && already.intent!=a.lastIntent)
                    return finish(a,"ANOTHER FIELD FOCUSED | $detail")
                return finish(a,if(a.waiting) "FOCUSED (${a.lastMethod}) | $detail" else "ALREADY FOCUSED | $detail")
            }
            if(a.waiting) {
                if(state(t)==a.before || (result.fields.isEmpty() && result.openers.isEmpty())) {
                    if(a.polls++<3) { later(a,120){scan(a)}; return }
                    inspect(t,result); return finish(a,"NO PROGRESS AFTER ACTIVATION | $detail")
                }
                a.waiting=false; a.polls=0
            }
            if(t.limited) {inspect(t,result); return finish(a,"INCOMPLETE SCAN: no unverified action | $detail")}
            val best=result.fields.firstOrNull()
            // Real editable fields always win; proxy editors require a click, not fake success.
            if(best!=null && best.native) {
                if((a.clicks>0 || a.focusTried.isNotEmpty()) && a.lastIntent!=SC.Intent.OTHER && best.intent!=SC.Intent.OTHER && best.intent!=a.lastIntent)
                    return finish(a,"CANCELLED: unrelated editor | $detail")
                if(SC.ambiguousNative(result.fields)) return finish(a,"AMBIGUOUS EDITORS | $detail")
                native(a,t,best,detail); return
            }
            if(!a.allowOpeners) {
                inspect(t,result); return finish(a,"NO REAL EDITABLE FIELD | $detail")
            }
            val proxies=result.fields.filter { !it.native && (it.alternate!=null || SC.safeProxy(t.items[it.index],t.items[0].box)) }
            // A class-only editor is not proof of an input; explicit composer opener can outrank it.
            if(a.clicks==0 && a.focusTried.isNotEmpty()) return finish(a,"NO EDITOR AFTER NATIVE TRANSITION | $detail")
            val ranked=(proxies+result.openers).filter { a.clicks==0 || it.intent==a.lastIntent || a.lastIntent==SC.Intent.OTHER }
                .sortedByDescending { it.score }
            val c=ranked.firstOrNull()
            if(c==null) {inspect(t,result); return finish(a,"NO EDITABLE FIELD | $detail")}
            if(ranked.size>1 && c.score-ranked[1].score<5) {inspect(t,result); return finish(a,"AMBIGUOUS ACTIVATION | $detail")}
            activate(a,t,c,detail)
        } finally {t.close()}
    }
    private fun shouldRelease(a: Attempt) = FocusTogglePolicy.shouldRelease(
        a.toggleFocus,a.waiting,a.clicks,a.focusTried.size)

    /** One native input-focus clear. Never press Back, click another control, or modify text. */
    private fun releaseInput(a: Attempt,n: Node,k: Key,detail: String) {
        a.releasing=true
        if(!current(k) || !n.refresh() || key(n)!=k || !visible(n) || !real(n) || !n.isFocused)
            return finish(a,"RELEASE NOT VERIFIED (target changed) | $detail")
        if(!action(n,Node.ACTION_CLEAR_FOCUS))
            return finish(a,"RELEASE UNSUPPORTED (no clear-focus action) | $detail")
        if(SystemClock.uptimeMillis()>=a.deadline)
            return finish(a,"RELEASE NOT VERIFIED (timeout) | $detail")
        release()
        retained=Node.obtain(n)
        if(!n.performAction(Node.ACTION_CLEAR_FOCUS))
            return finish(a,"RELEASE NOT VERIFIED (action rejected) | $detail")
        // A successful performAction return is not proof of focus release.
        later(a,100){ verifyRelease(a,k,4,false,detail) }
    }

    private fun releaseObservation(a: Attempt,k: Key): FocusTogglePolicy.Observation {
        val r=root() ?: return FocusTogglePolicy.Observation.UNKNOWN
        if(key(r)!=k) { r.recycle(); return FocusTogglePolicy.Observation.WINDOW_CHANGED }
        val f=focused(r)
        val editor=try {
            f!=null && (f.isPassword || real(f) || f.className?.toString()?.endsWith("EditText")==true ||
                f.className?.toString()?.endsWith("AutoCompleteTextView")==true)
        } finally { f?.recycle() }
        if(editor) { r.recycle(); return FocusTogglePolicy.Observation.EDITOR_FOCUSED }
        val target=retained
        val targetKnown=target!=null && target.refresh() && key(target)==k
        if(targetKnown && target!!.isFocused) { r.recycle(); return FocusTogglePolicy.Observation.EDITOR_FOCUSED }
        // Some embedded editors do not implement findFocus reliably. Verify the hierarchy as well.
        val t=readTree(r,a)
        try {
            if(t.items.any { it.focused && (it.real || it.editorClass || it.password) })
                return FocusTogglePolicy.Observation.EDITOR_FOCUSED
            if(t.limited) { a.largeRetry=true; return FocusTogglePolicy.Observation.UNKNOWN }
            if(t.items.size<=12 && !targetKnown && !t.items.any { it.focused })
                return FocusTogglePolicy.Observation.UNKNOWN
            return FocusTogglePolicy.Observation.CLEAR
        } finally { t.close() }
    }

    private fun verifyRelease(a: Attempt,k: Key,remaining: Int,previousClear: Boolean,detail: String) {
        val observation=releaseObservation(a,k)
        when(FocusTogglePolicy.verify(observation,previousClear,remaining)) {
            FocusTogglePolicy.Decision.VERIFIED -> finish(a,"RELEASED (native) | $detail")
            FocusTogglePolicy.Decision.CANCELLED -> finish(a,"CANCELLED: window changed during release | $detail")
            FocusTogglePolicy.Decision.UNVERIFIED -> finish(a,"RELEASE NOT VERIFIED (${observation.name.lowercase()}) | $detail")
            FocusTogglePolicy.Decision.RETRY -> later(a,120) {
                verifyRelease(a,k,remaining-1,observation==FocusTogglePolicy.Observation.CLEAR,detail)
            }
        }
    }

    private fun native(a: Attempt,t: Tree,c: SC.Candidate,detail: String) {
        val e=t.entries[c.index]; val sig=signature(e.item)
        if(!a.focusTried.add("${t.key}|$sig")) return finish(a,"FOCUS NOT VERIFIED | $detail")
        if(!current(t.key) || !e.node.refresh() || key(e.node)!=t.key || !visible(e.node) || !real(e.node) ||
            !SC.stableEditor(e.item,item(e.node,c.index,e.parent))) return finish(a,"TARGET CHANGED | $detail")
        if(SystemClock.uptimeMillis()>=a.deadline) return finish(a,"TIMEOUT | $detail")
        release(); retained=Node.obtain(e.node)
        // An alternate is only used after a native focus failure and with semantic activation enabled.
        if(a.allowOpeners && !t.limited) c.alternate?.let { retainedAlt=Node.obtain(t.entries[it].node) }
        a.lastIntent=c.intent; a.before=state(t)
        val window=t.key
        if(e.node.performAction(Node.ACTION_FOCUS)) later(a,100){verifyNative(a,window,detail)}
        else fallback(a,t.key,detail)
    }
    private fun verifyNative(a: Attempt,k: Key,detail: String) {
        val n=retained ?: return finish(a,"NO TARGET | $detail")
        val r=root() ?: return finish(a,"NO WINDOW | $detail")
        val success=try {
            if(key(r)!=k) {
                a.waiting=true; a.lastMethod="native transition"; a.polls=0
                release(); later(a,60){scan(a)}
                return
            }
            val f=focused(r)
            try {
                if(f!=null && f.isPassword) return finish(a,"SKIPPED: password field focused")
                if(f!=null && visible(f) && real(f) && f.isFocused && f!=n) return finish(a,"ANOTHER FIELD FOCUSED | $detail")
                (f!=null && f==n && visible(f) && real(f) && f.isFocused) ||
                    (n.refresh() && visible(n) && real(n) && n.isFocused)
            } finally {f?.recycle()}
        } finally {r.recycle()}
        if(success) finish(a,"FOCUSED (native) | $detail") else fallback(a,k,detail)
    }
    private fun fallback(a: Attempt,k: Key,detail: String) {
        val n=retained ?: return finish(a,"NO TARGET | $detail")
        val r=root() ?: return finish(a,"NO WINDOW | $detail")
        try {
            if(key(r)!=k) return finish(a,"WINDOW CHANGED | $detail")
            val f=focused(r)
            try { if(f!=null && (f.isPassword || (real(f) && f.isFocused))) return finish(a,"ANOTHER FIELD FOCUSED | $detail") }
            finally {f?.recycle()}
        } finally {r.recycle()}
        // Refresh and re-check the linked semantic alternate before using it.
        val alt=retainedAlt
        val chosen=if(alt!=null && alt.refresh() && key(alt)==k && visible(alt) && action(alt,Node.ACTION_CLICK) &&
            SC.intent(item(alt,0,-1))==a.lastIntent) alt else n
        if(!chosen.refresh() || key(chosen)!=k || !visible(chosen) || !action(chosen,Node.ACTION_CLICK) ||
            (chosen==n && !real(chosen))) return finish(a,"NO SAFE CLICK FALLBACK | $detail")
        click(a,chosen,k,detail,"click")
    }
    private fun retryChanged(a: Attempt,t: Tree,detail: String) {
        if(current(t.key) && a.staleRetries++<2 && SystemClock.uptimeMillis()+80<a.deadline) {
            Log.i(TAG,"Rescan: changed candidate | $detail"); later(a,60){scan(a)}
        } else { inspect(t,SC.classify(t.items,a.allowOpeners)); finish(a,"OPENER CHANGED | $detail") }
    }
    private fun parentMatches(t: Tree,e: Entry): Boolean {
        val parent=e.node.parent
        return try { if(e.parent<0) parent==null else parent!=null && parent==t.entries[e.parent].node }
        finally { parent?.recycle() }
    }
    private fun activate(a: Attempt,t: Tree,c: SC.Candidate,detail: String) {
        val target=c.alternate ?: c.index
        val e=t.entries[target]; val source=t.entries[c.source]
        if(!current(t.key) || !e.node.refresh() || key(e.node)!=t.key || !visible(e.node) || !action(e.node,Node.ACTION_CLICK) ||
            !source.node.refresh() || key(source.node)!=t.key || !visible(source.node) ||
            !parentMatches(t,e) || !parentMatches(t,source)) return retryChanged(a,t,detail)
        val freshTarget=item(e.node,target,e.parent); val freshSource=item(source.node,c.source,source.parent)
        if(freshTarget!=e.item || freshSource!=source.item) {
            // Animation or placeholder changes are accepted only if identity and fresh classification agree.
            if(!SC.stableNode(e.item,freshTarget) || !SC.stableNode(source.item,freshSource)) return retryChanged(a,t,detail)
            val updated=t.items.toMutableList(); updated[target]=freshTarget; updated[c.source]=freshSource
            val r=SC.classify(updated,a.allowOpeners)
            if(r.fields.any { it.native }) return retryChanged(a,t,detail)
            val ranked=(r.fields.filter { !it.native && (it.alternate!=null || SC.safeProxy(updated[it.index],updated[0].box)) }+r.openers)
                .filter { a.clicks==0 || it.intent==a.lastIntent || a.lastIntent==SC.Intent.OTHER }.sortedByDescending { it.score }
            val top=ranked.firstOrNull()
            if(top==null || (top.alternate?:top.index)!=target || top.intent!=c.intent ||
                (ranked.size>1 && top.score-ranked[1].score<5)) return retryChanged(a,t,detail)
        }
        a.lastIntent=c.intent; a.before=state(t)
        Log.i(TAG,"Activation: ${c.reason} | intent=${c.intent} | $detail")
        click(a,e.node,t.key,detail,"semantic click")
    }
    private fun click(a: Attempt,n: Node,k: Key,detail: String,method: String) {
        if(a.clicks>=3 || SystemClock.uptimeMillis()>=a.deadline) return finish(a,"ACTIVATION LIMIT | $detail")
        val now=item(n,0,-1)
        if(a.used.any { (oldKey,old) -> oldKey==k && old.clazz==now.clazz && old.id==now.id &&
            SC.intent(old)==SC.intent(now) && (old.box.overlaps(now.box) || old.id.isNotBlank()) })
            return finish(a,"REPEATED TARGET BLOCKED | $detail")
        a.used.add(k to now)
        if(!current(k)) return finish(a,"WINDOW CHANGED | $detail")
        if(!n.performAction(Node.ACTION_CLICK)) return finish(a,"CLICK REJECTED | $detail")
        a.clicks++; a.waiting=true; a.lastMethod=method; a.polls=0; a.staleRetries=0; a.sparseRetries=0; a.largeRetry=false
        release(); later(a,160){scan(a)}
    }
    /** Structural diagnostics only. Never print labels, hints, messages or entered text. */
    private fun inspect(t: Tree,r: SC.Result) {
        val windows=service.windows
        try {Log.i(INSPECT,"${t.key.pkg} | nodes=${t.items.size} | limited=${t.limited} | windows="+
            windows.joinToString(",") { "${it.id}:${it.type}:active=${it.isActive}:focused=${it.isFocused}" })}
        finally {windows.forEach { it.recycle() }}
        val ranked=(r.fields+r.openers).map { it.index }.toSet()
        val relevant=t.items.filter { it.index in ranked || it.real || it.editorClass || it.click || SC.intent(it)!=SC.Intent.OTHER }
        for(n in (if(relevant.isEmpty()) t.items else relevant).take(100)) {
            val actions=t.entries[n.index].node.actionList.joinToString(",") { it.id.toString() }
            Log.i(INSPECT,"node=${n.index} parent=${n.parent} class=${n.clazz.substringAfterLast('.')} " +
                "intent=${SC.intent(n)} editable=${n.editable} setText=${n.setText} click=${n.click} focus=${n.focusable}/${n.focused} " +
                "visible=${n.visible} enabled=${n.enabled} bounds=${n.box} actions=$actions")
        }
    }
    companion object { private const val TAG="TypeFocus"; private const val INSPECT="TypeFocusInspect" }
}
