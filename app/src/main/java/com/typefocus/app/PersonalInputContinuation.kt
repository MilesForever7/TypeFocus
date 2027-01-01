package com.typefocus.app

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window
import java.util.ArrayDeque

/** Bounded, explicit search continuation; never clicks an arbitrary field or types text. */
@Suppress("DEPRECATION")
internal class PersonalInputContinuation(private val service:AccessibilityService,private val main:Handler) {
    private var pending:Runnable?=null
    private var token=0L
    fun cancel() { token++; pending?.let { main.removeCallbacks(it) };pending=null }
    private fun editable(n:Node)=n.isEditable || n.actionList.any { it.id==Node.ACTION_SET_TEXT }
    private fun isSearch(n:Node):Boolean {
        val id=PersonalCatalog.norm(n.viewIdResourceName.orEmpty().substringAfterLast('/'))
        val hint=PersonalCatalog.norm(n.hintText?.toString().orEmpty())
        return !n.isPassword && editable(n) && n.isEnabled && n.isVisibleToUser &&
            (id.split(' ').any { it in setOf("search","omnibox") } || id in setOf("url bar","address bar") ||
                n.contentDescription?.toString()?.startsWith("Search",true)==true || hint=="search" || hint.startsWith("search ") || hint in setOf("search in library","search in downloads","search your library","filter songs","filter downloads","find contacts","find a contact","search contacts") || SearchEvidence.embedded(n))
    }
    fun start(pkg:String,action:String) {
        cancel()
        val generation=token
        val session=BlackBox.session()
        var requested=false
        val deadline=SystemClock.uptimeMillis()+900L
        fun attempt() {
            if(token!=generation)return
            if(SystemClock.uptimeMillis()>=deadline){
                if(BlackBox.session()==session)BlackBox.flag("input follow-up deadline")
                return
            }
            val result=try { focus(pkg,action,requested) } catch(_:RuntimeException) { "unavailable" }
            Log.i("TypeFocusPerf","input continuation "+action+" "+result)
            if(result=="focus requested")requested=true
            val retry=result in setOf("waiting","focus requested") && SystemClock.uptimeMillis()+85<deadline
            if(BlackBox.session()==session && !retry){
                if(result=="already focused")BlackBox.add("search field focused")
                else BlackBox.flag("input follow-up "+result)
            }
            if(retry) {
                val task=Runnable { pending=null; attempt() };pending=task;main.postDelayed(task,85L)
            }
        }
        val task=Runnable { pending=null;attempt() };pending=task;main.postDelayed(task,40L)
    }
    private fun focus(pkg:String,action:String,requested:Boolean):String {
        if(service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false)return "cancelled • device locked"
        val r=service.rootInActiveWindow ?: return "waiting"
        val queue=ArrayDeque<Node>()
        val candidates=ArrayList<Node>()
        val deadline=SystemClock.uptimeMillis()+160L
        try {
            val w=r.window
            val valid=try { w!=null && w.isActive && w.type==Window.TYPE_APPLICATION && w.displayId==0 &&
                r.packageName?.toString()==pkg } finally { w?.recycle() }
            if(!valid)return if(r.packageName?.toString()==pkg) "waiting" else "cancelled • app changed"
            queue.add(Node.obtain(r))
            var visited=0
            while(queue.isNotEmpty()) {
                if(visited>=500 || SystemClock.uptimeMillis()>=deadline)return "waiting"
                val n=queue.removeFirst()
                try {
                    visited++
                    if(n.windowId!=r.windowId || n.packageName!=r.packageName || !n.isVisibleToUser)continue
                    if(n.isPassword)return "cancelled • protected field"
                    if(editable(n) && n.isFocused) {
                        val imeSearch=android.os.Build.VERSION.SDK_INT>=33 &&
                            (service.inputMethod as? SmartInputMethod)?.currentInputEditorInfo?.let { info->
                                info.packageName==pkg && (info.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION)==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                            }==true
                        return if(isSearch(n) || imeSearch && !Resolution.sensitive(n.hintText?.toString().orEmpty(),n.viewIdResourceName.orEmpty())) "already focused" else "cancelled • other editor focused"
                    }
                    if(isSearch(n) && n.actionList.any { it.id==Node.ACTION_FOCUS })candidates.add(Node.obtain(n))
                    for(i in 0 until n.childCount) {
                        if(visited+queue.size>=500 || SystemClock.uptimeMillis()>=deadline)return "waiting"
                        n.getChild(i)?.let { queue.add(it) }
                    }
                } finally { n.recycle() }
            }
            if(candidates.isEmpty() || requested)return "waiting"
            val n=candidates.singleOrNull() ?: return "ambiguous"
            val fresh=service.rootInActiveWindow ?: return "cancelled • window lost"
            try {
                if(fresh.windowId!=r.windowId || fresh.packageName!=r.packageName || !n.refresh() || !isSearch(n))return "cancelled • target changed"
                val accepted=n.performAction(Node.ACTION_FOCUS)
                return if(accepted) "focus requested" else "rejected"
            } finally { fresh.recycle() }
        } finally { queue.forEach { it.recycle() };candidates.forEach { it.recycle() };r.recycle() }
    }
}
