package com.typefocus.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node

/** Some accessibility providers expose a search icon inside an otherwise anonymous editor. */
@Suppress("DEPRECATION")
internal object SearchEvidence {
    fun embedded(n:Node):Boolean {
        if(n.isPassword || !n.isEnabled || !n.isVisibleToUser ||
            !(n.isEditable || n.actionList.any { it.id==Node.ACTION_SET_TEXT }) ||
            n.childCount !in 1..8)return false
        val start=SystemClock.uptimeMillis()
        val box=Rect().also(n::getBoundsInScreen)
        var hits=0
        val queue=java.util.ArrayDeque<Pair<Node,Int>>()
        try{
            for(i in 0 until n.childCount)queue.add((n.getChild(i) ?: return false) to 1)
            var visited=0
            while(queue.isNotEmpty()){
                if(++visited>16 || SystemClock.uptimeMillis()-start>20)return false
                val (child,depth)=queue.removeFirst()
                try{
                    if(child.isPassword || child.isEditable)return false
                    val label=PersonalCatalog.norm(child.contentDescription?.toString().orEmpty())
                    val id=PersonalCatalog.norm(child.viewIdResourceName.orEmpty().substringAfterLast('/'))
                    val b=Rect().also(child::getBoundsInScreen)
                    if(child.isVisibleToUser && box.contains(b) && (label=="search" || id in setOf("search icon","search button")))hits++
                    if(depth<3)for(i in 0 until child.childCount){
                        if(queue.size+visited>=16)return false
                        queue.add((child.getChild(i) ?: return false) to (depth+1))
                    }
                }finally{child.recycle()}
            }
        }finally{queue.forEach { it.first.recycle() }}
        return hits==1
    }
}
