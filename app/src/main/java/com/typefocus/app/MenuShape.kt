package com.typefocus.app

/** The before/after filter runs first. Only accept one unambiguous group. */
internal object MenuShape {
    data class Item(val index:Int,val parent:Int,val l:Int,val t:Int,val r:Int,val b:Int,val semantic:Boolean){
        val w get()=r-l
        val h get()=b-t
    }
    data class Pick(val ids:List<Int>,val horizontal:Boolean) {
        val letters get()=if(horizontal)Spatial.headers else Spatial.positions(0)
    }
    fun detect(items:List<Item>,width:Int,height:Int,dp:Float):Pick? {
        if(width<=0 || height<=0 || dp<=0f)return null
        val groups=items.filter { it.h>=24*dp && it.h<=104*dp && it.w>=24*dp }.groupBy { it.parent }
        val possible=groups.values.mapNotNull { members->
            if(members.size !in 2..26)return@mapNotNull null
            val rows=members.sortedBy { it.t }
            val first=rows.first()
            val vertical=rows.all { it.w>=width*.34f && kotlin.math.abs(it.l-first.l)<=12*dp &&
                kotlin.math.abs(it.r-first.r)<=12*dp } &&
                rows.zipWithNext().all { (a,b)->b.t>=a.b && b.t-a.b<=28*dp }
            if(vertical && (rows.any { it.semantic } || first.w<width*.92f ||
                first.t>height*.18f && rows.last().b>=height*.73f))
                return@mapNotNull Pick(rows.map { it.index },false)
            val line=members.sortedBy { it.l }
            if(line.size<=8 && line.all { it.w<=width*.42f && it.b<height*.26f &&
                    kotlin.math.abs(it.t+it.b-first.t-first.b)<=20*dp } &&
                line.zipWithNext().all { (a,b)->a.r<=b.l } && line.any { it.semantic })
                Pick(line.map { it.index },true) else null
        }
        return possible.singleOrNull()
    }
    fun dominant(top:Int,runner:Int)=top>=2 && (runner==0 || top>=2*runner)
    fun visible(full:Int,shown:Int)=full>0 && shown>0 && shown.toLong()*5>=full.toLong()*3
    fun menuKeys(horizontal:Boolean,count:Int)=
        (if(horizontal)Spatial.headers else Spatial.positions(0)).take(count).toList()
    fun xPositions(left:Int,right:Int)=listOf(50,38,62,26,74).map { left+(right-left)*it/100 }
    fun localFirst(hasLocal:Boolean,elsewhere:Boolean)=!hasLocal && elsewhere
    fun stableRow(sameNode:Boolean,sameStamp:Boolean,sameContent:Boolean,drift:Int,tolerance:Int)=
        sameNode && sameStamp && sameContent && drift in 0..tolerance
    fun buffered(age:Long)=age in 0..450L
}

