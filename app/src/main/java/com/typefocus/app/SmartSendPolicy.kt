package com.typefocus.app

import java.util.Locale

/** No app-specific rules; no generic Submit, Done, Go, or unlabeled button clicks. */
internal data class SendBox(val left:Int,val top:Int,val right:Int,val bottom:Int) {
    val area:Long get()=(right.toLong()-left).coerceAtLeast(0L)*(bottom.toLong()-top).coerceAtLeast(0L)
}

internal enum class SendSurface { APPLICATION, SYSTEM, INPUT_METHOD, OTHER }
internal enum class SendWindowRoute { ACTIVE, FOCUSED, BLOCK }

internal object SmartSendPolicy {
    /** Only the input-focused application or system surface can host a Send action.
     * The IME is a routing exception, never an action target. Other overlays fail closed.
     */
    fun windowRoute(surface:SendSurface,focused:Boolean):SendWindowRoute = when {
        surface==SendSurface.INPUT_METHOD -> SendWindowRoute.FOCUSED
        focused && (surface==SendSurface.APPLICATION || surface==SendSurface.SYSTEM) -> SendWindowRoute.ACTIVE
        else -> SendWindowRoute.BLOCK
    }

    /** Require the same compact physical control, not just two nearby rectangles. */
    fun sameControl(a:SendBox,b:SendBox):Boolean {
        val small=minOf(a.area,b.area)
        val large=maxOf(a.area,b.area)
        if(small<=0L || large>small*16L) return false
        val w=(minOf(a.right,b.right).toLong()-maxOf(a.left,b.left)).coerceAtLeast(0L)
        val h=(minOf(a.bottom,b.bottom).toLong()-maxOf(a.top,b.top)).coerceAtLeast(0L)
        return w*h*10L>=small*7L
    }
    fun conflictingControl(label:String,id:String):Boolean {
        val words=norm(label+" "+id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"),"$1 $2"))
        return Regex("\\b(voice|record|recording|microphone|mic|audio|attach|attachment|camera|photo|gallery|forward|share|delete|discard|cancel|stop|money|payment|feedback|later|schedule|search|emoji|gif|sticker)\\b").containsMatchIn(words)
    }
    /** Hardware Enter may submit even when the editor advertises no SEND action. */
    fun interceptEnter(multiline:Boolean,composer:Boolean,explicitSend:Boolean,excluded:Boolean)=
        protect(multiline,composer,explicitSend,false,excluded)

    private fun norm(s:String)=s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+")," ").trim()
    private val sendLabels=setOf("send","send message","send prompt","send reply","send comment","post comment","submit comment","send response")
    private val sendIds=setOf("send","send_button","button_send","send_message","send_message_button","send_prompt","send_reply","post_comment","submit_comment","remote_input_send")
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
        return Regex("\\b(message|composer|compose|comment|reply|prompt|remote input|ask anything|ask chatgpt)\\b").containsMatchIn(s)
    }
    fun protect(multiline:Boolean,composer:Boolean,explicitSend:Boolean,nearbySend:Boolean,excluded:Boolean):Boolean =
        !excluded && (multiline || composer || explicitSend || nearbySend)
    fun maySend(complete:Boolean,targets:Int,enabled:Boolean,draft:Boolean,composer:Boolean):Boolean =
        complete && targets==1 && enabled && draft && composer
}
