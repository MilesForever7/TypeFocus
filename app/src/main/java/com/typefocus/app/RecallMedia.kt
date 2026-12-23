package com.typefocus.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore.Images.Media as Images

/** Keep an overlap for late publications and a bounded list of failed rows.
 * Identities are media IDs and seconds only. Never retain paths or file names. */
internal class ScreenshotProgress(val enabledAt:Long,checkpoint:Long,seen:Set<String>,failed:Set<String>){
    var latest=checkpoint
        private set
    private val done=seen.toMutableSet()
    private val pending=failed.mapNotNull { s->s.substringBeforeLast('/').takeIf { ':' in it }?.let { it to (s.substringAfterLast('/').toIntOrNull() ?: 0) } }.toMap().toMutableMap()
    val start get()=maxOf(enabledAt/1000,latest-120)
    fun retries()=pending.keys.mapNotNull { it.substringAfter(':').toLongOrNull() }.take(40)
    fun accept(id:Long,added:Long,taken:Long):Boolean {
        if(added<enabledAt/1000 || taken>0 && taken<enabledAt)return false
        if(added==enabledAt/1000 && taken<=0 && enabledAt%1000!=0L)return false
        val key="$added:$id"
        return key !in done && (added>=start || key in pending)
    }
    fun record(id:Long,added:Long,ok:Boolean) {
        val key="$added:$id"
        latest=maxOf(latest,added)
        val attempts=(pending[key] ?: 0)+1
        if(ok || attempts>=3){
            pending.remove(key);done.add(key)
        }else pending[key]=attempts
    }
    fun seen()=done.filter { (it.substringBefore(':').toLongOrNull() ?:0)>=start }.toSet()
    fun failed()=pending.entries.toList().takeLast(40).map { it.key+"/"+it.value }.toSet()
}

internal object RecallMedia {
    const val SECURE="protect_screen"
    private const val ENABLED="screenshot_enabled_ms"
    private const val DONE="screenshot_seen"
    private const val RETRY="screenshot_retry"
    fun access(context:Context):String {
        fun granted(p:String)=context.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
        return when {
            granted(if(Build.VERSION.SDK_INT>=33)Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE)->"all"
            Build.VERSION.SDK_INT>=34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)->"selected"
            else->"none"
        }
    }
    fun enable(c:Context) {
        val now=System.currentTimeMillis()
        RecallStore.settings(c).edit().putBoolean("screenshots",true).putBoolean("images",true)
            .putLong(ENABLED,now).putLong("screenshots_since",now/1000).remove(DONE).remove(RETRY).apply()
    }
    fun importScreenshots(context:Context):String {
        val p=RecallStore.settings(context)
        if(!p.getBoolean("screenshots",false))return ""
        if(!p.getBoolean("images",true))return "Screenshot import paused • images disabled"
        val access=access(context)
        if(access=="none")return "Screenshots paused • allow Photos in Android settings"
        val checkpoint=p.getLong("screenshots_since",0)
        if(checkpoint<=0)return "Re-enable screenshot import in Recall settings"
        // Old installations stored only the last complete second. Retain that privacy boundary.
        val enabled=p.getLong(ENABLED,(checkpoint+1)*1000)
        val progress=ScreenshotProgress(enabled,checkpoint,p.getStringSet(DONE,null).orEmpty(),p.getStringSet(RETRY,null).orEmpty())
        val resolver=context.contentResolver
        val media=Images.EXTERNAL_CONTENT_URI
        val cols=arrayOf(Images._ID,Images.MIME_TYPE,Images.DATE_ADDED,Images.DATE_TAKEN)
        val retry=progress.retries()
        val ids=if(retry.isEmpty())"" else " OR ${Images._ID} IN ("+retry.joinToString(",")+")"
        val selection="(${Images.DATE_ADDED} >= ?$ids) AND ${Images.IS_PENDING}=0 AND ${Images.IS_TRASHED}=0 AND "+
            "(${Images.RELATIVE_PATH} LIKE ? OR ${Images.RELATIVE_PATH} LIKE ? OR ${Images.DISPLAY_NAME} LIKE ? OR ${Images.DISPLAY_NAME} LIKE ? OR ${Images.DISPLAY_NAME} LIKE ?)"
        val args=arrayOf(progress.start.toString(),"%/Screenshots/%","%/Screen captures/%","Screenshot%","Screen shot%","Screen capture%")
        var saved=0;var failures=0;var more=false
        fun allowed()=p.getBoolean("screenshots",false) && p.getBoolean("images",true) && p.getLong(ENABLED,enabled)==enabled
        try {
            val cursor=resolver.query(media,cols,selection,args,"${Images.DATE_ADDED} ASC, ${Images._ID} ASC")
                ?:return "Screenshots unavailable • try reopening"
            cursor.use {
                while(it.moveToNext() && allowed()){
                    val id=it.getLong(0);val added=it.getLong(2)
                    if(!progress.accept(id,added,it.getLong(3)))continue
                    if(saved+failures>=20){more=true;break}
                    val u=ContentUris.withAppendedId(media,id)
                    val ok=runCatching {
                        val mime=it.getString(1)?.takeIf { m->m.startsWith("image/") && m!="image/*" } ?: resolver.getType(u)
                        RecallStore.image(context,u,mime,"Screenshot")
                    }.getOrDefault(false)
                    progress.record(id,added,ok)
                    if(ok)saved++ else failures++
                }
            }
        }catch(_:Exception){return "Screenshot import unavailable • check Photos access"}
        if(!allowed())return ""
        p.edit().putLong(ENABLED,enabled).putLong("screenshots_since",progress.latest)
            .putStringSet(DONE,progress.seen()).putStringSet(RETRY,progress.failed()).apply()
        return when {
            failures>0->"$failures screenshot(s) unavailable • check access or import manually"
            more->"More screenshots on next open"
            saved>0->"Screenshots saved · $saved"
            access=="selected"->"Screenshots • selected photos only"
            else->""
        }
    }
}
