package com.typefocus.app

/** Track a clean Alt tap and a second physical press on the same device. */
internal class ScrollGesture {
    private var device=-1
    private var last=-1L
    private var start=-1L
    private var twice=false
    fun reset() { device=-1;last=-1;start=-1;twice=false }
    fun press(id:Int,at:Long,window:Long,mode:String):Boolean {
        twice=mode!="hold" && device==id && last>=0 && at-last in 1L..window.coerceIn(200,500)
        start=at;device=id;last=-1
        return twice
    }
    fun release(id:Int,at:Long) {
        if(device==id && start>=0 && !twice && at-start in 0L..260L){last=at;start=-1}
        else reset()
    }
    fun finish(id:Int,at:Long,mode:String,hold:Long):Boolean {
        val valid=start>=0 && id==device && at>=start && (twice || mode!="double" && Spatial.ready(at-start,hold))
        reset()
        return valid
    }
}
internal object RefinedPolicy {
    const val OB="com.openbubbles.messaging"
    private val tabPattern=Regex("^(primary|general|requests|message requests|groups|channels|all|unread|starred|business|personal|flagged)(?: (?:tab|selected|[0-9]+|new|messages|unread|of))*$")
    fun headings(label:String):String? = if(label.isBlank() || label.length>90)null else tabPattern.matchEntire(PersonalCatalog.norm(label))?.groupValues?.get(1)
    fun canScroll(password:Boolean,focused:Boolean,risky:Boolean)=!password && !(focused && risky)
    fun playback(s:String)=PersonalCatalog.norm(s) in setOf("play","pause","play video","pause video","play music","pause music","resume video","play reel","pause reel","play pause","toggle playback","pause playback","resume playback")
    fun attachmentSend(label:String)=PersonalCatalog.norm(label) in setOf("send file","send files","send attachment","send attachments","send media","send photo","send image","send video","send selected file","send selected photo","send photos")
    fun bubbleComposer(hint:String,id:String)=SmartSendPolicy.composer(hint,id) ||
        PersonalCatalog.norm(hint) in setOf("i message","imessage","sms","text message","rcs","mms","type a message","send a message")
    fun pendingMedia(id:String,description:String):Boolean {
        val token=PersonalCatalog.norm(id.substringAfterLast('/'))
        return token in setOf("attachment preview","pending attachment","remove attachment","remove media","selected attachment","attachment thumbnail") ||
            PersonalCatalog.norm(description) in setOf("remove attachment","remove photo","remove image","remove file","remove video","remove selected photo","discard attachment","cancel attachment","attachment preview","remove selected file","remove selected attachment","remove from message","remove document","remove media","remove attachments","remove selected image","delete attachment","clear attachment")
    }
    fun staged(pkg:String,explicit:Boolean,composerCount:Int,targetCount:Int,media:Boolean,complete:Boolean,protected:Boolean)=
        pkg==OB && explicit && composerCount==1 && targetCount==1 && media && complete && !protected
    fun replyAction(s:String)=PersonalCatalog.norm(s) in setOf("reply","reply to message","quick reply")
    fun replyChoice(count:Int)=when(count){1->"single";in 2..26->"choose";else->"skip"}
    fun holdChoice(attachment:Boolean,letter:Boolean,otherModifiers:Boolean)=
        attachment && letter && !otherModifiers
}
