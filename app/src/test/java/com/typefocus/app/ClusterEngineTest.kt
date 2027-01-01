package com.typefocus.app

import org.junit.Assert.*
import org.junit.Test

class ClusterEngineTest {
    private val screen=XRayBox(0f,0f,400f,600f)
    private fun p(i:Int,b:XRayBox,col:Boolean=false,id:String="")=XRayContext.Part(i,id,"View",col,b)
    private val root=p(1,screen)
    private val col=p(2,XRayBox(0f,70f,400f,550f),true)
    private fun e(path:List<XRayContext.Part>,target:Boolean=false,key:Char?=null,identity:Int=0,full:Boolean=true,native:Boolean=true,edit:Boolean=false)=
        ClusterEngine.Evidence(path,path.last().box,path.last().box,target,edit,key,identity,native,full,identity+path.last().index)
    private fun item(i:Int,top:Float,identity:Int,role:Char='P',full:Boolean=true):List<ClusterEngine.Evidence>{
        val row=p(i,XRayBox(10f,top,390f,top+90))
        val play=p(i+1,XRayBox(30f,top+20,80f,top+70))
        val text=p(i+2,XRayBox(110f,top+20,300f,top+70))
        return listOf(e(listOf(root,col,row),full=full),e(listOf(root,col,row,play),true,role),e(listOf(root,col,row,text),identity=identity))
    }
    private fun fixture()=listOf(e(listOf(root)),e(listOf(root,col)))+item(10,90f,111)+item(20,200f,222)
    private fun plan(es:List<ClusterEngine.Evidence>)=ClusterEngine.analyze(es,screen,null,1f)
    @Test fun twoOwnedObjects() {
        val result=plan(fixture())
        assertEquals("verified sibling objects",result.reason)
        assertEquals(listOf(10,20),result.items.map { it.root })
        assertEquals(listOf('P','P'),result.items.flatMap { it.actions }.map { it.key })
        assertEquals(result,plan(fixture().reversed()))
    }
    @Test fun noIdentityNoObjects(){assertTrue(plan(fixture().map { it.copy(identity=0) }).items.isEmpty())}
    @Test fun sameIdentityNoObjects(){assertTrue(plan(fixture().map { if(it.identity!=0)it.copy(identity=111) else it }).items.isEmpty())}
    @Test fun overlappingSiblingRejected(){assertTrue(plan(listOf(e(listOf(root)),e(listOf(root,col)))+item(10,90f,111)+item(20,140f,222)).items.isEmpty())}
    @Test fun missingNativeActionRejected(){assertTrue(plan(fixture().map { if(it.index==21)it.copy(native=false) else it }).items.isEmpty())}
    @Test fun actionOutsideTreeCannotBeAssigned(){
        val outside=p(90,XRayBox(20f,110f,60f,150f))
        assertTrue(plan(fixture()+e(listOf(root,outside),true,'F')).items.isEmpty())
    }
    @Test fun partialEdgeDoesNotShiftUnprovenFullSlot(){
        assertTrue(plan(listOf(e(listOf(root)),e(listOf(root,col)))+item(10,90f,111)+item(20,200f,0)+item(30,310f,333)).items.isEmpty())
    }
    @Test fun partialEdgeSkipped(){
        val result=plan(fixture()+item(30,460f,333,full=false))
        assertEquals(2,result.items.size)
    }
    @Test fun exactRoleOnly(){
        assertEquals('P',ClusterEngine.role("voice_play_button","Play",""))
        assertEquals('L',ClusterEngine.role("","Like",""))
        assertEquals('F',ClusterEngine.role("forward_button","",""))
        assertNull(ClusterEngine.role("like_button","Send payment",""))
        assertNull(ClusterEngine.role("play_button","Unknown",""))
        assertNull(ClusterEngine.role("delete_button","",""))
    }
    @Test fun actionChangeInvalidatesPlan(){
        val base=plan(fixture())
        val changed=plan(fixture().map { if(it.index==21)it.copy(signature=999) else it })
        assertNotEquals(base,changed)
    }
    @Test fun nativeComposerAndNavigation(){
        val toolbar=p(30,XRayBox(0f,0f,400f,60f),id="toolbar")
        val composer=p(40,XRayBox(0f,550f,400f,600f),id="composer")
        val t1=p(31,XRayBox(0f,0f,50f,50f))
        val t2=p(32,XRayBox(340f,0f,400f,50f))
        val editor=p(41,XRayBox(0f,550f,300f,600f))
        val attach=p(42,XRayBox(340f,550f,400f,600f))
        val es=fixture()+listOf(e(listOf(root,toolbar)),e(listOf(root,toolbar,t1),true),e(listOf(root,toolbar,t2),true),
            e(listOf(root,composer)),e(listOf(root,composer,editor),true,edit=true),e(listOf(root,composer,attach),true))
        assertTrue(plan(es).regions.any { it.kind==ClusterEngine.Kind.COMPOSER })
        assertTrue(plan(es).regions.any { it.kind==ClusterEngine.Kind.NAVIGATION })
    }
    @Test fun noCollectionNoObjects(){assertTrue(plan(fixture().map { x->x.copy(path=x.path.map { it.copy(collection=false) }) }).items.isEmpty())}
}
