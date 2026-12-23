package com.typefocus.app

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import org.json.JSONObject
import org.json.JSONArray
import android.widget.FrameLayout
import android.view.View
import kotlin.math.roundToInt

/** Isolated rehearsal. The page never receives an Android JavaScript interface. */
class PlaygroundActivity : Activity() {
    companion object {
        private var foreground:PlaygroundActivity?=null
        val visible get()=foreground!=null
        fun intercept(e:KeyEvent):Boolean {
            val screen=foreground ?:return false
            if(!screen.hasWindowFocus())return false
            return screen.route(e)
        }
    }
    private lateinit var web:WebView
    private lateinit var editor:android.widget.EditText
    private var editing=-1
    private var request=0
    private var measureId=0
    private fun closeEditor(){
        editing=-1
        measureId++
        editor.visibility=View.GONE
        editor.text.clear()
        web.requestFocus()
    }

    // The native input occupies the simulated composer's existing slot. It must
    // never take a second row or change the size of the WebView.
    private fun focusEditor(lesson:Int,serial:Int){
        if(editing!=lesson)closeEditor()
        editing=lesson
        request=serial
        positionEditor()
    }
    private fun positionEditor(){
        val lesson=editing
        if(lesson<0)return
        val ticket=++measureId
        val serial=request
        web.evaluateJavascript("nativeBounds($lesson,$serial)"){raw->
            if(ticket!=measureId || isFinishing || isDestroyed)return@evaluateJavascript
            val rect=runCatching { JSONArray(raw) }.getOrNull()
            if(rect==null || rect.length()!=6 || web.width<=0 || web.height<=0){
                closeEditor()
                script("nativeFocus($lesson,$serial,false)")
                return@evaluateJavascript
            }
            val sx=web.width/rect.getDouble(4)
            val sy=web.height/rect.getDouble(5)
            val left=(rect.getDouble(0)*sx).roundToInt().coerceIn(0,web.width-1)
            val top=(rect.getDouble(1)*sy).roundToInt().coerceIn(0,web.height-1)
            val w=(rect.getDouble(2)*sx).roundToInt().coerceIn(1,web.width-left)
            val h=(rect.getDouble(3)*sy).roundToInt().coerceIn(1,web.height-top)
            editor.layoutParams=FrameLayout.LayoutParams(w,h,android.view.Gravity.TOP or android.view.Gravity.LEFT).apply {
                leftMargin=left; topMargin=top
            }
            editor.visibility=View.VISIBLE
            editor.requestFocus()
            editor.post {
                if(ticket!=measureId || isFinishing || isDestroyed)return@post
                val ok=editor.isFocused && editor.hasWindowFocus()
                BlackBox.begin("playground","native focus")
                BlackBox.add("lesson="+(lesson+1)+" focused="+ok)
                script("nativeFocus($lesson,$serial,$ok)")
            }
        }
    }
    private fun sendEditor(i:Int){
        if(editing!=i)return
        val quoted=JSONObject.quote(editor.text.toString())
        val serial=request
        web.evaluateJavascript("nativeSend($i,$serial,$quoted)"){sent->
            if(sent=="true" && editing==i && request==serial)closeEditor()
        }
    }
    private val held=mutableMapOf<Int,String>()
    private var alt=false
    private var fn=false
    private fun script(js:String){web.evaluateJavascript(js,null)}
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        web=object:WebView(this){
            // Fallback when the accessibility service is disabled. A consumed
            // event never reaches the Activity a second time.
            override fun dispatchKeyEventPreIme(e:KeyEvent)=route(e) || super.dispatchKeyEventPreIme(e)
        }
        web.isFocusableInTouchMode=true
        web.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,oright,ob->
            if(r-l!=oright-ol || b-t!=ob-ot)positionEditor()
        }
        web.settings.apply {
            javaScriptEnabled=true
            domStorageEnabled=true
            allowFileAccess=false
            allowContentAccess=false
            blockNetworkLoads=true
            setSupportMultipleWindows(false)
            mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
        }
        editor=android.widget.EditText(this).apply {
            visibility=android.view.View.GONE
            hint="Message"
            contentDescription="Practice message"
            textSize=15f
            includeFontPadding=false
            setSingleLine()
            isFocusableInTouchMode=true
            isSaveEnabled=false
            showSoftInputOnFocus=false
            filters=arrayOf(android.text.InputFilter.LengthFilter(240))
            val density=resources.displayMetrics.density
            background=android.graphics.drawable.GradientDrawable().apply {
                setColor(0xff24363e.toInt())
                cornerRadius=22*density
                setStroke(density.roundToInt(),0xff58deae.toInt())
            }
            setTextColor(0xffffffff.toInt())
            setHintTextColor(0xffc0ccc9.toInt())
            textCursorDrawable=android.graphics.drawable.GradientDrawable().apply {
                setColor(0xff58deae.toInt());setSize((2*density).roundToInt(),-1)
            }
            val gap=(10*density).roundToInt()
            setPadding(gap,0,gap,0)
            importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val frame=FrameLayout(this).apply {
            setBackgroundColor(0xff241f1b.toInt())
            addView(web,FrameLayout.LayoutParams(-1,-1))
            addView(editor,FrameLayout.LayoutParams(1,1))
        }
        frame.setOnApplyWindowInsetsListener { v,insets->
            val system=android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
            val bars=insets.getInsetsIgnoringVisibility(system)
            val ime=insets.getInsets(android.view.WindowInsets.Type.ime())
            v.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom))
            android.view.WindowInsets.CONSUMED
        }
        setContentView(frame)
        frame.requestApplyInsets()
        val lesson=intent.getIntExtra("lesson",0).coerceIn(0,8)
        web.webChromeClient=object:android.webkit.WebChromeClient(){
            override fun onReceivedTitle(view:WebView,title:String?){
                val data=title?.split("/") ?:return
                if(data.size!=4 || data[0]!="tf")return
                val i=data[2].toIntOrNull()?.takeIf { it in 0..8 } ?:return
                val action=data[1]
                if(i<2 && action=="editor"){
                    focusEditor(i,data[3].toIntOrNull() ?:return)
                    return
                }
                if(i<2 && action=="submit"){sendEditor(i);return}
                if(action !in listOf("open","next","restart","complete","lessons","back"))return
                closeEditor()
                BlackBox.begin("playground",action)
                BlackBox.add("lesson="+(i+1))
                if(action=="complete")getSharedPreferences("practice",0).edit().putBoolean("done$i",true).apply()
                if(action=="lessons")finish()
            }
        }
        val html=assets.open("playground.html").bufferedReader().use { it.readText() }
            .replace("home()</script>","embedded=true;start($lesson)</script>")
        web.loadDataWithBaseURL("https://playground.typefocus.invalid/",html,"text/html","UTF-8",null)
        if(Build.VERSION.SDK_INT>=33)onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT){back()}
    }
    override fun onResume(){super.onResume();foreground=this;web.onResume()}
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus && ::web.isInitialized){
            if(editing>=0)positionEditor() else web.requestFocus()
        }else if(!hasFocus && ::web.isInitialized)resetKeys()
    }
    private fun resetKeys(){
        held.clear();alt=false;fn=false
        script("if(typeof release==='function')release()")
    }
    override fun onPause(){
        if(foreground===this)foreground=null
        resetKeys();web.onPause();super.onPause()
    }
    override fun onDestroy(){web.destroy();super.onDestroy()}
    private fun back(){
        web.evaluateJavascript("typeof id==='number' && id>=0"){inside->
            if(inside=="true")script("traceLesson('back');key('Back')") else finish()
        }
    }
    @Deprecated("Legacy Back")
    override fun onBackPressed(){back()}
    override fun dispatchKeyEvent(e:KeyEvent)=route(e) || super.dispatchKeyEvent(e)
    private fun route(e:KeyEvent):Boolean {
        val code=e.keyCode
        val isAlt=code==KeyEvent.KEYCODE_ALT_LEFT || code==KeyEvent.KEYCODE_ALT_RIGHT
        val isFn=e.scanCode==251 || code==KeyEvent.KEYCODE_FUNCTION || code==KeyEvent.KEYCODE_CTRL_LEFT
        if(e.action==KeyEvent.ACTION_UP){
            if(isAlt)alt=false
            if(isFn)fn=false
            val k=held.remove(code) ?:return false
            script("physical("+JSONObject.quote(k)+",false)")
            return true
        }
        if(e.action!=KeyEvent.ACTION_DOWN)return false
        if(code in held)return true
        // Never turn an orphaned repeat into a new lesson command.
        if(e.repeatCount>0)return false
        val key=when {
            isAlt->{alt=true;"Alt"}
            isFn->{fn=true;if(alt||e.isAltPressed)"Alt + Fn" else "Fn"}
            (alt||e.isAltPressed)&&code==KeyEvent.KEYCODE_SPACE->"Alt + Space"
            (alt||e.isAltPressed)&&code in setOf(KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)->"Alt + Enter"
            (fn||e.isCtrlPressed)&&code==KeyEvent.KEYCODE_N->"Fn + N"
            editing>=0->return false // TitanKeys owns text, spaces and text editing chords.
            code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z->{
                val letter=('A'+(code-KeyEvent.KEYCODE_A)).toString()
                if(fn||e.isCtrlPressed)"Fn + "+letter else letter
            }
            code==KeyEvent.KEYCODE_SPACE->"Space"
            else->return false
        }
        held[code]=key
        web.evaluateJavascript("practicePress("+JSONObject.quote(key)+")"){ result->
            // Only JS-approved practice commands are returned. No editor data.
            if(result!=null && result.matches(Regex("\"[a-zA-Z0-9 +>=_-]{1,90}\""))){
                BlackBox.begin("playground","practice")
                BlackBox.add(result.trim('"'))
            }
        }
        return true
    }
}
