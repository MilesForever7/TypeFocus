package com.typefocus.app
import android.accessibilityservice.*
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.widget.TextView

internal object ScrollKeys {
    val actions=listOf("Off","Up","Down","Left","Right","Page up","Page down","Top","Bottom","Play / pause","Video mode","Show keys")
    val defaults=mapOf('W' to 1,'S' to 2,'A' to 3,'D' to 4,'Q' to 5,'E' to 6,'T' to 7,'B' to 8,' ' to 9,'R' to 10,'H' to 11)
    val mirror=mapOf('O' to 1,'L' to 2,'K' to 3,'P' to 4)
    fun action(p:SharedPreferences,c:Char)=p.getInt("scroll_key_"+c.code,defaults[c] ?: 0).coerceIn(actions.indices)
    fun label(c:Char)=if(c==' ')"Space" else c.toString()
    val keys="QWERTYUIOPASDFGHJKLZXCVBNM "
}
@Suppress("DEPRECATION")
internal class ScrollMode(val s:FocusService,val p:SharedPreferences,val main:Handler,val permitted:(String)->Boolean) {
    private var held=-1
    private var since=0L
    private var threshold=2500L
    private var pkg=""
    private var suspended=false
    private var video=false
    private var help=false
    private var last=0L
    private var lastVideo=false
    private var badge:TextView?=null
    private val wm get()=s.getSystemService(WindowManager::class.java)
    private val locked get()=s.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false
    val active get()=pkg.isNotEmpty()
    private val ready=Runnable {
        if(held>=0 && !active && !locked && p.getBoolean("scroll_on",true)) {
            pulse(true)
        }
    }
    private fun pulse(triple:Boolean=false) {
        if(!p.getBoolean("scroll_buzz",true) || p.getString(ShortcutConfig.HAPTIC,"subtle")=="off")return
        runCatching { s.getSystemService(Vibrator::class.java)?.vibrate(if(triple)
            VibrationEffect.createWaveform(longArrayOf(0,12,55,12,55,12),intArrayOf(0,75,0,75,0,75),-1)
            else VibrationEffect.createOneShot(if(active)22L else 12L,85)) }
    }
    private fun cancel() { main.removeCallbacks(ready);held=-1 }
    fun stop() {
        cancel()
        if(!active)return
        pkg=""
        badge?.let { runCatching { wm?.removeViewImmediate(it) } }
        badge=null; pulse()
    }
    private fun display() {
        val v=badge ?: TextView(s).apply {
            val u=resources.displayMetrics.density
            setTextColor(Color.rgb(249,245,227));textSize=12f;gravity=Gravity.CENTER
            setPadding((13*u).toInt(),(5*u).toInt(),(13*u).toInt(),(5*u).toInt())
            background=GradientDrawable().apply { setColor(Color.argb(235,21,52,47));cornerRadius=14*u }
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val lp=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT)
            lp.gravity=Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM;lp.y=(8*u).toInt()
            requireNotNull(wm).addView(this,lp)
            badge=this
        }
        if(suspended) {v.text="Paused  ·  Back to exit";return}
        v.maxLines=18;v.textSize=if(help && ScrollKeys.keys.count { ScrollKeys.action(p,it)>0 }>16)10f else 12f
        val mode=if(video || lastVideo)"Reels" else "Scroll"
        v.text=if(help) ScrollKeys.keys.filter { ScrollKeys.action(p,it)>0 }.map {
            ScrollKeys.label(it)+"  "+ScrollKeys.actions[ScrollKeys.action(p,it)]
        }.chunked(2).joinToString("\n"){it.joinToString("     ")}+"\nBack  ·  Exit"
        else if(p.getBoolean("scroll_compact",false))if(video)"▶" else "↕" else "↕  $mode   ·   Back to exit"
    }
    // All repeats originate with the physical keyboard. No synthetic key presses.
    fun handle(e:KeyEvent):Boolean {
        if(locked) {stop();return false}
        val down=e.action==KeyEvent.ACTION_DOWN
        if(active && e.keyCode==KeyEvent.KEYCODE_BACK && down){stop();return true}
        if(e.device?.isExternal!=false)return false
        if(active) {
            if(!down)return false
            check()
            if(!active || suspended || !e.hasNoModifiers())return false
            val c=when(e.keyCode) {
                KeyEvent.KEYCODE_SPACE -> ' '
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar()
                else -> return false
            }
            if(e.repeatCount==0)runCatching { move(ScrollKeys.action(p,c),0) }.onFailure {stop()}
            return true
        }
        if(!p.getBoolean("scroll_on",true)){cancel();return false}
        if(e.keyCode==KeyEvent.KEYCODE_ALT_LEFT || e.keyCode==KeyEvent.KEYCODE_ALT_RIGHT) {
            if(!down)cancel() else if(e.repeatCount==0) {
                cancel();held=e.deviceId;since=e.eventTime
                threshold=p.getString("scroll_delay","2500")?.toLongOrNull()?.coerceIn(1000,3000) ?: 2500L
                main.postAtTime(ready,since+threshold)
            }
            return false
        }
        if(!down || e.repeatCount!=0)return false
        val start=held==e.deviceId && (Spatial.ready(e.eventTime-since,threshold)) &&
            XRayPolicy.trigger(e.scanCode,e.keyCode,e.isAltPressed,e.isShiftPressed,e.isMetaPressed)
        cancel()
        if(!start)return false
        val root=s.rootInActiveWindow ?: return true
        try {
            val name=root.packageName?.toString() ?: return true
            if(!permitted(name))return true
            val win=root.window ?:return true
            try { if(!win.isActive || win.type!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION || win.displayId!=0)return true }
            finally {win.recycle()}
            pkg=name;suspended=false;video=false;lastVideo=false;help=p.getBoolean("scroll_help",false);last=0
            try {display();pulse()} catch(_:Exception) {stop()}
        } finally {root.recycle()}
        return true
    }
    fun repeat(e:KeyEvent) {
        if(!active || suspended || e.repeatCount<=0 || e.action!=KeyEvent.ACTION_DOWN || e.device?.isExternal!=false ||
            e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z)return
        val a=ScrollKeys.action(p,('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar())
        if(a in 1..4 && !video && !lastVideo)move(a,e.repeatCount)
    }
    fun check() {
        if(!active)return
        if(locked || !p.getBoolean("scroll_on",true)){stop();return}
        val paused=runCatching {
            val root=s.rootInActiveWindow ?: return@runCatching true
            try { root.packageName?.toString()!=pkg || !permitted(pkg) }
            finally { root.recycle() }
        }.getOrDefault(true)
        if(paused!=suspended) { suspended=paused;runCatching { display() }.onFailure { stop() } }
    }
    private fun move(a:Int,repeat:Int) {
        if(a==0)return
        if(a==10){video=!video;lastVideo=video;display();return}
        if(a==11){help=!help;display();return}
        val now=SystemClock.uptimeMillis()
        if(repeat>0 && now-last < if(repeat>12)125L else 210L)return
        val root=s.rootInActiveWindow ?:return
        val nodes=arrayListOf(root)
        try {
            if(locked || !permitted(pkg) || root.packageName?.toString()!=pkg)return
            val win=root.window ?:return
            try {if(!win.isActive || win.type!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION || win.displayId!=0)return} finally {win.recycle()}
            val viewport=Rect().also(root::getBoundsInScreen)
            val media=mutableListOf<Node>()
            var reels=video
            var index=0
            var best:Node?=null
            var size=0L
            var rect=Rect()
            while(index<nodes.size && index<400 && SystemClock.uptimeMillis()-now<180) {
                val n=nodes[index++]
                if(!n.isVisibleToUser || n.windowId!=root.windowId)continue
                if(n.isPassword || n.isEditable && n.isFocused)return
                val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
                if((id=="clips_tab" && n.isSelected) || id in setOf("reel_watch_fragment","reel_viewer_root","shorts_player","clips_viewer_view_pager"))reels=true
                if(a==9 && n.isClickable && n.isEnabled && PersonalCatalog.norm(n.contentDescription?.toString().orEmpty()) in setOf("play","pause","play video","pause video","play music","pause music"))media.add(n)
                if(n.isScrollable) {
                    val b=Rect().also(n::getBoundsInScreen)
                    if(b.intersect(viewport) && b.width().toLong()*b.height()>size) {
                        size=b.width().toLong()*b.height();best=n;rect=b
                    }
                }
                for(i in 0 until n.childCount) {
                    if(nodes.size>=400)break
                    n.getChild(i)?.let { nodes.add(it) }
                }
            }
            if(reels!=lastVideo){ lastVideo=reels;display() }
            if(repeat>0 && reels)return
            last=now
            if(a==9) {
                if(index==nodes.size && nodes.size<400)media.singleOrNull()?.performAction(Node.ACTION_CLICK)
                return
            }
            if(a==7 || a==8) {
                val n=best ?:return
                val count=n.collectionInfo?.rowCount ?:return
                if(count>0)n.performAction(Node.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id,Bundle().apply {
                    putInt(Node.ACTION_ARGUMENT_ROW_INT,if(a==7)0 else count-1)
                    putInt(Node.ACTION_ARGUMENT_COLUMN_INT,0)
                })
                return
            }
            if(best==null && !reels)return
            if(best==null)rect=viewport
            if(rect.width()<100 || rect.height()<100)return
            val horizontal=a==3 || a==4
            val sign=if(a==1 || a==3 || a==5)1 else -1
            val length=if(reels || a>=5)0.68f else if(repeat>12)0.46f else 0.24f
            val x=rect.exactCenterX();val y=rect.exactCenterY()
            val dx=if(horizontal)sign*rect.width()*length/2 else 0f
            val dy=if(horizontal)0f else sign*rect.height()*length/2
            val path=Path().apply {moveTo(x-dx,y-dy);lineTo(x+dx,y+dy)}
            val fresh=s.rootInActiveWindow ?:return
            try { if(fresh.windowId!=root.windowId || fresh.packageName?.toString()!=pkg || locked)return } finally {fresh.recycle()}
            s.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,if(reels)180L else 104L)).build(),null,null)
        } finally { nodes.forEach { it.recycle() } }
    }
}
