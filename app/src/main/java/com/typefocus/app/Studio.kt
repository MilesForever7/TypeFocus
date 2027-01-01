package com.typefocus.app
import android.accessibilityservice.*
import android.app.KeyguardManager
import android.content.SharedPreferences
import android.graphics.*
import android.os.*
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast

@Suppress("DEPRECATION")
internal class Studio(val service:FocusService,val p:SharedPreferences,val xray:XRayController) {
    private val handler=Handler(service.mainLooper)
    private val gestureHandler=Handler(service.mainLooper)
    private var epoch=0L
    private var pkg=""
    private var window=-1
    private var key=-1
    private var device=-1
    private var press=-1L
    private var released=false
    private var limit=0L
    private var holdStart=0L
    private var viewport=Rect()
    private var scrollHold=false
    fun cancelScroll(){if(scrollHold && running)cancel()}
    val holding get()=running && holdStart!=0L
    val running get()=pkg.isNotEmpty()
    private fun notice(s:String)=Toast.makeText(service,s,Toast.LENGTH_SHORT).show()
    fun cancel(reason:String="") {
        if(holdStart!=0L){
            BlackBox.add("hold ms="+(SystemClock.uptimeMillis()-holdStart)+" end="+when{
                reason.isNotEmpty()->reason
                released->"key up"
                SystemClock.uptimeMillis()>=limit->"time limit"
                else->"cancelled or screen changed"
            })
            holdStart=0L
        }
        if(running && reason.isNotBlank()){BlackBox.add(reason);notice(reason)}
        scrollHold=false;epoch++;pkg="";key=-1;released=true;handler.removeCallbacksAndMessages(null)
    }
    fun event(e:KeyEvent):Boolean {
        if(!running)return false
        if(e.action==KeyEvent.ACTION_UP && e.deviceId==device && e.keyCode==key && e.downTime==press){
            released=true
            if(holdStart!=0L)BlackBox.add("release received age="+(e.eventTime-e.downTime)+" cancelled="+e.isCanceled)
        }
        if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0 && !KeyEvent.isModifierKey(e.keyCode)){
            cancel()
            return e.keyCode==KeyEvent.KEYCODE_BACK
        }
        return false
    }
    fun check(){if(running && frame()==null)cancel()}
    private fun frame():Rect? {
        if(!running || (!scrollHold && !p.getBoolean(PersonalSettings.ENABLED,false)) || !Unbound.allows(p,pkg) || service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked!=false)return null
        val root=service.rootInActiveWindow ?:return null
        try {
            if(root.packageName?.toString()!=pkg || root.isPassword)return null
            val win=root.window ?:return null
            try { if(!win.isActive || win.type!=AccessibilityWindowInfo.TYPE_APPLICATION || win.displayId!=0 || window>=0 && window!=root.windowId)return null }
            finally {win.recycle()}
            val focus=root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
            try { if(focus?.isPassword==true || scrollHold && focus?.isEditable==true)return null } finally {focus?.recycle()}
            return Rect().also(root::getBoundsInScreen).takeUnless { it.isEmpty }
        } finally {root.recycle()}
    }
    private fun later(ms:Long,task:()->Unit) {
        val token=epoch
        handler.postDelayed({if(epoch==token && running)runCatching(task).onFailure { cancel("Shortcut stopped") }},ms)
    }
    fun start(name:String,e:KeyEvent,steps:String):Boolean {
        cancel()
        if(Unbound.lockedApp(name) || !Unbound.validSteps(steps)){notice("Macro unavailable here");return true}
        pkg=name;window=-1;key=e.keyCode;device=e.deviceId;press=e.downTime;released=false
        BlackBox.begin(name,"macro")
        val list=steps.split(',')
        fun run(i:Int,until:Long) {
            if(i>=list.size){cancel();return}
            val box=frame() ?:return cancel("App changed")
            val step=list[i]
            BlackBox.add("step "+(i+1))
            fun next(){later(34){run(i+1,SystemClock.uptimeMillis()+2200)}}
            when(step) {
                "end"->cancel()
                "map"->{val app=pkg;cancel();if(Unbound.allows(p,app))xray.start(p.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty(),p.getString(FocusService.XRAY_THEME,"app") ?: "app")}
                "back"->if(service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))next() else cancel("Back unavailable")
                "up","down","left","right"->{
                    if(!xray.checkMacro(pkg))return cancel("Protected or incomplete screen")
                    val dx=box.width()*when(step){"left"->.24f;"right"->-.24f;else->0f}
                    val dy=box.height()*when(step){"up"->.24f;"down"->-.24f;else->0f}
                    val path=Path().apply { moveTo(box.exactCenterX()+dx,box.exactCenterY()+dy);lineTo(box.exactCenterX()-dx,box.exactCenterY()-dy) }
                    send(GestureDescription.StrokeDescription(path,0,180)){next()}
                }
                else->{
                    val result=xray.macroControl(pkg,step.last(),step.startsWith("wait"))
                    if(result==2){
                        val (id,rect,point)=xray.macroSpot(pkg,step.last()) ?:return cancel("Point unavailable")
                        window=id
                        if(frame()!=rect)return cancel("Point moved")
                        val line=Path().apply {moveTo(point.first.toFloat(),point.second.toFloat())}
                        send(GestureDescription.StrokeDescription(line,0,45)){window=-1;next()}
                    } else if(result>0)next()
                    else if(result==0 && SystemClock.uptimeMillis()<until)later(70){run(i,until)}
                    else cancel("Step "+(i+1)+" unavailable")
                }
            }
        }
        runCatching {run(0,SystemClock.uptimeMillis()+2200)}.onFailure { cancel("Macro stopped") }
        return true
    }
    private fun send(stroke:GestureDescription.StrokeDescription,release:Path?=null,done:()->Unit){
        val token=epoch
        val cb=object:AccessibilityService.GestureResultCallback(){
            override fun onCompleted(description:GestureDescription){
                if(epoch!=token && release!=null && !running){
                    runCatching {
                        val lift=stroke.continueStroke(release,0L,1L,false)
                        service.dispatchGesture(GestureDescription.Builder().addStroke(lift).build(),null,null)
                    }
                }
                if(epoch==token && running)runCatching(done).onFailure {BlackBox.add("continuation error="+it.javaClass.simpleName);cancel("Gesture continuation failed")}
            }
            override fun onCancelled(description:GestureDescription){if(epoch==token)cancel("Gesture cancelled by Android")}
        }
        if(!service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(),cb,gestureHandler))cancel("Gesture unavailable")
    }
    fun touch(name:String,id:Int,e:KeyEvent,x:Int,y:Int,mode:String,box:Rect,fromScroll:Boolean=false) {
        cancel()
        if(Unbound.lockedApp(name))return notice("Gesture disabled here")
        scrollHold=fromScroll
        BlackBox.begin(name,"gesture "+mode)
        pkg=name;window=id;key=e.keyCode;device=e.deviceId;press=e.downTime;released=false;viewport=Rect(box)
        if(frame()!=box || !box.contains(x,y))return cancel("Screen changed")
        val path=Path().apply {moveTo(x.toFloat(),y.toFloat())}
        val duration=p.getString("long_ms","650")?.toLongOrNull()?.coerceIn(400,1500) ?: 650L
        if(mode=="hold"){
            holdStart=SystemClock.uptimeMillis()
            limit=holdStart+(p.getString("hold_limit","15")?.toLongOrNull()?.coerceIn(5,60) ?: 15L)*1000
            BlackBox.add("hold started source="+(if(fromScroll)"viewer" else "shortcut")+" latency="+(holdStart-e.downTime))
            var count=0
            var lastX=x
            val offset=if(x+1<box.right)1 else -1
            fun piece(prev:GestureDescription.StrokeDescription?) {
                val more=!released && SystemClock.uptimeMillis()<limit && frame()==viewport
                val ms=if(!more)1L else if(fromScroll)105L else 80L
                // Keep successive segments connected, with distinct start and end samples.
                val dest=if(more && lastX==x)x+offset else x
                val segment=Path().apply {moveTo(lastX.toFloat(),y.toFloat());lineTo(dest.toFloat(),y.toFloat())}
                val lift=Path().apply {moveTo(dest.toFloat(),y.toFloat())}
                val next=prev?.continueStroke(segment,0,ms,more) ?: GestureDescription.StrokeDescription(segment,0,ms,more)
                lastX=dest
                count++
                if(count<=2 || !more)BlackBox.add("hold segment=$count continuing=$more released=$released")
                send(next,if(more)lift else null){if(more)piece(next) else cancel()}
            }
            piece(null)
        } else {
            send(GestureDescription.StrokeDescription(path,0,if(mode=="long")duration else 45L)){
                if(mode=="double")later(66){
                    if(frame()!=viewport || !xray.checkMacro(name))cancel("Screen changed")
                    else send(GestureDescription.StrokeDescription(path,0,45)){cancel()}
                } else cancel()
            }
        }
    }
}
