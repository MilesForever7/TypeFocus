package com.typefocus.app
import android.content.Context
internal object BuildIdentity {
    private var cached:String?=null
    @Suppress("DEPRECATION")
    fun name(c:Context):String=cached ?: (runCatching { c.packageManager.getPackageInfo(c.packageName,0).versionName }
        .getOrNull() ?: "unknown").also { cached=it }
}
