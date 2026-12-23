package com.typefocus.app

/** Pure screen-pixel geometry; density controls badge size and margins. */
internal data class XRayBox(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    val width get()=right-left
    val height get()=bottom-top
    val cx:Float get()=(left+right)/2f
    val cy:Float get()=(top+bottom)/2f
    fun contains(b:XRayBox)=b.left>=left && b.top>=top && b.right<=right && b.bottom<=bottom
    fun overlaps(b:XRayBox)=left<b.right && right>b.left && top<b.bottom && bottom>b.top
    fun expand(n:Float)=XRayBox(left-n,top-n,right+n,bottom+n)
    fun core():XRayBox {
        val x=width*0.23f; val y=height*0.23f
        return XRayBox(left+x,top+y,right-x,bottom-y)
    }
}
internal object XRayPlacement {
    /** A badge must belong to its owner, stay close to its visual anchor and
     * avoid other compact targets. A failed placement is safer than a floating label. */
    fun precise(anchor:XRayBox,owner:XRayBox,clip:XRayBox,obstacles:List<XRayBox>,placed:List<XRayBox>,density:Float,preferred:Float=16f):XRayBox? {
        if(density<=0 || anchor.width<=0 || anchor.height<=0 || owner.width<=0 || owner.height<=0) return null
        // Prefer the larger badge, but preserve the proven 15dp geometry when
        // a tight owner or adjacent icon cannot safely accommodate it.
        if(preferred>16f)preciseSize(anchor,owner,clip,obstacles,placed,density,preferred)?.let { return it }
        return preciseSize(anchor,owner,clip,obstacles,placed,density,16f)
            ?: preciseSize(anchor,owner,clip,obstacles,placed,density,15f)
    }

    private fun preciseSize(anchor:XRayBox,owner:XRayBox,clip:XRayBox,obstacles:List<XRayBox>,placed:List<XRayBox>,density:Float,size:Float):XRayBox? {
        val side=size*density
        val half=side/2
        val gap=1.5f*density
        val allowance=3f*density
        val cornerGap=2f*density
        val points=listOf<Pair<Float,Float>>(
            anchor.right+cornerGap to anchor.top-cornerGap,
            anchor.left-cornerGap to anchor.top-cornerGap,
            anchor.right+cornerGap to anchor.bottom+cornerGap,
            anchor.left-cornerGap to anchor.bottom+cornerGap,
            anchor.right to anchor.top,
            anchor.left to anchor.top,
            anchor.right to anchor.bottom,
            anchor.left to anchor.bottom,
            anchor.right-half to anchor.top+half,
            anchor.left+half to anchor.top+half,
            anchor.right-half to anchor.bottom-half,
            anchor.left+half to anchor.bottom-half,
            anchor.right+half+gap to anchor.cy,
            anchor.left-half-gap to anchor.cy,
            anchor.cx to anchor.top-half-gap,
            anchor.cx to anchor.bottom+half+gap
        )
        val core=anchor.core()
        for((x,y) in points) {
            val b=XRayBox(x-half,y-half,x+half,y+half)
            if(!clip.contains(b) || !owner.expand(allowance).contains(b)) continue
            if(core.overlaps(b) || placed.any { it.overlaps(b.expand(gap)) }) continue
            if(obstacles.any { other -> other!=anchor && other.core().overlaps(b) }) continue
            return b
        }
        return null
    }

    fun place(anchor:XRayBox,clip:XRayBox,obstacles:List<XRayBox>,placed:List<XRayBox>,density:Float,preferred:Float=16f):XRayBox? {
        if(density<=0 || anchor.width<=0 || anchor.height<=0 || clip.width<=0 || clip.height<=0) return null
        val size=15f*density
        val half=size/2
        val gap=2f*density
        // Prefer immediately outside corners, then edge-aligned corners, never centre.
        val points=listOf<Pair<Float,Float>>(
            anchor.right+half+gap to anchor.top+half,
            anchor.left-half-gap to anchor.top+half,
            anchor.right-half to anchor.top-half-gap,
            anchor.left+half to anchor.top-half-gap,
            anchor.right-half to anchor.bottom+half+gap,
            anchor.left+half to anchor.bottom+half+gap,
            anchor.right to anchor.top,
            anchor.left to anchor.top,
            anchor.right to anchor.bottom,
            anchor.left to anchor.bottom,
            anchor.right-half to anchor.top+half,
            anchor.left+half to anchor.top+half,
            anchor.right-half to anchor.bottom-half,
            anchor.left+half to anchor.bottom-half
        )
        val protected=(obstacles+anchor).map { it.core() }
        for((x,y) in points) {
            val b=XRayBox(x-half,y-half,x+half,y+half)
            if(!clip.contains(b) || protected.any { it.overlaps(b) } ||
                placed.any { it.overlaps(b.expand(gap)) }) continue
            return b
        }
        return null
    }
}
