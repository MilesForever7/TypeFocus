package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class UniversalActionTest {
    private fun part(i:Int,id:String,b:XRayBox,cls:String="View")=XRayContext.Part(i,id,cls,false,b)
    private val root=part(0,"root",XRayBox(0f,0f,1080f,1200f))
    private fun action(i:Int,id:String,b:XRayBox,count:Boolean=false,cls:String="Button",parent:XRayContext.Part=root,
                       named:Boolean=true,checked:Boolean=false,profile:String="",role:Boolean=true):XRayContext.SurfaceAction {
        val leaf=part(i,id,b,cls)
        val path=if(parent==root)listOf(root,leaf) else listOf(root,parent,leaf)
        return XRayContext.SurfaceAction(XRayContext.Item(i,path,false,role),false,count,named,checked,profile)
    }
    @Test fun fiveRealButtonsAndOverflowSurviveWithNoNumericTextAvailable(){
        val ids=listOf("like_button","like_count","comment_button","comment_count","","repost_count",
            "direct_share_button","ufi_text_component","save_button","save_count","more_button")
        val controls=ids.mapIndexed { i,id->
            val y=299f+(i/2)*133f
            if(i%2==0)action(i+1,id,XRayBox(823f,y,901f,y+78),cls=if(i==0)"ViewGroup" else "ImageView",role=i !in setOf(0,4))
            else action(i+1,id,XRayBox(823f,y+78,901f,y+133))
        }
        assertEquals(setOf(2,4,6,8,10),XRayContext.secondary(controls,2.75f).keys)
    }
    @Test fun nestedVerticalAlternationWorksWithNoIds(){
        val rail=(0..4).flatMap { i->
            val y=i*54f
            val a=XRayBox(10f,y,44f,y+32)
            val b=XRayBox(10f,y+32,44f,y+54)
            listOf(action(10+i,"",a,parent=part(30+i,"",a),cls="ImageView",role=false,named=false),
                action(20+i,"",b,true,parent=part(40+i,"",b)))
        }
        assertEquals((20..24).toSet(),XRayContext.secondary(rail,1f).keys)
        assertTrue(XRayContext.secondary(rail.take(2),1f).isEmpty())
    }
    @Test fun horizontalBarAndIndependentAction(){
        val bar=(0..3).flatMap { i->
            val x=i*78f
            listOf(action(10+i,"",XRayBox(x,10f,x+40,50f),cls="ImageView"),
                action(20+i,"",XRayBox(x+40,10f,x+65,50f),true))
        }+action(50,"more",XRayBox(320f,10f,360f,50f))
        assertEquals((20..23).toSet(),XRayContext.secondary(bar,1f).keys)
    }
    @Test fun keepNumericChoicesAndToggles(){
        for(role in listOf("keypad","dialpad","calculator","quantity","price","rating","option","calendar","pagination","variant")){
            val parent=part(66,role,XRayBox(0f,0f,360f,40f))
            val bar=(0..3).flatMap { i->
                val x=i*80f
                listOf(action(10+i,"minus",XRayBox(x,0f,x+40,40f),parent=parent),
                    action(20+i,"count",XRayBox(x+40,0f,x+65,40f),true,parent=parent))
            }
            assertTrue(role,XRayContext.secondary(bar,1f).isEmpty())
        }
        val button=action(2,"toggle",XRayBox(0f,0f,40f,40f))
        assertTrue(XRayContext.secondary(listOf(button,action(3,"count",XRayBox(0f,40f,40f,60f),true,checked=true)),1f).isEmpty())
    }
    @Test fun rawNumbersInEqualSizeAnonymousGridAreSelectable(){
        val buttons=(0..11).map { i->
            val x=(i%3)*50f;val y=(i/3)*50f
            action(i+1,"",XRayBox(x,y,x+48,y+48),i !in setOf(9,11))
        }
        assertTrue(XRayContext.secondary(buttons,1f).isEmpty())
    }
    @Test fun formattedCountsAndRealLabels(){
        listOf("4,269","18.2K","3.4M views","3 471","१२३","Reposts 17","View all 12 comments").forEach {
            assertTrue(it,XRayContext.countOnly(it,""))
        }
        listOf("₹499","3 of 5","4:02","Reply","Add 5","4 stars","42%","2 seats").forEach {
            assertFalse(it,XRayContext.countOnly(it,""))
        }
        assertFalse(XRayContext.countOnly("46","Share"))
        assertFalse(XRayContext.countOnly("",""))
    }
    @Test fun profileNeedsMatchingDestinationAndNoStory(){
        val avatar=action(2,"profile_photo",XRayBox(0f,0f,38f,38f),profile=XRayContext.profileKey("","Profile picture of sam"))
        val author=action(3,"username",XRayBox(42f,0f,180f,38f),profile=XRayContext.profileKey("@Sam",""))
        assertEquals(setOf(2),XRayContext.secondary(listOf(avatar,author),1f).keys)
        assertTrue(XRayContext.secondary(listOf(avatar,author.copy(profileKey="bob")),1f).isEmpty())
        val story=action(4,"story_avatar",avatar.box,profile="sam")
        assertTrue(XRayContext.secondary(listOf(story,author),1f).isEmpty())
    }
    @Test fun volatileVisualLabelsAreNarrow(){
        assertEquals(XRayContext.visualLabel("Like, 4,269 likes"),XRayContext.visualLabel("Like, 4,270 likes"))
        assertEquals(XRayContext.visualLabel("Inbox 2 minutes ago"),XRayContext.visualLabel("Inbox 3 minutes ago"))
        assertNotEquals(XRayContext.visualLabel("File 12"),XRayContext.visualLabel("File 13"))
        assertNotEquals(XRayContext.visualLabel("3 likes"),XRayContext.visualLabel("3 comments"))
    }
    @Test fun progressDoesNotBlankMap(){
        assertTrue(XRayPolicy.stationary(0,0,"SeekBar",0,3))
        assertFalse(XRayPolicy.stationary(0,12,"RecyclerView",0,3))
        assertFalse(XRayPolicy.stationary(0,0,"RecyclerView",2,3))
    }

    @Test fun combinedIconAndItsCountStaysActionable(){
        val controls=listOf("like_button","comment_button","repost_button","share_button","save_button").mapIndexed { i,id->
            val y=i*38f
            action(i+1,id,XRayBox(5f,y,49f,y+38),count=i>0).copy(statistic=i>0)
        }
        assertTrue(XRayContext.secondary(controls,1f).isEmpty())
    }
    @Test fun geometryAloneNeedsFourConsistentPairsOfDifferentRoles(){
        val rail=(0..4).flatMap { i->
            val y=i*54f
            listOf(action(10+i,"",XRayBox(10f,y,44f,y+32),cls="ImageView",named=false),
                action(20+i,"",XRayBox(10f,y+32,44f,y+54),named=false))
        }
        assertEquals((20..24).toSet(),XRayContext.secondary(rail,1f).keys)
        assertTrue(XRayContext.secondary(rail.take(6),1f).isEmpty())
    }
    @Test fun anonymousWrapperWithTwoCommandsDoesNotUseThirdKey(){
        val bar=part(3,"action_container",XRayBox(0f,0f,120f,40f))
        val wrapper=action(3,bar.id,bar.box,cls="ViewGroup",named=false,role=false)
        val ai=action(4,"share_button",XRayBox(0f,0f,40f,40f),parent=bar)
        val bi=action(5,"save_button",XRayBox(50f,0f,90f,40f),parent=bar)
        assertEquals(setOf(3),XRayContext.secondary(listOf(wrapper,ai,bi),1f).keys)
        assertTrue(XRayContext.secondary(listOf(wrapper.copy(named=true),ai,bi),1f).isEmpty())
    }
}
