package com.typefocus.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.util.concurrent.Executors

/** Explicit history management, opened from TypeFocus settings. Never launched by Fn + Space. */
class RecallActivity:Activity() {
    companion object {
        internal var visible=false
        internal val io=Executors.newSingleThreadExecutor()
        private val thumbnails=Executors.newSingleThreadExecutor()
    }
    private val peach=Color.rgb(255,247,238)
    private val ink=Color.rgb(54,39,30)
    private val muted=Color.rgb(126,102,85)
    private val accent=Color.rgb(239,215,194)
    private var captured=false
    private val titan=TitanChord()
    private var pendingChoice:Pair<RecallItem,Boolean>?=null
    private var closing=false
    private var selectedPaste=false
    private var alive=true
    private var list=emptyList<RecallItem>()
    private var filtered=emptyList<RecallItem>()
    private var selected=0
    private var page=0
    private lateinit var panel:LinearLayout
    private lateinit var rows:LinearLayout
    private lateinit var search:EditText
    private lateinit var status:TextView
    private lateinit var clipboard:ClipboardManager
    private val settings get()=RecallStore.settings(this)
    private fun dp(n:Int)=(resources.displayMetrics.density*n+.5f).toInt()
    private fun round(color:Int,r:Int)=GradientDrawable().apply { setColor(color);cornerRadius=dp(r).toFloat() }
    private fun text(s:String,size:Float=13f,color:Int=ink,bold:Boolean=false)=TextView(this).apply {
        this.text=s;textSize=size;setTextColor(color);if(bold)setTypeface(typeface,Typeface.BOLD)
        gravity=Gravity.CENTER_VERTICAL
    }
    private fun control(s:String,desc:String,click:()->Unit)=text(s,14f,muted,true).apply {
        gravity=Gravity.CENTER;setPadding(dp(10),dp(4),dp(10),dp(4));contentDescription=desc;isClickable=true;setOnClickListener { click() }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        visible=true
        clipboard=getSystemService(ClipboardManager::class.java)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if(settings.getBoolean(RecallMedia.SECURE,true))window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setDimAmount(.18f)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;background=round(peach,14);setPadding(dp(10),dp(8),dp(10),dp(8)) }
        val top=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
        search=EditText(this).apply {
            setSingleLine(true);hint="Search clipboard…";textSize=14f;setTextColor(ink);setHintTextColor(muted);background=round(Color.rgb(246,232,219),8)
            setPadding(dp(12),dp(6),dp(6),dp(6));showSoftInputOnFocus=false
            contentDescription="Search Recall history"
        }
        top.addView(search,LinearLayout.LayoutParams(0,dp(36),1f))
        top.addView(control("⋯","Recall settings"){ options() },LinearLayout.LayoutParams(dp(38),dp(36)))
        panel.addView(top)
        rows=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val scroll=ScrollView(this).apply { isFillViewport=false;addView(rows);isVerticalScrollBarEnabled=false }
        panel.addView(scroll,LinearLayout.LayoutParams(-1,-2))
        status=text("Opening Recall…",11f,muted)
        status.setPadding(dp(4),dp(6),dp(4),0);panel.addView(status)
        setContentView(panel)
        window.setLayout(minOf(dp(360),(resources.displayMetrics.widthPixels*.87).toInt()),-2)
        window.setGravity(Gravity.CENTER)
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){ page=0;selected=0;render() }
            override fun afterTextChanged(s:Editable?){}
        })
        search.requestFocus()
        reload()
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus && !closing) {
            pendingChoice?.let { (item,paste)->pendingChoice=null;choose(item,paste);return }
        }
        if(hasFocus && !captured && !closing){
            captured=true
            // Only the foreground, user-opened window reads the current clipboard.
            val clip=if(settings.getBoolean("capture",true))runCatching { clipboard.primaryClip }.getOrNull() else null
            io.execute {
                val saved=clip?.let { runCatching { RecallStore.capture(applicationContext,it) }.getOrDefault(false) }?:false
                val values=RecallStore.items(applicationContext)
                runOnUiThread { if(alive && !closing){ list=values;render();if(values.isEmpty())status.text=if(saved)"Saved" else "Nothing saved yet • copy something, then open Recall" } }
                val note=importScreenshots()
                if(settings.getBoolean("screenshots",false)){
                    reload()
                    if(note.isNotEmpty())runOnUiThread { if(alive && !closing)toast(note) }
                }
            }
        }
    }
    private fun reload() {
        io.execute {
            val v=RecallStore.items(applicationContext)
            runOnUiThread { if(alive && !closing){list=v;render()} }
        }
    }
    private val letters get()=if(resources.displayMetrics.heightPixels/resources.displayMetrics.density<420f)"QWER" else "QWERT"
    private fun render() {
        if(!::rows.isInitialized)return
        filtered=RecallPolicy.order(list).filter { RecallPolicy.matches(it,search.text.toString()) }
        val maxPage=(filtered.size-1).coerceAtLeast(0)/letters.length
        page=page.coerceIn(0,maxPage)
        val current=filtered.drop(page*letters.length).take(letters.length)
        selected=selected.coerceIn(0,(current.size-1).coerceAtLeast(0))
        rows.removeAllViews()
        if(current.isEmpty()) {
            rows.addView(text(if(search.text.isNotEmpty())"No matches" else "Your copied items appear here.",13f,muted).apply {
                setPadding(dp(5),dp(12),dp(5),dp(12))
            })
        }
        current.forEachIndexed { index,item->
            val line=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(5),dp(5),dp(4),dp(5))
                background=round(if(index==selected)accent else peach,8)
                isClickable=true;setOnClickListener {choose(item)}
                setOnLongClickListener {itemMenu(item);true}
            }
            if(item.image){
                val thumb=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP;contentDescription="Image thumbnail";background=round(accent,5) }
                line.addView(thumb,LinearLayout.LayoutParams(dp(35),dp(35)).apply{marginEnd=dp(7)})
                val path=RecallStore.file(this,item.id)?.absolutePath
                if(path!=null)thumbnails.execute {
                    if(!alive)return@execute
                    val b=runCatching {
                        val opt=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                        BitmapFactory.decodeFile(path,opt)
                        var sample=1
                        while(maxOf(opt.outWidth,opt.outHeight)/sample>128 && sample<4096)sample*=2
                        BitmapFactory.decodeFile(path,BitmapFactory.Options().apply{inSampleSize=sample})
                    }.getOrNull()
                    runOnUiThread { if(alive && thumb.isAttachedToWindow)thumb.setImageBitmap(b) }
                }
            } else line.addView(text(if(item.pinned)"★" else if(item.text?.startsWith("http")==true)"↗" else "≡",14f,muted).apply {gravity=Gravity.CENTER},
                LinearLayout.LayoutParams(dp(24),dp(32)))
            val label=text((if(item.pinned && item.image)"★ " else "")+item.label,13f,ink,index==selected).apply {
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
            }
            line.addView(label,LinearLayout.LayoutParams(0,dp(38),1f))
            line.addView(text(letters[index].toString(),12f,muted,true).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(dp(23),dp(30)))
            line.addView(control("⋮","Item options"){itemMenu(item)},LinearLayout.LayoutParams(dp(27),dp(34)))
            rows.addView(line)
        }
        if(maxPage>0) {
            val navigation=LinearLayout(this).apply {gravity=Gravity.CENTER}
            navigation.addView(control("‹","Previous items"){if(page>0){page--;selected=0;render()}})
            navigation.addView(text("${page+1} / ${maxPage+1}",11f,muted))
            navigation.addView(control("›","Next items"){if(page<maxPage){page++;selected=0;render()}})
            rows.addView(navigation)
        }
        status.text=if(current.isEmpty())"Only saved items • Back to close" else "Fn + key to recall  ·  Enter  ·  Back"
    }
    private fun itemMenu(item:RecallItem){
        val choices=if(item.image)arrayOf(if(item.pinned)"Unpin" else "Pin","Copy image","Share image","Delete")
            else arrayOf(if(item.pinned)"Unpin" else "Pin","Copy only","Delete")
        AlertDialog.Builder(this).setItems(choices){_,i->
            when(choices[i]){
                "Pin","Unpin"->io.execute { RecallStore.pin(applicationContext,item.id);reload() }
                "Copy image","Copy only"->choose(item,false)
                "Share image"->share(item)
                "Delete"->io.execute { RecallStore.delete(applicationContext,item.id);reload() }
            }
        }.show()
    }
    private fun choose(item:RecallItem,paste:Boolean=true){
        if(closing)return
        if(!hasWindowFocus()){pendingChoice=item to paste;return}
        val clip=RecallStore.clip(this,item)?:run {toast("Item no longer available");reload();return}
        val ok=runCatching { clipboard.setPrimaryClip(clip) }.isSuccess
        if(!ok){toast("Could not restore this item");return}
        // Text: request one verified original-editor paste. Images are copied without
        // promising rich-content paste support in an arbitrary destination.
        selectedPaste=paste && !item.image
        if(item.image)toast("Image copied • paste or use Share")
        else toast("Copied")
        closePanel()
    }
    private fun share(item:RecallItem){
        if(!item.image || RecallStore.file(this,item.id)==null)return
        val u=RecallStore.uri(this,item.id)
        val share=Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM,u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData=ClipData.newUri(contentResolver,"Recall",u) }
        runCatching { startActivity(Intent.createChooser(share,"Share image")) }.onSuccess { closePanel() }.onFailure { toast("No app can share this image") }
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun closePanel(){
        if(closing)return
        closing=true
        finish()
        overridePendingTransition(0,0)
    }
    override fun onBackPressed(){closePanel()}
    override fun onDestroy(){
        alive=false;visible=false
        super.onDestroy()
    }
    override fun dispatchKeyEvent(raw:KeyEvent):Boolean {
        val e=titan.normalize(raw)
        if(e.action!=KeyEvent.ACTION_DOWN || e.repeatCount!=0)return super.dispatchKeyEvent(e)
        if(e.keyCode==KeyEvent.KEYCODE_BACK || e.keyCode==KeyEvent.KEYCODE_ESCAPE){closePanel();return true}
        val fn=e.device?.let { !it.isExternal && it.name=="TitanKey" }==true && (e.hasModifiers(KeyEvent.META_CTRL_ON) || e.isFunctionPressed)
        if(fn && e.keyCode==KeyEvent.KEYCODE_SPACE){closePanel();return true}
        if(fn && e.keyCode==KeyEvent.KEYCODE_P){
            filtered.getOrNull(page*letters.length+selected)?.let { item->io.execute { RecallStore.pin(applicationContext,item.id);reload() } }
            return true
        }
        if(fn && e.keyCode==KeyEvent.KEYCODE_D){
            filtered.getOrNull(page*letters.length+selected)?.let { item->AlertDialog.Builder(this).setMessage("Delete this item?")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->io.execute { RecallStore.delete(applicationContext,item.id);reload() }}.show() }
            return true
        }
        if(fn && e.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z){
            val k='A'+(e.keyCode-KeyEvent.KEYCODE_A)
            val i=letters.indexOf(k)
            if(i>=0){filtered.getOrNull(page*letters.length+i)?.let{choose(it)};return true}
        }
        if(e.keyCode==KeyEvent.KEYCODE_ENTER && e.hasNoModifiers()){filtered.getOrNull(page*letters.length+selected)?.let{choose(it)};return true}
        if(e.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN) && e.hasNoModifiers()){
            val target=(page*letters.length+selected+(if(e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1)).coerceIn(0,(filtered.size-1).coerceAtLeast(0))
            page=target/letters.length;selected=target%letters.length;render();return true
        }
        return super.dispatchKeyEvent(e)
    }
    private fun options(){
        val labels=arrayOf("Remember current clipboard on open","Remember copied images","Import new screenshots on open","Enable Fn + Space","Remember editor selections on Fn + C/X","Protect Recall from screenshots and recording")
        val checked=booleanArrayOf(settings.getBoolean("capture",true),settings.getBoolean("images",true),settings.getBoolean("screenshots",false),getSharedPreferences(FocusService.PREFS,0).getBoolean("recall_enabled",true),settings.getBoolean("keyboard_selection",false),settings.getBoolean(RecallMedia.SECURE,true))
        AlertDialog.Builder(this).setTitle("Recall preferences")
            .setMultiChoiceItems(labels,checked){_,i,on->
                when(i){
                    0->settings.edit().putBoolean("capture",on).apply()
                    1->settings.edit().putBoolean("images",on).apply()
                    2->if(on)enableScreenshots() else settings.edit().putBoolean("screenshots",false).apply()
                    3->getSharedPreferences(FocusService.PREFS,0).edit().putBoolean("recall_enabled",on).apply()
                    5->{
                        settings.edit().putBoolean(RecallMedia.SECURE,on).apply()
                        if(on)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            toast("Clipboard history can appear in screenshots and recordings")
                        }
                    }
                    4->if(on)AlertDialog.Builder(this).setTitle("Remember keyboard selections?")
                        .setMessage("When you explicitly press Fn + C or Fn + X in an ordinary editable field, Recall may save the selected text. Native copy/cut proceeds normally. Recall cannot guarantee that the application accepted the copy. Protected and excluded apps are skipped.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Enable"){_,_->settings.edit().putBoolean("keyboard_selection",true).apply()}.show()
                    else settings.edit().putBoolean("keyboard_selection",false).apply()
                }
            }.setPositiveButton("Done",null).setNeutralButton("History…"){_,_->historyOptions()}.show()
    }
    private fun historyOptions(){
        AlertDialog.Builder(this).setItems(arrayOf("Retention","Maximum recent items","Import image manually","Clear unpinned history","Clear all history","About Recall")){_,i-> when(i){
            0-> {
                val vals=intArrayOf(1,7,30,0)
                AlertDialog.Builder(this).setTitle("Keep unpinned history").setSingleChoiceItems(arrayOf("24 hours","7 days","30 days","Forever"),vals.indexOf(settings.getInt("days",30))){dialog,k->
                    settings.edit().putInt("days",vals[k]).apply();dialog.dismiss();reload()
                }.show()
            }
            1-> {
                val vals=intArrayOf(50,100,250,500)
                AlertDialog.Builder(this).setTitle("Recent items").setSingleChoiceItems(vals.map {it.toString()}.toTypedArray(),vals.indexOf(settings.getInt("limit",100))){dialog,k->
                    settings.edit().putInt("limit",vals[k]).apply();dialog.dismiss();reload()
                }.show()
            }
            2->startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),43)
            3,4->AlertDialog.Builder(this).setMessage(if(i==4)"Delete all Recall history, including pins?" else "Delete unpinned history?")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->io.execute { RecallStore.clear(applicationContext,i==4);reload() }}.show()
            5->AlertDialog.Builder(this).setTitle("Recall").setMessage("Copy now. Remember later.\n\nAndroid restricts clipboard reading to focused windows. Open Recall after copying to try saving the current item, or use Android Share → Save to Recall. Copies made between openings may not all be saved. Optional keyboard-selection capture remembers accessible selected editor text on Fn + C/X without replacing the system keyboard. Screenshots are imported only with permission; history stays on this device. Sensitive clips are skipped where detectable. Image paste depends on the destination. Fn + P pins the highlighted item; Fn + D deletes after confirmation.").setPositiveButton("Done",null).show()
        } }.show()
    }
    private fun enableScreenshots(){
        AlertDialog.Builder(this).setTitle("Import new screenshots?")
            .setMessage("This enables image history and saves new screenshots when you open Recall. Your clipboard stays unchanged. Android may grant access to all or only selected photos. Sensitive screenshots, including an unprotected Recall popup, may also be saved.")
            .setNegativeButton("Cancel",null).setPositiveButton("Enable"){_,_->
                val perm=if(Build.VERSION.SDK_INT>=33)Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
                if(checkSelfPermission(perm)==PackageManager.PERMISSION_GRANTED)activateScreenshots()
                else {
                    val perms=if(Build.VERSION.SDK_INT>=34)arrayOf(perm,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)else arrayOf(perm)
                    requestPermissions(perms,41)
                }
            }.show()
    }
    private fun activateScreenshots(){
        RecallMedia.enable(this)
        toast(if(RecallMedia.access(this)=="all")"New screenshots will appear on open" else "Only selected photos are accessible")
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,results)
        if(requestCode==41) {
            if(results.any {it==PackageManager.PERMISSION_GRANTED})activateScreenshots() else toast("Screenshot access not granted")
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==43 && resultCode==RESULT_OK)data?.data?.let { uri->
            io.execute {
                val ok=RecallStore.image(applicationContext,uri,runCatching { contentResolver.getType(uri) }.getOrNull(),"Imported image")
                runOnUiThread { if(alive){toast(if(ok)"Saved" else "Image not saved");reload()} }
            }
        }
    }
    private fun importScreenshots()=RecallMedia.importScreenshots(applicationContext)

}
/** Explicit, user-confirmed Android share imports; not an ambient background capture route. */
class RecallShareActivity:Activity(){
    companion object { internal var visible=false }
    override fun onDestroy(){visible=false;super.onDestroy()}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        visible=true
        if(intent.action!=Intent.ACTION_SEND || intent.clipData?.let { RecallStore.sensitive(it) }==true){finish();return}
        val mime=intent.type.orEmpty()
        val text=if(mime.startsWith("text/"))intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() else null
        @Suppress("DEPRECATION") val uri=if(mime.startsWith("image/"))intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.getItemAt(0)?.uri else null
        if(text==null && uri==null){finish();return}
        AlertDialog.Builder(this).setTitle("Save to Recall?").setMessage(if(uri!=null)"Keep a private copy of this image." else "Keep this text in your private history.")
            .setNegativeButton("Cancel"){_,_->finish()}.setOnCancelListener{finish()}
            .setPositiveButton("Save"){_,_->RecallActivity.io.execute {
                val ok=if(text!=null)RecallStore.text(applicationContext,text) else RecallStore.image(applicationContext,uri!!,mime)
                runOnUiThread { Toast.makeText(this,if(ok)"Saved to Recall" else "Not saved • sensitive, unsupported or storage limit",Toast.LENGTH_SHORT).show();finish() }
            }}.show()
    }
}
