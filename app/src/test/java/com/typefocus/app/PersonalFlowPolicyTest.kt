package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class PersonalFlowPolicyTest {
    @Test fun preservesNativeEditingAndUncertainFocus() {
        for(k in listOf('A','C','X','Z','V')) {
            assertFalse(PersonalFlowPolicy.allowFn(true,true,k,true,true))
            assertFalse(PersonalFlowPolicy.allowFn(true,true,k,false,false))
            assertFalse(PersonalFlowPolicy.allowFn(true,true,k,true,false))
        }
        assertFalse(PersonalFlowPolicy.allowFn(false,true,'S',true,false))
        assertFalse(PersonalFlowPolicy.allowFn(true,false,'S',true,false))
        assertTrue(PersonalFlowPolicy.allowFn(true,true,'S',true,true))
    }
    @Test fun cameraRoleDoesNotExcludeDifferentNativeControl() {
        val composer=PersonalFlowPolicy.controlKey(7,"camera_btn","android.widget.ImageButton",10,90,30,110)
        val menu=PersonalFlowPolicy.controlKey(7,"camera_option","android.widget.Button",40,40,80,80)
        assertFalse(PersonalFlowPolicy.isNew(composer,setOf(composer)))
        assertTrue(PersonalFlowPolicy.isNew(menu,setOf(composer)))
        assertEquals("camera",PersonalFlowPolicy.role("attach","","Camera",""))
        assertEquals("camera",PersonalFlowPolicy.role("attach","camera_option","",""))
        assertEquals(1800L,PersonalFlowPolicy.DISCOVERY_MS)
    }
    @Test fun onlyNewUniqueKnownChoices() {
        assertEquals("gallery",PersonalFlowPolicy.role("attach","","Gallery",""))
        assertEquals("camera",PersonalFlowPolicy.role("attach","","Photo",""))
        assertEquals("video",PersonalFlowPolicy.role("attach","","Video",""))
        assertNull(PersonalFlowPolicy.role("attach","","Video call",""))
        assertTrue(PersonalFlowPolicy.conversationScope("direct_inbox_list",true))
        assertTrue(PersonalFlowPolicy.conversationRow("direct_inbox_row"))
        assertFalse(PersonalFlowPolicy.conversationRow("message_bubble_row"))
        assertFalse(PersonalFlowPolicy.conversationScope("feed_list",true))
        assertNull(PersonalFlowPolicy.role("attach","","Send money",""))
        assertNull(PersonalFlowPolicy.role("attach","","An arbitrary message",""))
        assertEquals(setOf("gallery","audio"),PersonalFlowPolicy.newRoles(listOf("camera","camera","gallery","audio","contact"),setOf("contact")))
        assertEquals("choices",PersonalFlowPolicy.continuation("tabs","chrome"))
    }

    @Test fun separateTilesFromNestedAndBackgroundButtons() {
        assertTrue(PersonalFlowPolicy.attachmentTile("com.whatsapp:id/pickfiletype_gallery_holder"))
        assertTrue(PersonalFlowPolicy.attachmentTile("pickfiletype_imagine_sheet_holder"))
        assertFalse(PersonalFlowPolicy.attachmentTile("com.whatsapp:id/icon"))
        assertFalse(PersonalFlowPolicy.attachmentTile("com.whatsapp:id/attachment_button"))
    }
    @Test fun movementIsScopedToMenus() {
        for(id in listOf("attach","inbox","stories","menu")) assertTrue(PersonalFlowPolicy.remappable(id))
        assertFalse(PersonalFlowPolicy.remappable("choosePlay"))
        assertFalse(PersonalFlowPolicy.remappable(null))
    }
}
