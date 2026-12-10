package com.typefocus.app

/** Pure rules; hardware mapping is based on the verified Titan key probe. */
internal object XRayPolicy {
    const val CAPACITY=26
    fun trigger(scan:Int,code:Int,alt:Boolean,shift:Boolean,meta:Boolean):Boolean =
        scan==251 && code==113 && alt && !shift && !meta
    /** Preserve existing distinct keys, then assign remaining letters in scan order. */
    fun keys(previous:List<Char?>):List<Char> {
        require(previous.size<=CAPACITY)
        val used=mutableSetOf<Char>()
        val slots=previous.map { it?.takeIf { c -> c in 'A'..'Z' && used.add(c) } }.toMutableList()
        for(i in slots.indices) if(slots[i]==null) {
            val next=('A'..'Z').first { it !in used }
            slots[i]=next; used.add(next)
        }
        return slots.map { requireNotNull(it) }
    }
}
