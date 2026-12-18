package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class XRayPrecisionTest {
    @Test fun prioritizesFunctionalControls() {
        assertEquals(0,XRayPrecision.priority("EditText",true,false,220f,48f))
        assertEquals(0,XRayPrecision.priority("ImageButton",false,false,48f,48f))
        assertTrue(XRayPrecision.priority("ImageButton",false,false,48f,48f) <
            XRayPrecision.priority("ViewGroup",false,false,340f,200f))
        assertTrue(XRayPrecision.ESSENTIAL_CAPACITY<XRayPolicy.CAPACITY)
    }
    @Test fun tightPlacementStaysWithOwner() {
        val anchor=XRayBox(112f,112f,138f,138f)
        val owner=XRayBox(100f,100f,150f,150f)
        val other=XRayBox(150f,100f,200f,150f)
        val screen=XRayBox(0f,0f,360f,400f)
        val badge=requireNotNull(XRayPlacement.precise(anchor,owner,screen,listOf(anchor,other),emptyList(),1f))
        assertTrue(owner.expand(3f).contains(badge))
        assertFalse(badge.overlaps(anchor.core()))
        assertFalse(badge.overlaps(other.core()))
    }
    @Test fun largerBadgePreferredWhenSpaceAllows() {
        val anchor=XRayBox(112f,112f,138f,138f)
        val owner=XRayBox(80f,80f,180f,180f)
        val screen=XRayBox(0f,0f,360f,400f)
        val badge=requireNotNull(XRayPlacement.precise(anchor,owner,screen,listOf(anchor),emptyList(),1f))
        assertEquals(16f,badge.width,0.001f)
        assertTrue(owner.expand(3f).contains(badge))
        assertFalse(badge.overlaps(anchor.core()))
    }
    @Test fun tightGeometryFallsBackWithoutRelaxingSafety() {
        val anchor=XRayBox(112f,112f,138f,138f)
        val owner=XRayBox(100f,100f,150f,150f)
        val other=XRayBox(150f,100f,200f,150f)
        val screen=XRayBox(0f,0f,360f,400f)
        val badge=requireNotNull(XRayPlacement.precise(anchor,owner,screen,listOf(anchor,other),emptyList(),1f))
        assertEquals(15f,badge.width,0.001f)
        assertTrue(owner.expand(3f).contains(badge))
        assertFalse(badge.overlaps(anchor.core()))
        assertFalse(badge.overlaps(other.core()))
    }
    @Test fun insufficientSpaceDoesNotFloat() {
        val owner=XRayBox(0f,0f,10f,10f)
        assertNull(XRayPlacement.precise(owner,owner,owner,listOf(owner),emptyList(),1f))
    }
    @Test fun nearbySiblingGeometry() {
        assertTrue(XRayPrecision.near(XRayBox(0f,0f,30f,30f),XRayBox(32f,0f,60f,30f),8f))
        assertFalse(XRayPrecision.near(XRayBox(0f,0f,30f,30f),XRayBox(60f,0f,90f,30f),8f))
    }
}
