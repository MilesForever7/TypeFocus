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
    private var dark=false
    private data class Palette(val bg:Int,val fg:Int,val muted:Int,val surface:Int,val border:Int,val accent:Int,val ink:Int,val cream:Int)
    private lateinit var p:Palette
    private fun profileForPage(target:String)=PersonalCatalog.profiles.firstOrNull { target=="profile:"+it.id }
    private fun profilePalette(app:PersonalCatalog.Profile)=Palette(hex(app.bg),hex(app.fg),hex(app.fg),
        hex(app.surface),hex(app.surface),hex(app.accent),hex(app.fg),hex(app.bg))
    private val offsets=mutableMapOf<String,Int>()
    private val history=mutableListOf<String>()
    private fun navigateBack() {
        if(history.isNotEmpty())show(history.removeAt(history.lastIndex),true)
        else if(page!="home")show(backPage(),true)
        else finish()
    }
    private fun backPage()=when {
        page.startsWith("profile:")->"profiles"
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
        show(savedInstanceState?.getString("page")?.takeUnless { it=="recorder" } ?: "home")
    }
    override fun onSaveInstanceState(outState:Bundle) { outState.putString("page",page); outState.putString("pendingExport",pendingExport); super.onSaveInstanceState(outState) }
    override fun onStart() { super.onStart(); prefs.registerOnSharedPreferenceChangeListener(listener) }
    override fun onResume() { super.onResume(); resumed=true; refreshLive(); updateRecorderVisibility() }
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
        if(::scroll.isInitialized) {
            offsets[page]=scroll.scrollY
            if(!returning && page!=target)history.add(page)
        }
        if(target=="home") history.clear()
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
        fun applyInsets(insets:WindowInsets) {
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val stable=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            val left=maxOf(bars.left,stable.left); val right=maxOf(bars.right,stable.right)
            pageScroll.setPadding(left,maxOf(bars.top,stable.top),right,maxOf(bars.bottom,stable.bottom,ime.bottom))
            val available=resources.displayMetrics.widthPixels-left-right
            pageContent.layoutParams=pageContent.layoutParams.apply { this.width=minOf(dp(560),available.coerceAtLeast(1)) }
        }
        pageScroll.setOnApplyWindowInsetsListener { _,insets -> applyInsets(insets); insets }
        window.decorView.rootWindowInsets?.let { applyInsets(it) }
        setContentView(pageScroll)
        pageScroll.requestApplyInsets()
        pageScroll.post { if(pageScroll===scroll) { window.decorView.rootWindowInsets?.let { applyInsets(it) }; pageScroll.requestApplyInsets() } }
        when(target) {
            "scroll"->scrollPage(); "backup"->backups()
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
        val hero=card(content,p.accent,18,12)
        add(hero,text("SERVICE STATUS",12f,true,p.ink))
        status=text("Ready to type.",30f,true,p.ink); add(hero,status!!,9)
        statusDetail=text("",14f,false,hex("#514236")); add(hero,statusDetail!!,6)
        statusAction=button(hero,"Enable accessibility",true,12) {
            if(statusActionKind=="resume") { prefs.edit().putBoolean(FocusService.CONSUME,true).apply(); refreshLive() }
            else openAccessibility()
        }.apply { setTextColor(p.cream); background=ripple(p.ink,16); visibility=View.GONE }
        val personalPanel=card(content,p.surface,16,14)
        add(personalPanel,text("PERSONAL EDITION",12f,true,p.muted))
        add(personalPanel,text("Your apps. Your shortcuts.",22f,true),6)
        caption(personalPanel,if(prefs.getBoolean(PersonalSettings.ENABLED,false)) "Personal shortcuts are on. Explore your profiles." else "Start the trial when you are ready. Universal shortcuts stay unchanged.",6)
        button(personalPanel,if(prefs.getBoolean(PersonalSettings.ENABLED,false)) "Open app profiles" else "Start personal trial",true,12) {
            if(!prefs.getBoolean(PersonalSettings.ENABLED,false)) startTrial() else show("profiles")
        }
        navigation(content,"App profiles","Nine themed shortcut collections") { show("profiles") }
        navigation(content,"Personal shortcuts","Assignments, results and conflicts") { show("shortcuts") }
        navigation(content,"Ready to Scroll","Hold Alt + Fn · Custom keyboard") { show("scroll") }
        navigation(content,"Backup & restore","Save or import your settings") { show("backup") }
        navigation(content,"X-Ray","Layout, teaching and feedback") { show("xray") }
        section("Universal shortcuts")
        val keys=card(content,p.surface,14,5); val r=row(); add(keys,r); keycaps(r,ShortcutConfig.get(prefs))
        val change=row().apply { gravity=Gravity.CENTER; minimumHeight=dp(40); isFocusable=true; setOnClickListener { openRecorder(false) } }
        change.addView(text("Change shortcut",14f,true,p.muted)); change.addView(navIcon(R.drawable.tf_chevron,p.muted),LinearLayout.LayoutParams(dp(22),dp(22)))
        add(keys,change,5)
        keys.setOnClickListener { openRecorder(false) }; keys.isFocusable=true; keys.contentDescription="Change shortcut: ${ShortcutConfig.get(prefs).label}"
        navigation(content,"Send shortcut",ShortcutConfig.getSend(prefs).label + if(prefs.getBoolean(FocusService.SMART_SEND,false)) " · On" else " · Off") { openRecorder(true) }
        navigation(content,"Quick test","Try your shortcuts here") { show("test") }
        navigation(content,"Preferences") { show("preferences") }
        navigation(content,"Excluded apps") { show("excluded") }
        navigation(content,"Focus activity") { show("activity") }
        navigation(content,"Privacy & diagnostics") { show("diagnostics") }
        caption(content,"Less tapping. More typing.  |  v0.9.0 · Black Box",18).gravity=Gravity.CENTER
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
        AlertDialog.Builder(this).setTitle("Start your personal trial?")
            .setMessage("Recommended Fn + letter shortcuts are active only on the built-in Titan keyboard in linked apps. Alt symbols remain native. Fn + A/C/X/Z/V are always native. Unavailable actions do nothing and show a short message. Calls, purchases and payment authorization are not offered. Switch off Personal shortcuts at any time.")
            .setNegativeButton("Not now") { _,_-> if(page=="profiles") show("profiles") }
            .setPositiveButton("Start") { _,_->
                autoLink(); prefs.edit().putBoolean(PersonalSettings.ENABLED,true).apply(); show("profiles")
            }.setOnCancelListener { if(page=="profiles") show("profiles") }.show()
    }
    private fun profilesPage() {
        autoLink()
        header("App profiles")
        caption(content,"Your curated functions. Add or remove shortcuts without changing the universal engine.",6)
        val trial=card(content,p.surface,14,12)
        toggle(trial,"Personal shortcuts","Turn off to restore normal Fn + letter behaviour.",prefs.getBoolean(PersonalSettings.ENABLED,false)) { on->
            if(on) startTrial() else { prefs.edit().putBoolean(PersonalSettings.ENABLED,false).apply(); show("profiles") }
        }
        navigation(content,"Dictionary","Add apps, teach controls and manage keys") { dictionaryApps() }
        toggle(content,"Isolate Alt · experimental","Keep Titan Alt presses out of the keyboard app. May affect symbols and one-shot Alt. Disable if typing changes.",prefs.getBoolean("alt_isolation",false)) {
            prefs.edit().putBoolean("alt_isolation",it).apply()
        }
        toggle(content,"Clear shortcut modifiers","Ask the active editor to release shortcut modifiers on Android 13 and later.",prefs.getBoolean("clear_modifiers",true)) {
            prefs.edit().putBoolean("clear_modifiers",it).apply()
        }
        button(content,"Teach next X-Ray",false) {
            if(!prefs.getBoolean(PersonalSettings.ENABLED,false) || !prefs.getBoolean(FocusService.XRAY_ENABLED,false)) {
                Toast.makeText(this,"Enable Personal shortcuts and X-Ray first",Toast.LENGTH_LONG).show()
            } else {
                prefs.edit().putLong("teach_next",System.currentTimeMillis()+60000L).apply()
                Toast.makeText(this,"Open the target app and press Alt + Fn within a minute",Toast.LENGTH_LONG).show()
            }
        }
        caption(content,"Teach from any supported app. Press Alt + Fn, release, then Space and T. Tap a control or press its badge. Choose screen or app, a new letter and its behaviour.")
        section("Your applications")
        val installed=launchApps().map { it.pkg }.toSet()
        for(pair in PersonalCatalog.profiles.chunked(2)) {
            val line=row().apply { gravity=Gravity.TOP }
            for(app in pair) {
                val linked=PersonalSettings.packageFor(prefs,app)
                val tile=column().apply {
                    background=shape(hex(app.bg),18,hex(app.accent))
                    setPadding(dp(13),dp(14),dp(13),dp(14)); minimumHeight=dp(120); isFocusable=true
                    setOnClickListener { show("profile:"+app.id) }
                }
                val mark=text(if(app.id=="openbubbles") "OB" else if(app.id=="lastwave") "LW" else if(app.id=="ytmusic") "YT" else app.title.take(1),17f,true,
                    if(app.id=="lastwave") hex(app.fg) else Color.WHITE).apply {
                    background=shape(hex(app.accent),10); gravity=Gravity.CENTER
                }
                tile.addView(mark,LinearLayout.LayoutParams(dp(34),dp(34)))
                add(tile,text(app.title,16f,true,hex(app.fg)),10)
                add(tile,text(if(linked==null) "Link installed app" else if(linked !in installed) "App not found" else PersonalSettings.count(prefs,app).toString()+" enabled",12f,false,hex(app.fg)),5)
                line.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(5); marginStart=dp(5) })
            }
            if(pair.size==1) line.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
            add(content,line,9)
        }
        caption(content,"Enabled does not mean device-verified. Fn + A/C/X/Z/V are reserved for native editing. Each function is an experimental native action.",14)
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
                    val free=('A'..'Z').filter { k2-> k2 !in keys && k2 !in KeyDictionary.blocked(prefs,a.pkg) &&
                        prefs.all.keys.none { it.startsWith("scope/"+a.pkg+"/") && it.endsWith("/"+k2) } }
                    AlertDialog.Builder(this).setTitle("Fn + "+k).setItems((listOf("Remove shortcut")+free.map { "Move to Fn + "+it }).toTypedArray()) { _,j ->
                        val edit=prefs.edit().remove(path)
                        if(j>0)edit.putString(KeyDictionary.base(a.pkg)+free[j-1],prefs.getString(path,null))
                        edit.apply()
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
                if(PersonalSettings.set(prefs,app,a,on,available[i])) { dialog.dismiss();show("profile:"+app.id) }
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
        toggle(panel,"Scroll Mode","Hold Alt for the triple pulse, then press Fn. Back exits.",prefs.getBoolean("scroll_on",true)) {
            prefs.edit().putBoolean("scroll_on",it).apply()
        }
        val time=prefs.getString("scroll_delay","2500")?.toIntOrNull() ?: 2500
        navigation(panel,"Hold Alt",""+time/1000f+" seconds") {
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
        toggle(options,"Readiness pulse","Three subtle taps after the hold threshold.",prefs.getBoolean("scroll_buzz",true)){prefs.edit().putBoolean("scroll_buzz",it).apply()}
        toggle(options,"Show key guide on entry","Use Show keys to toggle the overlay.",prefs.getBoolean("scroll_help",false)){prefs.edit().putBoolean("scroll_help",it).apply()}
        toggle(options,"Compact indicator","Show only the mode icon.",prefs.getBoolean("scroll_compact",false)){prefs.edit().putBoolean("scroll_compact",it).apply()}
        button(content,"Mirror directions on O, L, K, P",false) {
            val edit=prefs.edit(); ScrollKeys.mirror.forEach { (c,a)->edit.putInt("scroll_key_"+c.code,a) };edit.apply();show("scroll")
        }
        button(content,"Reset scroll keys",false) {
            val edit=prefs.edit(); ScrollKeys.keys.forEach { edit.remove("scroll_key_"+it.code) };edit.apply();show("scroll")
        }
        caption(content,"Letters control scrolling until Back. Video mode limits movement to one swipe per press. Top and bottom need an app that supports row navigation. Scrolling pauses outside the starting app.")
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
        toggle(panel,"X-Ray Mode","Alt + Fn opens Essential. Tab toggles Extended. Back exits.",prefs.getBoolean(FocusService.XRAY_ENABLED,false)) { prefs.edit().putBoolean(FocusService.XRAY_ENABLED,it).apply() }
        toggle(panel,"Refresh feedback","Show a moving line while remapping and a hint if discovery times out.",prefs.getBoolean("tf_feedback",true)) {
            prefs.edit().putBoolean("tf_feedback",it).apply()
        }
        toggle(panel,"Minimal chat labels","Reduce secondary controls in Essential. Tab reveals Extended.",prefs.getBoolean("tf_clean",true)) {
            prefs.edit().putBoolean("tf_clean",it).apply()
        }
        navigation(content,"Overlay activity","Local timing and selection attempts") {
            AlertDialog.Builder(this).setTitle("Overlay activity").setMessage(BlackBox.summary()).setPositiveButton("Done",null).show()
        }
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
                AlertDialog.Builder(this).setMessage("Remove this rule?").setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_->prefs.edit().remove(rules[i]).apply() }.show()
            }.show()
        }
        toggle(panel,"Instagram Story tap","Use one verified tile tap instead of a standard click. Experimental. Only for the Instagram feed.",prefs.getBoolean("story_tap",false)) {
            prefs.edit().putBoolean("story_tap",it).apply()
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
            .setMessage("TypeFocus uses Android Accessibility to detect your chosen physical shortcut and inspect the current screen only when requested. It uses interface information to focus or open text inputs. Ready to Scroll uses swipes while you control it. Teaching saves fingerprints of selected controls. Optional Smart Send handles Enter and your explicit send shortcut in recognized editors. Personal profiles use explicit Fn + letter shortcuts for selected interface actions. Black Box stores local shortcut timings, app identifiers and control structure by default. You can disable or clear it in Privacy & diagnostics. It does not record ordinary typing or send screen content off-device. Enable TypeFocus in Android settings to continue.")
            .setNegativeButton("Not now",null).setPositiveButton("Open settings") { _,_->
                prefs.edit().putBoolean(FocusService.CONSUME,true).putBoolean(FocusService.OPENERS,true).apply(); startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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
            val commit={ saveRecordedChord(chosen); show("home"); Toast.makeText(this,"Shortcut saved",Toast.LENGTH_SHORT).show() }
            if(chosen==defaultRecordedChord())commit() else AlertDialog.Builder(this).setTitle("Use ${chosen.label}?")
                .setMessage("This combination may already type a symbol or control another app. TypeFocus will intercept it when active. Test it, or reset to Alt + Space if needed.")
                .setNegativeButton("Cancel",null).setPositiveButton("Save") { _,_->commit() }.show()
        }
        button(content,"Reset to ${defaultRecordedChord().label}",false) {
            val d=defaultRecordedChord()
            if(d==otherChord()) Toast.makeText(this,"Default is used by the other shortcut",Toast.LENGTH_SHORT).show()
            else { saveRecordedChord(d); show("home") }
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
    private fun preferences() {
        header("Preferences")
        val toggles=card(content,p.surface,16,12)
        toggle(toggles,"Enable focus shortcut","Turn off to let the shortcut pass through without focusing.",prefs.getBoolean(FocusService.CONSUME,false)) { prefs.edit().putBoolean(FocusService.CONSUME,it).apply() }
        divider(toggles)
        toggle(toggles,"Smart activation","Open search bars and collapsed composers when safe.",prefs.getBoolean(FocusService.OPENERS,false)) { prefs.edit().putBoolean(FocusService.OPENERS,it).apply() }
        divider(toggles)
        toggle(toggles,"Smart Send","Enter requests a newline in eligible multiline editors; ${ShortcutConfig.getSend(prefs).label} requests Send. Unsupported or ambiguous targets are skipped.",prefs.getBoolean(FocusService.SMART_SEND,false)) { prefs.edit().putBoolean(FocusService.SMART_SEND,it).apply() }
        toggle(toggles,"X-Ray Mode (preview)","Alt + Fn shows relevant controls and skips repetitive content where possible. Press a letter to click, Tab for extended controls, Back or Alt + Fn to exit.",prefs.getBoolean(FocusService.XRAY_ENABLED,false)) { prefs.edit().putBoolean(FocusService.XRAY_ENABLED,it).apply() }
        navigation(content,"X-Ray label style",when(prefs.getString(FocusService.XRAY_THEME,"app")){"app"->"App colours";"peach"->"Peach";"mono"->"Monochrome";else->"Auto"}) {
            choice("X-Ray label style",arrayOf("App colours","Auto (system light/dark)","Monochrome","Peach"),arrayOf("app","auto","mono","peach"),FocusService.XRAY_THEME,"app") { show("preferences") }
        }
        section("Appearance & feedback")
        navigation(content,"Theme",when(prefs.getString(ShortcutConfig.THEME,"system")){"light"->"Light";"dark"->"Dark";else->"Follow system"}) {
            choice("Appearance",arrayOf("Follow system","Light","Dark"),arrayOf("system","light","dark"),ShortcutConfig.THEME,"system") { recreate() }
        }
        navigation(content,"Haptic feedback",prefs.getString(ShortcutConfig.HAPTIC,"subtle")!!.replaceFirstChar { it.uppercase() }) {
            choice("Haptic feedback",arrayOf("Off","Subtle","Standard"),arrayOf("off","subtle","standard"),ShortcutConfig.HAPTIC,"subtle") { show("preferences") }
        }
        caption(content,"A short pulse acknowledges your shortcut, even if no input is found. TypeFocus leaves unclear targets alone.",14)
        section("Service")
        navigation(content,"Accessibility settings") { openAccessibility() }
    }
    private fun choice(title:String,labels:Array<String>,values:Array<String>,key:String,default:String,done:()->Unit) {
        AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels,values.indexOf(prefs.getString(key,default) ?: default)) { d,i-> prefs.edit().putString(key,values[i]).apply(); d.dismiss(); done() }.setNegativeButton("Cancel",null).show()
    }
    private data class AppRow(val pkg:String,val name:String)
    private fun excluded() {
        header("Excluded apps")
        caption(content,"The chosen shortcut passes through unchanged when starting in an excluded app.",6)
        val filter=EditText(this).apply { hint="Find an app"; textSize=15f; setTextColor(p.fg); setHintTextColor(p.muted); setSingleLine(true); inputType=InputType.TYPE_CLASS_TEXT; setPadding(dp(14),dp(12),dp(14),dp(12)); background=shape(p.surface,16) }; add(content,filter,12)
        val pm=packageManager
        val launcher=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found=try { pm.queryIntentActivities(launcher,0).map { AppRow(it.activityInfo.packageName,it.loadLabel(pm).toString()) } } catch(_: RuntimeException){emptyList()}
        val saved=prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()
        val rows=(found+saved.map { AppRow(it,it) }).distinctBy { it.pkg }.filter { it.pkg!=packageName }.sortedBy { it.name.lowercase() }
        val list=column(); add(content,list,8)
        fun update(q:String) {
            list.removeAllViews(); val matching=rows.filter { it.name.contains(q,true) || it.pkg.contains(q,true) }
            if(matching.isEmpty())caption(list,"No matching launchable apps.")
            for(a in matching) toggle(list,a.name,a.pkg,a.pkg in prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty()) { checked ->
                val set=prefs.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty().toMutableSet(); if(checked)set.add(a.pkg) else set.remove(a.pkg)
                prefs.edit().putStringSet(ShortcutConfig.EXCLUDED,set).apply()
            }
        }
        filter.addTextChangedListener(object:TextWatcher { override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}; override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){update(s?.toString().orEmpty())}; override fun afterTextChanged(s:Editable?){} })
        update("")
        caption(content,"Only launchable apps are listed. Exclusions apply to the app where the shortcut starts, not to a system search screen opened by it.",12)
    }
    private fun activityPage() {
        header("Focus activity")
        val panel=card(content,p.accent,18,12)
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
    private fun diagnostics() {
        header("Privacy & diagnostics")
        val c=card(content,p.surface,16,12); add(c,text("Private by design",20f,true)); caption(c,"TypeFocus inspects the current interface when you trigger a shortcut or press Enter with Smart Send enabled. No account, cloud or internet permission is required. Recent outcome records stay on your device.",8)
        val box=card(content,p.surface,16,12)
        add(box,text("Black Box",19f,true))
        toggle(box,"Record overlay sessions","Local per-app totals until cleared. Keeps 200 recent sessions and up to 30 flagged sessions. Includes app names, control IDs, bounds and timings.",prefs.getBoolean(BlackBox.ENABLE,true)) {
            prefs.edit().putBoolean(BlackBox.ENABLE,it).apply(); BlackBox.enable(it)
        }
        caption(box,BlackBox.latest(),8)
        navigation(box,"Flag last session",when(prefs.getString(BlackBox.MARK,"K")){"Off"->"Off";else->"Fn + "+prefs.getString(BlackBox.MARK,"K")}) {
            choice("Report a missed action",arrayOf("Fn + K","Fn + J","Off"),arrayOf("K","J","Off"),BlackBox.MARK,"K") { show("diagnostics") }
        }
        button(box,"Mark last session as failed",false,8) {
            Toast.makeText(this,if(BlackBox.mark()) "Session flagged" else "No recorded session",Toast.LENGTH_SHORT).show()
        }
        button(box,"Export Black Box",true,8) {
            try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"TypeFocus-BlackBox.txt"),905) }
            catch(_:Exception){ Toast.makeText(this,"No document picker available",Toast.LENGTH_LONG).show() }
        }
        button(box,"Clear Black Box",false,8) {
            AlertDialog.Builder(this).setMessage("Delete all overlay records?").setNegativeButton("Cancel",null).setPositiveButton("Clear") { _,_-> BlackBox.clear(); show("diagnostics") }.show()
        }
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
        caption(content,"Report contains the last ${FocusActivityStore.LIMIT} completed attempts. Detailed structural failure logs are still available over ADB.",12)
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode in 911..912) {
            if(resultCode==RESULT_OK)data?.data?.let { backupFile(it,requestCode==911) }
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
        caption(content,"Enable Smart Send in Preferences. Try Enter for a new line and ${ShortcutConfig.getSend(prefs).label} for a local demo send.",8)
        liveResult=text("",13f,false,p.muted); add(content,liveResult!!,14)
    }
    private fun refreshLive() {
        if(!::p.isInitialized || (status==null && liveResult==null && statsText==null))return
        val enabled=serviceEnabled(); val active=enabled && FocusService.connected && prefs.getBoolean(FocusService.CONSUME,false)
        val paused=enabled && FocusService.connected && !prefs.getBoolean(FocusService.CONSUME,false)
        status?.text=when { active->"Ready to type."; paused->"Focus paused."; enabled->"Reconnecting."; else->"Let's get you ready." }
        statusDetail?.text=when { active->"TypeFocus is active. Your keyboard is ready."; paused->"Your shortcut is currently disabled."; enabled->"Accessibility is enabled, but the service is not connected."; else->"Enable accessibility access to use TypeFocus across your apps." }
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
