package com.typefocus.app
import android.accessibilityservice.*
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.widget.TextView
import android.view.accessibility.AccessibilityEvent as Event
import android.view.accessibility.AccessibilityWindowInfo as Window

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
    private val gesture=ScrollGesture()
    private val mode get()=p.getString("scroll_start","both") ?: "both"
    private var held=-1
    private var since=0L
    private var threshold=2500L
    private var pkg=""
    private var suspended=false
    private val session=ScrollSession()
    private var video=false
    private var help=false
    private var last=0L
    private var lastVideo=false
    private var badge:TextView?=null
    private val wm get()=s.getSystemService(WindowManager::class.java)
    private val locked get()=s.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false
    var active=false
        private set
    private var window=-1
    private var suspendedForEditor=false
    private val writingGuard=WritingGuard()
    private var intentEpoch=0
    private val viewers=ViewerControls(s,main,::valid)
    private val jump=ListJump(main,::valid)
    private val style get()=p.getString("scroll_display",if(p.getBoolean("scroll_help",false))"guided" else "minimal")
    private val home by lazy {
        val intent=android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        s.packageManager.resolveActivity(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }
    private fun eligible(app:String)=app.isNotBlank() && app!=home && app!=s.packageName && permitted(app) &&
        !app.contains("launcher",true) && FlowRules.scanAllowed(app)
    private fun input(n:Node)=n.isEditable || n.isPassword || n.actionList.any { it.id==Node.ACTION_SET_TEXT } ||
        n.className?.toString()?.endsWith("EditText")==true
    private fun safeWindow(root:Node):Boolean {
        val w=root.window ?:return false
        return try { w.isActive && w.type==Window.TYPE_APPLICATION && w.displayId==0 && !root.isPassword }
            finally {w.recycle()}
    }
    private fun valid(app:String,id:Int):Boolean {
        if(!active || suspended || app!=pkg || id!=window || locked || s.overlayBusy || !eligible(app))return false
        val root=s.rootInActiveWindow ?:return false
        try {
            if(root.windowId!=id || root.packageName?.toString()!=app || !safeWindow(root))return false
            val editor=root.findFocus(Node.FOCUS_INPUT)
            return try { editor==null || !input(editor) } finally {editor?.recycle()}
        } finally {root.recycle()}
    }
    private fun relinquish(root:Node,field:Node):Boolean {
        if(!field.refresh() || root.packageName?.toString()!=FlowRules.WA || field.windowId!=root.windowId ||
            !field.viewIdResourceName.orEmpty().endsWith("/entry") || !field.isEditable || !field.isFocused ||
            field.isPassword || !field.isEnabled || !field.isVisibleToUser)return false
        if(!FlowRules.reclaim(!p.getBoolean("scroll_typing",false),true,
                field.isShowingHintText || field.text.isNullOrEmpty(),true,field.isPassword))return false
        return field.performAction(Node.ACTION_CLEAR_FOCUS)
    }
    fun writing(){
        if(!active)return
        val token=writingGuard.start(SystemClock.uptimeMillis())
        suspendNow()
        main.postAtTime({ if(active && writingGuard.due(token,SystemClock.uptimeMillis()))runCatching {check()} },token)
    }
    fun sent(){
        if(mediaOnly || !active || pkg!=FlowRules.WA || p.getBoolean("scroll_typing",false))return
        val key=intentEpoch;val id=window
        fun verify(attempt:Int){
            if(mediaOnly || key!=intentEpoch || !active || locked || s.overlayBusy || pkg!=FlowRules.WA || id!=window)return
            val r=s.rootInActiveWindow ?:return
            try {
                if(r.windowId!=id || r.packageName?.toString()!=pkg || !eligible(pkg) || !safeWindow(r))return
                val f=r.findFocus(Node.FOCUS_INPUT)
                val done=try { f==null || !input(f) || relinquish(r,f) }finally{f?.recycle()}
                if(done){writingGuard.clear();check();return}
                if(attempt<4)main.postDelayed({runCatching {verify(attempt+1)}},95)
            } finally {r.recycle()}
        }
        main.postDelayed({runCatching {verify(0)}},45)
    }
    private val ready=Runnable {
        if(held>=0 && !locked && p.getBoolean("scroll_on",true)) {
            pulse(true)
        }
    }
    private fun pulse(triple:Boolean=false) {
        if(!p.getBoolean("scroll_buzz",true) || p.getString(ShortcutConfig.HAPTIC,"subtle")=="off")return
        runCatching { s.getSystemService(Vibrator::class.java)?.vibrate(if(triple)
            VibrationEffect.createWaveform(longArrayOf(0,12,55,12,55,12),intArrayOf(0,75,0,75,0,75),-1)
            else VibrationEffect.createOneShot(if(active)22L else 38L,85)) }
    }
    private fun cancel() { main.removeCallbacks(ready);held=-1;gesture.reset() }
    fun stop() {
        intentEpoch++;interruptMotion();cancel()
        if(!active)return
        active=false;session.reset();pkg="";window=-1;writingGuard.clear();suspendedForEditor=false
        s.scrollListening()
        badge?.let { runCatching { wm?.removeViewImmediate(it) } }
        badge=null; pulse()
    }
    private val mediaOnly get()=p.getBoolean("scroll_media_only",false)
    private var mediaClaim=false
    private fun display() {
        if(!active || suspended || s.overlayBusy || mediaOnly && !mediaClaim || style=="invisible" && !help){
            badge?.visibility=View.GONE
            return
        }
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
        v.visibility=View.VISIBLE
        v.maxLines=18;v.textSize=if(help && ScrollKeys.keys.count { ScrollKeys.action(p,it)>0 }>16)10f else 12f
        v.text=if(help) ScrollKeys.keys.filter { ScrollKeys.action(p,it)>0 }.map {
            ScrollKeys.label(it)+"  "+ScrollKeys.actions[ScrollKeys.action(p,it)]
        }.chunked(2).joinToString("\n"){it.joinToString("     ")}+if(p.getBoolean("scroll_back",false))"\nBack  ·  Exit" else "\nRepeat gesture to exit"
        else if(lastVideo || video)"▶" else "↕"
    }
    private var horizontalKey=-1
    private var horizontalPress=-1L
    fun interruptMotion(){
        horizontalKey=-1;endRepeat();jump.cancel();viewers.cancel()
    }
    fun suspendNow(){
        if(!active)return
        interruptMotion()
        suspended=true
        badge?.visibility=View.GONE
    }
    fun overlay(on:Boolean){
        if(!active)return
        if(on)suspendNow() else main.post {runCatching {check()} }
    }
    fun event(e:Event){
        if(!active)return
        when(e.eventType){
            Event.TYPE_VIEW_SCROLLED->jump.event(e)
            Event.TYPE_VIEW_CLICKED,Event.TYPE_VIEW_FOCUSED->{
                if(e.windowId==window && e.eventType==Event.TYPE_VIEW_CLICKED){
                    interruptMotion()
                    val source=e.source
                    try { if(source==null || input(source))intentEpoch++ }finally{source?.recycle()}
                }
                check()
            }
            Event.TYPE_WINDOWS_CHANGED,Event.TYPE_WINDOW_STATE_CHANGED->check()
        }
    }
    private fun check(){
        if(!active)return
        if(!p.getBoolean("scroll_on",true))return stop()
        if(locked || s.overlayBusy)return suspendNow()
        val root=s.rootInActiveWindow ?:return suspendNow()
        try {
            val app=root.packageName?.toString().orEmpty()
            if(!eligible(app) || !safeWindow(root))return suspendNow()
            if(mediaOnly)badge?.visibility=View.GONE
            val changed=app!=pkg || root.windowId!=window
            if(changed){
                intentEpoch++;interruptMotion();pkg=app;window=root.windowId;video=session.manual(app,window);lastVideo=false;last=0;writingGuard.clear()
            }
            val f=root.findFocus(Node.FOCUS_INPUT)
            suspendedForEditor=try { f!=null && input(f) }finally{f?.recycle()}
            if(suspendedForEditor)writingGuard.clear()
            if(suspendedForEditor || writingGuard.waiting(SystemClock.uptimeMillis())){
                if(!suspended || repeating>=0)suspendNow()
                return
            }
            if(changed || suspended){suspended=false;display()}
        } finally {root.recycle()}
    }
    private var repeating=-1
    private var repeatDevice=-1
    private var repeatWindow=-1
    private var repeatAction=0
    private var count=0
    private var started=0L
    private fun endRepeat(){
        repeating=-1
        main.removeCallbacks(tick)
    }
    private val tick=object:Runnable {
        override fun run(){
            if(repeating<0 || !active || suspended || video || lastVideo || locked ||
                SystemClock.uptimeMillis()-started>30000L)return endRepeat()
            val previous=last
            if(!runCatching {valid(pkg,repeatWindow)}.getOrDefault(false))return suspendNow()
            runCatching { move(repeatAction,++count) }.onFailure { endRepeat() }
            if(last==previous || lastVideo || repeating<0)return endRepeat()
            main.postDelayed(this,if(count>=12)145L else 220L)
        }
    }
    fun release(e:KeyEvent){
        if(e.action==KeyEvent.ACTION_UP){
            viewers.release(e)
            if(e.deviceId==repeatDevice && e.keyCode==repeating)endRepeat()
            if(e.keyCode==horizontalKey)horizontalKey=-1
        }
        if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0 && active){ intentEpoch++;interruptMotion() }
    }
    fun releaseAlt(device:Int,at:Long) {
        if(device!=held)return
        main.removeCallbacks(ready);held=-1
        gesture.release(device,at)
    }
    fun handle(e:KeyEvent):Boolean {
        if(locked){cancel();suspendNow();return false}
        val down=e.action==KeyEvent.ACTION_DOWN
        if(e.device?.isExternal!=false || !down || e.repeatCount!=0)return false
        if(s.overlayBusy || s.studio.running){cancel();return false}
        if(active && !mediaOnly && e.keyCode==KeyEvent.KEYCODE_BACK && p.getBoolean("scroll_back",false)){
            check()
            if(!suspended){stop();return true}
        }
        if(!p.getBoolean("scroll_on",true)){cancel();return false}
        if(e.keyCode==KeyEvent.KEYCODE_ALT_LEFT || e.keyCode==KeyEvent.KEYCODE_ALT_RIGHT) {
            if(!down) {
                releaseAlt(e.deviceId,e.eventTime)
            } else if(e.repeatCount==0) {
                main.removeCallbacks(ready)
                held=e.deviceId;since=e.eventTime
                threshold=p.getString("scroll_delay","2500")?.toLongOrNull()?.coerceIn(1000,3000) ?: 2500L
                val gap=p.getString("scroll_gap","350")?.toLongOrNull() ?: 350L
                if(gesture.press(held,since,gap,mode))pulse(true)
                else if(mode!="double")main.postAtTime(ready,since+threshold)
            }
            return false
        }
        if(!down || e.repeatCount!=0)return false
        val start=gesture.finish(e.deviceId,e.eventTime,mode,threshold) &&
            XRayPolicy.trigger(e.scanCode,e.keyCode,e.isAltPressed,e.isShiftPressed,e.isMetaPressed)
        cancel()
        if(start){
            if(active){
                check()
                if(!mediaOnly && suspendedForEditor && pkg==FlowRules.WA && !p.getBoolean("scroll_typing",false)){
                    val r=s.rootInActiveWindow
                    if(r!=null)try{
                        if(r.windowId==window && safeWindow(r) && eligible(pkg)){
                            val f=r.findFocus(Node.FOCUS_INPUT)
                            try { if(f!=null && relinquish(r,f)){writingGuard.clear();check();return true} }finally{f?.recycle()}
                        }
                    }finally{r.recycle()}
                }
                stop();return true
            }
            val root=s.rootInActiveWindow ?:return true
            try{
                val app=root.packageName?.toString().orEmpty()
                if(!eligible(app) || !safeWindow(root))return true
                val editor=root.findFocus(Node.FOCUS_INPUT)
                if(editor!=null)try {
                    if(editor.isPassword)return true
                    if(!mediaOnly)relinquish(root,editor)
                }finally{editor.recycle()}
                active=true;suspended=true;video=false;lastVideo=false;help=style=="guided";last=0
                s.scrollListening();check();pulse()
            }finally{root.recycle()}
            return true
        }
        if(!active || !e.hasNoModifiers())return false
        val c=when(e.keyCode){
            KeyEvent.KEYCODE_SPACE->' '
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z->'A'+(e.keyCode-KeyEvent.KEYCODE_A)
            else->return false
        }
        val a=ScrollKeys.action(p,c)
        if(a==0)return false
        check()
        if(!FlowRules.owns(a,!e.hasNoModifiers(),suspendedForEditor,s.overlayBusy,suspended) || !active)return false
                // Give Instagram the original key pair, with no synthetic tap or second toggle.
                if(c==' ' && a==9 && e.hasNoModifiers() && pkg=="com.instagram.android"){
                    val r=s.rootInActiveWindow
                    if(r!=null)try {
                        val editor=r.findFocus(Node.FOCUS_INPUT)
                        val allow=try { r.packageName?.toString()==pkg && !locked && permitted(pkg) &&
                            (editor==null || !editor.isEditable && !editor.isPassword && editor.actionList.none { it.id==Node.ACTION_SET_TEXT }) }
                        finally {editor?.recycle()}
                        if(allow){
                            BlackBox.begin(pkg,"scroll playback")
                            BlackBox.add("native space passed through • outcome unknown")
                            return false
                        }
                        return false
                    } finally { r.recycle() }
                }

        if(mediaOnly && (a !in 1..4 && a!=9 || pkg in setOf(FlowRules.WA,FlowRules.SNAP) && a !in 2..4))return false
        mediaClaim=false
        val previous=last
        move(a,0,e)
        if(mediaOnly && !mediaClaim){display();return false}
        if(previous!=last && !video && !lastVideo){
            if(a in 1..2){
                repeating=e.keyCode;repeatDevice=e.deviceId;repeatAction=a
                count=0;started=SystemClock.uptimeMillis()
                main.postDelayed(tick,325L)
            } else if(a in 3..4){horizontalKey=e.keyCode;horizontalPress=e.downTime}
        }
        return !suspended
    }
    fun repeat(e:KeyEvent){
        if(!active || suspended || horizontalKey!=e.keyCode || horizontalPress!=e.downTime ||
            e.repeatCount<=0 || !e.hasNoModifiers() || e.device?.isExternal!=false || !valid(pkg,repeatWindow))return
        val a=ScrollKeys.action(p,('A'.code+e.keyCode-KeyEvent.KEYCODE_A).toChar())
        if(a in 3..4 && !video && !lastVideo)move(a,e.repeatCount)
    }
    private fun move(a:Int,repeat:Int,event:KeyEvent?=null) {
        if(a==0)return
        if(a==10){
            video=session.toggle(pkg,window);lastVideo=video;display()
            BlackBox.begin(pkg,"scroll mode");BlackBox.add(if(video)"video override" else "automatic")
            android.widget.Toast.makeText(s,if(video)"Video scrolling" else "Automatic scrolling",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if(a==11){help=!help;display();return}
        val now=SystemClock.uptimeMillis()
        if(repeat>0 && now-last < if(repeat>12)125L else 210L)return
        val root=s.rootInActiveWindow ?:return
        val nodes=arrayListOf(root)
        try {
            if(locked || !eligible(pkg) || root.packageName?.toString()!=pkg || root.windowId!=window)return suspendNow()
            val win=root.window ?:return
            try {if(!win.isActive || win.type!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION || win.displayId!=0)return} finally {win.recycle()}
            if(repeat==0)repeatWindow=root.windowId
            else if(root.windowId!=repeatWindow)return
            val viewport=Rect().also(root::getBoundsInScreen)
            if(viewport.isEmpty)return
            val media=mutableListOf<Pair<Node,Int>>()
            val surfaces=mutableListOf<Node>()
            var clipped=false
            var reelSurface=false
            val focused=root.findFocus(Node.FOCUS_INPUT)
            try {
                if(focused!=null && input(focused))return suspendNow()
                if(focused!=null && !RefinedPolicy.canScroll(focused.isPassword,true,SmartSendPolicy.searchOrSensitive(focused.hintText?.toString().orEmpty(),focused.viewIdResourceName.orEmpty()) && !focused.hintText?.toString().orEmpty().equals("search",true)))return
            } finally { focused?.recycle() }
            var player:Rect?=null
            var pager=false
            var feed=false
            var sheet=false
            var viewerRoot=false
            var selected=false
            var index=0
            var best:Node?=null
            var size=0L
            var vertical=false
            var rect=Rect()
            while(index<nodes.size && index<400 && SystemClock.uptimeMillis()-now<180) {
                val n=nodes[index++]
                if(!n.isVisibleToUser || n.windowId!=root.windowId)continue
                if(n.isFocused && input(n))return suspendNow()
                if(n.isPassword)return
                val id=n.viewIdResourceName.orEmpty().substringAfterLast('/')
                val cls=n.className?.toString().orEmpty()
                if(id=="clips_tab" && n.isSelected)selected=true
                val videoRoot=ScrollSession.viewerRoot(id)
                val canvas=cls.endsWith("TextureView") || cls.endsWith("SurfaceView") ||
                    id in setOf("video_view","video_surface","player_view","video_player","video_container")
                val pages=cls.endsWith("ViewPager") || cls.endsWith("ViewPager2") || id.endsWith("pager")
                val list=n.isScrollable && (id.contains("feed_list") || id.contains("feed_recycler") || id.contains("inbox"))
                if(canvas || videoRoot || pages || list || ScrollSession.panel(id,cls,true,true)){
                    val b=Rect().also(n::getBoundsInScreen)
                    if(b.intersect(viewport)){
                        // Supported viewers classify panels and permanent controls together below.
                        if(pkg !in setOf(FlowRules.WA,FlowRules.IG,FlowRules.SNAP) &&
                            ScrollSession.panel(id,cls,n.isClickable || n.isScrollable,b.height()<viewport.height()*.84))sheet=true
                        if(b.height()>=viewport.height()*.54 && b.width()>=viewport.width()*.34 &&
                            b.centerX() in viewport.left+viewport.width()/4..viewport.right-viewport.width()/4){
                            if(videoRoot){viewerRoot=true;reelSurface=true}
                            if(list)feed=true
                            if(pages && n.actionList.any { it.id==Node.AccessibilityAction.ACTION_SCROLL_UP.id ||
                                it.id==Node.AccessibilityAction.ACTION_SCROLL_DOWN.id || it.id==Node.AccessibilityAction.ACTION_PAGE_UP.id ||
                                it.id==Node.AccessibilityAction.ACTION_PAGE_DOWN.id })pager=true
                            if(canvas || videoRoot){
                                val prev=player
                                if(prev==null || b.width()<prev.width())player=b
                            }
                        }
                    }
                }
                if(a==9 && n.isEnabled && !n.isEditable) {
                    val custom=n.actionList.filter { RefinedPolicy.playback(it.label?.toString().orEmpty()) }
                    val name=n.contentDescription?.toString().orEmpty()
                    if(custom.size==1)media.add(n to custom.single().id)
                    else if(n.isClickable && n.actionList.any { it.id==Node.ACTION_CLICK } &&
                        (RefinedPolicy.playback(name) || name.isEmpty() && id in setOf("play_pause","play_pause_button","player_play_pause")))media.add(n to Node.ACTION_CLICK)
                    if(pkg=="com.instagram.android" && (id in setOf("clips_video_container","clips_viewer_video_layout","video_view","video_surface") ||
                        n.className?.toString() in setOf("android.view.TextureView","android.view.SurfaceView"))) {
                        val box=Rect().also(n::getBoundsInScreen)
                        if(box.intersect(viewport) && box.width()>=viewport.width()*.8f && box.height()>=viewport.height()*.55f)surfaces.add(n)
                    }
                }
                if(n.isScrollable && n.isEnabled && !n.isEditable && !n.isPassword) {
                    val b=Rect().also(n::getBoundsInScreen)
                    if(b.intersect(viewport)){
                        val area=b.width().toLong()*b.height()
                        val directional=a in 1..2 && b.height()>=viewport.height()*.36 && n.actionList.any {
                            it.id==Node.AccessibilityAction.ACTION_SCROLL_UP.id || it.id==Node.AccessibilityAction.ACTION_SCROLL_DOWN.id
                        }
                        if((directional && !vertical) || (directional==vertical && area>size)){
                            vertical=directional;size=area;best=n;rect=b
                        }
                    }
                }
                for(i in 0 until n.childCount) {
                    if(nodes.size>=400 || SystemClock.uptimeMillis()-now>=180){clipped=true;break}
                    n.getChild(i)?.let { nodes.add(it) }
                }
            }
            val completeTree=index==nodes.size && !clipped
            val viewer=Viewer.detect(pkg,nodes,viewport,completeTree)
            val covered=viewer.obscured || sheet
            // A large inline preview inside a feed is still a feed. A selected viewer
            // with a full current root can supersede a retained background feed.
            val ordinaryFeed=feed && !(selected && viewerRoot)
            val evidence=!ordinaryFeed && (viewerRoot || selected || viewer.reelHint)
            val reels=if(mediaOnly)!covered && !ordinaryFeed && !viewer.storyHint && (viewerRoot || viewer.scene==FlowRules.Scene.REEL || player!=null && pager && completeTree)
                else session.video(pkg,window,now,evidence,player!=null || viewer.rect!=viewport,
                pager,ordinaryFeed,viewer.storyHint,covered,completeTree)
            if(mediaOnly){
                mediaClaim=FlowRules.mediaKey(viewer.scene,reels,covered,a)
                if(!mediaClaim){endRepeat();return}
                display()
            }
            if(repeat==0 && a in 1..8){
                BlackBox.begin(pkg,"scroll movement")
                BlackBox.add("scene="+viewer.scene+" auto="+evidence+" manual="+video+" canvas="+(player!=null)+
                    " pager="+pager+" sheet="+covered+" complete="+completeTree+" video="+reels)
            }
            if(covered && (evidence || video || viewer.storyHint || player!=null && pager) && a in 1..9){
                BlackBox.add("blocked by foreground panel");endRepeat();return
            }
            val pageRegion=best!=null && rect.width()>=viewport.width()*.45 && rect.height()>=viewport.height()*.55 &&
                best.actionList.any {it.id==Node.ACTION_SCROLL_FORWARD || it.id==Node.ACTION_SCROLL_BACKWARD}
            val scene=if(ordinaryFeed && !viewer.storyHint && !covered)FlowRules.Scene.PAGE else viewer.scene
            val motion=FlowRules.movement(scene,a,viewer.storyHint,viewer.obscured,vertical || pageRegion,reels)
            Insights.note("Scroll",pkg,window,"${viewer.scene} · $motion · ${viewer.signals} · vertical=$vertical complete=$completeTree")
            // An uncertain viewer can still expose a real vertical list. Do not guess an edge or
            // send Down into a possible story reply bar.
            if(scene==FlowRules.Scene.UNCERTAIN && motion==FlowRules.Motion.NORMAL &&
                a in 1..2 && !reels && vertical && best!=null){
                val direction=if(a==1)Node.AccessibilityAction.ACTION_SCROLL_UP.id else Node.AccessibilityAction.ACTION_SCROLL_DOWN.id
                if(best.refresh() && best.isVisibleToUser && best.isEnabled && !best.isEditable &&
                    best.actionList.any{it.id==direction} && valid(pkg,root.windowId) && best.performAction(direction)){
                    last=now
                    Insights.note("Scroll",pkg,window,"Vertical list action accepted · viewer uncertain")
                } else Insights.note("Scroll",pkg,window,"No verified movement in that direction")
                return
            }
            if(motion!=FlowRules.Motion.NORMAL){
                if(repeat==0)BlackBox.add("movement="+motion+" "+viewer.signals)
                endRepeat()
                if(motion!=FlowRules.Motion.BLOCK && event!=null && valid(pkg,root.windowId))
                    viewers.arm(event,pkg,root.windowId,viewer,viewport,a,motion)
                return
            }
            if(scene==FlowRules.Scene.UNCERTAIN && !reels && pageRegion && repeat>0)return
            if(reels && a in 3..8){BlackBox.add("video mode • vertical movement only");return}
            if(reels!=lastVideo){ lastVideo=reels;display() }
            if(repeat>0 && (reels || !completeTree && pkg in setOf(FlowRules.IG,"com.google.android.youtube")))return
            if(a==9) {
                val fresh=s.rootInActiveWindow ?:return
                try { if(fresh.windowId!=root.windowId || fresh.packageName?.toString()!=pkg || locked)return } finally { fresh.recycle() }
                var requested=false
                val complete=index==nodes.size && !clipped
                if(complete && media.size==1) {
                    val (button,command)=media.single()
                    val desc=button.contentDescription?.toString()
                    val old=Rect().also(button::getBoundsInScreen)
                    val originalId=button.viewIdResourceName
                    val label=button.actionList.singleOrNull { it.id==command }?.label?.toString()
                    if(button.refresh() && originalId==button.viewIdResourceName && button.isVisibleToUser && button.isEnabled && button.windowId==root.windowId &&
                        button.contentDescription?.toString()==desc && old==Rect().also(button::getBoundsInScreen) &&
                        button.actionList.any { it.id==command && it.label?.toString()==label }) requested=button.performAction(command)
                } else if(complete && media.isEmpty() && reelSurface && surfaces.size==1 && p.getBoolean("reels_tap",false)) {
                    val node=surfaces.single()
                    val box=Rect().also(node::getBoundsInScreen)
                    if(node.refresh() && node.isVisibleToUser && node.windowId==root.windowId &&
                        box==Rect().also(node::getBoundsInScreen) && box.intersect(viewport)) {
                        val x=box.exactCenterX();val y=box.exactCenterY()
                        if(nodes.none { it!=node && it.isClickable && Rect().also(it::getBoundsInScreen).let { b->
                            b.contains(x.toInt(),y.toInt()) && (b.width()<box.width()*.7f || b.height()<box.height()*.5f) } }) {
                            val path=Path().apply {moveTo(x,y)}
                            requested=s.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,52)).build(),null,null)
                        }
                    }
                }
                BlackBox.begin(pkg,"scroll playback")
                BlackBox.add("complete=$complete controls="+media.size+" surfaces="+surfaces.size+" requested=$requested")
                if(!requested){BlackBox.flag("playback unavailable");android.widget.Toast.makeText(s,"No verified playback control",android.widget.Toast.LENGTH_SHORT).show()}
                return
            }
            if(a==7 || a==8) {
                if(completeTree)jump.start(pkg,root.windowId,nodes,viewport,a==8) else BlackBox.flag("jump withheld: incomplete tree")
                return
            }
            if(a in 5..6 && !reels && completeTree && !covered && scene==FlowRules.Scene.PAGE && best!=null){
                val direction=if(a==5)Node.AccessibilityAction.ACTION_PAGE_UP.id else Node.AccessibilityAction.ACTION_PAGE_DOWN.id
                val old=Rect().also(best::getBoundsInScreen)
                if(best.actionList.any { it.id==direction } && best.refresh() && best.isEnabled && best.isVisibleToUser &&
                    old==Rect().also(best::getBoundsInScreen) && valid(pkg,root.windowId)){
                    val accepted=best.performAction(direction)
                    BlackBox.add("native page action=$a accepted=$accepted")
                    if(accepted){last=now;return}
                }
            }
            if(best==null && !reels){
                BlackBox.add("no scroll region · "+viewer.signals)
                Insights.note("Scroll",pkg,window,"No visible scrolling region · "+viewer.signals)
                return
            }
            if(best==null)rect=viewport
            if(reels)rect=when {
                viewer.reelHint && viewer.rect!=viewport->viewer.rect
                else->player ?: viewport
            }
            if(rect.width()<100 || rect.height()<100)return
            val horizontal=a==3 || a==4
            val sign=if(a==1 || a==3 || a==5)1 else -1
            val length=if(reels || a>=5)0.68f else if(repeat>12)0.46f else 0.24f
            val x=rect.exactCenterX();val y=rect.exactCenterY()
            val dx=if(horizontal)sign*rect.width()*length/2 else 0f
            val dy=if(horizontal)0f else sign*rect.height()*length/2
            val path=Path().apply {moveTo(x-dx,y-dy);lineTo(x+dx,y+dy)}
            if(!valid(pkg,root.windowId))return suspendNow()
            val fresh=s.rootInActiveWindow ?:return
            try { if(fresh.windowId!=root.windowId || fresh.packageName?.toString()!=pkg || locked)return } finally {fresh.recycle()}
            val request=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,if(reels)180L else 104L)).build()
            val log=BlackBox.session()
            val movement=BlackBox.movement()
            val cb=object:AccessibilityService.GestureResultCallback(){
                override fun onCompleted(description:GestureDescription){if(BlackBox.session()==log)BlackBox.add("scroll #$movement action=$a completed")}
                override fun onCancelled(description:GestureDescription){if(BlackBox.session()==log)BlackBox.add("scroll #$movement action=$a cancelled")}
            }
            val accepted=if(!reels)s.dispatchGesture(request,cb,main) else dispatchVideo(request)
            if(repeat==0)BlackBox.add("gesture requested="+accepted)
            if(!accepted)endRepeat() else last=now
            Insights.note("Scroll",pkg,window,"${viewer.scene} · swipe requested=$accepted · video=$reels · ${rect.toShortString()}")
        } finally { nodes.forEach { it.recycle() } }
    }

    private fun dispatchVideo(request:GestureDescription):Boolean {
        val id=session.begin(SystemClock.uptimeMillis()) ?:run { BlackBox.add("previous swipe in flight");return false }
        val log=BlackBox.session()
        val movement=BlackBox.movement()
        fun finish(reason:String){
            if(session.finish(id) && BlackBox.session()==log)BlackBox.add("video gesture #$movement "+reason)
        }
        val callback=object:AccessibilityService.GestureResultCallback(){
            override fun onCompleted(gestureDescription:GestureDescription){finish("completed")}
            override fun onCancelled(gestureDescription:GestureDescription){finish("cancelled")}
        }
        val ok=runCatching { s.dispatchGesture(request,callback,main) }.getOrDefault(false)
        if(ok)main.postDelayed({finish("callback timeout")},550L) else finish("rejected")
        return ok
    }
}
