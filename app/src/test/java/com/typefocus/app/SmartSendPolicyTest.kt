package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
class SmartSendPolicyTest {
    @Test fun windowRouting() {
        assertEquals(SendWindowRoute.ACTIVE,SmartSendPolicy.windowRoute(SendSurface.APPLICATION,true))
        assertEquals(SendWindowRoute.ACTIVE,SmartSendPolicy.windowRoute(SendSurface.SYSTEM,true))
        assertEquals(SendWindowRoute.BLOCK,SmartSendPolicy.windowRoute(SendSurface.APPLICATION,false))
        assertEquals(SendWindowRoute.BLOCK,SmartSendPolicy.windowRoute(SendSurface.SYSTEM,false))
        assertEquals(SendWindowRoute.FOCUSED,SmartSendPolicy.windowRoute(SendSurface.INPUT_METHOD,false))
        assertEquals(SendWindowRoute.FOCUSED,SmartSendPolicy.windowRoute(SendSurface.INPUT_METHOD,true))
        assertEquals(SendWindowRoute.BLOCK,SmartSendPolicy.windowRoute(SendSurface.OTHER,true))
        assertEquals(SendWindowRoute.BLOCK,SmartSendPolicy.windowRoute(SendSurface.OTHER,false))
    }
    @Test fun hostedComposerSemantics() {
        assertTrue(SmartSendPolicy.sendControl("","example:id/remote_input_send"))
        assertTrue(SmartSendPolicy.sendControl("Send reply",""))
        assertTrue(SmartSendPolicy.composer("","example:id/remote_input_text"))
        assertFalse(SmartSendPolicy.sendControl("Reply","example:id/remote_input_send"))
        assertFalse(SmartSendPolicy.sendControl("Send money","example:id/remote_input_send"))
    }
    @Test fun explicitSendOnly() {
        for(s in listOf("Send","Send message","Send prompt","Post comment")) assertTrue(SmartSendPolicy.sendControl(s,""))
        for(s in listOf("Send money","Send feedback","Send to","Submit","Done","Search","Delete","Send later","Forward","Share")) assertFalse(SmartSendPolicy.sendControl(s,"send_button"))
        assertTrue(SmartSendPolicy.sendControl("","com.example:id/send_button"))
        assertFalse(SmartSendPolicy.sendControl("","com.example:id/button"))
    }
    @Test fun contextAndProtection() {
        assertTrue(SmartSendPolicy.searchOrSensitive("Search",""))
        assertTrue(SmartSendPolicy.searchOrSensitive("","id/addressBar"))
        assertTrue(SmartSendPolicy.composer("Write a message",""))
        assertTrue(SmartSendPolicy.protect(true,false,false,false,false))
        assertTrue(SmartSendPolicy.protect(false,true,false,false,false))
        assertFalse(SmartSendPolicy.protect(true,true,true,true,true))
        assertFalse(SmartSendPolicy.protect(false,false,false,false,false))
    }
    @Test fun sendRequiresAllConditions() {
        assertTrue(SmartSendPolicy.maySend(true,1,true,true,true))
        assertFalse(SmartSendPolicy.maySend(false,1,true,true,true))
        assertFalse(SmartSendPolicy.maySend(true,2,true,true,true))
        assertFalse(SmartSendPolicy.maySend(true,0,true,true,true))
        assertFalse(SmartSendPolicy.maySend(true,1,false,true,true))
        assertFalse(SmartSendPolicy.maySend(true,1,true,false,true))
        assertFalse(SmartSendPolicy.maySend(true,1,true,true,false))
    }
    @Test fun semanticGeometryFromObserver() {
        // OpenBubbles: exact label inside clickable parent.
        assertTrue(SmartSendPolicy.sameControl(SendBox(985,1038,1019,1072),SendBox(957,1010,1047,1100)))
        // Reddit: wrapper and nested icon both describe the same clickable control.
        val action=SendBox(978,1006,1068,1096)
        assertTrue(SmartSendPolicy.sameControl(SendBox(985,1013,1061,1089),action))
        assertTrue(SmartSendPolicy.sameControl(SendBox(1004,1032,1042,1070),action))
        assertFalse(SmartSendPolicy.sameControl(SendBox(985,1013,1061,1089),SendBox(978,909,1068,999)))
        assertFalse(SmartSendPolicy.sameControl(SendBox(985,1038,1019,1072),SendBox(0,0,1076,1112)))
        assertFalse(SmartSendPolicy.sameControl(SendBox(0,0,0,0),action))
    }
    @Test fun unsafeControlsAndNativeEnter() {
        assertTrue(SmartSendPolicy.conflictingControl("Send","com.example:id/voice_note_btn"))
        assertTrue(SmartSendPolicy.conflictingControl("Send voice message",""))
        assertTrue(SmartSendPolicy.conflictingControl("","com.example:id/input_attach_button"))
        assertFalse(SmartSendPolicy.conflictingControl("Send","com.example:id/send"))
        assertFalse(SmartSendPolicy.conflictingControl("",""))
        assertTrue(SmartSendPolicy.interceptEnter(true,false,false,false))
        assertTrue(SmartSendPolicy.interceptEnter(true,true,false,false))
        assertTrue(SmartSendPolicy.interceptEnter(false,true,false,false))
        assertTrue(SmartSendPolicy.interceptEnter(false,false,true,false))
        assertFalse(SmartSendPolicy.interceptEnter(false,false,false,false))
        assertFalse(SmartSendPolicy.interceptEnter(true,true,true,true))
    }
}
