package com.typefocus.app

import kotlin.math.abs

/**
 * Assignment grammar. No live accessibility nodes, app names, or screen text.
 * Geometry proves a sequence only when the caller supplies a shared native
 * parent/collection and compatible control type. Nothing here authorizes a click.
 */
internal object MappingEngine {
    val verbs: Set<Char> get()=Unbound.actions.keys
    val rowKeys=Spatial.picker.toSet()
    private val letters=('A'..'Z').toList()
    data class Cell(val id:Int,val parent:Int,val kind:String,val box:XRayBox,
        val complete:Boolean,val collection:Boolean,val card:Boolean)
    data class Pattern(val slots:Map<Int,Char>,val kind:String)
    private fun similar(a:Float,b:Float,tolerance:Float)=abs(a-b)<=maxOf(tolerance,maxOf(a,b)*.12f)

    /** A real run keeps its physical slots even if a letter is owned by a verb.
     * Do not truncate a line at a missing column or compress a clipped edge. */
    fun grid(cells:List<Cell>,d:Float):Pattern? {
        val possible=cells.groupBy { it.parent to it.kind }.values.mapNotNull { group ->
            if(group.size<3 || group.size>80 || group.none { it.collection || it.card })return@mapNotNull null
            val lines=mutableListOf<MutableList<Cell>>()
            for(c in group.sortedWith(compareBy({it.box.top},{it.box.left}))){
                val line=lines.lastOrNull()
                if(line!=null && abs(line.first().box.top-c.box.top)<=8*d)line.add(c)
                else lines.add(mutableListOf(c))
            }
            val ordered=lines.map { it.sortedBy { c->c.box.left } }
            val reference=ordered.filter { line->line.size>=2 && line.all { it.complete } }
                .maxWithOrNull(compareBy<List<Cell>>({it.size},{it.first().box.height})) ?: return@mapNotNull null
            if(reference.size !in 2..10 || reference.size<3 && ordered.size<2)return@mapNotNull null
            val first=reference.first()
            val width=first.box.width
            val height=first.box.height
            if(height<50*d || width<40*d || reference.any { !similar(it.box.width,width,5*d) || !similar(it.box.height,height,5*d) } ||
                reference.zipWithNext().any { (a,b)->b.box.left<a.box.right || b.box.left-a.box.right>36*d })return@mapNotNull null
            val slots=linkedMapOf<Int,Char>()
            var row=0
            for(line in ordered){
                if(line.zipWithNext().any { (a,b)->b.box.left<a.box.right })return@mapNotNull null
                val columns=line.map { c->reference.indices.singleOrNull { i->abs(reference[i].box.left-c.box.left)<=8*d && similar(width,c.box.width,5*d) } ?: return@mapNotNull null }
                if(columns.distinct().size!=columns.size)return@mapNotNull null
                // An edge with no complete-looking card isn't a usable row.
                val edge=line===ordered.first() || line===ordered.last()
                val eligible=line.filter { it.complete && it.box.height>height*.50f }
                if(eligible.isEmpty())continue
                if(eligible.any { (!edge || it.box.height>height) && !similar(it.box.height,height,8*d) })return@mapNotNull null
                for(c in eligible){
                    val col=columns[line.indexOf(c)]
                    Spatial.grid(row,col)?.let { slots[c.id]=it }
                }
                row++
            }
            if(slots.size<3 || ordered.zipWithNext().any { (a,b)->a.maxOf { it.box.bottom }>b.minOf { it.box.top }+3*d })return@mapNotNull null
            Pattern(slots,"grid")
        }
        // Two competing grids have no globally obvious Q slot.
        return possible.singleOrNull()
    }

    fun horizontal(ids:List<Int>,blocked:Set<Char>):Map<Int,Char> =
        ids.take(26).mapIndexedNotNull { i,id->letters[i].takeUnless { it in blocked }?.let { id to it } }.toMap()

