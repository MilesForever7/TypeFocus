package com.typefocus.app

import android.content.SharedPreferences

internal object KeyDictionary {
    const val ROW="QWERTYU"
    const val ENABLE="dictionary_apps"
    fun enabled(p:SharedPreferences,pkg:String)=pkg in p.getStringSet(ENABLE,emptySet()).orEmpty()
    fun base(pkg:String)="learned/$pkg/"
    fun saved(p:SharedPreferences,pkg:String):Map<Char,String> {
        val prefix=base(pkg)
        return p.all.entries.filter { it.key.startsWith(prefix) && it.value is String }
            .associate { it.key.last() to it.value.toString() }
    }
    fun blocked(p:SharedPreferences,pkg:String):Set<Char> {
        val profile=PersonalSettings.profile(p,pkg)
        return PersonalSettings.reserved(p)+profile?.actions.orEmpty().filter {
            PersonalSettings.enabled(p,profile!!,it)
        }.map { PersonalSettings.key(p,profile!!,it) }+p.getString(BlackBox.MARK,"K").orEmpty().toSet()
    }
    // Never shift a row into another row's slot when a key is already claimed.
    fun rowKey(index:Int,blocked:Set<Char>)=ROW.getOrNull(index)?.takeUnless { it in blocked }
    fun token(parts:List<String>):String {
        val data=parts.joinToString("") { it.length.toString()+"/"+it }
        return java.security.MessageDigest.getInstance("SHA-256").digest(data.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
    }
}
