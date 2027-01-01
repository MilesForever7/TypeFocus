package com.typefocus.app

import kotlin.math.abs

/**
 * Discovery is independent of dispatch. All visible structure participates,
 * including non-actionable collection wrappers. A slot with no proven native
 * primary action is deliberately empty; never guess which child opens a row.
 */
internal object StructureTree {
    data class Part(val id:Int,val parent:Int,val box:XRayBox,val kind:String,
        val collection:Boolean=false,val actionable:Boolean=false,val eligible:Boolean=false,
        val primary:Boolean=false,val hash:Int=0,val originalHeight:Float=box.height)
    data class Row(val owner:Int,val members:Set<Int>,val target:Int?,val slot:Int,val witness:Int)
    data class Run(val parent:Int,val rows:List<Row>,val clipped:Set<Int>)
    private fun size(b:XRayBox)=b.width*b.height
    private fun similar(a:Float,b:Float,d:Float)=abs(a-b)<=maxOf(8*d,maxOf(a,b)*.22f)

    fun rows(parts:List<Part>,d:Float):Run? {
        val children=parts.groupBy { it.parent }
        fun subtree(p:Part):List<Part>{
            val out=ArrayList<Part>();out.add(p)
            var i=0
            while(i<out.size)out.addAll(children[out[i++].id].orEmpty())
            return out
        }
        val proposals=parts.filter { it.collection }.mapNotNull { collection->
            // Collection may contain one transparent native wrapper.
            var siblings=children[collection.id].orEmpty()
            repeat(2){ if(siblings.size==1 && !siblings[0].actionable && !siblings[0].collection)
                siblings=children[siblings[0].id].orEmpty() }
            val wide=siblings.filter { p->!p.collection && p.box.width>=collection.box.width*.80f &&
                p.box.height>=12*d && collection.box.contains(p.box) }
            if(wide.size<2)return@mapNotNull null
            val ordered=wide.sortedBy { it.box.top }
            if(ordered.zipWithNext().any { (a,b)->a.box.bottom>b.box.top+1*d })return@mapNotNull null
            // Use comparable siblings rather than interpreting a filter strip, ad
            // or clipped edge as the first item. Horizontal child runs are chrome.
            val candidates=ordered.map { p->p to subtree(p) }.filter { (p,sub)->
                val acts=sub.filter { it.actionable && p.box.contains(it.box) }
                val horizontal=acts.filter { it.box.width<p.box.width*.45f && it.box.height>=p.box.height*.55f }
                val line=horizontal.sortedBy { it.box.left }
                !(line.size>=3 && line.zipWithNext().all { (a,b)->a.box.right<=b.box.left+1*d &&
                    abs(a.box.cy-b.box.cy)<=6*d }) && acts.isNotEmpty()
            }
            if(candidates.size<2)return@mapNotNull null
            val reference=candidates.sortedByDescending { it.first.originalHeight }.maxByOrNull { (p,_)->candidates.count { (q,_)->
                p.kind==q.kind && similar(p.box.height,q.box.height,d) } }!!.first
            val family=candidates.filter { it.first.kind==reference.kind }
            if(family.size<2)return@mapNotNull null
            val typical=family.map { it.first.originalHeight }.sorted()[family.size/2]
            fun clippedEdge(p:Part):Boolean {
                val edge=abs(p.box.top-collection.box.top)<=3*d || abs(p.box.bottom-collection.box.bottom)<=3*d
                val expected=if(edge && family.size>=3)maxOf(typical,p.originalHeight) else p.originalHeight
                return p.box.height*2<=expected
            }
            val full=family.filterNot { clippedEdge(it.first) }
            if(full.isEmpty())return@mapNotNull null
            val clipped=family.filter { clippedEdge(it.first) }
                .flatMap { it.second.map(Part::id) }.toSet()
            val rows=full.mapIndexed { slot,(p,sub)->
                val actions=sub.filter { it.actionable && it.eligible && p.box.contains(it.box) }
                // A primary action must cover the row (including a same-size
                // delegate) or explicitly advertise opening the object.
                val target=actions.firstOrNull { it.id==p.id }
                    ?: actions.filter { size(it.box)>=size(p.box)*.80f }.singleOrNull()
                    ?: actions.filter { it.primary }.singleOrNull()
                Row(p.id,sub.map(Part::id).toSet(),target?.id,slot,sub.fold(1){h,n->31*h+n.hash})
            }
            Run(collection.id,rows,clipped)
        }
        val ranked=proposals.sortedByDescending { it.rows.size }
        return ranked.firstOrNull()?.takeIf { MenuShape.dominant(it.rows.size,ranked.getOrNull(1)?.rows?.size ?:0) }
    }

    /** Small vertical native menu rows; never collect unrelated screen controls. */
    fun vertical(items:List<MenuShape.Item>,d:Float):List<Int> {
        val groups=items.groupBy { it.parent }.values.mapNotNull { group->
            val sorted=group.sortedBy { it.t };val first=sorted.first()
            if(sorted.size !in 2..26 || sorted.any { it.h<24*d || it.h>140*d ||
                    it.w<80*d || abs(it.l-first.l)>12*d || abs(it.r-first.r)>16*d } ||
                sorted.zipWithNext().any { (a,b)->a.b>b.t || b.t-a.b>32*d })null
            else sorted.map { it.index }
        }
        return groups.singleOrNull().orEmpty()
    }
    fun openIntent(label:String):Boolean {
        val normalized=PersonalCatalog.norm(label)
        return normalized in setOf("open chat","open conversation","open thread","open item","open document","open file","open message","open email","open details","view details") ||
            listOf("open chat with ","open conversation with ","chat with ","open thread with ").any { normalized.startsWith(it) && normalized.length>it.length }
    }
    fun slots(ids:List<Int?>,blocked:Set<Char>):Map<Int,Char> =
        ids.take(Spatial.picker.length).mapIndexedNotNull { i,id->id?.let { n->Spatial.picker[i].takeUnless { it in blocked }?.let { n to it } } }.toMap()
}