    /**
     * Display assignment only: fixed/direct & structural slots first, then
     * remembered display identities, then discovery-only letters. Hard ownership
     * (points, taught-but-absent, macro and retired keys) is never borrowed.
     * Soft reservations are borrowed only to avoid losing reachability, never
     * interpreted as direct Fn by this allocator.
     */
    fun display(fixed:List<Char?>,structural:List<Char?>,prior:List<Char?>,
        hard:Set<Char>,soft:Set<Char>,chrome:List<Char?> = List(fixed.size){null}):List<Char>{
        require(fixed.size==structural.size && fixed.size==prior.size && fixed.size==chrome.size && fixed.size<=26)
        val used=hard.toMutableSet()
        val out=MutableList<Char?>(fixed.size){null}
        fun fill(values:List<Char?>,avoid:Set<Char> = emptySet()) {
            for(i in out.indices)if(out[i]==null){
                val k=values[i]
                if(k!=null && k in 'A'..'Z' && k !in avoid && used.add(k))out[i]=k
            }
        }
        fill(fixed);fill(structural)
        // Stable chrome gets first refusal, not the first item in a moving feed.
        fill(chrome,soft);fill(prior,soft)
        for(i in out.indices)if(out[i]==null)
            out[i]=letters.firstOrNull { it !in used && it !in soft }?.also { used.add(it) }
        for(i in out.indices)if(out[i]==null)
            out[i]=prior[i]?.takeIf { it in 'A'..'Z' && used.add(it) } ?: letters.firstOrNull { used.add(it) }
        return out.map { it ?: Char.MIN_VALUE }
    }

    /** A resource ID can be sufficient when it names an action, rather than
     * containing 'search' as part of a result row, history, filter, or label. */
    fun searchId(id:String):Boolean {
        val words=PersonalCatalog.norm(id.substringAfterLast('/')).split(' ').filter { it.isNotBlank() }
        if("search" !in words || words.none { it in setOf("icon","button","btn","action","tab","field","bar","box","input","view","edittext") })return false
        return words.none { it in setOf("result","results","item","row","history","suggestion","suggestions","clear","close","cancel","recent","count","filter","label","hint","text","voice","mic","microphone","query","submit","delete") }
    }
    // Essential reserves muscle memory. Only an intentional discovery session
    // (Extended, Teach) may borrow an unused key for a visible choice.
    fun reservations(hard:Set<Char>,fixed:List<Char?>,slots:List<Char?>,discovery:Boolean):Set<Char> =
        if(discovery)hard else hard+((verbs+rowKeys)-fixed.filterNotNull().toSet()-slots.filterNotNull().toSet())

    fun movingPoint(x:Int,y:Int,regions:List<XRayBox>)=regions.any {
        x>=it.left && x<it.right && y>=it.top && y<it.bottom
    }

    fun ownership(fixed:Char?,display:Char):Boolean=fixed==display
    fun eligibleChrome(path:List<XRayContext.Part>,functional:Boolean,editable:Boolean):Boolean {
        if(!functional || editable || path.size<2 || path.last().id.isBlank() || path.any { it.collection })return false
        val words=path.dropLast(1).takeLast(4).flatMap { it.tokens }
        return words.any { it in setOf("toolbar","navigation","nav","rail","actionbar","action","header","tabbar","tabs","composer","bottom","top") } &&
            words.none { it in setOf("row","item","card","post","comment","message","result","results","feed","bubble") }
    }

    /** Bounded runtime-only memory. Identity can preserve a letter, never a node
     * or an action. No screen text or persistent storage. */
    class ChromeMemory(private val maxSurfaces:Int=16){
        private val surfaces=LinkedHashMap<String,Map<String,Char>>(16,.75f,true)
        fun get(surface:String):Map<String,Char> = surfaces[surface].orEmpty()
        fun remember(surface:String,observed:Map<String,Char>){
            if(observed.isEmpty())return
            val old=surfaces[surface].orEmpty()
            // Keep the most recent owner of each slot; a later screen may legitimately
            // claim a temporary letter for a fixed sequence instead.
            val merged=(old.filterKeys { it !in observed }.filterValues { it !in observed.values } + observed).entries.toList().takeLast(26)
                .associate { it.key to it.value }
            surfaces[surface]=merged
            while(surfaces.size>maxSurfaces)surfaces.remove(surfaces.keys.first())
        }
        fun clear()=surfaces.clear()
    }
}
