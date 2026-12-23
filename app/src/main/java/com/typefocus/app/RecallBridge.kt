package com.typefocus.app

import android.app.KeyguardManager
import android.view.KeyEvent
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window

/** UI bridge never exposes clipboard values to the service or diagnostics. */
@Suppress("DEPRECATION")
internal class RecallBridge(private val service:FocusService,private val main:Handler) {
    private data class Editor(val pkg:String,val window:Int,val node:Node,val bounds:Rect,val id:String,val start:Int,val end:Int,val witness:Int)
    private var editor:Editor?=null
    private var token=0L
    private var open=false
    private var panel:RecallOverlay?=null
    val active get()=open
    fun key(e:KeyEvent)=panel?.key(e)==true
    private var pasteUntil=0L
    private var focusRequested=false
    private fun safe(n:Node,requirePaste:Boolean=true):Boolean = n.isEditable && n.textSelectionStart>=0 && n.textSelectionEnd>=0 && n.isEnabled && n.isVisibleToUser && n.isFocused && !n.isPassword &&
        !FlowRules.risk(n.viewIdResourceName.orEmpty()+" "+n.hintText?.toString().orEmpty()) &&
        (!requirePaste || n.actionList.any { it.id==Node.ACTION_PASTE })
    private fun bounds(n:Node)=Rect().also { n.getBoundsInScreen(it) }
    fun cancel() {
        if(open)service.recallClosed()
        token++;open=false;pasteUntil=0L;focusRequested=false;panel?.dismiss(notify=false);panel=null;editor?.node?.recycle();editor=null
    }
    /** Optional, deliberate native keyboard-copy observation. Read only the
     * selected range of the focused, ordinary editor, not the system clipboard.
     * Never consume the copy/cut key or claim that the app's copy succeeded. */
    fun rememberSelection(pkg:String) {
        if(!RecallStore.settings(service).getBoolean("keyboard_selection",false) || !FlowRules.scanAllowed(pkg) ||
            service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false)return
        val r=service.rootInActiveWindow ?:return
        try {
            if(r.packageName?.toString()!=pkg)return
            val w=r.window ?:return
            try { if(w.type!=Window.TYPE_APPLICATION || !w.isActive || w.displayId!=0)return } finally {w.recycle()}
            val n=r.findFocus(Node.FOCUS_INPUT) ?:return
            try {
                if(!n.isEditable || !n.isFocused || !n.isEnabled || !n.isVisibleToUser || n.isPassword ||
                    FlowRules.risk(n.viewIdResourceName.orEmpty()+" "+n.hintText?.toString().orEmpty()))return
                val text=n.text?.toString() ?:return
                val picked=RecallPolicy.selectedText(text,n.textSelectionStart,n.textSelectionEnd)?:return
                RecallActivity.io.execute { RecallStore.text(service.applicationContext,picked) }
            }finally {n.recycle()}
        }catch(_:RuntimeException){}finally {r.recycle()}
    }
    fun show(pkg:String):Boolean {
        cancel()
        if(!FlowRules.scanAllowed(pkg) || service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false)return false
        val r=service.rootInActiveWindow ?:return false
        try {
            if(r.packageName?.toString()!=pkg)return false
            val w=r.window ?:return false
            try { if(!w.isActive || w.type!=Window.TYPE_APPLICATION || w.displayId!=0)return false }finally {w.recycle()}
            val n=r.findFocus(Node.FOCUS_INPUT)
            try {
                if(n!=null && (n.isPassword || FlowRules.risk(n.viewIdResourceName.orEmpty()+" "+n.hintText?.toString().orEmpty())))return false
                if(n!=null && safe(n,false))editor=Editor(pkg,r.windowId,Node.obtain(n),bounds(n),n.viewIdResourceName.orEmpty(),
                    n.textSelectionStart,n.textSelectionEnd,n.text?.toString()?.hashCode()?:0)
            } finally {n?.recycle()}
        } finally {r.recycle()}
        val current=++token
        open=true
        val overlay=RecallOverlay(service){paste->closed(current,paste)}
        panel=overlay
        if(overlay.show())return true
        cancel()
        return false
    }
    fun valid(id:Long)=open && token==id
    fun closed(id:Long,paste:Boolean) {
        if(!valid(id))return
        open=false;panel=null;service.recallClosed()
        if(!paste){cancel();return}
        if(editor==null){fallback();return}
        pasteUntil=SystemClock.uptimeMillis()+800L
        main.post { attempt(id) }
    }
    fun changed() {
        if(open && service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false)cancel()
        else if(pasteUntil>0)attempt(token)
    }
    fun userInput() { if(pasteUntil>0)fallback() }
    private fun attempt(id:Long) {
        val original=editor?:return
        if(id!=token || pasteUntil==0L)return
        if(SystemClock.uptimeMillis()>pasteUntil || service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false){
            fallback();return
        }
        val r=service.rootInActiveWindow
        if(r==null){main.postDelayed({attempt(id)},40);return}
        try {
            val pkg=r.packageName?.toString()
            if(pkg==service.packageName){main.postDelayed({attempt(id)},40);return}
            if(pkg!=original.pkg || r.windowId!=original.window){fallback();return}
            val w=r.window
            val validWindow=try {w!=null && w.isActive && w.type==Window.TYPE_APPLICATION && w.displayId==0}finally {w?.recycle()}
            if(!validWindow){main.postDelayed({attempt(id)},40);return}
            val n=r.findFocus(Node.FOCUS_INPUT)
            if(n==null){
                // Restore only the exact original editor, only on the original active window,
                // with unchanged text, selection and bounds. Never steal another editor's focus.
                val old=original.node
                if(old.refresh() && old.windowId==original.window && old.isEditable && old.isEnabled && old.isVisibleToUser &&
                    !old.isPassword && !FlowRules.risk(old.viewIdResourceName.orEmpty()+" "+old.hintText?.toString().orEmpty()) &&
                    bounds(old)==original.bounds && old.viewIdResourceName.orEmpty()==original.id &&
                    old.textSelectionStart==original.start && old.textSelectionEnd==original.end &&
                    (old.text?.toString()?.hashCode()?:0)==original.witness && !focusRequested){
                    focusRequested=true
                    old.performAction(Node.ACTION_FOCUS)
                }
                main.postDelayed({attempt(id)},40);return
            }
            try {
                if(n!=original.node || !n.refresh() || !safe(n) || bounds(n)!=original.bounds ||
                    n.viewIdResourceName.orEmpty()!=original.id || n.textSelectionStart!=original.start ||
                    n.textSelectionEnd!=original.end || (n.text?.toString()?.hashCode()?:0)!=original.witness){fallback();return}
                // At most one action. Never overwrite text or retry an accepted paste.
                val ok=n.performAction(Node.ACTION_PASTE)
                BlackBox.add("Recall native paste accepted="+ok)
                cancel()
                if(!ok)message("Copied • use Fn + V")
            } finally {n.recycle()}
        } catch(_:RuntimeException) {fallback()} finally {r.recycle()}
    }
    private fun fallback(){BlackBox.add("Recall clipboard only • editor unavailable or changed");cancel();message("Copied • use Fn + V")}
    private fun message(s:String) { android.widget.Toast.makeText(service,s,android.widget.Toast.LENGTH_SHORT).show() }
}
