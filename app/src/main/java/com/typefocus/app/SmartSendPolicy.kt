package com.typefocus.app

import java.util.Locale

/** No app-specific rules; no generic Submit, Done, Go, or unlabeled button clicks. */
internal object SmartSendPolicy {
    private fun norm(s:String)=s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+")," ").trim()
    private val sendLabels=setOf("send","send message","send prompt","send reply","send comment","post comment","submit comment","send response")
    private val sendIds=setOf("send","send_button","button_send","send_message","send_message_button","send_prompt","send_reply","post_comment","submit_comment")
    fun sendControl(label:String,id:String):Boolean {
        val l=norm(label)
        return if(l.isNotEmpty()) l in sendLabels else id.substringAfterLast('/').lowercase(Locale.ROOT) in sendIds
    }
    fun searchOrSensitive(hint:String,id:String):Boolean {
        val s=norm(hint+" "+id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"),"$1 $2"))
        return Regex("\\b(search|password|passcode|otp|pin|verification|address bar|omnibox|url|payment|credit card)\\b").containsMatchIn(s)
    }
    fun composer(hint:String,id:String):Boolean {
        val s=norm(hint+" "+id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"),"$1 $2"))
        return Regex("\\b(message|composer|compose|comment|reply|prompt|ask anything|ask chatgpt)\\b").containsMatchIn(s)
    }
    fun protect(multiline:Boolean,composer:Boolean,explicitSend:Boolean,nearbySend:Boolean,excluded:Boolean):Boolean =
        !excluded && (multiline || composer || explicitSend || nearbySend)
    fun maySend(complete:Boolean,targets:Int,enabled:Boolean,draft:Boolean,composer:Boolean):Boolean =
        complete && targets==1 && enabled && draft && composer
}
