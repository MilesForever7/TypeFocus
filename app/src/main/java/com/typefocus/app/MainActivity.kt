package com.typefocus.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Native Views, no dependencies added to the existing project. All pages scroll on square displays. */
@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences(FocusService.PREFS,Context.MODE_PRIVATE) }
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var page="home"
    private var recordingSend=false
    private fun openRecorder(send:Boolean) { recordingSend=send; show("recorder") }
    private fun currentRecordedChord()=if(recordingSend) ShortcutConfig.getSend(prefs) else ShortcutConfig.get(prefs)
    private fun otherChord()=if(recordingSend) ShortcutConfig.get(prefs) else ShortcutConfig.getSend(prefs)
    private fun defaultRecordedChord()=if(recordingSend) ShortcutConfig.sendDefault else ShortcutConfig.default
    private fun saveRecordedChord(c:ShortcutConfig.Chord) { if(recordingSend) ShortcutConfig.saveSend(prefs,c) else ShortcutConfig.save(prefs,c) }
    private var status: TextView?=null
    private var statusDetail: TextView?=null
    private var statusAction: Button?=null
    private var statusActionKind=""
    private var liveResult: TextView?=null
    private var statsText: TextView?=null
    private var successText: TextView?=null
    private var recordKeys: LinearLayout?=null
    private var recordHint: TextView?=null
    private var saveButton: Button?=null
    private var recordButton: Button?=null
    private val localConsumed=ConsumedKeys()
    private var resumed=false
    private var pendingExport: String?=null
    private var scanSelection=linkedSetOf<Long>()
    private var selecting=false
    private var exportIds=longArrayOf()
    private var compareExport=false
    private var dark=false
    private data class Palette(val bg:Int,val fg:Int,val muted:Int,val surface:Int,val border:Int,val accent:Int,val ink:Int,val cream:Int)
    private lateinit var p:Palette
    private fun profileForPage(target:String)=PersonalCatalog.profiles.firstOrNull { target=="profile:"+it.id }
    private fun profilePalette(app:PersonalCatalog.Profile)=Palette(hex(app.bg),hex(app.fg),hex(app.fg),
        hex(app.surface),hex(app.surface),hex(app.accent),hex(app.fg),hex(app.bg))
    private val roots=listOf("home","profiles","settings","playground")
    private var tab=1
    private fun segments(labels:List<String>,current:Int,nav:Boolean=false,choose:(Int)->Unit):LinearLayout {
        val group=row().apply {
            background=shape(p.surface,if(nav)0 else 18)
            setPadding(dp(4),dp(4),dp(4),dp(4))
        }
        labels.forEachIndexed { i,label->
            val selected=i==current
            val item=text(label,if(nav)11f else 13f,true,if(selected)p.ink else p.muted).apply {
                gravity=Gravity.CENTER;minimumHeight=dp(44)
                background=ripple(if(selected)p.accent else p.surface,14)
                isFocusable=true;isSelected=selected
                setPadding(dp(2),dp(6),dp(2),dp(6))
                setOnClickListener { if(!selected)choose(i) else scroll.smoothScrollTo(0,0) }
                setOnFocusChangeListener { v,f->v.background=if(f)shape(if(selected)p.accent else p.bg,14,p.muted) else ripple(if(selected)p.accent else p.surface,14) }
            }
            group.addView(item,LinearLayout.LayoutParams(0,-2,1f))
        }
        return group
    }
    private fun hub(index:Int) {
        if(index!=tab) {
            if(page=="profiles")scroll.scrollTo(0,0)
            offsets.remove("profiles")
        }
        tab=index;show("profiles")
    }
    private val offsets=mutableMapOf<String,Int>()
    private val history=mutableListOf<String>()
    private fun navigateBack() {
        if(page=="scans" && selecting){selecting=false;scanSelection.clear();show(page,true);return}
        if(history.isNotEmpty())show(history.removeAt(history.lastIndex),true)
        else if(page!="home")show(backPage(),true)
        else finish()
    }
    private fun backPage()=when {
        page in setOf("scans","blackbox","logs")->"diagnostics"
        page=="diagnostics"->"settings"
        page=="optimisations"->"advanced"
        page.startsWith("profile:")->"optimisations"
        page=="shortcuts" || page=="profiles" || page=="xray"->"home"
        else->"home"
    }
    private val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_ -> refreshLive() }
    private fun hex(s:String)=Color.parseColor(s)
    private fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()
    private fun size(n:Int)=if(n<0)n else dp(n)
    private fun palette():Palette = if(dark) Palette(hex("#191713"),hex("#FFF1E2"),hex("#D0BBAA"),hex("#302721"),hex("#554439"),hex("#FFBB91"),hex("#191713"),hex("#FFF1E2"))
        else Palette(hex("#FFF1E2"),hex("#191713"),hex("#69564B"),hex("#F5E4D3"),hex("#E4CDBB"),hex("#FFBB91"),hex("#191713"),hex("#FFF1E2"))
    override fun onCreate(savedInstanceState: Bundle?) {
        ShortcutConfig.migrate(prefs)
        PersonalSettings.migrate(prefs)
        dark=when(prefs.getString(ShortcutConfig.THEME,"system")) { "dark"->true; "light"->false; else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
        setTheme(if(dark) R.style.TypeFocusDark else R.style.TypeFocusLight)
        super.onCreate(savedInstanceState); BlackBox.init(this)
        if(android.os.Build.VERSION.SDK_INT>=33)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { navigateBack() }
        p=palette()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor=Color.TRANSPARENT; window.navigationBarColor=Color.TRANSPARENT
        window.isNavigationBarContrastEnforced=false
        val appearance=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.decorView.post { window.decorView.windowInsetsController?.setSystemBarsAppearance(if(dark) 0 else appearance,appearance) }
        pendingExport=savedInstanceState?.getString("pendingExport")
        exportIds=savedInstanceState?.getLongArray("exportIds") ?: longArrayOf()
        compareExport=savedInstanceState?.getBoolean("compareExport")==true
        scanSelection.addAll(savedInstanceState?.getLongArray("scanSelection")?.toList().orEmpty())
        selecting=savedInstanceState?.getBoolean("selecting")==true
        tab=savedInstanceState?.getInt("tab",1)?.coerceIn(0,2) ?: 1
        history.addAll(savedInstanceState?.getStringArrayList("history").orEmpty())
        savedInstanceState?.getBundle("offsets")?.let { map->map.keySet().forEach { offsets[it]=map.getInt(it) } }
        val dest=savedInstanceState?.getString("page") ?: "home"
        show(if(dest=="recorder")history.removeLastOrNull() ?: "home" else dest,true)
    }
    override fun onSaveInstanceState(outState:Bundle) { offsets[page]=scroll.scrollY
        outState.putBundle("offsets",Bundle().apply { offsets.forEach { (k,y)->putInt(k,y) } })
        outState.putLongArray("exportIds",exportIds)
        outState.putBoolean("compareExport",compareExport)
        outState.putBoolean("selecting",selecting)
        outState.putLongArray("scanSelection",scanSelection.toLongArray())
        outState.putInt("tab",tab);outState.putStringArrayList("history",ArrayList(history))
        outState.putString("page",page); outState.putString("pendingExport",pendingExport); super.onSaveInstanceState(outState) }
    override fun onStart() { super.onStart(); prefs.registerOnSharedPreferenceChangeListener(listener) }
    override fun onResume() { super.onResume(); resumed=true; if(page=="playground" || page=="scans")show(page,true); refreshLive(); updateRecorderVisibility() }
    override fun onPause() { XRayKeyProbe.disarm("activity paused"); resumed=false; cancelRecording(); super.onPause() }
    override fun onStop() { prefs.unregisterOnSharedPreferenceChangeListener(listener); super.onStop() }
    override fun onDestroy() { XRayKeyProbe.disarm("activity destroyed"); ShortcutRecorder.clear(); super.onDestroy() }
    override fun onWindowFocusChanged(hasFocus:Boolean) { super.onWindowFocusChanged(hasFocus); if(!hasFocus) { XRayKeyProbe.disarm("window lost focus"); cancelRecording() } else updateRecorderVisibility(); refreshLive() }
    private fun cancelRecording() {
        ShortcutRecorder.visible=false; ShortcutRecorder.armed=false
        if(page=="recorder") updateRecorder()
    }
    private fun updateRecorderVisibility() { ShortcutRecorder.visible=page=="recorder" && resumed && hasWindowFocus() }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        localConsumed.continuation(event)?.let { if(it) return true }
        // Fallback if the service is disabled or the event is delivered directly to the activity.
        if(page=="recorder" && ShortcutRecorder.offer(event)) { localConsumed.consume(event); return true }
        if(page in roots && currentFocus !is EditText && event.action==KeyEvent.ACTION_DOWN &&
            event.repeatCount==0 && event.hasNoModifiers() && event.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_4){
            localConsumed.consume(event);show(roots[event.keyCode-KeyEvent.KEYCODE_1]);return true
        }
        return super.dispatchKeyEvent(event)
    }
    @Deprecated("Legacy back handling for native Views")
    override fun onBackPressed() { navigateBack() }
    private fun shape(color:Int,radius:Int=18,stroke:Int?=null):GradientDrawable=GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat(); if(stroke!=null)setStroke(dp(1),stroke) }
    private fun ripple(color:Int,radius:Int=16):RippleDrawable=RippleDrawable(ColorStateList.valueOf(if(dark) 0x33FFFFFF else 0x22191713),shape(color,radius),null)
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row()=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun text(s:String,sp:Float=15f,bold:Boolean=false,color:Int=p.fg)=TextView(this).apply {
        this.text=s; textSize=sp; setTextColor(color); typeface=Typeface.create(if(bold) "sans-serif-medium" else "sans-serif",Typeface.NORMAL)
        includeFontPadding=false; setLineSpacing(dp(2).toFloat(),1f)
    }
    private fun add(parent:LinearLayout,v:View,top:Int=0,bottom:Int=0,h:Int=-2) {
        parent.addView(v,LinearLayout.LayoutParams(-1,size(h)).apply { topMargin=dp(top); bottomMargin=dp(bottom) })
    }
    private fun card(parent:LinearLayout,color:Int=p.surface,pad:Int=16,top:Int=12):LinearLayout=column().apply {
        background=shape(color,22); setPadding(dp(pad),dp(pad),dp(pad),dp(pad)); add(parent,this,top)
    }
    private fun caption(parent:LinearLayout,s:String,top:Int=6,color:Int=p.muted)=text(s,13f,false,color).also { add(parent,it,top) }
    private fun section(s:String){ add(content,text(s.uppercase(),12f,true,p.muted),18,2) }
    private fun button(parent:LinearLayout,s:String,primary:Boolean=true,top:Int=10,action:()->Unit):Button=Button(this).apply {
        text=s; isAllCaps=false; textSize=15f; setTextColor(if(primary && !dark)p.cream else if(primary)p.ink else p.fg)
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL); minimumHeight=dp(48); minHeight=dp(48)
        setPadding(dp(14),dp(10),dp(14),dp(10)); background=ripple(if(primary && dark)p.accent else if(primary)p.ink else p.surface,18)
        setOnClickListener { action() }; add(parent,this,top)
    }
    private fun divider(parent:LinearLayout) { add(parent,View(this).apply { setBackgroundColor(p.border) },5,5,1) }
    private fun navIcon(res:Int,color:Int)=ImageView(this).apply {
        setImageResource(res); imageTintList=ColorStateList.valueOf(color); scaleType=ImageView.ScaleType.CENTER_INSIDE
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun navigation(parent:LinearLayout,title:String,sub:String?=null,action:()->Unit) {
        val r=row().apply { background=ripple(p.surface,14); setPadding(dp(12),dp(11),dp(12),dp(11)); minimumHeight=dp(52); isFocusable=true; setOnClickListener { action() } }
        val labels=column(); add(labels,text(title,16f,true)); if(sub!=null)caption(labels,sub,4)
        r.addView(labels,LinearLayout.LayoutParams(0,-2,1f)); r.addView(navIcon(R.drawable.tf_chevron,p.muted),LinearLayout.LayoutParams(dp(24),dp(24))); add(parent,r,6)
    }
    private fun toggle(parent:LinearLayout,title:String,sub:String,checked:Boolean,change:(Boolean)->Unit) {
        val r=row().apply { setPadding(0,dp(10),0,dp(10)); minimumHeight=dp(56) }
        val labels=column(); add(labels,text(title,16f,true)); caption(labels,sub,4)
        r.addView(labels,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(12) })
        val sw=Switch(this).apply {
            isChecked=checked; contentDescription=title
            val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
            // Native track drawables can apply alpha. Use explicit opaque custom shapes for clear contrast.
            splitTrack=false
            thumbDrawable=android.graphics.drawable.StateListDrawable().apply {
                fun thumb(color:Int)=GradientDrawable().apply { setShape(GradientDrawable.OVAL); setColor(color); setSize(dp(20),dp(20)) }
                addState(states[0],thumb(if(page.startsWith("profile:")) Color.WHITE else if(dark)p.ink else p.cream)); addState(states[1],thumb(p.muted))
            }
            trackDrawable=android.graphics.drawable.StateListDrawable().apply {
                fun track(color:Int)=this@MainActivity.shape(color,14).apply { setSize(dp(44),dp(26)) }
                addState(states[0],track(if(page.startsWith("profile:")) p.accent else if(dark)p.accent else p.ink)); addState(states[1],track(p.border))
            }
            thumbTintList=null; trackTintList=null; switchMinWidth=dp(48)
            setOnCheckedChangeListener { _,v -> change(v) }
        }
        r.addView(sw,LinearLayout.LayoutParams(-2,-2)); labels.setOnClickListener { sw.isChecked=!sw.isChecked }; add(parent,r)
    }
    private fun show(target:String,returning:Boolean=false) {
        val animate=::scroll.isInitialized && target!=page && prefs.getBoolean("motion",true) && android.animation.ValueAnimator.areAnimatorsEnabled()
        if(::scroll.isInitialized) {
            offsets[page]=scroll.scrollY
            if(!returning && page!=target)history.add(page)
        }
        if(target!="scans"){selecting=false;scanSelection.clear()}
        if(target in roots) history.clear()
        val previous=offsets[target] ?: 0
        XRayKeyProbe.disarm("page changed")
        ShortcutRecorder.clear(); page=target
        p=profileForPage(target)?.let { profilePalette(it) } ?: palette()
        val profile=profileForPage(target)
        val lightBars=if(profile!=null) profile.id!="ytmusic" else !dark
        val appearance=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if(lightBars) appearance else 0,appearance)
        status=null; statusDetail=null; statusAction=null; statusActionKind=""; liveResult=null; statsText=null; successText=null; recordKeys=null; recordHint=null; saveButton=null; recordButton=null
        scroll=ScrollView(this).apply { isFillViewport=true; clipToPadding=true; setBackgroundColor(p.bg) }
        val outer=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        content=column().apply { setPadding(dp(18),dp(16),dp(18),dp(18)); isFocusableInTouchMode=true }
        // Constrain tablets; no fixed height or portrait-only assumptions.
        val pageContent=content
        val pageScroll=scroll
        outer.addView(pageContent,LinearLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels,dp(560)),-2))
        pageScroll.addView(outer,ViewGroup.LayoutParams(-1,-2))
        val shell=column().apply { setBackgroundColor(p.bg) }
        shell.addView(pageScroll,LinearLayout.LayoutParams(-1,0,1f))
        val bar=if(target=="scans" && selecting)selectionBar() else if(target in roots)segments(listOf("Home","Shortcuts","Settings","Playground"),roots.indexOf(target),true) { show(roots[it]) } else null
        if(bar!=null)shell.addView(bar,LinearLayout.LayoutParams(-1,-2))
        fun applyInsets(insets:WindowInsets) {
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val stable=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            val left=maxOf(bars.left,stable.left); val right=maxOf(bars.right,stable.right)
            val lower=maxOf(bars.bottom,stable.bottom,ime.bottom)
            pageScroll.setPadding(left,maxOf(bars.top,stable.top),right,if(bar==null)lower else 0)
            bar?.setPadding(left+dp(8),dp(5),right+dp(8),lower+dp(5))
            val available=resources.displayMetrics.widthPixels-left-right
            pageContent.layoutParams=pageContent.layoutParams.apply { this.width=minOf(dp(560),available.coerceAtLeast(1)) }
        }
        pageScroll.setOnApplyWindowInsetsListener { _,insets -> applyInsets(insets); insets }
        window.decorView.rootWindowInsets?.let { applyInsets(it) }
        setContentView(shell)
        if(animate) {
            pageContent.alpha=.68f;pageContent.translationY=dp(6).toFloat()
            pageContent.animate().translationY(0f).alpha(1f).setDuration(145L).start()
        }
        pageScroll.requestApplyInsets()
        pageScroll.post { if(pageScroll===scroll) { window.decorView.rootWindowInsets?.let { applyInsets(it) }; pageScroll.requestApplyInsets() } }
        when(target) {
            "playground"->practice(); "studio"->studioPage(); "settings"->settingsPage(); "labs"->labs(); "learn"->learn(); "keyboard"->keyboardPage()
            "scans"->scans(); "scroll"->scrollPage(); "backup"->backups()
            "blackbox"->blackBoxPage(); "logs"->logsPage(); "optimisations"->{header("App optimisations");appsPage()}; "advanced"->advancedPage()
            "home"->home(); "recorder"->recorder(); "preferences"->preferences(); "excluded"->excluded(); "activity"->activityPage(); "diagnostics"->diagnostics(); "test"->testPage()
            "profiles"->profilesPage(); "shortcuts"->personalShortcuts(); "xray"->xrayPage()
            else->if(profile!=null) profilePage(profile) else home()
        }
        content.requestFocus(); refreshLive(); updateRecorderVisibility()
        if(previous>0)pageScroll.addOnLayoutChangeListener(object:View.OnLayoutChangeListener {
            override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,oright:Int,ob:Int) {
                v.removeOnLayoutChangeListener(this)
                v.scrollTo(0,previous)
            }
        })
    }
    private fun header(title:String,home:Boolean=false) {
        val r=row()
        if(home) {
            val image=ImageView(this).apply { setImageResource(R.drawable.typefocus_mark); contentDescription=null }
            r.addView(image,LinearLayout.LayoutParams(dp(40),dp(40)).apply { marginEnd=dp(10) })
        } else {
            val back=navIcon(R.drawable.tf_back,p.fg).apply { setPadding(dp(10),dp(10),dp(10),dp(10)); background=ripple(p.surface,12); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription="Back"; isFocusable=true; setOnClickListener { navigateBack() } }
            r.addView(back,LinearLayout.LayoutParams(dp(44),dp(44)).apply { marginEnd=dp(12) })
        }
        r.addView(text(title,if(home)26f else 24f,true),LinearLayout.LayoutParams(0,-2,1f)); add(content,r,0,4)
    }
    private fun keycaps(parent:LinearLayout,chord:ShortcutConfig.Chord) {
        parent.removeAllViews(); parent.gravity=Gravity.CENTER
        for((i,key) in chord.keys.withIndex()) {
            if(i>0)parent.addView(text("+",14f,true),LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(4); marginEnd=dp(4) })
            val k=text(key,if(chord.keys.size>3)13f else 17f,true,p.cream).apply { background=shape(p.ink,10); gravity=Gravity.CENTER; setPadding(dp(if(chord.keys.size>3)6 else 12),dp(10),dp(if(chord.keys.size>3)6 else 12),dp(10)); maxLines=1 }
            parent.addView(k,LinearLayout.LayoutParams(0,-2,if(key=="Space")1.5f else 1f))
        }
        parent.contentDescription=chord.label
    }
    private fun serviceEnabled():Boolean = getSystemService(AccessibilityManager::class.java)?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)?.any { it.resolveInfo.serviceInfo.packageName==packageName && it.resolveInfo.serviceInfo.name==FocusService::class.java.name }==true
    private fun home() {
        header("TypeFocus",true)
        val hero=card(content,p.accent,15,9)
        add(hero,text("TYPEFOCUS   /   1.0.6",12f,true,p.ink))
        status=text("Ready to type.",25f,true,p.ink); add(hero,status!!,9)
        statusDetail=text("",14f,false,hex("#514236")); add(hero,statusDetail!!,6)
        statusAction=button(hero,"Enable accessibility",true,12) {
            if(statusActionKind=="resume") { prefs.edit().putBoolean(FocusService.CONSUME,true).apply(); refreshLive() }
            else openAccessibility()
        }.apply { setTextColor(p.cream); background=ripple(p.ink,16); visibility=View.GONE }
        if(prefs.getBoolean(Unbound.ONLY,false) && prefs.getStringSet(Unbound.IN,emptySet()).isNullOrEmpty())
            navigation(content,"No apps enabled","Choose apps or change Allow only"){show("excluded")}
        section("Your toolkit")
        val kit=card(content,p.surface,8,5)
        fun tool(label:String,combo:String,action:()->Unit) {
            val line=row().apply {
                minimumHeight=dp(48);background=ripple(p.surface,14)
                setPadding(dp(6),dp(4),dp(4),dp(4));isFocusable=true;setOnClickListener { action() }
            }
            line.addView(text(label,15f,true),LinearLayout.LayoutParams(0,-2,1f))
            val cap=text(combo,12f,true,p.fg).apply {
                background=shape(p.bg,9,p.border);gravity=Gravity.CENTER
                setPadding(dp(9),dp(6),dp(9),dp(6));maxWidth=dp(135)
            }
            line.addView(cap)
            line.addView(navIcon(R.drawable.tf_chevron,p.muted),LinearLayout.LayoutParams(dp(21),dp(21)))
            add(kit,line)
        }
        tool("Focus & send",ShortcutConfig.get(prefs).label){hub(0)}
        divider(kit)
        tool("App shortcuts","Fn + key"){hub(1)}
        divider(kit)
        tool("X-Ray","Alt + Fn"){show("xray")}
        divider(kit)
        tool("Recall settings","Fn + Space for popup"){startActivity(android.content.Intent(this,RecallActivity::class.java))}
        divider(kit)
        tool("Ready to Scroll",when(prefs.getString("scroll_start","both")){"double"->"2× Alt + Fn";"hold"->"Hold Alt + Fn";else->"Alt gestures"}){show("scroll")}
        navigation(content,"Shortcut guide","Settings, tips and a live typing test"){show("learn")}
        caption(content,"Less tapping. More typing.",16).gravity=Gravity.CENTER
    }
    private fun learn(){
        header("Shortcut guide")
        fun tip(key:String,detail:String) {
            val group=card(content,p.surface,14,9)
            add(group,text(key,16f,true));caption(group,detail)
        }
        navigation(content,"Playground","Safe practice with sample data"){show("playground")}
        tip("Hold a row","Hold Fn + a row letter to reveal available actions. Release the letter, then use W or Fn + W for the second menu row.")
        tip("Mic","Hold Fn + M on a recognised mic if the key is free. A taught shortcut takes priority. On a real chat, releasing the letter can send audio.")
        tip("My actions","Macros combine ordered steps. Use Preview before running one.")
        tip("App access","If shortcuts are silent, check accessibility, enabled features and the app list in Settings.")
        tip("1   /   2   /   3   /   4","Jump between Home, Shortcuts, Settings and Playground.")
        tip(ShortcutConfig.get(prefs).label,"Focus a text field. On an unlocked notification panel, pick a letter if several Reply buttons appear.")
        tip("Alt + Fn","Show X-Ray. Keep Alt down and press Fn again for Extended, or use Space then E. A dotted badge also works with Fn on that screen.")
        tip("Fn + key","Use universal actions and QWERTY down recognised lists. Tap to open, hold for options. Personal remaps take priority.")
        tip("Space, then T","Within X-Ray, teach by touch or press a badge. Use Space then P from X-Ray for a point and Space to hide the tip.")
        tip("Space, then P","Pick a fixed point outside lists, choose a letter, then H for Hold. Release the letter to lift. O is a timed long press.")
        tip("Ready to Scroll","Hold Alt until the pulse or tap Alt and hold it again, then press Fn. Repeat to switch off. Writing quietly pauses scrolling.")
        navigation(content,"Quick test"){show("test")}
    }
    private data class LaunchApp(val name:String,val pkg:String)
    private fun launchApps():List<LaunchApp> {
        val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try { packageManager.queryIntentActivities(intent,0).map {
            LaunchApp(it.loadLabel(packageManager).toString(),it.activityInfo.packageName)
        }.filter { it.pkg!=packageName }.distinctBy { it.pkg }.sortedBy { it.name.lowercase() } }
        catch(_:RuntimeException) { emptyList() }
    }
    private fun autoLink() {
        val apps=launchApps()
        for(app in PersonalCatalog.profiles) {
            if(PersonalSettings.packageFor(prefs,app)==null) {
                apps.filter { it.name.equals(app.title,true) }.singleOrNull()?.let { PersonalSettings.bind(prefs,app,it.pkg) }
            }
        }
    }
    private fun startTrial() {
        AlertDialog.Builder(this).setTitle("Enable keyboard shortcuts?")
            .setMessage("Universal Fn actions work on the built-in Titan keyboard wherever a reliable control is recognised. Optional app optimisations and your taught actions take precedence where applicable. Alt symbols and native editing remain available. Calls, purchases and payment authorisation are not automatic shortcuts. Switch off Personal shortcuts at any time.")
            .setNegativeButton("Not now") { _,_-> if(page in setOf("profiles","optimisations")) show(page,true) }
            .setPositiveButton("Start") { _,_->
                autoLink(); prefs.edit().putBoolean(PersonalSettings.ENABLED,true).apply(); show(page,true)
            }.setOnCancelListener { if(page in setOf("profiles","optimisations")) show(page,true) }.show()
    }
    private fun profilesPage() {
        header("Shortcuts",true)
        add(content,segments(listOf("Global","Universal","My actions"),tab){ hub(it) },8,4)
        when(tab){ 0->globalPage();1->universalPage();2->actionsPage() }
    }
    private fun universalPage(){
        val panel=card(content,p.surface,14,8)
        toggle(panel,"Personal & universal shortcuts","Enables Fn actions and teaching. Native editing keys keep priority.",prefs.getBoolean(PersonalSettings.ENABLED,false)){
            if(it)startTrial() else { prefs.edit().putBoolean(PersonalSettings.ENABLED,false).apply();show("profiles",true) }
        }
        toggle(panel,"Universal Fn","Recognise available actions in any eligible app.",prefs.getBoolean(Unbound.AUTO,true)){
            prefs.edit().putBoolean(Unbound.AUTO,it).apply()
        }
        section("Meaning")
        val groups=listOf("Navigate" to listOf('S' to "Search",'B' to "Back",'H' to "Home",'M' to "More options"),
            "Communicate" to listOf('N' to "New / compose",'D' to "Inbox",'F' to "Attachments",'M' to "Microphone"),
            "Media & content" to listOf('P' to "Play / pause",'G' to "Gallery",'L' to "Library / like",'U' to "Bookmark",'O' to "Now playing",'I' to "Information"))
        for((title,items) in groups){
            val c=card(content,p.surface,14,8);add(c,text(title,17f,true))
            for((key,name) in items)caption(c,"Fn + $key    ·    $name",8,p.fg)
        }
        caption(content,"Only unique, verified actions get direct Fn keys. Ambiguous actions stay in X-Ray. App remaps and taught keys may take precedence.",8)
        section("Patterns")
        val c=card(content,p.surface,14,8)
        add(c,text("Q W E R T Y",20f,true));caption(c,"Vertical rows, menus and search results. First fully visible eligible row starts at Q; ambiguous slots are left empty.")
        divider(c);add(c,text("A B C D …",20f,true));caption(c,"Horizontal tabs and filters. Plain letters inside X-Ray; reserved shortcuts are not borrowed.")
        divider(c);add(c,text("Q W E    A S D    Z X C",16f,true));caption(c,"Keyboard-shaped grids. Fixed letters and reserved keys take priority.")
        section("Other actions")
        caption(content,"Reply, forward, share, edit, rename, filter, sort, refresh, download, expand, close, select, undo, media transport and more can be reached through X-Ray when exposed. Not all have permanent Fn keys.",4)
        navigation(content,"Practise universal patterns","Use sample data, not a specific app"){show("playground")}
        navigation(content,"Personal shortcuts & macros"){tab=2;show("profiles",true)}
    }
    private fun advancedPage(){
        header("Advanced")
        navigation(content,"App optimisations","Optional compatibility settings and app remaps"){show("optimisations")}
        navigation(content,"Labs","Resolver toggle and experiments"){show("labs")}
    }
    private fun appsPage() {
        autoLink()
        val trial=card(content,p.surface,14,12)
        toggle(trial,"Personal shortcuts","Turn off to restore normal Fn + letter behaviour.",prefs.getBoolean(PersonalSettings.ENABLED,false)) { on->
            if(on) startTrial() else { prefs.edit().putBoolean(PersonalSettings.ENABLED,false).apply(); show(page,true) }
        }
        toggle(content,"Universal Fn","Fn + Q W E R T Y opens visible rows 1–6 in recognised lists. Taught keys and custom bindings take priority.",prefs.getBoolean(Unbound.AUTO,true)){prefs.edit().putBoolean(Unbound.AUTO,it).apply()}
        navigation(content,"Universal keys","S Search  ·  F Attach  ·  N New"){
            AlertDialog.Builder(this).setTitle("When a unique control is visible").setMessage(Unbound.actions.map { (k,v)->"Fn + $k    "+v.first().replaceFirstChar { it.uppercase() } }.joinToString("\n")).setPositiveButton("Done",null).show()
        }
        val installed=launchApps().map { it.pkg }.toSet()
        for(app in PersonalCatalog.profiles) {
            val linked=PersonalSettings.packageFor(prefs,app)
            val tile=row().apply {
                background=ripple(hex(app.bg),16);minimumHeight=dp(56)
                setPadding(dp(12),dp(9),dp(12),dp(9));isFocusable=true
                setOnClickListener { show("profile:"+app.id) }
            }
            val mark=text(when(app.id){"openbubbles"->"OB";"lastwave"->"LW";"ytmusic"->"YT";else->app.title.take(1)},15f,true,
                if(app.id=="lastwave")hex(app.fg) else Color.WHITE).apply {
                    background=shape(hex(app.accent),10);gravity=Gravity.CENTER
            }
            tile.addView(mark,LinearLayout.LayoutParams(dp(34),dp(34)).apply {marginEnd=dp(10)})
            tile.addView(text(app.title,15f,true,hex(app.fg)),LinearLayout.LayoutParams(0,-2,1f))
            tile.addView(text(when { linked==null->"Link app";linked !in installed->"Missing";else->"${PersonalSettings.count(prefs,app)} enabled" },12f,false,hex(app.fg)))
            tile.addView(navIcon(R.drawable.tf_chevron,hex(app.fg)),LinearLayout.LayoutParams(dp(19),dp(19)))
            add(content,tile,6)
        }
        caption(content,"Fn + A, C, X, Z and V stay available for editing.",12)
    }
    private fun actionsPage() {
        navigation(content,"Macros","Create a sequence or change hold time"){show("studio")}
        navigation(content,"Test or re-teach","Check the target in the original app"){
            AlertDialog.Builder(this).setTitle("Check your shortcut").setMessage("Open the target app. Press Alt + Fn, release, then Space and V. Press a letter to preview its target without activating it. To re-teach, open X-Ray and press Space then T. Pick the new target and reuse the key.").setPositiveButton("Done",null).show()
        }
        navigation(content,"Undo last assignment","Available until the app process ends"){
            val ok=BindingEdit.undo(prefs)
            Toast.makeText(this,if(ok)"Previous bindings restored" else "No unchanged assignment to undo",Toast.LENGTH_SHORT).show()
            show("profiles")
        }
        val count=prefs.all.keys.count { it.startsWith("learned/") || it.startsWith("scope/") }
        navigation(content,"Dictionary","$count saved · Add apps or change a key") { dictionaryApps() }
        navigation(content,"App optimisations","Manage compatibility rules and remaps") { show("optimisations") }
        navigation(content,"Manage screen keys and badges","Remove a rule or pin") {
            val rules=prefs.all.keys.filter { it.startsWith("scope/") || it.startsWith("visibility/") || it.startsWith("learned/") && prefs.getString(it,"").orEmpty().endsWith(":favorite") }.sorted()
            if(rules.isEmpty())Toast.makeText(this,"No custom rules yet",Toast.LENGTH_SHORT).show()
            else AlertDialog.Builder(this).setTitle("Choose a rule").setItems(rules.map {
                val a=it.split('/')
                a[1]+" · "+when(a[0]) {
                    "scope"->"Fn + "+a.last()+" · "+a[2].take(5)
                    "visibility"->"Badge "+prefs.getString(it,"")+" · "+a.last().take(5)
                    else->"Pin Fn + "+a.last()
                }
            }.toTypedArray()) { _,i->
                AlertDialog.Builder(this).setMessage("Remove this rule?").setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_->prefs.edit().remove(rules[i]).apply();show("profiles") }.show()
            }.show()
        }
        button(content,"Teach next X-Ray",false) {
            if(!prefs.getBoolean(PersonalSettings.ENABLED,false) || !prefs.getBoolean(FocusService.XRAY_ENABLED,false)) {
                Toast.makeText(this,"Enable Personal shortcuts and X-Ray first",Toast.LENGTH_LONG).show()
            } else {
                prefs.edit().putLong("teach_next",System.currentTimeMillis()+60000L).apply()
                Toast.makeText(this,"Open the target app and press Alt + Fn within a minute",Toast.LENGTH_LONG).show()
            }
        }
        caption(content,"Teach from any supported app. Press Alt + Fn, release, then Space and T. Drag the tip or hide it with Space. Tap a control or use Space then P from X-Ray for coordinates. Choose a scope, letter and behaviour.")
    }
    private fun keyboardPage() {
        header("Keyboard")
        toggle(content,"Isolate Alt across apps","Keep physical Alt presses away from TitanKeys. Enabled by default on Titan hardware. Turn off if one-shot Alt or symbols change.",Unbound.isolate(prefs)) {
            prefs.edit().putBoolean("alt_isolation",it).apply()
        }
        toggle(content,"Clear shortcut modifiers","Ask the active editor to release shortcut modifiers on Android 13 and later.",prefs.getBoolean("clear_modifiers",true)) {
            prefs.edit().putBoolean("clear_modifiers",it).apply()
        }
        toggle(content,"Isolate Alt in OpenBubbles","TitanKey only. Try this if Alt stays active. May change symbol typing.",prefs.getBoolean("isolate_ob",false)){
            prefs.edit().putBoolean("isolate_ob",it).apply()
        }
        navigation(content,"Quick test"){show("test")}
    }
    private fun practice(){
        header("Playground",true)
        caption(content,"Practise transferable keyboard patterns on sample inboxes, conversations, media and feeds. Nothing leaves the demo.")
        fun open(i:Int){startActivity(android.content.Intent(this,PlaygroundActivity::class.java).putExtra("lesson",i))}
        val progress=getSharedPreferences("practice",0)
        val pending=(0..8).filterNot { progress.getBoolean("done$it",false) }
        button(content,if(pending.isEmpty())"Replay from the start" else "Continue   ·   "+(9-pending.size)+" / 9 practised"){open(pending.firstOrNull() ?:0)}
        val titles=listOf("Focus and send","Notification reply","Discover controls","Tabs and lists","Row actions","Teach a shortcut","Voice and hold","Read and scroll","Media playback")
        val tips=listOf("Focus, type and send","Reply from notifications","Reveal shortcuts","Tabs and lists","Hold for options","Teach a key • optional preview","Point and hold","Continuous scrolling","Pause and resume")
        titles.forEachIndexed { i,t->
            when(i){0->section("Everyday");2->section("Explore");5->section("Make it yours");7->section("Ready to Scroll")}
            navigation(content,if(i in pending)t else "✓  "+t,tips[i]){open(i)}
        }
        if(pending.size<9)button(content,"Reset practice progress",false){
            AlertDialog.Builder(this).setMessage("Clear practice progress? Your real shortcuts stay unchanged.")
                .setNegativeButton("Cancel",null).setPositiveButton("Reset"){_,_->progress.edit().clear().apply();show("playground",true)}.show()
        }
    }
    private fun labs() {
        header("Labs")
        val engine=card(content)
        toggle(engine,"Unified Resolver","Structure-first X-Ray. Dotted letters work with Fn even with X-Ray closed. Other badges are visible selections. Turn off for Classic. Saved keys stay the same.",prefs.getBoolean(Resolution.KEY,true)){
            prefs.edit().putBoolean(Resolution.KEY,it).apply()
        }
        val panel=card(content)
        toggle(panel,"Instagram Story tap","Use one verified tile tap instead of a standard click. Experimental. Only for the Instagram feed.",prefs.getBoolean("story_tap",false)) {
            prefs.edit().putBoolean("story_tap",it).apply()
        }
        toggle(panel,"Reels tap fallback","Allow a single tap on an identified Reel when no playback button is exposed. Instagram may mute instead.",prefs.getBoolean("reels_tap",false)) {
            prefs.edit().putBoolean("reels_tap",it).apply()
        }
        navigation(content,"Diagnostics"){show("diagnostics")}
        navigation(content,"Focus activity"){show("activity")}
    }
    private fun dictionaryApps() {
        val apps=launchApps().distinctBy { it.pkg }.filter { it.pkg!=packageName && it.pkg!="com.phonepe.app" }
        val enabled=prefs.getStringSet(KeyDictionary.ENABLE,emptySet()).orEmpty()
        AlertDialog.Builder(this).setTitle("Dictionary").setItems(apps.map { (if(it.pkg in enabled)"✓  " else "")+it.name }.toTypedArray()) { _,i ->
            val a=apps[i]
            val keys=KeyDictionary.saved(prefs,a.pkg).toSortedMap().keys.toList()
            val options=listOf(if(a.pkg in enabled)"Disable dictionary" else "Enable dictionary")+keys.map { "Manage Fn + "+it }
            AlertDialog.Builder(this).setTitle(a.name).setItems(options.toTypedArray()) { _,index ->
                if(index==0) {
                    prefs.edit().putStringSet(KeyDictionary.ENABLE,if(a.pkg in enabled)enabled-a.pkg else enabled+a.pkg).apply()
                    android.widget.Toast.makeText(this,"In X-Ray press Space, then T to teach",android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val k=keys[index-1]
                    val path=KeyDictionary.base(a.pkg)+k
                    val free=('A'..'Z').filter { k2-> k2 !in Unbound.macros(prefs,a.pkg) && k2 !in keys && k2 !in KeyDictionary.blocked(prefs,a.pkg) &&
                        prefs.all.keys.none { it.startsWith("scope/"+a.pkg+"/") && it.endsWith("/"+k2) } }
                    AlertDialog.Builder(this).setTitle("Fn + "+k).setItems((listOf("Remove shortcut")+free.map { "Move to Fn + "+it }).toTypedArray()) { _,j ->
                        if(Unbound.macros(prefs,a.pkg).values.any { steps->steps.split(',').any { it=="tap$k" || it=="wait$k" } }){
                            Toast.makeText(this,"Edit the macro using this key first",Toast.LENGTH_SHORT).show()
                            return@setItems
                        }
                        val edit=prefs.edit().remove(path)
                        if(j>0)edit.putString(KeyDictionary.base(a.pkg)+free[j-1],prefs.getString(path,null))
                        edit.apply();show("profiles")
                    }.show()
                }
            }.show()
        }.show()
    }
    private fun chooseApp(app:PersonalCatalog.Profile) {
        val apps=launchApps()
        if(apps.isEmpty()) { Toast.makeText(this,"No launchable apps found",Toast.LENGTH_SHORT).show(); return }
        val labels=apps.map { it.name+" · "+it.pkg }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Link "+app.title).setItems(labels) { _,i->
            val chosen=apps[i]
            AlertDialog.Builder(this).setTitle("Link to "+chosen.name+"?")
                .setMessage(chosen.pkg+" will receive this profile's enabled shortcuts.")
                .setNegativeButton("Cancel",null).setPositiveButton("Link") { _,_->
                    if(!PersonalSettings.bind(prefs,app,chosen.pkg)) Toast.makeText(this,"Already linked to another profile",Toast.LENGTH_SHORT).show()
                    else show("profile:"+app.id)
                }.show()
        }.setNegativeButton("Cancel",null).show()
    }
    private fun profilePage(app:PersonalCatalog.Profile) {
        header(app.title)
        val hero=card(content,hex(app.accent),18,10)
        val contrast=if(app.id=="lastwave")hex(app.fg) else Color.WHITE
        add(hero,text("YOUR PERSONAL PROFILE",12f,true,contrast))
        add(hero,text(PersonalSettings.count(prefs,app).toString()+" enabled shortcuts",25f,true,contrast),8)
        add(hero,text(if(prefs.getBoolean(PersonalSettings.ENABLED,false)) "Trial on · native actions only" else "Trial off · configure freely",13f,false,contrast),7)
        val linked=PersonalSettings.packageFor(prefs,app)
        navigation(content,if(linked==null) "Link installed app" else "Linked application",linked ?: "Select the correct app on this phone") { chooseApp(app) }
        section("My shortcuts")
        val active=app.actions.filter { PersonalSettings.enabled(prefs,app,it) }
        if(active.isEmpty())caption(content,"Nothing enabled. Add a function from the library below.",8)
        for(a in active) personalRow(app,a,true)
        section("Available functions")
        val inactive=app.actions.filterNot { PersonalSettings.enabled(prefs,app,it) }
        if(inactive.isEmpty())caption(content,"All library functions are enabled.",8)
        for(a in inactive) personalRow(app,a,false)
        section("Universal shortcuts")
        caption(content,ShortcutConfig.get(prefs).label+" · Focus   |   "+ShortcutConfig.getSend(prefs).label+" · Send   |   Alt + Fn · X-Ray",8)
        button(content,"Reset recommended shortcuts",false,18) {
            AlertDialog.Builder(this).setTitle("Reset "+app.title+"?")
                .setMessage("Restore the recommended keys and enabled functions. The linked application stays unchanged.")
                .setNegativeButton("Cancel",null).setPositiveButton("Reset") { _,_->
                    PersonalSettings.reset(prefs,app); show("profile:"+app.id)
                }.show()
        }
        caption(content,"Actions use the current screen, not simulated taps. A request may be unavailable or accepted without a visible result. No action is marked verified automatically.",12)
    }
    private fun personalRow(app:PersonalCatalog.Profile,a:PersonalCatalog.Action,on:Boolean) {
        val k=PersonalSettings.key(prefs,app,a)
        val conflict=PersonalSettings.conflict(prefs,app,a,k)
        val last=prefs.getString("personal_last_"+app.id+"_"+a.id,null)
        val verifiedKey="personal_verified_"+app.id+"_"+a.id
        val verified=prefs.getBoolean(verifiedKey,false)
        val panel=card(content,p.surface,12,8)
        toggle(panel,a.title,"Fn + "+k+" · "+(if(conflict && on) "Key conflict — inactive" else if(verified) "User verified" else if(last=="Action requested") "Requested · not verified" else if(last!=null) "Experimental · "+last else "Experimental · not tested"),on) { enabled->
            if(PersonalSettings.set(prefs,app,a,enabled,k))show("profile:"+app.id)
            else chooseKey(app,a,true)
        }
        navigation(panel,if(on) "Change shortcut" else "Choose key and add", "Fn + "+k) { chooseKey(app,a,true) }
        if(on)button(panel,if(verified) "Mark unverified" else "Mark working on my phone",false,4) {
            prefs.edit().putBoolean(verifiedKey,!verified).apply();show("profile:"+app.id)
        }
    }
    private fun chooseKey(app:PersonalCatalog.Profile,a:PersonalCatalog.Action,on:Boolean) {
        val available=('A'..'Z').filter { !PersonalSettings.conflict(prefs,app,a,it) }
        if(available.isEmpty()) { Toast.makeText(this,"No free keys in this profile",Toast.LENGTH_SHORT).show(); show("profile:"+app.id); return }
        val options=available.map { "Fn + "+it }.toTypedArray()
        AlertDialog.Builder(this).setTitle(a.title)
            .setSingleChoiceItems(options,available.indexOf(PersonalSettings.key(prefs,app,a))) { dialog,i->
                if(PersonalSettings.set(prefs,app,a,on,available[i])) { prefs.edit().remove(PersonalSettings.path(app,a,"moved")).putBoolean(PersonalSettings.path(app,a,"pinned"),true).apply();dialog.dismiss();show("profile:"+app.id) }
                else Toast.makeText(this,"Key conflict",Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel") { _,_->show("profile:"+app.id) }
            .setOnCancelListener { show("profile:"+app.id) }.show()
    }
    private fun personalShortcuts() {
        header("Personal shortcuts")
        caption(content,"Fn + letter assignments are independent per app. Universal Focus and Send take precedence.",6)
        for(app in PersonalCatalog.profiles) {
            val active=app.actions.filter { PersonalSettings.enabled(prefs,app,it) }
            val panel=card(content,p.surface,14,10)
            add(panel,text(app.title,17f,true))
            for(a in active) {
                val k=PersonalSettings.key(prefs,app,a)
                val conflict=PersonalSettings.conflict(prefs,app,a,k)
                caption(panel,"Fn + "+k+"  ·  "+a.title+(if(conflict) "  ·  Conflict" else ""),7)
            }
            navigation(panel,"Manage profile") { show("profile:"+app.id) }
        }
    }
    private fun scrollPage() {
        header("Ready to Scroll")
        val panel=card(content,p.surface,12)
        toggle(panel,"Scroll Mode","Follows you between apps. Repeat the start gesture to switch off.",prefs.getBoolean("scroll_on",true)) {
            prefs.edit().putBoolean("scroll_on",it).apply()
        }
        toggle(panel,"Reels and Stories only","Start Scroll as usual. Leave keys to the app outside recognised media viewers.",prefs.getBoolean("scroll_media_only",false)){
            prefs.edit().putBoolean("scroll_media_only",it).apply()
        }
        toggle(panel,"Typing first","Always leave focused inputs alone. With Smart behaviour, starting scroll or clearing a sent WhatsApp draft can return to reading.",prefs.getBoolean("scroll_typing",false)){
            prefs.edit().putBoolean("scroll_typing",it).apply()
        }
        toggle(panel,"Back exits scrolling","Off by default so Back works normally between screens.",prefs.getBoolean("scroll_back",false)){
            prefs.edit().putBoolean("scroll_back",it).apply()
        }
        val indicators=arrayOf("Minimal","Invisible","Guided")
        val values=arrayOf("minimal","invisible","guided")
        val fallback=if(prefs.getBoolean("scroll_help",false))"guided" else "minimal"
        navigation(panel,"Indicator",indicators[values.indexOf(prefs.getString("scroll_display",fallback)).coerceAtLeast(0)]){
            choice("Scroll indicator",indicators,values,"scroll_display",fallback){show("scroll")}
        }
        val starts=arrayOf("Both gestures","Hold Alt","Double-tap and hold Alt")
        val modes=arrayOf("both","hold","double")
        val mode=prefs.getString("scroll_start","both")
        navigation(panel,"Start gesture",starts[modes.indexOf(mode).coerceAtLeast(0)]) {
            choice("Start gesture",starts,modes,"scroll_start","both"){show("scroll")}
        }
        if(mode!="hold"){
            caption(panel,"Tap Alt, release, then hold Alt and press Fn straight away.")
            navigation(panel,"Double-tap window",prefs.getString("scroll_gap","350")+" ms"){
                val gaps=(200..500 step 50).map { it.toString() }.toTypedArray()
                choice("Time between taps",gaps.map { it+" ms" }.toTypedArray(),gaps,"scroll_gap","350"){show("scroll")}
            }
        }
        val time=prefs.getString("scroll_delay","2500")?.toIntOrNull() ?: 2500
        if(mode!="double")navigation(panel,"Hold Alt",""+time/1000f+" seconds") {
            choice("Hold duration",arrayOf("1 s","1.5 s","2 s","2.5 s","3 s"),arrayOf("1000","1500","2000","2500","3000"),"scroll_delay","2500"){show("scroll")}
        }
        val board=card(content,if(dark)hex("#1C302C") else hex("#E2EEE7"),10)
        val mapped=ScrollKeys.keys.filter { ScrollKeys.action(prefs,it)>0 }
        add(board,text("${mapped.length} keys configured",18f,true).apply {gravity=Gravity.CENTER},6)
        caption(board,"Tap any letter or Space to change it.").gravity=Gravity.CENTER
        fun cap(line:LinearLayout,title:String,key:Char?,weight:Float=1f) {
            val act=key?.let { ScrollKeys.action(prefs,it) } ?: 0
            val face=text(title,if(title.length>1)11f else 14f,true,when {
                key==null->p.muted
                act>0->Color.WHITE
                else->p.fg
            }).apply {
                gravity=Gravity.CENTER
                background=shape(when {act==0->p.surface;act<=4->hex("#11684F");act<=8->hex("#335F9E");else->hex("#805128")},8)
                if(key!=null) {
                    contentDescription=title+", "+ScrollKeys.actions[act]
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity).setTitle("Scroll key · "+title)
                            .setSingleChoiceItems(ScrollKeys.actions.toTypedArray(),act) { dialog,i ->
                                prefs.edit().putInt("scroll_key_"+key.code,i).apply()
                                dialog.dismiss();show("scroll")
                            }.setNegativeButton("Cancel",null).show()
                    }
                }
            }
            line.addView(face,LinearLayout.LayoutParams(0,dp(38),weight).apply { setMargins(dp(1),dp(1),dp(1),dp(1)) })
        }
        for(letters in listOf("QWERTYUIOP","ASDFGHJKL","ZXCVBNM")) {
            val line=row();add(board,line,if(letters[0]=='Q')12 else 1)
            if(letters[0]=='Z')cap(line,"Alt",null,1.4f)
            for(c in letters)cap(line,c.toString(),c)
            if(letters[0]=='A')cap(line,"⌫",null)
            if(letters[0]=='Z')cap(line,"Sym",null,1.6f)
        }
        val bottom=row();add(board,bottom,1)
        cap(bottom,"Back",null,2f);cap(bottom,"Space",' ',5f);cap(bottom,"Fn",null,2f)
        caption(board,"Green · direction    Blue · page    Amber · tools",10).gravity=Gravity.CENTER
        for(group in mapped.groupBy { ScrollKeys.action(prefs,it) }.toSortedMap())
            caption(board,group.value.map { ScrollKeys.label(it) }.joinToString(" / ")+"     "+ScrollKeys.actions[group.key],5,p.fg)
        val options=card(content)
        toggle(options,"Readiness pulse","Three subtle taps when ready for Fn.",prefs.getBoolean("scroll_buzz",true)){prefs.edit().putBoolean("scroll_buzz",it).apply()}
        caption(content,"Stories · On supported Instagram and Snapchat viewers, tap Left or Right for one story. Hold to change accounts. Hold Down to freeze. A quick Down does nothing.",10)
        caption(content,"Video · Up or Down swipes once per press. Use Video mode (default R) to force video swipes in this window. Press again for automatic detection. Hold Left or Right at the video edge for fast playback in supported Instagram viewers. Space keeps its normal play control.",10)
        button(content,"Mirror directions on O, L, K, P",false) {
            val edit=prefs.edit(); ScrollKeys.mirror.forEach { (c,a)->edit.putInt("scroll_key_"+c.code,a) };edit.apply();show("scroll")
        }
        button(content,"Reset scroll keys",false) {
            val edit=prefs.edit(); ScrollKeys.keys.forEach { edit.remove("scroll_key_"+it.code) };edit.apply();show("scroll")
        }
        caption(content,"Use Focus to write. In an empty WhatsApp chat, repeat the start gesture to reclaim scrolling. Top and Bottom try supported list actions with a bounded fallback.")
    }
    private fun backups() {
        header("Backup & restore")
        val panel=card(content)
        caption(panel,"Save shortcuts, taught controls, favourite fingerprints, hidden items, scrolling, exclusions and preferences. Diagnostic history stays on this device.")
        button(panel,"Export .typefocus") {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"TypeFocus-0.9.typefocus"),911)
        }
        button(panel,"Import settings",false) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),912)
        }
        caption(panel,"After selecting a file, enter a password for encryption or leave blank for a plain backup. Only import files you trust.")
    }
    private fun backupFile(uri:android.net.Uri,save:Boolean) {
        val field=android.widget.EditText(this).apply {
            hint="Optional password";inputType=129;isSaveEnabled=false
        }
        AlertDialog.Builder(this).setTitle(if(save)"Protect backup" else "Unlock backup").setView(field)
            .setNegativeButton("Cancel",null).setPositiveButton(if(save)"Save" else "Read") { _,_->
                val pass=field.text.toString();field.text.clear()
                Thread {
                    try {
                        if(save) {
                            val b=SettingsFile.export(prefs,pass)
                            requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(b) }
                            runOnUiThread { Toast.makeText(this,"Backup saved",Toast.LENGTH_SHORT).show() }
                        } else {
                            val bytes=requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                                val output=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
                                while(true) { val n=input.read(buf);if(n<0)break;require(output.size()+n<=1048576);output.write(buf,0,n) }
                                output.toByteArray()
                            }
                            val data=SettingsFile.read(bytes,pass)
                            runOnUiThread {
                                if(isFinishing || isDestroyed)return@runOnUiThread
                                val keys=data.keys().asSequence().toList()
                                val overlaps=keys.count { prefs.contains(it) }
                                val installed=launchApps().map { it.pkg }.toSet()
                                val missing=keys.filter { it.startsWith("learned/") || it.startsWith("scope/") }
                                    .map { it.split('/')[1] }.distinct().filter { it !in installed }
                                fun restore(replace:Boolean) {SettingsFile.apply(prefs,data,replace);recreate()}
                                AlertDialog.Builder(this).setTitle("Restore settings?")
                                    .setMessage("${keys.size} entries · $overlaps existing settings. Merge keeps existing values and combines app lists. Replace resets saved settings first.\nApps not found · "+missing.joinToString().ifEmpty { "None" })
                                    .setPositiveButton("Merge"){_,_->restore(false)}.setNeutralButton("Replace"){_,_->restore(true)}.setNegativeButton("Cancel",null).show()
                            }
                        }
                    } catch(_:Exception) {runOnUiThread { Toast.makeText(this,"Check the file, password and storage access",Toast.LENGTH_LONG).show() }}
                }.start()
            }.show()
    }
    private fun xrayPage() {
        header("X-Ray")
        caption(content,"Learn shortcuts with Alt + Fn. Dotted badges also work directly with Fn.",8)
        val panel=card(content,p.surface,14,10)
        toggle(panel,"X-Ray Mode","Hold Alt and press Fn once for Essential, twice for Extended. Space then E also works. Back exits.",prefs.getBoolean(FocusService.XRAY_ENABLED,false)) { prefs.edit().putBoolean(FocusService.XRAY_ENABLED,it).apply() }
        toggle(panel,"Refresh feedback","Show a moving line while remapping and a hint if discovery times out.",prefs.getBoolean("tf_feedback",true)) {
            prefs.edit().putBoolean("tf_feedback",it).apply()
        }
        toggle(panel,"Minimal X-Ray labels","Reduce counts, repeated details and extra controls in Essential across apps. Space then E reveals Extended.",prefs.getBoolean("tf_clean",true)) {
            prefs.edit().putBoolean("tf_clean",it).apply()
        }
        navigation(content,"Overlay activity","Local timing and selection attempts") {
            AlertDialog.Builder(this).setTitle("Overlay activity").setMessage(BlackBox.summary()).setPositiveButton("Done",null).show()
        }
        val seconds=prefs.getString("manual_idle_seconds","8")
        navigation(content,"Hide after","$seconds seconds") {
            choice("Hide X-Ray after inactivity",arrayOf("5 seconds","8 seconds","10 seconds","15 seconds"),
                arrayOf("5","8","10","15"),"manual_idle_seconds","8") { show("xray") }
        }
        navigation(content,"Label style",prefs.getString(FocusService.XRAY_THEME,"app")?.replaceFirstChar { it.uppercase() }) {
            choice("X-Ray label style",arrayOf("App colours","Auto (system light/dark)","Monochrome","Peach"),arrayOf("app","auto","mono","peach"),FocusService.XRAY_THEME,"app") { show("xray") }
        }
        caption(content,"App colours follow the foreground profile. Press Space in manual X-Ray to view the current app shortcut reference. Choices stay until selection or exit. A dot marks direct keys. To teach, enable the app in Dictionary, then press Space and T in X-Ray. Tap a button or press its badge. Back cancels.",10)
    }
    private fun openAccessibility() {
        if(serviceEnabled()) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        else AlertDialog.Builder(this).setTitle("Allow TypeFocus to find text fields")
            .setMessage("TypeFocus uses Android Accessibility to detect your chosen physical shortcut and inspect the current screen only when requested. It uses interface information to focus or open text inputs. Ready to Scroll uses swipes while you control it. Teaching saves fingerprints of selected controls. Optional Smart Send handles Enter and your explicit send shortcut in recognized editors. Personal profiles use explicit Fn + letter shortcuts for selected interface actions. Holding the report key saves a private structural scan when Inspector is enabled. Optional Black Box diagnostics store shortcut timings, app identifiers and control structure locally. You can disable or clear it in Privacy & diagnostics. It does not record ordinary typing or send screen content off-device. Enable TypeFocus in Android settings to continue.")
            .setNegativeButton("Not now",null).setPositiveButton("Open settings") { _,_->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
    }
    private fun recorder() {
        header(if(recordingSend) "Send shortcut" else "Focus shortcut")
        caption(content,"Press a modifier and a key on your physical keyboard. Choose Save only when you're happy with it.",8)
        val panel=card(content,p.accent,18,18)
        recordKeys=row(); add(panel,recordKeys!!); recordHint=text("Current shortcut",13f,true,p.ink).apply { gravity=Gravity.CENTER }; add(panel,recordHint!!,12)
        recordButton=button(content,"Record new shortcut",true,16) {
            ShortcutRecorder.candidate=null; ShortcutRecorder.armed=true; updateRecorderVisibility(); updateRecorder()
        }
        saveButton=button(content,"Save shortcut",false) {
            val chosen=ShortcutRecorder.candidate ?: return@button
            if(chosen==otherChord()) { Toast.makeText(this,"Already used by the other shortcut",Toast.LENGTH_SHORT).show(); return@button }
            val commit={ saveRecordedChord(chosen); navigateBack(); Toast.makeText(this,"Shortcut saved",Toast.LENGTH_SHORT).show() }
            if(chosen==defaultRecordedChord())commit() else AlertDialog.Builder(this).setTitle("Use ${chosen.label}?")
                .setMessage("This combination may already type a symbol or control another app. TypeFocus will intercept it when active. Test it, or reset to Alt + Space if needed.")
                .setNegativeButton("Cancel",null).setPositiveButton("Save") { _,_->commit() }.show()
        }
        button(content,"Reset to ${defaultRecordedChord().label}",false) {
            val d=defaultRecordedChord()
            if(d==otherChord()) Toast.makeText(this,"Default is used by the other shortcut",Toast.LENGTH_SHORT).show()
            else { saveRecordedChord(d); navigateBack() }
        }
        caption(content,"Alt, Ctrl or Meta required. Shift can be added. Plain letters, Shift-only typing and common app-switch chords are protected. Some keyboard firmware may not expose certain combinations.",16)
        ShortcutRecorder.onChange={ updateRecorder() }; updateRecorderVisibility(); updateRecorder()
    }
    private fun updateRecorder() {
        val c=ShortcutRecorder.candidate
        recordKeys?.let { keycaps(it,c ?: currentRecordedChord()) }
        recordHint?.text=if(ShortcutRecorder.armed) "Waiting for your keys..." else if(c==otherChord()) "Already used by the other shortcut" else if(c!=null) "Recorded | not yet saved" else "Current shortcut"
        recordButton?.text=if(ShortcutRecorder.armed) "Waiting for keys..." else "Record new shortcut"
        saveButton?.isEnabled=c!=null && c!=otherChord(); saveButton?.alpha=if(c!=null && c!=otherChord())1f else .45f
    }
    private fun globalPage() {
        navigation(content,"Focus",ShortcutConfig.get(prefs).label){openRecorder(false)}
        navigation(content,"Send",ShortcutConfig.getSend(prefs).label){openRecorder(true)}
        val toggles=card(content,p.surface,16,12)
        toggle(toggles,"Enable focus shortcut","Turn off to let the shortcut pass through without focusing.",prefs.getBoolean(FocusService.CONSUME,false)) { prefs.edit().putBoolean(FocusService.CONSUME,it).apply() }
        divider(toggles)
        toggle(toggles,"Smart activation","Open search bars and collapsed composers when safe.",prefs.getBoolean(FocusService.OPENERS,false)) { prefs.edit().putBoolean(FocusService.OPENERS,it).apply() }
        divider(toggles)
        toggle(toggles,"Smart Send","Enter requests a newline in eligible multiline editors; ${ShortcutConfig.getSend(prefs).label} requests Send. Unsupported or ambiguous targets are skipped.",prefs.getBoolean(FocusService.SMART_SEND,false)) { prefs.edit().putBoolean(FocusService.SMART_SEND,it).apply() }
        divider(toggles)
        toggle(toggles,"Notification replies","Use Focus on visible Reply actions while unlocked. Disabled if any app is excluded.",prefs.getBoolean("shade_reply",true)){
            prefs.edit().putBoolean("shade_reply",it).apply()
        }
        navigation(content,"Quick test"){show("test")}
    }
    private fun settingsPage() {
        header("Settings",true)
        section("Personalise")
        navigation(content,"Appearance & feedback","Theme, badges, motion and haptics"){show("preferences")}
        navigation(content,"Keyboard","Alt behaviour and modifier cleanup"){show("keyboard")}
        section("Controls")
        navigation(content,"X-Ray"){show("xray")}
        navigation(content,"Ready to Scroll"){show("scroll")}
        navigation(content,"Diagnostics","Black Box, Inspector, Logs and export"){show("diagnostics")}
        navigation(content,"App access","Exclude selected apps or allow only a few"){show("excluded")}
        section("Your setup")
        navigation(content,"Accessibility settings"){openAccessibility()}
        navigation(content,"Backup & restore"){show("backup")}
        navigation(content,"Advanced","App optimisations and experiments"){show("advanced")}
        navigation(content,"About TypeFocus","1.0.6 · Private"){
            AlertDialog.Builder(this).setTitle("TypeFocus 1.0.6").setMessage("Reliability update  ·  Private build 43\n\nMade for physical keyboards. Accessibility lets TypeFocus read visible controls and perform the actions you choose. Settings and diagnostics stay on the device until you export them.").setPositiveButton("Done",null).show()
        }
    }
    private fun preferences() {
        header("Appearance")
        val style=prefs.getString(FocusService.XRAY_THEME,"app")
        val sz=prefs.getString("badge_size","16")?.toIntOrNull()?.coerceIn(16,20) ?: 16
        val preview=card(content,p.surface,15,9)
        add(preview,text("Badge preview",15f,true))
        val line=row().apply {gravity=Gravity.CENTER}
        add(preview,line,12,3)
        val fill=when(style){"app"->"#F9F7EF";"peach"->"#FFBB91";"mono"->"#E1E4E8";else->if(dark)"#E1E4E8" else "#2B2F34"}
        listOf("#147952","#164FAD","#8F205D","#A73512","#542489").forEachIndexed { i,c->
            val ink=hex(when { style=="app"->c;style=="auto" && !dark->"#FFFFFF";else->"#181B1F" })
            val chip=text("QWERT"[i].toString(),sz*.78f,true,ink).apply {
                gravity=Gravity.CENTER;setLineSpacing(0f,1f);background=shape(hex(fill),if(style=="app")5 else 3,ink)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,sz*.78f)
            }
            line.addView(chip,LinearLayout.LayoutParams(dp(sz),dp(sz)).apply { marginStart=dp(7);marginEnd=dp(7) })
        }
        navigation(content,"X-Ray label style",when(prefs.getString(FocusService.XRAY_THEME,"app")){"app"->"App colours";"peach"->"Peach";"mono"->"Monochrome";else->"Auto"}) {
            choice("X-Ray label style",arrayOf("App colours","Auto (system light/dark)","Monochrome","Peach"),arrayOf("app","auto","mono","peach"),FocusService.XRAY_THEME,"app") { show("preferences") }
        }
        navigation(content,"Badge size","$sz dp"){
            choice("Preferred badge size",arrayOf("Compact · 16 dp","Medium · 18 dp","Large · 20 dp"),arrayOf("16","18","20"),"badge_size","16"){show("preferences")}
        }
        navigation(content,"Theme",when(prefs.getString(ShortcutConfig.THEME,"system")){"light"->"Light";"dark"->"Dark";else->"Follow system"}) {
            choice("Appearance",arrayOf("Follow system","Light","Dark"),arrayOf("system","light","dark"),ShortcutConfig.THEME,"system") { recreate() }
        }
        navigation(content,"Haptic feedback",prefs.getString(ShortcutConfig.HAPTIC,"subtle")!!.replaceFirstChar { it.uppercase() }) {
            choice("Haptic feedback",arrayOf("Off","Subtle","Standard"),arrayOf("off","subtle","standard"),ShortcutConfig.HAPTIC,"subtle") { show("preferences") }
        }
        caption(content,"A short pulse acknowledges your shortcut, even if no input is found. TypeFocus leaves unclear targets alone.",14)
        toggle(content,"Motion","Animate page changes and badge entry.",prefs.getBoolean("motion",true)){prefs.edit().putBoolean("motion",it).apply()}
    }
    private fun choice(title:String,labels:Array<String>,values:Array<String>,key:String,default:String,done:()->Unit) {
        AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels,values.indexOf(prefs.getString(key,default) ?: default)) { d,i-> prefs.edit().putString(key,values[i]).apply(); d.dismiss(); done() }.setNegativeButton("Cancel",null).show()
    }
    private fun excluded() {
        header("App access")
        val only=prefs.getBoolean(Unbound.ONLY,false)
        val key=if(only)Unbound.IN else ShortcutConfig.EXCLUDED
        val selection=prefs.getStringSet(key,emptySet()).orEmpty().toMutableSet()
        val rows=(launchApps()+selection.map { LaunchApp(it,it) }).distinctBy { it.pkg }.sortedBy { it.name.lowercase() }
        add(content,segments(listOf("Exclude selected","Allow only"),if(only)1 else 0) { idx->
            val edit=prefs.edit()
            if(idx==1 && !prefs.contains(Unbound.IN))edit.putStringSet(Unbound.IN,emptySet())
            edit.putBoolean(Unbound.ONLY,idx==1).apply();show("excluded")
        },8)
        caption(content,if(only)"Only checked apps can use TypeFocus. New apps stay off." else "Checked apps are excluded. New apps are allowed.")
        val count=text("",14f,true);add(content,count,10)
        val filter=EditText(this).apply { hint="Find an app"; textSize=15f; setTextColor(p.fg); setHintTextColor(p.muted); setSingleLine(true); inputType=InputType.TYPE_CLASS_TEXT; setPadding(dp(14),dp(12),dp(14),dp(12)); background=shape(p.surface,16) }
        add(content,filter,8)
        val line=row();add(content,line,5)
        val controls=column();add(content,controls)
        val list=column();add(content,list,4)
        var selected=false
        fun summary(){
            val total=rows.count { (it.pkg in selection)==only }
            count.text=if(total==0)"No listed apps enabled • shortcuts are off here" else "$total of ${rows.size} listed apps enabled"
        }
        fun visible()=rows.filter { a->
            val q=filter.text.toString().trim()
            (!selected || a.pkg in selection) && (a.name.contains(q,true) || a.pkg.contains(q,true))
        }
        fun persist(){prefs.edit().putStringSet(key,selection.toSet()).apply();summary()}
        fun update(){
            list.removeAllViews();summary()
            val shown=visible()
            if(shown.isEmpty())caption(list,"No matching apps")
            for(a in shown)toggle(list,a.name,a.pkg,a.pkg in selection){checked->
                if(checked)selection.add(a.pkg) else selection.remove(a.pkg)
                persist()
                if(selected)list.post { update() }
            }
        }
        listOf("Select all","Clear","Invert").forEachIndexed { i,label->
            val btn=text(label,13f,true).apply {
                minimumHeight=dp(46);gravity=Gravity.CENTER;background=ripple(p.surface,12);isFocusable=true
                setOnClickListener {
                    val after=Unbound.bulk(selection,visible().map { it.pkg }.toSet(),i)
                    selection.clear();selection.addAll(after);persist();update()
                }
            }
            line.addView(btn,LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=dp(3)})
        }
        toggle(controls,"Selected only","Bulk changes apply to the results shown.",false){selected=it;update()}
        caption(controls,"Both modes keep separate lists. Shared notification replies require Exclude selected with no exclusions.")
        filter.addTextChangedListener(object:TextWatcher {override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){update()};override fun afterTextChanged(s:Editable?){} })
        update()
    }
    private fun studioPage(){
        header("Macros")
        val apps=launchApps().filterNot { Unbound.lockedApp(it.pkg) }
        val names=apps.associate { it.pkg to it.name }
        val all=prefs.all.keys.filter { it.startsWith("chain/") }.sorted()
        val hero=card(content,p.accent,14,8)
        add(hero,text("One key, several steps",19f,true,p.ink))
        caption(hero,"Teach individual buttons first. Add a wait for the next button when the screen changes.",6,p.ink)
        button(hero,"Create macro",true){
            AlertDialog.Builder(this).setTitle("Choose an app").setItems(apps.map { it.name }.toTypedArray()){_,i->
                val app=apps[i]
                val free=('A'..'Z').filter { it !in PersonalSettings.reserved(prefs) && it.toString()!=prefs.getString(BlackBox.MARK,"K") && !prefs.contains(Unbound.chain(app.pkg)+it) }
                if(free.isEmpty()){Toast.makeText(this,"No available keys",Toast.LENGTH_SHORT).show();return@setItems}
                AlertDialog.Builder(this).setTitle(app.name).setItems(free.map { "Fn + $it" }.toTypedArray()){_,j->editChain(app.pkg,free[j])}.show()
            }.show()
        }
        if(all.isNotEmpty())section("Saved")
        for(path in all) {
            val pkg=path.split('/')[1]
            val list=prefs.getString(path,"").orEmpty().split(',')
            navigation(content,(names[pkg] ?: pkg)+"  ·  Fn + "+path.last(),list.joinToString("  →  ",transform=::stepName)){editChain(pkg,path.last())}
        }
        section("Across apps")
        navigation(content,"Shared points","Apply a saved position in other allowed apps"){
            val points=prefs.all.filter { it.key.startsWith("learned/") && it.value.toString().startsWith("pt,") }.keys.sorted()
            val existing=prefs.all.keys.filter { it.startsWith(Unbound.WORLD) }.sorted()
            val labels=existing.map { "Remove shared Fn + "+it.last() }+points.map {
                val app=it.split('/')[1]
                "Share Fn + "+it.last()+" from "+(names[app] ?: app)
            }
            if(labels.isEmpty())Toast.makeText(this,"Teach a point with G for app scope first",Toast.LENGTH_LONG).show()
            else AlertDialog.Builder(this).setTitle("Shared screen positions").setItems(labels.toTypedArray()){_,i->
                if(i<existing.size)prefs.edit().remove(existing[i]).apply()
                else {
                    val path=points[i-existing.size];val dest=Unbound.WORLD+path.last()
                    AlertDialog.Builder(this).setTitle("Share Fn + "+path.last()+"?")
                        .setMessage("Copies this position to other allowed apps and replaces any shared point on this key. The same spot can trigger different actions. Local assignments win. Preview before use. Never share a Send or payment position.")
                        .setPositiveButton("Share"){_,_->prefs.edit().putString(dest,prefs.getString(path,null)).apply()}
                        .setNegativeButton("Cancel",null).show()
                }
            }.show()
        }
        section("Touch behaviour")
        navigation(content,"Long press",prefs.getString("long_ms","650")+" ms"){
            val times=arrayOf("450","650","900","1200")
            choice("Long press",times.map { "$it ms" }.toTypedArray(),times,"long_ms","650"){show("studio")}
        }
        navigation(content,"Maximum hold",prefs.getString("hold_limit","15")+" seconds"){
            val times=arrayOf("5","15","30","60")
            choice("Maximum hold",times.map { "$it seconds" }.toTypedArray(),times,"hold_limit","15"){show("studio")}
        }
        caption(content,"In X-Ray, press Space then P. Tap a spot, choose a letter and a behaviour. Enter opens point options before tapping. E keeps pixels, R scales, A follows the nearest edges. Choose H to follow your physical key. Releasing a mic can send audio. Test privately.",10)
        caption(content,"Macros stay in one app. A missing control stops the sequence. Back cancels while running.")
    }
    private fun stepName(s:String)=when {
        s.startsWith("tap")->"Tap "+s.last()
        s.startsWith("wait")->"Wait for "+s.last()
        s=="map"->"Show X-Ray"
        s in listOf("up","down","left","right")->"Swipe $s"
        else->s.replaceFirstChar { it.uppercase() }
    }
    private fun editChain(pkg:String,k:Char){
        val prefix=Unbound.chain(pkg)
        val saved=prefs.getString(prefix+k,null)
        val steps=saved?.split(',')?.toMutableList() ?: mutableListOf()
        val available=prefs.all.filter { (path,value)->(path.startsWith(KeyDictionary.base(pkg)) || path.startsWith("scope/$pkg/")) &&
            value.toString().substringAfter(':') !in listOf("double","long","hold") }.keys.map { it.last() }.distinct().filter { it!=k }.sorted()
        fun render(){
            val choices=mutableListOf<String>()
            choices.addAll(steps.mapIndexed { i,s->"${i+1}   "+stepName(s) })
            if(steps.size<12 && steps.lastOrNull() !in listOf("end","map"))choices.add("+   Add step")
            if(saved!=null)choices.add("Delete macro")
            val dlg=AlertDialog.Builder(this).setTitle("Fn + $k   ·   ${steps.size}/12").setItems(choices.toTypedArray()){_,i->
                if(i<steps.size){
                    AlertDialog.Builder(this).setTitle(stepName(steps[i])).setItems(arrayOf("Move up","Move down","Remove")){_,op->
                        if(op==2)steps.removeAt(i) else {
                            val to=(i+if(op==0)-1 else 1).coerceIn(steps.indices)
                            steps.add(to,steps.removeAt(i))
                        }
                        render()
                    }.setNegativeButton("Back"){_,_->render()}.show()
                } else if(choices[i].startsWith("Delete")){
                    AlertDialog.Builder(this).setMessage("Delete this macro?").setPositiveButton("Delete"){_,_->prefs.edit().remove(prefix+k).apply();show("studio")}.setNegativeButton("Cancel",null).show()
                } else {
                    val codes=available.flatMap { c->if(prefs.getString(KeyDictionary.base(pkg)+c,"").orEmpty().startsWith("pt,"))listOf("tap$c") else listOf("tap$c","wait$c") }+listOf("up","down","left","right","back","map","end")
                    AlertDialog.Builder(this).setTitle(if(available.isEmpty())"Teach buttons to add taps" else "Add a step").setItems(codes.map(::stepName).toTypedArray()){_,j->steps.add(codes[j]);render()}.setNegativeButton("Back"){_,_->render()}.show()
                }
            }.setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
                val value=steps.joinToString(",")
                fun commit(){
                    val outcome=BindingEdit.save(prefs,pkg,prefix,k,value)
                    Toast.makeText(this,outcome ?: "No spare key available",Toast.LENGTH_LONG).show();show("studio")
                }
                if(!Unbound.validSteps(value)){Toast.makeText(this,"Add a step. End and X-Ray must come last.",Toast.LENGTH_LONG).show();render()}
                else if(k in KeyDictionary.blocked(prefs,pkg) || prefs.contains(KeyDictionary.base(pkg)+k) || prefs.all.keys.any { it.startsWith("scope/$pkg/") && it.endsWith("/$k") }){
                    AlertDialog.Builder(this).setMessage("Move the existing binding to a spare key?").setPositiveButton("Move"){_,_->commit()}.setNegativeButton("Cancel",null).show()
                } else commit()
            }.create()
            dlg.show()
        }
        render()
    }
    private fun activityPage() {
        header("Focus activity")
        val panel=card(content,p.accent,15,9)
        add(panel,text("NEWLY FOCUSED",12f,true,p.ink))
        successText=text(prefs.getLong(FocusActivityStore.SUCCESS,0).toString(),42f,true,p.ink); add(panel,successText!!,8)
        add(panel,text("Fewer reaches for the touchscreen.",14f,false,p.ink),6)
        statsText=text("",16f,true); add(content,statsText!!,14)
        caption(content,"Focus rate includes inputs that were already focused. History stays on your device.")
        section("Recent activity")
        val recent=FocusActivityStore.events(prefs)
        if(recent.length()==0)caption(content,"No completed focus attempts yet.",8)
        for(i in recent.length()-1 downTo maxOf(0,recent.length()-20)) recent.optJSONObject(i)?.let {
            val pkg=it.optString("app"); val outcome=it.optString("outcome")
            val c=card(content,p.surface,12,8); val line=row(); add(c,line)
            val info=try { packageManager.getApplicationInfo(pkg,0) } catch(_:Exception){null}
            val label=try { info?.let { packageManager.getApplicationLabel(it).toString() } ?: pkg } catch(_:Exception){pkg}
            val icon=ImageView(this).apply {
                setImageDrawable(try { info?.let { packageManager.getApplicationIcon(it) } ?: getDrawable(R.drawable.typefocus_mark) } catch(_:Exception){ getDrawable(R.drawable.typefocus_mark) })
                contentDescription=null; importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            line.addView(icon,LinearLayout.LayoutParams(dp(36),dp(36)).apply { marginEnd=dp(12) })
            val labels=column(); line.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
            add(labels,text(label,16f,true)); caption(labels,FocusActivityStore.friendly(outcome),4)
            caption(labels,"${FocusActivityStore.time(it.optLong("at"))} | ${it.optLong("ms")} ms",4)
        }
        button(content,"Clear activity",false,16) { AlertDialog.Builder(this).setTitle("Clear local focus history?").setMessage("This resets counts and recent attempts, not your preferences.").setNegativeButton("Cancel",null).setPositiveButton("Clear") { _,_->FocusActivityStore.clear(prefs); show("activity") }.show() }
    }
    // Only store capture IDs while Android's file picker is open. A 30-report
    // export is far too large for an activity saved-state bundle.
    private fun exportScans(ids:Collection<Long>,pair:Boolean=false) {
        if(ids.isEmpty())return
        val batch=ids.distinct().toLongArray()
        AlertDialog.Builder(this).setTitle("Export ${batch.size} "+if(batch.size==1)"scan?" else "scans?")
            .setMessage("One text file with app names, optional titles, times, structural details and recent shortcut decisions. Review it before sharing.")
            .setNegativeButton("Cancel",null).setPositiveButton("Choose file"){_,_->
                exportIds=batch;compareExport=pair
                try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"TypeFocus-Inspector-${batch.size}-${System.currentTimeMillis()}.txt"),913) }
                catch(_:Exception){exportIds=longArrayOf();Toast.makeText(this,"No document picker available",Toast.LENGTH_SHORT).show()}
            }.show()
    }
    private fun writeScans(uri:android.net.Uri,ids:LongArray,pair:Boolean) {
        val app=applicationContext
        Thread {
            val ok=runCatching {
                val byTime=ScanStore.list(app).associateBy { it.getLong("time") }
                val scans=ids.map {requireNotNull(byTime[it])}
                require(scans.isNotEmpty())
                val comparison=if(pair)ScanStore.compare(scans.first(),scans.last()) else null
                requireNotNull(app.contentResolver.openOutputStream(uri,"wt")).bufferedWriter(Charsets.UTF_8).use { out->
                    if(comparison!=null){
                        out.write(comparison+"\n\nA\n"+ScanStore.report(scans.first())+"\n\nB\n"+ScanStore.report(scans.last()))
                    } else ScanStore.writeBatch(out,scans)
                }
            }.isSuccess
            runOnUiThread {
                Toast.makeText(app,if(ok)"Saved ${ids.size} in one file" else "Export failed. Check storage and selected scans.",Toast.LENGTH_SHORT).show()
                if(ok && !isFinishing && !isDestroyed && page=="scans" && selecting && scanSelection==ids.toSet()){
                    scanSelection.clear();selecting=false;show("scans",true)
                }
            }
        }.start()
    }
    private fun selectIds(ids:Collection<Long>){
        selecting=true;scanSelection.clear();scanSelection.addAll(ids);show("scans",true)
    }
    private fun selectionBar():LinearLayout {
        val bar=row().apply {setBackgroundColor(p.surface)}
        fun key(label:String,primary:Boolean,weight:Float,action:()->Unit){
            val v=button(bar,label,primary,0,action)
            v.setPadding(dp(4),0,dp(4),0);v.textSize=14f
            v.layoutParams=LinearLayout.LayoutParams(0,-2,weight)
        }
        key("Cancel",false,1f){ navigateBack() }
        if(scanSelection.isEmpty())key("Select all",true,2f){selectIds(ScanStore.list(this).map{it.getLong("time")})}
        else{
            key("Delete",false,1f){
                val ids=scanSelection.toSet()
                AlertDialog.Builder(this).setTitle("Delete ${ids.size} selected?")
                    .setMessage("Only the selected reports on this phone will be removed.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->
                        ScanStore.delete(this,ids);selecting=false;scanSelection.clear();show("scans",true)
                    }.show()
            }
            key("Export (${scanSelection.size})",true,1.65f){exportScans(scanSelection)}
        }
        return bar
    }
    private fun scanDetail(o:org.json.JSONObject){
        val id=o.getLong("time")
        AlertDialog.Builder(this).setTitle(ScanStore.title(o)).setMessage(ScanStore.report(o,false))
            .setPositiveButton("Export"){_,_->exportScans(listOf(id))}
            .setNegativeButton("Close",null)
            .setNeutralButton("Options"){_,_->
                AlertDialog.Builder(this).setItems(arrayOf("View structure","Name this scan","Delete scan")){_,which->
                    when(which){
                        0->AlertDialog.Builder(this).setTitle("Structure").setMessage(ScanStore.report(o)).setPositiveButton("Done",null).show()
                        1->{
                            val field=EditText(this).apply {setSingleLine(true);hint="For example, Story or search";setText(o.optString("alias"));filters=arrayOf(android.text.InputFilter.LengthFilter(40))}
                            AlertDialog.Builder(this).setTitle("Optional name").setMessage("Included in exports. Avoid personal details.").setView(field)
                                .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->ScanStore.rename(this,id,field.text.toString());show("scans",true)}.show()
                        }
                        else->AlertDialog.Builder(this).setTitle("Delete this scan?").setNegativeButton("Cancel",null)
                            .setPositiveButton("Delete"){_,_->ScanStore.erase(this,id);show("scans",true)}.show()
                    }
                }.show()
            }.show()
    }
    private fun scans(){
        header(if(selecting)"${scanSelection.size} selected" else "Inspector")
        val scans=ScanStore.list(this)
        val all=scans.map { it.getLong("time") }
        if(scans.isNotEmpty()){
            if(!selecting){
                button(content,"Export all (${all.size})",true,6){exportScans(all)}
                button(content,"Select scans",false,6){selectIds(emptyList())}
            }else{
                button(content,if(scanSelection.size==all.size)"Deselect all" else "Select all",false,4){
                    selectIds(if(scanSelection.size==all.size)emptyList() else all)
                }
            }
            caption(content,if(selecting)"Tap an app to select its scans. Tap a row to change it." else "Tap a scan to review or name it. Hold to select. Tap an app to select that group.",8)
            val apps=scans.groupBy {it.getString("app")}
            for((app,items) in apps){
                val ids=items.map {it.getLong("time")}.toSet()
                val title=app.removePrefix("com.").removePrefix("in.").removeSuffix(".android")
                button(content,"$title   ·   "+if(selecting)"${ids.count{it in scanSelection}} / ${ids.size}" else "${ids.size}",false,12){
                    selectIds(InspectionPolicy.toggleGroup(scanSelection,ids))
                }
                for(o in items){
                    val id=o.getLong("time")
                    val selected=id in scanSelection
                    val r=row().apply {
                        background=ripple(if(selected)p.accent else p.surface,14);setPadding(dp(12),dp(10),dp(12),dp(10))
                        minimumHeight=dp(54);isFocusable=true;isSelected=selected
                        setOnLongClickListener {selectIds(InspectionPolicy.toggleGroup(scanSelection,setOf(id)));true}
                        setOnClickListener {if(selecting)selectIds(InspectionPolicy.toggleGroup(scanSelection,setOf(id))) else scanDetail(o)}
                    }
                    val labels=column()
                    val titleText=ScanStore.title(o).removeSuffix("  ·  $app")
                    val ink=if(selected)p.ink else p.fg
                    add(labels,text(titleText,15f,true,ink))
                    val hint=o.optString("viewer").substringBefore(" · ").ifBlank {o.getString("decision")}
                    caption(labels,(if(o.getBoolean("partial"))"Partial · " else "")+hint,3,if(selected)p.ink else p.muted)
                    r.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
                    r.addView(text(if(selecting){if(selected)"✓" else "○"}else "›",21f,true,ink))
                    add(content,r,5)
                }
            }
            if(selecting)return
            val groups=apps.values.filter {it.size>=2}
            if(groups.isNotEmpty())button(content,"Compare two scans",false,12){
                fun select(label:String,items:List<org.json.JSONObject>,chosen:(org.json.JSONObject)->Unit){
                    AlertDialog.Builder(this).setTitle(label).setItems(items.map {ScanStore.title(it)}.toTypedArray()){_,i->chosen(items[i])}.show()
                }
                select("A · Before",groups.flatten()){a->
                    select("B · After",scans.filter {it!==a && it.getString("app")==a.getString("app")}){b->
                        AlertDialog.Builder(this).setTitle("What changed?").setMessage(ScanStore.compare(a,b)).setNegativeButton("Close",null)
                            .setPositiveButton("Export pair"){_,_->exportScans(listOf(a.getLong("time"),b.getLong("time")),true)}.show()
                    }
                }
            }
        }else caption(content,"Your first manual scan will appear here.",6)
        section("Capture · ${all.size} / ${ScanStore.LIMIT}")
        val box=card(content)
        val key=prefs.getString(BlackBox.MARK,"K") ?: "Off"
        toggle(box,"Manual scan",if(key=="Off")"Report key off." else "Hold Fn + $key for 0.65 s to scan. Two pulses confirm a save. Tap to flag the last Black Box action when recording is on.",prefs.getBoolean(ScanStore.ENABLE,true)){
            prefs.edit().putBoolean(ScanStore.ENABLE,it).apply()
        }
        navigation(box,"Report key",key){
            choice("Report key",arrayOf("Fn + K","Fn + J","Off"),arrayOf("K","J","Off"),BlackBox.MARK,"K"){show("scans",true)}
        }
        caption(content,"Close X-Ray before scanning. Saves up to 30 private reports. A scan includes recent shortcut decisions in the same window for up to 90 seconds. No screenshots, raw labels or drafts. Nothing uploads automatically.",10)
        if(scans.isNotEmpty())button(content,"Clear all scans",false,10){
            AlertDialog.Builder(this).setTitle("Delete all saved scans?").setMessage("Exported copies are separate.").setNegativeButton("Cancel",null)
                .setPositiveButton("Delete"){_,_->ScanStore.erase(this);show("scans",true)}.show()
        }
    }
    private fun diagnostics() {
        header("Diagnostics")
        navigation(content,"Black Box","Shortcut decisions, timings and failures"){show("blackbox")}
        navigation(content,"Inspector","Manual structural scans and comparisons"){show("scans")}
        navigation(content,"Logs","Focus outcomes, runtime diagnostics and key probe"){show("logs")}
        button(content,"Export all diagnostics",true,12){
            AlertDialog.Builder(this).setTitle("Export all local reports?")
                .setMessage("Includes three separate redacted reports. App identifiers, timestamps, resource IDs and bounds may be included. No screenshots or ordinary keystrokes.")
                .setNegativeButton("Cancel",null).setPositiveButton("Export"){_,_->
                    try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/zip").putExtra(Intent.EXTRA_TITLE,"TypeFocus-Diagnostics.zip"),914) }
                    catch(_:Exception){ Toast.makeText(this,"No document picker available",Toast.LENGTH_SHORT).show() }
                }.show()
        }
        caption(content,"Private by design. All reports stay on this device until you export them. Tap the configured report key to flag an action; hold it to capture a structural scan.",12)
    }
    private fun blackBoxPage(){
        header("Black Box")
        val box=card(content,p.surface,16,12)
        add(box,text("Black Box",19f,true))
        toggle(box,"Record overlay sessions","Local per-app totals until cleared. Keeps 200 recent sessions and up to 30 flagged sessions. Includes app names, control IDs, bounds and timings.",prefs.getBoolean(BlackBox.ENABLE,true)) {
            prefs.edit().putBoolean(BlackBox.ENABLE,it).apply(); BlackBox.enable(it)
        }
        navigation(content,"Recent shortcut decisions","Read recent Black Box sessions"){
            val recent=BlackBox.report().split("\n\n").drop(1).take(6).joinToString("\n\n"){ block->
                val rows=block.lines()
                val events=rows.filter { line->listOf("engine=","decision queue_ms=","stage=","picker rows","requested=","slot=","reason=","CHECK ","native request","assigned ","first draw","stop ","demo routed","dispatch ","pass through","overlay avoidance","focus","menu rows").any { line.contains(it) } }
                rows.first()+"\n"+events.takeLast(5).joinToString("\n").ifBlank { "Unverified" }
            }
            AlertDialog.Builder(this).setTitle("Recent shortcut decisions").setMessage("Requested means Android accepted an action. Check the app for the result.\n\n"+recent.ifBlank { "No recorded sessions." }).setPositiveButton("Done",null).show()
        }
        caption(box,BlackBox.latest(),8)
        navigation(box,"Flag last session",when(prefs.getString(BlackBox.MARK,"K")){"Off"->"Off";else->"Fn + "+prefs.getString(BlackBox.MARK,"K")}) {
            choice("Report a missed action",arrayOf("Fn + K","Fn + J","Off"),arrayOf("K","J","Off"),BlackBox.MARK,"K") { show("blackbox",true) }
        }
        button(box,"Mark last session as failed",false,8) {
            Toast.makeText(this,if(BlackBox.mark()) "Session flagged" else "No recorded session",Toast.LENGTH_SHORT).show()
        }
        button(box,"Export Black Box",true,8) {
            try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"TypeFocus-BlackBox.txt"),905) }
            catch(_:Exception){ Toast.makeText(this,"No document picker available",Toast.LENGTH_LONG).show() }
        }
        button(box,"Clear Black Box",false,8) {
            AlertDialog.Builder(this).setMessage("Delete all overlay records?").setNegativeButton("Cancel",null).setPositiveButton("Clear") { _,_-> BlackBox.clear(); show("blackbox",true) }.show()
        }
    }
    private fun logsPage(){
        header("Logs")
        val detail=card(content,p.surface,16,12); add(detail,text("Latest result",16f,true)); liveResult=text("",13f,false,p.muted); add(detail,liveResult!!,8)
        val probe=card(content,p.surface,16,12)
        add(probe,text("X-Ray key probe",18f,true))
        caption(probe,"Temporary 30-second diagnostic. Stay on this page, then press Alt, Fn and Alt + Fn. Only these candidate key events are logged by the accessibility service. No text or other keys are recorded.",8)
        button(probe,"Observe Alt + Fn (30 sec)",true,10) {
            if(FocusService.connected && serviceEnabled() && hasWindowFocus()) {
                XRayKeyProbe.arm(false)
                Toast.makeText(this,"Observe armed — press Alt, Fn, Alt + Fn",Toast.LENGTH_SHORT).show()
            } else Toast.makeText(this,"Enable TypeFocus Accessibility first",Toast.LENGTH_SHORT).show()
        }
        button(probe,"Consume Alt + Fn test (30 sec)",false,8) {
            if(FocusService.connected && serviceEnabled() && hasWindowFocus()) {
                XRayKeyProbe.arm(true)
                Toast.makeText(this,"Consume test armed — press Alt + Fn",Toast.LENGTH_SHORT).show()
            } else Toast.makeText(this,"Enable TypeFocus Accessibility first",Toast.LENGTH_SHORT).show()
        }
        button(probe,"Stop key probe",false,8) { XRayKeyProbe.disarm("manual stop") }
        button(content,"Export diagnostic report",true,14) {
            AlertDialog.Builder(this).setTitle("Export local diagnostics?").setMessage("The report contains shortcut settings, recent app package names, focus outcomes and timings. No message text or ordinary keystrokes. You choose where to save it.")
                .setNegativeButton("Cancel",null).setPositiveButton("Export") { _,_->
                    pendingExport=FocusActivityStore.report(prefs)
                    try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"TypeFocus-diagnostics.txt"),EXPORT) }
                    catch(_:Exception){pendingExport=null; Toast.makeText(this,"No document picker available",Toast.LENGTH_LONG).show()}
                }.show()
        }
        navigation(content,"Recent focus decisions"){show("activity")}
        button(content,"Clear focus logs",false,10){
            AlertDialog.Builder(this).setMessage("Delete local focus activity logs?").setNegativeButton("Cancel",null)
                .setPositiveButton("Clear"){_,_->FocusActivityStore.clear(prefs);show("logs",true)}.show()
        }
        caption(content,"Report contains the last ${FocusActivityStore.LIMIT} completed attempts. Full Android logcat still requires ADB.",12)
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==914){
            if(resultCode==RESULT_OK){
                val uri=data?.data ?:return
                val black=BlackBox.report()
                val runtime=FocusActivityStore.report(prefs)
                val scans=ScanStore.list(this)
                Thread {
                    val ok=runCatching {
                        val structure=java.io.StringWriter().also { ScanStore.writeBatch(it,scans) }.toString()
                        java.util.zip.ZipOutputStream(requireNotNull(contentResolver.openOutputStream(uri,"w"))).use { zip->
                            for((name,report) in listOf("BlackBox.txt" to black,"Inspector.txt" to structure,"Logs.txt" to runtime)){
                                zip.putNextEntry(java.util.zip.ZipEntry(name))
                                zip.write(report.toByteArray(Charsets.UTF_8));zip.closeEntry()
                            }
                        }
                    }.isSuccess
                    runOnUiThread { Toast.makeText(this,if(ok)"Diagnostics saved" else "Export failed",Toast.LENGTH_SHORT).show() }
                }.start()
            }
            return
        }
        if(requestCode in 911..912) {
            if(resultCode==RESULT_OK)data?.data?.let { backupFile(it,requestCode==911) }
            return
        }
        if(requestCode==913){
            val ids=exportIds;val pair=compareExport
            exportIds=longArrayOf();compareExport=false
            if(resultCode==RESULT_OK && ids.isNotEmpty())data?.data?.let {writeScans(it,ids,pair)}
            return
        }
        if(requestCode==905) {
            if(resultCode==RESULT_OK) {
                val uri=data?.data ?: return
                val report=BlackBox.report()
                Thread {
                    val ok=runCatching { requireNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(report) } }.isSuccess
                    runOnUiThread { Toast.makeText(this,if(ok)"Report saved" else "Export failed",Toast.LENGTH_SHORT).show() }
                }.start()
            }
            return
        }
        if(requestCode!=EXPORT)return
        val report=pendingExport; pendingExport=null
        if(resultCode==RESULT_OK && report!=null) {
            try { val uri=data?.data ?: error("No file"); val output=contentResolver.openOutputStream(uri,"wt") ?: error("No output"); output.use { it.write(report.toByteArray(Charsets.UTF_8)) }; Toast.makeText(this,"Report saved",Toast.LENGTH_SHORT).show() }
            catch(_:Exception){Toast.makeText(this,"Could not save report",Toast.LENGTH_LONG).show()}
        }
    }
    private fun testPage() {
        header("Quick test")
        caption(content,"Without touching the field below, press ${ShortcutConfig.get(prefs).label}. Then type a few words. Nothing you type here is saved.",8)
        val edit=EditText(this).apply { hint="Write a message"; inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines=2; isSaveEnabled=false; setTextColor(p.fg); setHintTextColor(p.muted); setPadding(dp(16),dp(16),dp(16),dp(16)); background=shape(p.surface,18,p.border) }; add(content,edit,14)
        val demo= text("Nothing sent",13f,false,p.muted)
        button(content,"Send message",true,4) {
            if(edit.text.isNotBlank()) { demo.text="Demo message sent (local only)"; edit.text.clear() }
        }.apply { contentDescription="Send message" }
        add(content,demo,6)
        caption(content,"Enable Smart Send in Shortcuts → Global. Try Enter for a new line and ${ShortcutConfig.getSend(prefs).label} for a local demo send.",8)
        liveResult=text("",13f,false,p.muted); add(content,liveResult!!,14)
    }
    private fun refreshLive() {
        if(!::p.isInitialized || (status==null && liveResult==null && statsText==null))return
        val enabled=serviceEnabled(); val active=enabled && FocusService.connected && prefs.getBoolean(FocusService.CONSUME,false)
        val paused=enabled && FocusService.connected && !prefs.getBoolean(FocusService.CONSUME,false)
        status?.text=when { active->"Ready to type."; paused->"Focus paused."; enabled->"Reconnecting."; else->"Let's get you ready." }
        statusDetail?.text=when { active->"Press ${ShortcutConfig.get(prefs).label} to focus an input."; paused->"Your shortcut is currently disabled."; enabled->"Accessibility is enabled, but the service is not connected."; else->"Enable TypeFocus Alpha in Accessibility. If blocked, open Settings → Apps → TypeFocus Alpha → ⋮ → Allow restricted settings, then return to Accessibility." }
        statusActionKind=when { paused->"resume"; enabled->"troubleshoot"; else->"enable" }
        statusAction?.apply { visibility=if(active)View.GONE else View.VISIBLE; text=when(statusActionKind){"resume"->"Resume focus";"troubleshoot"->"Accessibility settings";else->"Enable accessibility"} }
        liveResult?.text="Shortcut hits: ${prefs.getInt(FocusService.HITS,0)}\nLast: ${prefs.getString(FocusService.LAST_RESULT,"None")}\nFocus: ${prefs.getString(FocusService.FOCUS_RESULT,"None")}\nSmart Send: ${prefs.getString(FocusService.SEND_RESULT,"None")}"
        val total=prefs.getLong(FocusActivityStore.TOTAL,0); val success=prefs.getLong(FocusActivityStore.SUCCESS,0); val already=prefs.getLong(FocusActivityStore.ALREADY,0)
        val rate=if(total>0) "${kotlin.math.round((success+already)*100.0/total).toInt()}%" else "-"
        successText?.text=success.toString()
        statsText?.text="${prefs.getStringSet(FocusActivityStore.APPS,emptySet()).orEmpty().size} apps focused | $rate verified focus\n$total attempts | $already already focused | ${ (total-success-already).coerceAtLeast(0) } not verified"
    }
    companion object { private const val EXPORT=904 }
}
