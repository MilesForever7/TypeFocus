package com.typefocus.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Stores only our generated outcome category, app package, timestamp and elapsed duration. */
internal object FocusActivityStore {
    const val TOTAL = "v04_completed"
    const val SUCCESS = "v04_focused"
    const val ALREADY = "v04_already"
    const val RELEASED = "v05_released"
    const val APPS = "v04_success_apps"
    const val EVENTS = "v04_events"
    const val LIMIT = 150
    fun outcome(result: String): String = result.substringBefore(" | ").take(90)
    fun friendly(reason:String):String = when {
        reason.startsWith("FOCUSED (") -> "Input focused"
        reason=="ALREADY FOCUSED" -> "Already ready to type"
        reason.startsWith("RELEASED (") -> "Input focus released"
        reason.startsWith("RELEASE UNSUPPORTED") -> "App does not expose focus release"
        reason.startsWith("RELEASE NOT VERIFIED") -> "Focus release not verified"
        reason.contains("AMBIGUOUS") -> "Several possible inputs"
        reason.startsWith("SKIPPED") -> "Protected input skipped"
        reason.startsWith("NO EDITABLE") || reason.startsWith("NO REAL") -> "No input detected"
        reason.startsWith("INCOMPLETE") -> "Screen not fully available"
        reason.startsWith("CANCELLED") || reason.contains("CHANGED") -> "Screen changed"
        else -> "Focus not verified"
    }
    fun record(p: SharedPreferences, pkg: String, result: String, elapsed: Long) {
        val reason = outcome(result)
        val success = reason.startsWith("FOCUSED (")
        val already = reason == "ALREADY FOCUSED"
        val released = reason.startsWith("RELEASED (")
        val safePkg = pkg.takeIf { it.matches(Regex("[A-Za-z0-9_.]{1,200}")) }.orEmpty().ifBlank { "unknown" }
        val apps = p.getStringSet(APPS,emptySet()).orEmpty().toMutableSet()
        if(success && safePkg != "unknown" && apps.size < 2000) apps.add(safePkg)
        val old = events(p); val fresh = JSONArray()
        for(i in maxOf(0,old.length()-LIMIT+1) until old.length()) old.optJSONObject(i)?.let { fresh.put(it) }
        fresh.put(JSONObject().put("at",System.currentTimeMillis()).put("app",safePkg)
            .put("outcome",reason).put("ms",elapsed.coerceAtLeast(0)))
        p.edit().putLong(TOTAL,p.getLong(TOTAL,0)+1)
            .putLong(SUCCESS,p.getLong(SUCCESS,0)+(if(success) 1 else 0))
            .putLong(ALREADY,p.getLong(ALREADY,0)+(if(already) 1 else 0))
            .putLong(RELEASED,p.getLong(RELEASED,0)+(if(released) 1 else 0))
            .putStringSet(APPS,apps).putString(EVENTS,fresh.toString()).apply()
    }
    fun events(p: SharedPreferences): JSONArray = try { JSONArray(p.getString(EVENTS,"[]") ?: "[]") } catch(_: Exception) { JSONArray() }
    fun clear(p: SharedPreferences) { p.edit().remove(TOTAL).remove(SUCCESS).remove(ALREADY).remove(RELEASED).remove(APPS).remove(EVENTS).apply() }
    fun time(ms: Long) = SimpleDateFormat("dd MMM HH:mm:ss",Locale.getDefault()).format(Date(ms))
    fun report(p: SharedPreferences): String = buildString {
        appendLine("TypeFocus 0.5.0 - local diagnostics")
        appendLine("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
        appendLine("Shortcut: ${ShortcutConfig.get(p).label}")
        appendLine("Focus enabled: ${p.getBoolean(FocusService.CONSUME,false)}; smart activation: ${p.getBoolean(FocusService.OPENERS,false)}")
        appendLine("Toggle input focus: ${p.getBoolean(FocusService.TOGGLE_FOCUS,true)}")
        appendLine("Excluded apps: ${p.getStringSet(ShortcutConfig.EXCLUDED,emptySet()).orEmpty().size}")
        appendLine("Completed: ${p.getLong(TOTAL,0)}; newly focused: ${p.getLong(SUCCESS,0)}; already focused: ${p.getLong(ALREADY,0)}; released: ${p.getLong(RELEASED,0)}")
        appendLine("Recent completed attempts (up to $LIMIT; may include app package names):")
        val log=events(p)
        for(i in 0 until log.length()) log.optJSONObject(i)?.let {
            appendLine("${time(it.optLong("at"))} | ${it.optString("app")} | ${it.optString("outcome")} | ${it.optLong("ms")} ms")
        }
        appendLine("No message text, raw keystrokes or screenshots included. Reported safe exits and cancellations are counted as unverified; superseded attempts without a report are not counted.")
    }
}
