package com.typefocus.app

/** Only known secondary choices; no inferred arbitrary new clickable content. */
internal object PersonalFlowPolicy {
    const val WINDOW_MS=10_000L
    private val attachments=mapOf(
        "document" to setOf("document","documents","file","files","attach document"),
        "camera" to setOf("camera","photo","take photo","take a photo"),
        "video" to setOf("video","record video","take video","record a video"),
        "gallery" to setOf("gallery","photos","photo library","choose photo","choose photos"),
        "audio" to setOf("audio","audio file"),
        "location" to setOf("location"),
        "contact" to setOf("contact","contacts"),
        "poll" to setOf("poll"),
        "event" to setOf("event"),
        "sticker" to setOf("sticker","stickers"))
    private val options=mapOf(
        "settings" to setOf("settings"),
        "search" to setOf("search","search messages"),
        "info" to setOf("contact info","group info","conversation info"),
        "saved" to setOf("starred messages","saved posts","bookmarks"),
        "history" to setOf("history"),
        "help" to setOf("help"),
        "new tab" to setOf("new tab"),
        "linked devices" to setOf("linked devices"))
    fun supports(action:String)=action=="attach" || action=="menu" || action=="inbox"
    fun conversationScope(id:String,collection:Boolean):Boolean {
        val words=PersonalCatalog.norm(id).split(' ').toSet()
        return words.any { it in setOf("inbox","conversation","conversations","thread","threads","chats","direct") } &&
            (collection || words.any { it in setOf("list","recycler","container","rows","inbox","threads","chats") })
    }
    fun conversationRow(id:String):Boolean {
        val words=PersonalCatalog.norm(id).split(' ').toSet()
        return words.any { it in setOf("inbox","conversation","thread","chat","direct") } &&
            words.any { it in setOf("row","item","cell","entry") } &&
            words.none { it in setOf("message","bubble","avatar","photo","button","call") }
    }
    fun role(action:String,id:String,description:String,text:String):String? {
        if(PersonalCatalog.riskyControl(id,description) || PersonalCatalog.riskyControl("",text))return null
        val choices=when(action) {"attach"->attachments;"menu"->options;else->return null}
        val values=setOf(PersonalCatalog.norm(description),PersonalCatalog.norm(text),
            PersonalCatalog.norm(id.substringAfterLast('/')))
        return choices.entries.filter { (_,aliases)->aliases.any { it in values } }.singleOrNull()?.key
    }
    fun newRoles(roles:List<String>,before:Set<String>):Set<String> =
        roles.filter { it !in before }.groupingBy { it }.eachCount().filterValues { it==1 }.keys
    fun protectEditing(letter:Char)=letter in setOf('A','C','X','Z','V')
    fun allowFn(builtIn:Boolean,exactCtrl:Boolean,letter:Char,editingKnown:Boolean,editing:Boolean):Boolean =
        builtIn && exactCtrl && letter in 'A'..'Z' && !protectEditing(letter)
}
