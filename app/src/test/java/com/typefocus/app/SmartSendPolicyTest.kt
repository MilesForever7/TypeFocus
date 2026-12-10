package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
class SmartSendPolicyTest {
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
}
