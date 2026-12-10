package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class XRayPlacementTest {
    @Test fun iconCenterRemainsVisible() {
        val clip=XRayBox(0f,0f,360f,400f)
        val icon=XRayBox(100f,80f,140f,120f)
        val chip=requireNotNull(XRayPlacement.place(icon,clip,listOf(icon),emptyList(),1f))
        assertTrue(clip.contains(chip))
        assertFalse(chip.overlaps(icon.core()))
        assertEquals(15f,chip.width,0.001f)
    }
    @Test fun edgeAndAdjacentIconSafety() {
        val clip=XRayBox(0f,0f,120f,80f)
        val icon=XRayBox(0f,0f,30f,30f)
        val next=XRayBox(30f,0f,60f,30f)
        val chip=requireNotNull(XRayPlacement.place(icon,clip,listOf(icon,next),emptyList(),1f))
        assertTrue(clip.contains(chip))
        assertFalse(chip.overlaps(icon.core()))
        assertFalse(chip.overlaps(next.core()))
    }
    @Test fun densityAndCollision() {
        val clip=XRayBox(0f,0f,720f,800f)
        val icon=XRayBox(200f,160f,280f,240f)
        val a=requireNotNull(XRayPlacement.place(icon,clip,listOf(icon),emptyList(),2f))
        val b=requireNotNull(XRayPlacement.place(icon,clip,listOf(icon),listOf(a),2f))
        assertEquals(30f,a.width,0.001f)
        assertFalse(a.overlaps(b))
    }
    @Test fun tinyViewportFailsClosed() {
        val box=XRayBox(0f,0f,10f,10f)
        assertNull(XRayPlacement.place(box,box,listOf(box),emptyList(),1f))
    }
}
