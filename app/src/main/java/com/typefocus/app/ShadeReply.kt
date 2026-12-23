package com.typefocus.app

import android.app.KeyguardManager
import android.content.SharedPreferences
import android.graphics.*
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.view.accessibility.AccessibilityWindowInfo as Window

/** Operates exclusively in the foreground unlocked notification shade.
 * The choices contain only in-memory node identities and screen bounds. */
@Suppress("DEPRECATION")
internal class ShadeReply(private val service:FocusService,private val prefs:SharedPreferences,
    private val main:Handler,private val events:(Boolean)->Unit,private val pulse:()->Unit) {
    private val wm=service.getSystemService(WindowManager::class.java)
    private val keys=Spatial.vertical(0)
    private var overlay:View?=null
    private var choices=emptyList<Item>()
    private var window=-1
    private var follow=-1
    private var retries=0
    private data class Item(val node:Node,val rect:Rect,val editor:Boolean)
    val active get()=overlay!=null
    private val dismiss=Runnable { cancel() }
    private val refocus=object:Runnable {
        override fun run(){
            if(follow<0)return
            val id=follow
            val found=runCatching { inspect { r,items->
                if(r.windowId==id)items.singleOrNull { it.editor }?.let { focus(it.node) }==true else false
            } }.getOrNull()
            if(found==false && retries++<4)main.postDelayed(this,55L) else follow=-1
        }
    }
    fun cancel(){
        main.removeCallbacks(dismiss);main.removeCallbacks(refocus);follow=-1
        if(active)runCatching { events(false) }
        overlay?.let { runCatching { wm?.removeViewImmediate(it) } };overlay=null
        choices.forEach { it.node.recycle() };choices=emptyList();window=-1
    }
    private fun allowed()=service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked==false &&
        prefs.getBoolean("shade_reply",true) && prefs.getBoolean(FocusService.CONSUME,false) &&
        prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).isNullOrEmpty()
    private fun root():Node? {
        if(!allowed())return null
        val n=service.rootInActiveWindow ?:return null
        val w=n.window
        val ok=try { n.packageName?.toString()=="com.android.systemui" && w!=null &&
            w.type==Window.TYPE_SYSTEM && w.isActive && w.isFocused && w.displayId==0 }
        finally {w?.recycle()}
        if(ok)return n
        n.recycle();return null
    }
    private fun bounds(n:Node)=Rect().also(n::getBoundsInScreen)
    private fun id(n:Node)=n.viewIdResourceName.orEmpty().substringAfterLast('/')
    private fun isReply(n:Node)=!n.isEditable && n.isEnabled && n.isVisibleToUser && n.isClickable && n.actionList.any { it.id==Node.ACTION_CLICK } &&
        (RefinedPolicy.replyAction(n.contentDescription?.toString().orEmpty()) ||
            (n.className?.toString()?.endsWith("Button")==true || id(n) in setOf("action0","action_button","reply_action")) &&
                RefinedPolicy.replyAction(n.text?.toString().orEmpty()))
    private fun isInput(n:Node)=n.isEditable && (id(n) in setOf("remote_input_text","remote_input_edit_text","remote_input_edittext") ||
        n.className?.toString()?.endsWith("RemoteEditText")==true)
    private data class Walk(val n:Node,val row:Boolean,val shade:Boolean)
    private fun inspect(block:(Node,List<Item>)->Boolean):Boolean? {
        val r=root() ?:return null
        val q=arrayListOf(Walk(r,false,false));val items=mutableListOf<Item>()
        val until=SystemClock.uptimeMillis()+250L
        var i=0
        try {
            while(i<q.size) {
                if(SystemClock.uptimeMillis()>=until)return false
                val (n,parent,inShade)=q[i++]
                if(n.windowId!=r.windowId || !n.isVisibleToUser)continue
                if(n.isPassword || n.isEditable && n.isFocused && !isInput(n))return false
                val id=id(n)
                val shade=inShade || id in setOf("notification_stack_scroller","notification_panel","notification_container_parent","notification_shade","notification_panel_view")
                val row=parent || id in setOf("expandableNotificationRow","notification_content_container","notification_main_column","notification_content","status_bar_latest_event_content","notification_row","notification_children_container","actions_container","remote_input") ||
                    n.className?.toString()?.endsWith("ExpandableNotificationRow")==true
                if(shade && row && n.isEnabled && (isInput(n) || isReply(n))) {
                    val b=bounds(n)
                    if(!b.isEmpty && bounds(r).contains(b))items.add(Item(n,b,n.isEditable))
                }
                for(j in 0 until n.childCount){
                    if(q.size>=600)return false
                    n.getChild(j)?.let { q.add(Walk(it,row,shade)) }
                }
            }
            return block(r,items.sortedWith(compareBy({it.rect.top},{it.rect.left})))
        } finally {q.forEach { it.n.recycle() }}
    }
    private fun focus(n:Node)=n.isFocused || n.performAction(Node.ACTION_FOCUS)
    private fun request(r:Node,item:Item):Boolean {
        val n=item.node
        val current=root() ?:return false
        try {
            if(current.windowId!=r.windowId || !n.refresh() || n.windowId!=current.windowId ||
                !n.isVisibleToUser || !n.isEnabled || n.isPassword || bounds(n)!=item.rect)return false
            if(item.editor)return isInput(n) && focus(n)
            if(!isReply(n) || !n.performAction(Node.ACTION_CLICK))return false
            follow=r.windowId;retries=0;main.postDelayed(refocus,32L)
            return true
        } finally { current.recycle() }
    }
    fun start():Boolean {
        cancel()
        return try {
            inspect { r,items->
                val open=items.filter { it.editor }
                val list=if(open.size==1 && open.single().node.isFocused)open else items
                when(RefinedPolicy.replyChoice(list.size)){
                    "single"->if(request(r,list.single()))pulse()
                    "choose"->{
                        if(list.any { a->list.any { b->a!==b && Rect.intersects(a.rect,b.rect) } })return@inspect false
                        choices=list.map { it.copy(node=Node.obtain(it.node)) };window=r.windowId
                        val view=object:View(service) {
                            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
                            override fun onDraw(c:Canvas) {
                                val pos=IntArray(2);getLocationOnScreen(pos)
                                val u=resources.displayMetrics.density;val side=20*u
                                choices.forEachIndexed { ix,t->
                                    val x=(t.rect.right-pos[0]+3*u).coerceIn(0f,(width-side).coerceAtLeast(0f))
                                    val y=(t.rect.exactCenterY()-pos[1]-side/2).coerceIn(0f,(height-side).coerceAtLeast(0f))
                                    paint.color=Color.rgb(255,241,226);paint.style=Paint.Style.FILL
                                    c.drawRoundRect(x,y,x+side,y+side,5*u,5*u,paint)
                                    paint.color=Color.rgb(93,53,33);paint.style=Paint.Style.STROKE;paint.strokeWidth=u
                                    c.drawRoundRect(x,y,x+side,y+side,5*u,5*u,paint)
                                    paint.style=Paint.Style.FILL;paint.textAlign=Paint.Align.CENTER;paint.textSize=14*u;paint.typeface=Typeface.DEFAULT_BOLD
                                    c.drawText(keys[ix].toString(),x+side/2,y+side/2-(paint.ascent()+paint.descent())/2,paint)
                                }
                            }
                        }
                        view.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        val lp=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT)
                        requireNotNull(wm).addView(view,lp);overlay=view;events(true);main.postDelayed(dismiss,10000);pulse()
                    }
                }
                true
            }!=null
        } catch(_:RuntimeException){cancel();true}
    }
    fun check(){
        if(!active)return
        val r=root()
        try { if(r==null || r.windowId!=window || choices.any { !it.node.refresh() || !it.node.isVisibleToUser || bounds(it.node)!=it.rect })cancel() }
        finally {r?.recycle()}
    }
    fun key(e:KeyEvent):Boolean {
        if(e.action!=KeyEvent.ACTION_DOWN || e.repeatCount>0 || KeyEvent.isModifierKey(e.keyCode))return false
        main.removeCallbacks(refocus);follow=-1
        if(!active)return false
        if(e.keyCode==KeyEvent.KEYCODE_BACK || e.keyCode==KeyEvent.KEYCODE_ESCAPE){cancel();return true}
        if(!e.hasNoModifiers() || e.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z){cancel();return false}
        val index=keys.indexOf('A'+(e.keyCode-KeyEvent.KEYCODE_A))
        try {
            if(index in choices.indices)inspect { r,items->
                if(r.windowId!=window || items.size!=choices.size || choices.indices.any { items[it]!=choices[it] })return@inspect false
                val item=items[index]
                cancel()
                if(request(r,item))pulse()
                true
            }
        } finally {if(active)cancel()}
        return true
    }
}
