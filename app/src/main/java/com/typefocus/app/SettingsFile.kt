package com.typefocus.app
import android.content.SharedPreferences
import org.json.*

internal object SettingsFile {
    private val flags=setOf(Resolution.KEY,Unbound.ONLY,Unbound.AUTO,FocusService.CONSUME,FocusService.OPENERS,FocusService.SMART_SEND,FocusService.XRAY_ENABLED,
        PersonalSettings.ENABLED,"scroll_typing","scroll_back","scroll_on","scroll_media_only","scroll_help","scroll_compact","scroll_buzz","clear_modifiers","story_tap","tf_feedback","tf_clean","alt_isolation","isolate_ob","reels_tap","shade_reply","motion")
    private val ints=setOf(ShortcutConfig.KEY,ShortcutConfig.MODS,ShortcutConfig.SEND_KEY,ShortcutConfig.SEND_MODS)
    private val strings=setOf("hold_limit","long_ms",ShortcutConfig.THEME,ShortcutConfig.HAPTIC,FocusService.XRAY_THEME,BlackBox.MARK,"manual_idle_seconds","scroll_delay","scroll_start","scroll_display","scroll_gap","badge_size")
    private fun kind(k:String)=when {
        k in flags || k.startsWith(PersonalSettings.PREFIX) && (k.endsWith("_on") || k.endsWith("_pinned"))->1
        k in ints || k.startsWith("scroll_key_")->2
        k.startsWith(Unbound.WORLD) || k.startsWith("chain/") || k in strings || k.startsWith(PersonalSettings.PREFIX) && (k.endsWith("_key") || k.endsWith("_package") || k.endsWith("_moved")) ||
            k.startsWith("learned/") || k.startsWith("scope/") || k.startsWith("visibility/") ->3
        k==Unbound.IN || k==KeyDictionary.ENABLE || k==ShortcutConfig.EXCLUDED ->4
        else ->0
    }
    fun export(p:SharedPreferences,pw:String):ByteArray {
        val obj=JSONObject()
        for((k,v) in p.all) if(kind(k)>0)obj.put(k,if(v is Set<*>)JSONArray(v.toList()) else v)
        val raw=JSONObject().put("version",1).put("settings",obj).toString().toByteArray()
        return if(pw.isEmpty())"TF01".toByteArray()+raw else "TFP1".toByteArray()+BackupCipher.crypt(raw,pw,true)
    }
    fun read(b:ByteArray,pw:String):JSONObject {
        require(b.size in 6..1048576)
        val body=b.copyOfRange(4,b.size)
        val json=JSONObject(String(when(String(b,0,4)) {
            "TF01"->body
            "TFP1"->BackupCipher.crypt(body,pw,false)
            else->error("Unknown file")
        },Charsets.UTF_8))
        require(json.getInt("version")==1)
        val data=json.getJSONObject("settings")
        require(data.length() in 1..5000)
        for(k in data.keys()) {
            val v=data.get(k)
            when {
                k.startsWith(Unbound.WORLD)->require(k.matches(Regex("world/[A-Z]")) && v is String && v.startsWith("pt,") && Unbound.validSaved(v))
                k.startsWith("chain/")->require(k.matches(Regex("chain/[a-zA-Z0-9_.]+/[A-Z]")) && v is String && Unbound.validSteps(v))
                k=="long_ms"->require(v in setOf<Any>("450","650","900","1200"))
                k=="hold_limit"->require(v in setOf<Any>("5","15","30","60"))
                k.startsWith("learned/")->require(k.matches(Regex("learned/[a-zA-Z0-9_.]+/[A-Z]")))
                k.startsWith("scope/")->require(k.matches(Regex("scope/[a-zA-Z0-9_.]+/[a-f0-9]{64}/[A-Z]")))
                k.startsWith("visibility/")->require(k.matches(Regex("visibility/[a-zA-Z0-9_.]+/[a-f0-9]{64}")) && v in setOf<Any>("E","X","H"))
                k.startsWith("scroll_key_")->require(ScrollKeys.keys.any { k=="scroll_key_"+it.code })
                k=="scroll_display"->require(v in setOf<Any>("minimal","invisible","guided"))
                k=="scroll_start"->require(v in setOf<Any>("both","double","hold"))
                k=="scroll_gap"->require(v in setOf<Any>("200","250","300","350","400","450","500"))
                k=="badge_size"->require(v in setOf<Any>("16","18","20"))
                k=="scroll_delay"->require(v in setOf<Any>("1000","1500","2000","2500","3000"))
                k.startsWith(PersonalSettings.PREFIX) && k.endsWith("_key")->require(v is String && v.singleOrNull()?.let { it in 'A'..'Z' }==true)
            }
            require(k.length<512 && when(kind(k)) {
                1->v is Boolean
                2->v is Int && v>=0 && (if(k.startsWith("scroll_key_"))v in ScrollKeys.actions.indices else true)
                3->v is String && v.length<=512 && (!k.startsWith("learned/") && !k.startsWith("scope/") ||
                    Unbound.validSaved(v))
                4->v is JSONArray && (0 until v.length()).all { v.get(it) is String }
                else->false
            })
        }
        for((a,b) in listOf(ShortcutConfig.KEY to ShortcutConfig.MODS,ShortcutConfig.SEND_KEY to ShortcutConfig.SEND_MODS)) {
            require(data.has(a)==data.has(b))
            if(data.has(a))require(ShortcutConfig.valid(ShortcutConfig.Chord(data.getInt(a),data.getInt(b))))
        }
        return data
    }
    fun apply(p:SharedPreferences,data:JSONObject,replace:Boolean) {
        val edit=p.edit()
        if(replace)p.all.keys.filter { kind(it)>0 }.forEach { edit.remove(it) }
        for(k in data.keys()) {
            if(!replace && p.contains(k) && kind(k)!=4)continue
            when(kind(k)) {
                1->edit.putBoolean(k,data.getBoolean(k))
                2->edit.putInt(k,data.getInt(k))
                3->edit.putString(k,data.getString(k))
                4->{
                    val a=data.getJSONArray(k)
                    val existing=if(replace)emptySet() else p.getStringSet(k,emptySet()).orEmpty()
                    edit.putStringSet(k,existing+(0 until a.length()).map(a::getString))
                }
            }
        }
        edit.apply()
    }
}
