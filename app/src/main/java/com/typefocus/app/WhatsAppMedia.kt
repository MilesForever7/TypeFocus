package com.typefocus.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node

@Suppress("DEPRECATION")
internal object WhatsAppMedia {
    private fun box(n:Node)=Rect().also(n::getBoundsInScreen)
    fun caption(n:Node):Boolean {
        val id=PersonalCatalog.norm(n.viewIdResourceName.orEmpty().substringAfterLast('/'))
        val hint=PersonalCatalog.norm(n.hintText?.toString().orEmpty())
        return n.isVisibleToUser && n.isEnabled && !n.isPassword &&
            (n.isEditable || n.actionList.any { it.id==Node.ACTION_SET_TEXT }) &&
            !Resolution.sensitive(hint,id) && ("caption" in id.split(" ") || hint in setOf("caption","add a caption") || hint.startsWith("add a caption "))
    }
    fun selectedGallery(root:Node):Boolean {
        if(root.packageName?.toString()!="com.whatsapp")return false
        val spinners=root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/gallery_spinner")
        val spinner=try{spinners.count { it.isVisibleToUser }==1}finally{spinners.forEach { it.recycle() }}
        if(!spinner)return false
        val send=root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send_media_btn")
        return try{send.any { it.isVisibleToUser && it.isEnabled }}finally{send.forEach { it.recycle() }}
    }
    fun captionInPicker(root:Node):Node? {
        if(root.packageName?.toString()!="com.whatsapp")return null
        val start=SystemClock.uptimeMillis()
        val send=root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send_media_btn")
        val screen=box(root)
        val b=try{
            val hit=send.singleOrNull { it.isVisibleToUser && it.isEnabled && !it.isPassword && it.isClickable } ?:return null
            box(hit).takeIf { screen.contains(it) && it.centerY()>screen.centerY() } ?:return null
        }finally{send.forEach { it.recycle() }}
        val spinner=root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/gallery_spinner")
        val gallery=try{spinner.count { it.isVisibleToUser && box(it).bottom<b.top }==1}finally{spinner.forEach { it.recycle() }}
        if(!gallery)return null
        val queue=java.util.ArrayDeque<Node>();queue.add(Node.obtain(root))
        val hits=mutableListOf<Node>()
        try{
            var visited=0
            while(queue.isNotEmpty()){
                if(++visited>350 || SystemClock.uptimeMillis()-start>140)return null
                val n=queue.removeFirst()
                try{
                    if(!n.isVisibleToUser || n.windowId!=root.windowId || n.packageName!=root.packageName)continue
                    if(n.isPassword)return null
                    if(caption(n)){
                        val rect=box(n)
                        if(screen.contains(rect) && rect.right<=b.right && rect.left<b.left &&
                            kotlin.math.abs(rect.centerY()-b.centerY())<=maxOf(rect.height(),b.height()))hits.add(Node.obtain(n))
                    }
                    for(i in 0 until n.childCount){
                        if(queue.size+visited>=350)return null
                        n.getChild(i)?.let(queue::add)
                    }
                }finally{n.recycle()}
            }
            return hits.singleOrNull()?.let(Node::obtain)
        }finally{queue.forEach { it.recycle() };hits.forEach { it.recycle() }}
    }
}
