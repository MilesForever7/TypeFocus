package com.typefocus.app

/** Pure screen-pixel geometry; density controls badge size and margins. */
internal data class XRayBox(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    val width get()=right-left
    val height get()=bottom-top
    fun contains(b:XRayBox)=b.left>=left && b.top>=top && b.right<=right && b.bottom<=bottom
    fun overlaps(b:XRayBox)=left<b.right && right>b.left && top<b.bottom && bottom>b.top
    fun expand(n:Float)=XRayBox(left-n,top-n,right+n,bottom+n)
    fun core():XRayBox {
        val x=width*0.23f; val y=height*0.23f
        return XRayBox(left+x,top+y,right-x,bottom-y)
    }
}
internal object XRayPlacement {
    fun place(anchor:XRayBox,clip:XRayBox,obstacles:List<XRayBox>,placed:List<XRayBox>,density:Float):XRayBox? {
        if(density<=0 || anchor.width<=0 || anchor.height<=0 || clip.width<=0 || clip.height<=0) return null
        val size=15f*density
        val half=size/2
        val gap=2f*density
        // Prefer immediately outside corners, then edge-aligned corners, never centre.
        val points=listOf(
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
