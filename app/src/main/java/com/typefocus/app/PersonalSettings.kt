package com.typefocus.app
import android.content.SharedPreferences
import android.view.KeyEvent

internal object PersonalSettings {
    const val ENABLED="personal_enabled_v070"
    const val PREFIX="personal_v070_"
    private fun path(p:PersonalCatalog.Profile,a:PersonalCatalog.Action,kind:String)=PREFIX+p.id+"_"+a.id+"_"+kind
    private fun pkgKey(p:PersonalCatalog.Profile)=PREFIX+p.id+"_package"
    fun packageFor(prefs:SharedPreferences,p:PersonalCatalog.Profile)=prefs.getString(pkgKey(p),p.pkg)
    fun bind(prefs:SharedPreferences,p:PersonalCatalog.Profile,pkg:String):Boolean {
        if(pkg.isBlank() || pkg=="com.typefocus.app" || PersonalCatalog.profiles.any { it.id!=p.id && packageFor(prefs,it)==pkg }) return false
        prefs.edit().putString(pkgKey(p),pkg).apply()
        return true
    }
    fun profile(prefs:SharedPreferences,pkg:String?)=if(pkg==null)null else PersonalCatalog.profiles.singleOrNull { packageFor(prefs,it)==pkg }
    fun enabled(prefs:SharedPreferences,p:PersonalCatalog.Profile,a:PersonalCatalog.Action)=prefs.getBoolean(path(p,a,"on"),a.recommended)
    fun key(prefs:SharedPreferences,p:PersonalCatalog.Profile,a:PersonalCatalog.Action)=prefs.getString(path(p,a,"key"),a.key.toString())?.singleOrNull()?.takeIf { it in 'A'..'Z' } ?: a.key
    fun reserved(prefs:SharedPreferences):Set<Char> = listOf(ShortcutConfig.get(prefs),ShortcutConfig.getSend(prefs))
        .filter { it.mods==KeyEvent.META_CTRL_ON && it.key in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z }
        .map { ('A'.code+it.key-KeyEvent.KEYCODE_A).toChar() }.toSet()+setOf('A','C','X','Z','V')
    fun conflict(prefs:SharedPreferences,p:PersonalCatalog.Profile,a:PersonalCatalog.Action,k:Char)=PersonalCatalog.conflict(k,
        p.actions.filter { it.id!=a.id && enabled(prefs,p,it) }.map { key(prefs,p,it) },reserved(prefs))
    fun set(prefs:SharedPreferences,p:PersonalCatalog.Profile,a:PersonalCatalog.Action,on:Boolean,k:Char):Boolean {
        if(on && conflict(prefs,p,a,k)) return false
        prefs.edit().putBoolean(path(p,a,"on"),on).putString(path(p,a,"key"),k.toString()).apply()
        return true
    }
    fun reset(prefs:SharedPreferences,p:PersonalCatalog.Profile) {
        val edit=prefs.edit()
        p.actions.forEach { edit.remove(path(p,it,"on")).remove(path(p,it,"key")) }
        edit.apply()
    }
    fun migrate(prefs:SharedPreferences) {
        if(!prefs.getBoolean("once_migration",false)) {
            val app=PersonalCatalog.profiles.single { it.id=="whatsapp" }
            val a=app.actions.single { it.id=="once" }
            val edit=prefs.edit()
            if(conflict(prefs,app,a,'O') || prefs.contains(KeyDictionary.base("com.whatsapp")+'O'))
                edit.putBoolean(path(app,a,"on"),false)
            edit.putBoolean("once_migration",true).apply()
        }
        if (!prefs.getBoolean("scan_migrated_076",false)) {
            val p=PersonalCatalog.profiles.single { it.id=="phonepe" }
            val search=p.actions.single { it.id=="search" }
            val scan=p.actions.single { it.id=="scan" }
            val change=prefs.edit()
            if (key(prefs,p,search)=='S') change.putString(path(p,search,"key"),"F")
            if (p.actions.any { it!=search && it!=scan && enabled(prefs,p,it) && key(prefs,p,it)=='S' } || 'S' in reserved(prefs))
                change.putBoolean(path(p,scan,"on"),false)
            if (key(prefs,p,search) in "SF" && conflict(prefs,p,search,'F'))
                change.putBoolean(path(p,search,"on"),false)
            change.putBoolean("scan_migrated_076",true).apply()
        }
        if(prefs.getBoolean("personal_reserved_migrated_v072",false))return
        val reserved=reserved(prefs)
        val edit=prefs.edit()
        for(p in PersonalCatalog.profiles) {
            val used=mutableSetOf<Char>()
            // Preserve explicit, enabled custom assignments before assigning defaults.
            val ordered=p.actions.sortedBy { if(enabled(prefs,p,it) && prefs.contains(path(p,it,"key")) && key(prefs,p,it) !in reserved) 0 else if(enabled(prefs,p,it)) 1 else 2 }
            for(action in ordered) {
                val current=key(prefs,p,action)
                val on=enabled(prefs,p,action)
                if(current !in reserved && (!on || current !in used)) {
                    if(on)used.add(current)
                    continue
                }
                val replacement=(listOf(action.key)+('A'..'Z').toList()).firstOrNull { it !in reserved && it !in used }
                if(replacement==null)edit.putBoolean(path(p,action,"on"),false)
                else {
                    edit.putString(path(p,action,"key"),replacement.toString())
                    if(on)used.add(replacement)
                }
            }
        }
        edit.putBoolean("personal_reserved_migrated_v072",true).apply()
    }
    fun count(prefs:SharedPreferences,p:PersonalCatalog.Profile)=p.actions.count { enabled(prefs,p,it) }
    fun action(prefs:SharedPreferences,p:PersonalCatalog.Profile,event:KeyEvent):PersonalCatalog.Action? {
        if(event.keyCode !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || !event.hasModifiers(KeyEvent.META_CTRL_ON)) return null
        val k=('A'.code+event.keyCode-KeyEvent.KEYCODE_A).toChar()
        if(k in reserved(prefs)) return null
        return p.actions.singleOrNull { enabled(prefs,p,it) && key(prefs,p,it)==k }
    }
}
