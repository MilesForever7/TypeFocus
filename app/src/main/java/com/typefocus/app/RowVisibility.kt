package com.typefocus.app

internal object RowVisibility {
    // Only infer clipped outer rows when at least two comparable complete-looking peers agree.
    fun slots(heights:List<Int>):List<Int>{
        if(heights.size<3)return heights.indices.toList()
        val peers=heights.sorted()
        val median=peers[peers.size/2]
        if(median<=0 || peers.count { it.toDouble() in median*0.8..median*1.2 }<2)return heights.indices.toList()
        return heights.indices.filter { i->(i!=0 && i!=heights.lastIndex) || MenuShape.visible(median,heights[i]) }
    }
}
