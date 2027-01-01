package com.typefocus.app

/** Decisions shared by live input, Inspector and plain JVM tests. */
internal object FlowRules {
    const val WA="com.whatsapp"
    const val IG="com.instagram.android"
    const val SNAP="com.snapchat.android"
    enum class Scene { PAGE, STORY, REEL, UNCERTAIN }
    enum class Motion { NORMAL, BLOCK, STORY_EDGE, FREEZE, FAST }
    fun scene(pkg:String,story:Boolean,reel:Boolean,canvas:Boolean,obscured:Boolean):Scene {
        if(pkg!=IG && pkg!=SNAP)return Scene.PAGE
        if(!story && !reel)return Scene.PAGE
        if(obscured || !canvas || story && reel)return Scene.UNCERTAIN
        return when {
            story->Scene.STORY
            reel && pkg==IG->Scene.REEL
            else->Scene.UNCERTAIN
        }
    }
    fun snapSurface(rail:Boolean,tray:Boolean,largeList:Boolean,canvas:Boolean,complete:Boolean)=
        rail && tray && !largeList && canvas && complete
    fun statusSurface(thinTop:Boolean,header:Int,bottom:Int,canvas:Boolean,complete:Boolean)=
        complete && thinTop && header>=3 && bottom>=2 && canvas
    fun mediaKey(scene:Scene,reels:Boolean,covered:Boolean,action:Int)=!covered &&
        (scene==Scene.STORY && action in 2..4 || (scene==Scene.REEL || reels) && action in 1..4 || (scene==Scene.REEL || reels) && action==9)
    fun motion(scene:Scene,action:Int):Motion=when {
        action !in 1..8 || scene==Scene.PAGE->Motion.NORMAL
        scene==Scene.UNCERTAIN->Motion.BLOCK
        scene==Scene.STORY && action in 3..4->Motion.STORY_EDGE
        scene==Scene.STORY && action==2->Motion.FREEZE
        scene==Scene.REEL && action in 3..4->Motion.FAST
        scene==Scene.REEL && action in 1..2->Motion.NORMAL
        else->Motion.BLOCK
    }
    fun movement(scene:Scene,action:Int,storyHint:Boolean,obstructed:Boolean,hasVertical:Boolean,videoMode:Boolean):Motion {
        if(scene==Scene.UNCERTAIN && action in 1..2 && !storyHint && !obstructed &&
            (hasVertical || videoMode))return Motion.NORMAL
        return motion(scene,action)
    }
    fun reclaim(smart:Boolean,waEntry:Boolean,empty:Boolean,deliberate:Boolean,unsafe:Boolean)=
        smart && waEntry && empty && deliberate && !unsafe
    fun owns(action:Int,modifiers:Boolean,editing:Boolean,overlay:Boolean,paused:Boolean)=
        action in 1..11 && !modifiers && !editing && !overlay && !paused
    fun target(last:Boolean,rows:Int,columns:Int,reversed:Boolean):Pair<Int,Int>? {
        if(rows<=0 || rows==Int.MAX_VALUE)return null
        return if(last!=reversed) (rows-1) to (columns.coerceAtLeast(1)-1) else 0 to 0
    }
    fun pageAgain(step:Int,progress:Boolean,same:Boolean)=same && progress && step in 1..7
    private val protectedApp=Regex("bank|wallet|authenticator|keyguard|keychain|bitwarden|lastpass|1password|keepass|password|paypal|payment|paytm|payzapp|cred[.]app|passkey|protonpass|securefolder|crypto|coinbase|binance|gov[.]|finance|[.]upi([.]|$)",RegexOption.IGNORE_CASE)
    fun scanAllowed(pkg:String):Boolean = pkg.isNotBlank() && !Unbound.lockedApp(pkg) && !protectedApp.containsMatchIn(pkg)
    fun delta(old:Map<String,Int>,now:Map<String,Int>):String=(old.keys+now.keys).sorted().mapNotNull {
        val a=old[it] ?: 0; val b=now[it] ?: 0
        if(a==b)null else "$it  $a → $b"
    }.joinToString("\n").ifBlank { "No change in these counts." }
    private val protectedField=Regex("(^|[^a-z0-9])(pin|passcode|password|otp|cvv|security_code|verification_code|card_number|credit_card|debit_card|bank_account|checkout|payment|login|sign_in|signin|two_factor|recovery_phrase|passphrase|cvv2|verification|security[ _-]code|credit[ _-]card|card[ _-]number|one[ _-]time)([^a-z0-9]|$)",RegexOption.IGNORE_CASE)
    private val camel=Regex("([a-z])([A-Z])")
    fun risk(id:String)=protectedField.containsMatchIn(camel.replace(id.substringAfterLast('/'),"$1_$2"))
    // Only these leaf buttons may be omitted from a report. Never waive
    // password, sensitive-data, editable, input-type, app or window checks.
    fun omitPaymentIcon(id:String,button:Boolean,click:Boolean,leaf:Boolean,field:Boolean,sensitive:Boolean)=
        button && click && leaf && !field && !sensitive &&
        id.substringAfterLast('/') in setOf("payment_button","menuitem_payment_rupee_icon")
    fun statusFooter(pkg:String,id:String,interactive:Boolean,top:Float,bottom:Float,width:Float)=
        pkg==WA && id.contains("bottom_sheet") && !interactive &&
            top in .70f.. .78f && bottom>=.98f && width>=.94f
    const val STORY_HOLD=330L
    fun holdDelay(motion:Motion)=when(motion){
        Motion.FREEZE->0L
        Motion.FAST->150L
        Motion.STORY_EDGE->STORY_HOLD
        else->-1L
    }
    fun edgeFractions(fast:Boolean,right:Boolean):List<Float>{
        val left=if(fast)listOf(.055f,.085f,.115f) else listOf(.12f,.16f,.09f)
        return if(right)left.map { 1f-it } else left
    }
    fun refreshPicker(action:String,shown:Boolean,attempt:Int)=
        !shown && action in setOf("attach","choices") && (attempt==1 || attempt==4)

    fun category(id:String):String {
        val field=id.substringAfterLast('/').lowercase()
        return when {
            field.contains("search")->"search"
            field.contains("story") || field.contains("stories")->"story"
            field.contains("reel") || field.contains("clips_")->"video"
            field.contains("composer") || field=="entry"->"composer"
            field.contains("sheet") || field.contains("dialog")->"panel"
            field.contains("list") || field.contains("recycler")->"list"
            field.isEmpty()->"none"
            else->"other"
        }
    }
}

internal class ScanPress {
    var key=-1;private set
    var device=-1;private set
    var at=0L;private set
    var fired=false;private set
    fun start(k:Int,d:Int,t:Long){key=k;device=d;at=t;fired=false}
    fun matches(k:Int,d:Int,t:Long)=key>=0 && key==k && device==d && at==t
    fun fire():Boolean {
        if(key<0 || fired)return false
        fired=true;return true
    }
    fun cancel(){key=-1; fired=false}
}

/**
 * Alt+Space can open a second screen. Give a pending focus request first
 * refusal of letters. Motion cancellation must never invalidate its expiry.
 */
internal class WritingGuard {
    private var deadline=0L
    fun start(now:Long):Long {deadline=now+2000L;return deadline}
    fun clear(){deadline=0L}
    fun waiting(now:Long)=now<deadline
    fun due(token:Long,now:Long)=deadline!=0L && deadline==token && now>=deadline
}
