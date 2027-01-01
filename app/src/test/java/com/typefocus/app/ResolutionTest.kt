package com.typefocus.app

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class ResolutionTest {
    @Test fun queueTimeConsumesTheSameBudget() {
        val end=Resolution.deadline(1000,1240)
        assertEquals(1350L,end)
        assertTrue(Resolution.usable(1349,end))
        assertFalse(Resolution.usable(1350,end))
        assertFalse(Resolution.usable(1450,end))
    }
    @Test fun futureTimestampsCannotExtendBudget() {
        assertEquals(1350L,Resolution.deadline(2000,1000))
        assertEquals(Long.MAX_VALUE,KeyRun(1000,998,false).end)
        assertEquals(1348L,KeyRun(1000,998,true).end)
    }
    @Test fun rowTapAndHoldHaveOneBoundary() {
        assertEquals(false,Resolution.hold(10,10,false,409,410))
        assertEquals(true,Resolution.hold(10,10,false,410,410))
        assertEquals(true,Resolution.hold(10,10,false,500,410))
    }
    @Test fun cancelledOrForeignReleaseNeverActs() {
        assertNull(Resolution.hold(10,11,false,410,410))
        assertNull(Resolution.hold(10,10,true,410,410))
    }
    @Test fun modalRejectsBehindPanelAndWrapper() {
        val scope=ForegroundScope(3)
        val parents=listOf(-1,1,1,2,3,2,4,5)
        val visible=parents.indices.filter { scope.accept(it+1,parents[it]) }.map { it+1 }
        assertEquals(listOf(5,8),visible)
    }
    @Test fun paymentAndPasswordWinOverSearch() {
        assertTrue(Resolution.sensitive("Search by PIN","search_field"))
        assertTrue(Resolution.sensitive("","a:id/creditCardNumber"))
        assertTrue(Resolution.sensitive("","a:id/new_password"))
        assertTrue(Resolution.sensitive("","a:id/otpInput"))
        assertFalse(Resolution.sensitive("Search","a:id/search_input"))
    }
    @Test fun browserChromeDoesNotHideTabs() {
        assertFalse(Resolution.sensitive("Address bar","com.android.chrome:id/url_bar"))
        assertTrue(Resolution.address("com.android.chrome:id/url_bar"))
        assertTrue(Resolution.address("a:id/omnibox"))
        assertFalse(Resolution.address("a:id/new_tab"))
    }
    @Test fun teachHintRequiresSameSurfaceAndExpires() {
        val hint=TeachMiss("app",3,"inbox",'L',2000)
        assertTrue(hint.matches("app",3,"inbox",9999))
        assertFalse(hint.matches("app",3,"inbox",10000))
        assertFalse(hint.matches("app",3,"inbox",1999))
        assertFalse(hint.matches("other",3,"inbox",3000))
        assertFalse(hint.matches("app",4,"inbox",3000))
        assertFalse(hint.matches("app",3,"chat",3000))
    }
    @Test fun teachRequiresUsableKeyAndReason() {
        val reserved=setOf('K','A')
        for(reason in Miss.values()) {
            assertEquals(reason in setOf(Miss.ELSEWHERE,Miss.MISSING,Miss.AMBIGUOUS),
                Resolution.hintAllowed('L',reserved,false,reason))
            assertFalse(Resolution.hintAllowed('L',reserved,true,reason))
            for(k in "KA9")assertFalse(Resolution.hintAllowed(k,reserved,false,reason))
        }
    }
    @Test fun rejectedActionDoesNotInviteRemapping() {
        assertEquals(Miss.PROTECTED,Resolution.profileMiss("Protected input"))
        assertEquals(Miss.INCOMPLETE,Resolution.profileMiss("Screen scan incomplete"))
        assertEquals(Miss.AMBIGUOUS,Resolution.profileMiss("Ambiguous control"))
        assertEquals(Miss.CHANGED,Resolution.profileMiss("Control changed"))
        assertEquals(Miss.MISSING,Resolution.profileMiss("Not available here"))
        assertFalse(Resolution.profileMiss("App rejected action").teach)
    }
    @Test fun nativeSelectAllWinsInEditors() {
        assertTrue(Resolution.galleryAllowed(true,false,2,true,false))
        assertFalse(Resolution.galleryAllowed(true,true,4,true,false))
        assertFalse(Resolution.galleryAllowed(true,false,4,false,false))
        assertFalse(Resolution.galleryAllowed(false,false,4,true,false))
        assertFalse(Resolution.galleryAllowed(true,false,4,true,true))
        assertFalse(Resolution.galleryAllowed(true,false,1,true,false))
    }
    @Test fun whatsappGridHandlesRoundingAndKeepsFirstPhotoQ() {
        val expected="QWERTASDFG".toList()
        assertEquals(expected,Resolution.gridKeys(List(5){716}+List(5){933},6))
        assertEquals(expected,Resolution.gridKeys(listOf(682,681,683,682,682,899,898,900,900,898),6))
        assertTrue(Resolution.gridKeys(emptyList(),6).isEmpty())
    }
    @Test fun realMovementNeverReusesAnUnchangedFrame() {
        assertTrue(Resolution.stableRefresh(true,false,true,false))
        assertFalse(Resolution.stableRefresh(false,false,true,false))
        assertFalse(Resolution.stableRefresh(true,true,true,false))
        assertFalse(Resolution.stableRefresh(true,false,true,true))
        assertFalse(Resolution.stableRefresh(true,false,false,false))
    }
    @Test fun scrollBurstsHaveBoundaries() {
        assertTrue(Resolution.groupScroll(true,1300,19,false))
        assertFalse(Resolution.groupScroll(false,10,1,false))
        assertFalse(Resolution.groupScroll(true,1301,3,false))
        assertFalse(Resolution.groupScroll(true,12,20,false))
        assertFalse(Resolution.groupScroll(true,12,1,true))
    }
    @Test fun largeLogKeepsTheStageAndDecision() {
        val log="session\n"+List(185){"+90ms node $it parent=70 control type button at [0,0]"}.joinToString("\n")+
            "\n+102ms stage=gallery\n+120ms decision"
        val kept=Resolution.trimLog(log)
        assertTrue(kept.startsWith("session"))
        assertTrue(kept.endsWith("stage=gallery\n+120ms decision"))
        assertTrue(kept.length<7200)
    }
    @Test fun intentionalCloseIsDistinctFromLostSurface() {
        assertTrue(Resolution.normalExit("direct selection"))
        assertTrue(Resolution.normalExit("engine changed"))
        assertFalse(Resolution.normalExit("flow timeout"))
        assertFalse(Resolution.normalExit("window unavailable"))
    }

    // Exercise the production preference transaction and undo without the Android runtime.
    private fun preferences(values:MutableMap<String,Any>):SharedPreferences {
        val loader=SharedPreferences::class.java.classLoader
        val editor=Proxy.newProxyInstance(loader,arrayOf(SharedPreferences.Editor::class.java)) { self,method,args->
            when(method.name){
                "putString","putStringSet" -> {
                    val k=args[0] as String
                    if(args[1]==null)values.remove(k) else values[k]=args[1]
                    self
                }
                "apply" -> null
                else -> error(method.name)
            }
        }
        return Proxy.newProxyInstance(loader,arrayOf(SharedPreferences::class.java)) { _,method,args->
            when(method.name){
                "getAll"->values.toMap()
                "getString","getBoolean","getInt","getStringSet"->values[args[0]] ?: args[1]
                "contains"->values.containsKey(args[0])
                "edit"->editor
                else->error(method.name)
            }
        } as SharedPreferences
    }
    @Test fun newScreenBindingCanMoveAndUndoAProfileWithoutLosingOtherKeys() {
        val map=mutableMapOf<String,Any>(Resolution.KEY to true)
        val p=preferences(map)
        val app=PersonalSettings.profile(p,"com.whatsapp")!!
        val attach=app.actions.single { it.id=="attach" }
        val prefix="scope/com.whatsapp/sample/"
        val value="a".repeat(64)+":finish"
        assertEquals('F',PersonalSettings.key(p,app,attach))
        assertNotNull(BindingEdit.save(p,"com.whatsapp",prefix,'F',value))
        assertNotEquals('F',PersonalSettings.key(p,app,attach))
        assertEquals(value,map[prefix+'F'])
        map[Resolution.KEY]=false
        assertTrue(BindingEdit.undo(p))
        assertEquals('F',PersonalSettings.key(p,app,attach))
        assertFalse(map.containsKey(prefix+'F'))
        assertEquals(false,map[Resolution.KEY])
        assertFalse(BindingEdit.undo(p))
    }
    @Test fun reservedLettersNeverChangePreferences() {
        val map=mutableMapOf<String,Any>()
        val p=preferences(map)
        for(k in "ACXZVK")assertNull(BindingEdit.save(p,"test","scope/test/x/",k,"a".repeat(64)+":finish"))
        assertTrue(map.isEmpty())
    }
}
