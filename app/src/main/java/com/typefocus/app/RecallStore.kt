package com.typefocus.app

import android.content.ClipData
import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.content.ClipDescription
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Recall only reads the clipboard while its user-opened window has focus.
 * A separate explicit Share import is supported; no ambient key or clipboard logging. */
internal object RecallPolicy {
    const val MAX_TEXT=32000
    const val MAX_IMAGE=12L*1024*1024
    const val MAX_BYTES=64L*1024*1024
    val idPattern=Regex("[a-f0-9-]{36}")
    fun rowIndex(key:Char,physicalFn:Boolean,pageSize:Int):Int? =
        if(physicalFn)"QWERT".indexOf(key).takeIf { it in 0 until pageSize } else null
    fun move(selected:Int,delta:Int,count:Int)= (selected+delta).coerceIn(0,(count-1).coerceAtLeast(0))
    fun privateText(value:String):Boolean {
        val s=value.trim()
        return s.isBlank() || s.length>MAX_TEXT ||
            s.matches(Regex("[0-9]{4,8}")) ||
            Regex("(?i)(?:\\b(?:otp|passcode|password|verification code|security code|recovery phrase|one.time code|cvv|private key)\\b\\s*[:=]?\\s*\\S)|-----BEGIN .*PRIVATE KEY-----").containsMatchIn(s)
    }
    fun selectedText(value:String,start:Int,end:Int):String? {
        val lo=minOf(start,end);val hi=maxOf(start,end)
        if(lo<0 || hi>value.length || hi<=lo || hi-lo>MAX_TEXT || privateText(value))return null
        return value.substring(lo,hi).takeUnless { privateText(it) }
    }
    fun merge(old:List<RecallItem>,entry:RecallItem):RecallItem =
        old.firstOrNull { it.digest==entry.digest && it.mime==entry.mime }?.copy(date=entry.date) ?: entry
    fun order(items:List<RecallItem>)=items.sortedWith(compareByDescending<RecallItem>{it.pinned}.thenByDescending{it.date})
    fun matches(item:RecallItem,query:String)=query.isBlank() || item.label.contains(query,true) || item.text?.contains(query,true)==true
    fun keep(items:List<RecallItem>, now:Long, days:Int, limit:Int):List<RecallItem> {
        val cutoff=if(days==0)Long.MIN_VALUE else now-days*86400000L
        val pinned=items.filter { it.pinned }
        val recent=items.filter { !it.pinned && it.date>=cutoff }.sortedByDescending { it.date }.take(limit.coerceIn(25,500))
        return order(pinned+recent)
    }
}
internal data class RecallItem(val id:String,val label:String,val text:String?,val mime:String,val date:Long,val pinned:Boolean,val size:Long,val digest:String){
    val image get()=mime.startsWith("image/")
}
internal object RecallStore {
    private fun db(c:Context)=c.getSharedPreferences("recall_history_v1",Context.MODE_PRIVATE)
    fun settings(c:Context)=c.getSharedPreferences("recall_settings_v1",Context.MODE_PRIVATE)
    private fun dir(c:Context)=File(c.filesDir,"recall-images").apply { mkdirs() }
    fun file(c:Context,id:String):File?=if(RecallPolicy.idPattern.matches(id))File(dir(c),id).takeIf { it.isFile } else null
    fun uri(c:Context,id:String)=Uri.parse("content://"+c.packageName+".recall/"+id)
    private fun load(c:Context):List<RecallItem> {
        val data=runCatching { JSONArray(db(c).getString("items","[]")) }.getOrElse { JSONArray() }
        return (0 until data.length()).mapNotNull { i->runCatching {
            val o=data.getJSONObject(i)
            RecallItem(o.getString("id"),o.getString("label"),if(o.isNull("text"))null else o.getString("text"),o.getString("mime"),o.getLong("date"),
                o.getBoolean("pinned"),o.getLong("size"),o.getString("digest"))
        }.getOrNull() }.filter { RecallPolicy.idPattern.matches(it.id) && (!it.image || file(c,it.id)!=null) }
    }
    private fun write(c:Context,old:List<RecallItem>,next:List<RecallItem>):Boolean {
        val a=JSONArray()
        for(v in next)a.put(JSONObject().put("id",v.id).put("label",v.label).put("text",v.text?:JSONObject.NULL).put("mime",v.mime)
            .put("date",v.date).put("pinned",v.pinned).put("size",v.size).put("digest",v.digest))
        if(!db(c).edit().putString("items",a.toString()).commit())return false
        val keep=next.map { it.id }.toSet()
        old.filter { it.image && it.id !in keep }.forEach { file(c,it.id)?.delete() }
        return true
    }
    @Synchronized fun items(c:Context):List<RecallItem> {
        val old=load(c)
        val p=settings(c)
        val next=RecallPolicy.keep(old,System.currentTimeMillis(),p.getInt("days",30),p.getInt("limit",100))
        if(next.size!=old.size)write(c,old,next)
        // A crash between copy and commit must not leave indefinite orphan image data.
        val ids=next.map { it.id }.toSet()
        dir(c).listFiles()?.filter { it.name !in ids && it.lastModified()<System.currentTimeMillis()-3600000L }?.forEach { it.delete() }
        return next
    }
    private fun upsert(c:Context,entry:RecallItem):Boolean {
        val old=items(c)
        val duplicate=old.firstOrNull { it.digest==entry.digest && it.mime==entry.mime }
        val fresh=RecallPolicy.merge(old,entry)
        var next=RecallPolicy.keep(old.filter { it.id!=fresh.id }+fresh,System.currentTimeMillis(),settings(c).getInt("days",30),settings(c).getInt("limit",100))
        while(next.sumOf { it.size }>RecallPolicy.MAX_BYTES) {
            val evict=next.filter { !it.pinned && it.id!=fresh.id }.minByOrNull { it.date } ?:return false
            next=next.filter { it.id!=evict.id }
        }
        val ok=write(c,old,next)
        if(duplicate!=null && entry.image)file(c,entry.id)?.delete()
        return ok
    }
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    @Synchronized fun text(c:Context,value:String):Boolean {
        if(RecallPolicy.privateText(value))return false
        val bytes=value.toByteArray(Charsets.UTF_8)
        return upsert(c,RecallItem(UUID.randomUUID().toString(),value.trim().lineSequence().first().take(160),value,"text/plain",System.currentTimeMillis(),false,bytes.size.toLong(),digest(bytes)))
    }
    @Synchronized fun image(c:Context,u:Uri,mime:String?,label:String="Image"):Boolean {
        if(u.scheme!="content" || !settings(c).getBoolean("images",true))return false
        val type=mime?.takeIf { it.startsWith("image/") && it.length<80 } ?:return false
        val id=UUID.randomUUID().toString()
        val out=File(dir(c),id)
        return try {
            val md=MessageDigest.getInstance("SHA-256")
            var size=0L
            val stream=c.contentResolver.openInputStream(u) ?:return false
            stream.use { input->out.outputStream().use { output->
                val buffer=ByteArray(32768)
                while(true) {
                    val n=input.read(buffer);if(n<0)break
                    size+=n;if(size>RecallPolicy.MAX_IMAGE)throw java.io.IOException("Image limit")
                    md.update(buffer,0,n);output.write(buffer,0,n)
                }
            } }
            if(size==0L)throw java.io.IOException("Empty image")
            val opt=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
            android.graphics.BitmapFactory.decodeFile(out.absolutePath,opt)
            if(opt.outWidth<=0 || opt.outHeight<=0 || opt.outWidth.toLong()*opt.outHeight>120000000L)throw java.io.IOException("Invalid image")
            val item=RecallItem(id,label,null,type,System.currentTimeMillis(),false,size,md.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
            upsert(c,item).also { if(!it)out.delete() }
        } catch(_:Exception) { out.delete();false }
    }
    fun sensitive(clip:ClipData):Boolean = clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE",false)==true
    @Synchronized fun capture(c:Context,clip:ClipData):Boolean {
        if(sensitive(clip) || clip.itemCount!=1)return false
        val stamp=clip.description.timestamp
        if(stamp>0 && settings(c).getLong("last_clip_timestamp",0)==stamp)return false
        val item=clip.getItemAt(0)
        val u=item.uri
        val saved=if(u!=null && clip.description.hasMimeType("image/*")) image(c,u,(0 until clip.description.mimeTypeCount).map { clip.description.getMimeType(it) }.firstOrNull { it.startsWith("image/") && it!="image/*" }
                ?:runCatching { c.contentResolver.getType(u) }.getOrNull())
        else item.text?.toString()?.let { text(c,it) } ?: false
        if(saved && stamp>0)settings(c).edit().putLong("last_clip_timestamp",stamp).apply()
        return saved
    }
    fun clip(c:Context,item:RecallItem):ClipData? =
        if(item.image && file(c,item.id)!=null)ClipData("Recall",arrayOf(item.mime),ClipData.Item(uri(c,item.id)))
        else item.text?.let { ClipData.newPlainText("Recall",it) }
    @Synchronized fun pin(c:Context,id:String) {
        val old=items(c)
        write(c,old,old.map { if(it.id==id)it.copy(pinned=!it.pinned) else it })
    }
    @Synchronized fun delete(c:Context,id:String) {
        val old=load(c);write(c,old,old.filter { it.id!=id })
    }
    @Synchronized fun clear(c:Context,all:Boolean=false) {
        val old=load(c);write(c,old,if(all)emptyList() else old.filter { it.pinned })
    }
}
/** Read-only, private provider. Android's clipboard and explicit Shares grant per-URI access. */
class RecallImageProvider:ContentProvider() {
    override fun onCreate()=true
    private fun item(uri:Uri):RecallItem? {
        val c=context?:return null
        if(uri.pathSegments.size!=1 || uri.authority!=c.packageName+".recall")return null
        return RecallStore.items(c).singleOrNull { it.image && it.id==uri.lastPathSegment }
    }
    override fun getType(uri:Uri)=item(uri)?.mime
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if(mode!="r")throw java.io.FileNotFoundException()
        val c=context?:throw java.io.FileNotFoundException()
        val i=item(uri)?:throw java.io.FileNotFoundException()
        val f=RecallStore.file(c,i.id)?:throw java.io.FileNotFoundException()
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor? {
        val i=item(uri)?:return null
        val cols=projection?:arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(cols).apply { addRow(cols.map { when(it) {
            OpenableColumns.DISPLAY_NAME->"Recall."+i.mime.substringAfter('/').replace("jpeg","jpg").substringBefore('+')
            OpenableColumns.SIZE->i.size
            else->null
        } }) }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
}
