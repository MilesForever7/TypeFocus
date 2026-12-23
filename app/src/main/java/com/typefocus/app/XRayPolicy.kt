package com.typefocus.app

/** Pure rules; hardware mapping is based on the verified Titan key probe. */
internal object XRayPolicy {
    const val CAPACITY=26
    fun stationary(dx:Int,dy:Int,clazz:String,from:Int,to:Int)=dx==0 && dy==0 &&
        (clazz.endsWith("ProgressBar") || clazz.endsWith("SeekBar") || from<0 && to<0)

    fun trigger(scan:Int,code:Int,alt:Boolean,shift:Boolean,meta:Boolean):Boolean =
        scan==251 && code==113 && alt && !shift && !meta
    fun keysWithPreferences(previous:List<Char?>,preferred:List<Char?>):List<Char> {
        require(previous.size==preferred.size && previous.size<=CAPACITY)
        val used=mutableSetOf<Char>()
        val slots=previous.map { it?.takeIf { k->k in 'A'..'Z' && used.add(k) } }.toMutableList()
        for(i in slots.indices) if(slots[i]==null) {
            val k=preferred[i]
            if(k!=null && preferred.count { it==k }==1 && k in 'A'..'Z' && used.add(k))slots[i]=k
        }
        for(i in slots.indices)if(slots[i]==null)slots[i]=('A'..'Z').first { it !in used }.also { used.add(it) }
        return slots.map { requireNotNull(it) }
    }
    /** Hard reservations are never handed to an unrelated fallback badge. Fixed,
     * positively resolved bindings win over old display keys. Unavailable slots
     * remain unassigned rather than stealing a taught letter. */
    fun assignReserved(fixed:List<Char?>,prior:List<Char?>,reserved:Set<Char>):List<Char> {
        require(fixed.size==prior.size && fixed.size<=CAPACITY)
        val used=reserved.toMutableSet()
        val assigned=fixed.map { it?.takeIf { k->k in 'A'..'Z' && used.add(k) } }.toMutableList()
        for(i in assigned.indices)if(assigned[i]==null)assigned[i]=prior[i]?.takeIf { it in 'A'..'Z' && used.add(it) }
        for(i in assigned.indices)if(assigned[i]==null)assigned[i]=('A'..'Z').firstOrNull { it !in used }?.also { used.add(it) }
        return assigned.map { it ?:Char.MIN_VALUE }
    }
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
