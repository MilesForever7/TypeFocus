package com.typefocus.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.View
import android.widget.*
import java.util.concurrent.Executors

/** Service-owned, task-neutral window. No activity launch or IME replacement on the shortcut path. */
internal class RecallOverlay(private val service:FocusService,private val closed:(Boolean)->Unit) {
    companion object { private val thumbnails=Executors.newSingleThreadExecutor() }
    private val wm=service.getSystemService(WindowManager::class.java)
    private val clipboard=service.getSystemService(ClipboardManager::class.java)
    private val peach=Color.rgb(255,247,238)
    private val ink=Color.rgb(54,39,30)
    private val muted=Color.rgb(112,85,70)
    private val accent=Color.rgb(239,215,194)
    private var alive=true
    private var attached=false
    private var focused=false
    private var captured=false
    private var busy=true
    private var notice=""
    private var items=emptyList<RecallItem>()
    private var filtered=emptyList<RecallItem>()
    private var selected=0
    private var searching=false
    private var menu:RecallItem?=null
    private var confirming=false
    private lateinit var search:EditText
    private lateinit var rows:LinearLayout
    private lateinit var status:TextView
    private lateinit var frame:FrameLayout
    private val settings get()=RecallStore.settings(service)
    private fun dp(v:Int)=(v*service.resources.displayMetrics.density+.5f).toInt()
    private fun round(c:Int,r:Int)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
    private fun label(s:String,size:Float=13f,bold:Boolean=false)=TextView(service).apply{
        text=s;textSize=size;setTextColor(ink);gravity=Gravity.CENTER_VERTICAL
        if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    private fun button(s:String,desc:String,fn:()->Unit)=label(s,13f,true).apply{
        gravity=Gravity.CENTER;contentDescription=desc;setPadding(dp(6),dp(5),dp(6),dp(5))
        setOnClickListener{fn()}
    }
    private val pageSize get()=if(service.resources.displayMetrics.heightPixels/service.resources.displayMetrics.density<420f)4 else 5
    private val letters="QWERT"
    fun show():Boolean {
        if(wm==null || clipboard==null)return false
        frame=object:FrameLayout(service){
            override fun onWindowFocusChanged(has:Boolean){
                super.onWindowFocusChanged(has)
                if(!alive)return
                if(has){focused=true;capture()} else if(focused)post{if(alive && !hasWindowFocus())dismiss(false)}
            }
            override fun onDetachedFromWindow(){super.onDetachedFromWindow();if(alive)post{dismiss(false)}}
            override fun dispatchKeyEvent(e:KeyEvent):Boolean {
                if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0 && key(e))return true
                return super.dispatchKeyEvent(e)
            }
        }.apply {isFocusableInTouchMode=true;setBackgroundColor(0x18000000);setOnClickListener{dismiss(false)}}
        val panel=LinearLayout(service).apply{
            orientation=LinearLayout.VERTICAL;background=round(peach,14);elevation=dp(8).toFloat()
            setPadding(dp(10),dp(8),dp(10),dp(8));isClickable=true
        }
        val title=LinearLayout(service).apply{gravity=Gravity.CENTER_VERTICAL}
        title.addView(label("Recall",16f,true),LinearLayout.LayoutParams(0,dp(28),1f))
        title.addView(button("×","Close Recall"){dismiss(false)},LinearLayout.LayoutParams(dp(30),dp(28)))
        panel.addView(title)
        search=EditText(service).apply {
            setSingleLine(true);hint="Search clipboard…";textSize=14f;setTextColor(ink);setHintTextColor(muted)
            setPadding(dp(9),0,dp(9),0);background=round(Color.rgb(246,232,219),7)
            showSoftInputOnFocus=false;contentDescription="Search Recall history"
            isFocusable=false;setOnClickListener { enterSearch() }
        }
        panel.addView(search,LinearLayout.LayoutParams(-1,dp(34)))
        rows=LinearLayout(service).apply{orientation=LinearLayout.VERTICAL}
        val scroll=ScrollView(service).apply {addView(rows);isVerticalScrollBarEnabled=true}
        panel.addView(scroll,LinearLayout.LayoutParams(-1,-2,1f))
        status=label("Opening Recall…",11f).apply{setTextColor(muted);setPadding(dp(4),dp(3),0,0)}
        panel.addView(status)
        frame.addView(panel,FrameLayout.LayoutParams(minOf(dp(380),(service.resources.displayMetrics.widthPixels*.93f).toInt()),-2,Gravity.CENTER))
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){selected=0;menu=null;confirming=false;render()}
            override fun afterTextChanged(s:Editable?){}
        })
        render()
        val lp=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or (if(settings.getBoolean(RecallMedia.SECURE,true))WindowManager.LayoutParams.FLAG_SECURE else 0),
            PixelFormat.TRANSLUCENT).apply{
            this.title="TypeFocus Recall";gravity=Gravity.CENTER
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        return try{
            wm.addView(frame,lp);attached=true;frame.requestFocus()
            frame.postDelayed({if(alive && !focused){BlackBox.add("Recall overlay focus unavailable");dismiss(false);toast("Recall could not gain focus")}},900)
            true
        }catch(_:RuntimeException){alive=false;false}
    }
    private fun capture(){
        if(captured || !alive)return
        captured=true
        // A focused accessibility window may receive clipboard access; Android/OEM can still deny it.
        val clip=if(settings.getBoolean("capture",true))runCatching{clipboard?.primaryClip}.getOrNull() else null
        BlackBox.add("Recall focus=true clipboard available="+(clip!=null))
        notice=if(clip==null && settings.getBoolean("capture",true))"No readable current clip • saved history below" else ""
        RecallActivity.io.execute{
            if(clip!=null)runCatching{RecallStore.capture(service,clip)}
            val current=runCatching{RecallStore.items(service)}.getOrDefault(emptyList())
            frame.post{if(alive){busy=false;items=current;render()}}
            if(settings.getBoolean("screenshots",false)){
                val note=runCatching{RecallMedia.importScreenshots(service)}.getOrDefault("Screenshot import unavailable")
                val next=RecallStore.items(service)
                frame.post{if(alive){
                    val chosen=filtered.getOrNull(selected)?.id
                    items=next
                    if(note.isNotEmpty())notice=note
                    render(chosen)
                }}
            }
        }
    }
    private fun reload(){
        RecallActivity.io.execute{
            val next=runCatching{RecallStore.items(service)}.getOrDefault(emptyList())
            frame.post{if(alive){items=next;render()}}
        }
    }
    private fun render(keep:String?=null){
        if(!alive || !::rows.isInitialized)return
        rows.removeAllViews()
        filtered=RecallPolicy.order(items).filter{RecallPolicy.matches(it,search.text.toString())}
        if(keep!=null)filtered.indexOfFirst { it.id==keep }.takeIf { it>=0 }?.let { selected=it }
        selected=selected.coerceIn(0,(filtered.size-1).coerceAtLeast(0))
        val offset=selected/pageSize*pageSize
        val page=filtered.drop(offset).take(pageSize)
        val m=menu
        if(m!=null){
            rows.addView(label(if(confirming)"Delete this item?" else m.label,12f,true).apply{maxLines=2})
            val actions=LinearLayout(service).apply{gravity=Gravity.CENTER;orientation=LinearLayout.HORIZONTAL}
            fun action(s:String,fn:()->Unit){actions.addView(button(s,s,fn),LinearLayout.LayoutParams(0,dp(38),1f))}
            if(confirming){
                action("Cancel"){menu=null;confirming=false;render()}
                action("Delete"){menu=null;confirming=false;RecallActivity.io.execute{RecallStore.delete(service,m.id);reload()};render()}
            }else{
                action(if(m.pinned)"Unpin" else "Pin"){menu=null;RecallActivity.io.execute{RecallStore.pin(service,m.id);reload()};render()}
                action("Copy"){choose(m,false)}
                if(m.image)action("Share"){share(m)}
                action("Delete"){confirming=true;render()}
            }
            rows.addView(actions);status.text="Back · Return to history";return
        }
        if(page.isEmpty())rows.addView(label(if(busy)"Loading…" else if(search.text.isNotEmpty())"No matches" else "No saved items yet",13f).apply{setPadding(dp(5),dp(10),0,dp(10))})
        page.forEachIndexed { index,item ->
            val line=LinearLayout(service).apply{
                gravity=Gravity.CENTER_VERTICAL;background=round(if(offset+index==selected)accent else peach,7)
                setPadding(dp(3),dp(2),dp(3),dp(2));setOnClickListener{choose(item,true)}
                setOnLongClickListener{menu=item;render();true}
            }
            if(item.image){
                val thumb=ImageView(service).apply{scaleType=ImageView.ScaleType.CENTER_CROP;background=round(accent,5);contentDescription="Image"}
                line.addView(thumb,LinearLayout.LayoutParams(dp(36),dp(36)).apply{marginEnd=dp(5)})
                RecallStore.file(service,item.id)?.absolutePath?.let{path->thumbnails.execute{
                    val bitmap=runCatching{
                        val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeFile(path,opt)
                        var sample=1;while(maxOf(opt.outWidth,opt.outHeight)/sample>128 && sample<4096)sample*=2
                        BitmapFactory.decodeFile(path,BitmapFactory.Options().apply{inSampleSize=sample})
                    }.getOrNull()
                    frame.post{if(alive && thumb.isAttachedToWindow)thumb.setImageBitmap(bitmap)}
                }}
            }else line.addView(label(if(item.pinned)"★" else "≡",13f).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(dp(21),dp(30)))
            line.addView(label((if(item.image && item.pinned)"★ " else "")+item.label,13f,offset+index==selected).apply{
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
            },LinearLayout.LayoutParams(0,dp(40),1f))
            line.addView(label(letters[index].toString(),11f,true),LinearLayout.LayoutParams(dp(16),dp(30)))
            line.addView(button("⋮","Item options"){menu=item;render()},LinearLayout.LayoutParams(dp(26),dp(32)))
            rows.addView(line)
        }
        if(filtered.size>pageSize){
            val nav=LinearLayout(service).apply{gravity=Gravity.CENTER}
            nav.addView(button("‹","Previous page"){selected=(offset-pageSize).coerceAtLeast(0);render()})
            nav.addView(label("${offset/pageSize+1} / ${(filtered.size+pageSize-1)/pageSize}",10f))
            nav.addView(button("›","Next page"){selected=(offset+pageSize).coerceAtMost(filtered.lastIndex);render()})
            rows.addView(nav)
        }
        status.text=if(notice.isNotBlank())notice else if(searching)"Search · Back to navigation" else "I/K items · J/L pages · Alt+Space search"
    }
    private fun enterSearch(){
        if(!alive)return
        searching=true;search.isFocusableInTouchMode=true;search.requestFocus();render()
    }
    private fun leaveSearch(){
        searching=false;search.clearFocus();search.isFocusable=false;frame.requestFocus();render()
    }
    fun key(e:KeyEvent):Boolean {
        if(!alive || e.action!=KeyEvent.ACTION_DOWN || e.repeatCount!=0)return false
        if(!focused && e.keyCode !in setOf(KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_ESCAPE))return !KeyEvent.isModifierKey(e.keyCode)
        val fn=e.device?.let{!it.isExternal && it.name=="TitanKey"}==true &&
            (e.hasModifiers(KeyEvent.META_CTRL_ON) || e.isFunctionPressed)
        if(e.keyCode in setOf(KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_ESCAPE)){
            if(menu!=null){menu=null;confirming=false;render()}else if(searching)leaveSearch() else dismiss(false)
            return true
        }
        if(fn && e.keyCode==KeyEvent.KEYCODE_SPACE){dismiss(false);return true}
        if(menu!=null)return !KeyEvent.isModifierKey(e.keyCode)
        if(e.keyCode==KeyEvent.KEYCODE_SPACE && e.hasModifiers(KeyEvent.META_ALT_ON)){enterSearch();return true}
        if(fn){
            val item=filtered.getOrNull(selected)
            if(e.keyCode==KeyEvent.KEYCODE_P){item?.let{RecallActivity.io.execute{RecallStore.pin(service,it.id);reload()}};return true}
            if(e.keyCode==KeyEvent.KEYCODE_D){item?.let{menu=it;confirming=true;render()};return true}
            if(e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z){
                val i=RecallPolicy.rowIndex('A'+e.keyCode-KeyEvent.KEYCODE_A,fn,pageSize) ?: -1
                if(i in 0 until pageSize){filtered.getOrNull(selected/pageSize*pageSize+i)?.let{choose(it,true)};return true}
            }
        }
        if(e.hasNoModifiers()){
            if(!searching && e.keyCode in setOf(KeyEvent.KEYCODE_I,KeyEvent.KEYCODE_K,KeyEvent.KEYCODE_J,KeyEvent.KEYCODE_L)){
                selected=RecallPolicy.move(selected,when(e.keyCode){
                    KeyEvent.KEYCODE_I->-1;KeyEvent.KEYCODE_K->1
                    KeyEvent.KEYCODE_J->-pageSize;else->pageSize
                },filtered.size);render();return true
            }
            if(e.keyCode in setOf(KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)){filtered.getOrNull(selected)?.let{choose(it,true)};return true}
            if(e.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN)){
                selected=RecallPolicy.move(selected,if(e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1,filtered.size);render();return true
            }
        }
        return false
    }
    private fun choose(item:RecallItem,paste:Boolean){
        if(!alive || !frame.hasWindowFocus())return
        val clip=RecallStore.clip(service,item)?:return toast("Item no longer available")
        val ok=runCatching{
            val cb=clipboard?:error("Clipboard unavailable")
            cb.setPrimaryClip(clip)
            // Some devices silently reject background clipboard writes.
            val read=cb.primaryClip
            read!=null && read.itemCount==1 && if(item.image)read.getItemAt(0).uri==RecallStore.uri(service,item.id)
                else read.getItemAt(0).text?.toString()==item.text
        }.getOrDefault(false)
        BlackBox.add("Recall restore verified="+ok+" image="+item.image)
        if(!ok){toast("Android did not let Recall verify the clipboard");return}
        dismiss(paste)
        if(!paste)toast("Copied")
    }
    private fun share(item:RecallItem){
        if(!item.image || RecallStore.file(service,item.id)==null)return
        val u=RecallStore.uri(service,item.id)
        val intent=Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM,u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newUri(service.contentResolver,"Recall",u)}
        dismiss(false)
        runCatching{service.startActivity(Intent.createChooser(intent,"Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
            .onFailure{toast("No app can share this image")}
    }
    fun dismiss(paste:Boolean=false,notify:Boolean=true){
        if(!alive)return
        alive=false
        if(attached){attached=false;runCatching{wm?.removeViewImmediate(frame)}}
        if(notify)closed(paste)
    }
    private fun toast(s:String){Toast.makeText(service,s,Toast.LENGTH_SHORT).show()}
}
