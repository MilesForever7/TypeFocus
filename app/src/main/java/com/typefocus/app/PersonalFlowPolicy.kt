package com.typefocus.app

/** Only known secondary choices; no inferred arbitrary new clickable content. */
internal object PersonalFlowPolicy {
    fun continuation(action:String,profile:String)=when {
        action in setOf("tabs","saved","history","queue","library","list","archived") && profile!="phonepe" -> "choices"
        action=="new" && profile in setOf("whatsapp","openbubbles") -> "choices"
        action=="inbox" && profile=="reddit" -> "choices"
        else -> action
    }
    const val DISCOVERY_MS=1800L
    // Pre-action identities exclude existing controls, not an entire semantic role.
    fun controlKey(window:Int,id:String,clazz:String,l:Int,t:Int,r:Int,b:Int)=
        window.toString()+":"+id+":"+clazz+":"+l+","+t+","+r+","+b
    fun isNew(key:String,before:Set<String>)=key !in before
    fun isSearchAction(action:String)=action=="search" || action=="new"
    private val attachments=mapOf(
        "document" to setOf("document","documents","file","files","attach document","document option","file option","browse files","browse","select files","select file","add files","choose files","choose file","upload file","upload files","pick file","pick files"),
        "camera" to setOf("camera","photo","take photo","take a photo","camera option","camera tile","pick camera","attach camera","camera button","camera btn","attachment camera","camera layout","take picture","take a picture","open camera"),
        "video" to setOf("video","record video","take video","record a video","video option"),
        "gallery" to setOf("gallery","photos","photo library","choose photo","choose photos","gallery option","attach gallery","choose from photos","photo gallery","camera roll","upload photo","upload photos","photos and videos","choose image","choose images"),
        "audio" to setOf("audio","audio file"),
        "location" to setOf("location"),
        "contact" to setOf("contact","contacts"),
        "poll" to setOf("poll"),
        "event" to setOf("event"),
        "schedule" to setOf("schedule","schedule message"),
        "sticker" to setOf("sticker","stickers"),
        "plugins" to setOf("plugins","plugin","tools","available tools","add tools","browse plugins"))
    private val options=mapOf(
        "settings" to setOf("settings"),
        "search" to setOf("search","search messages"),
        "info" to setOf("contact info","group info","conversation info"),
        "saved" to setOf("starred messages","saved posts","bookmarks"),
        "history" to setOf("history"),
        "help" to setOf("help"),
        "new tab" to setOf("new tab"),
        "linked devices" to setOf("linked devices"))
    fun supports(action:String)=action=="precision" || action=="choices" || action=="attach" || action=="menu" || action=="inbox" || action=="stories"
    fun remappable(action:String?)=action!=null && supports(action)
    fun attachmentTile(id:String):Boolean {
        val leaf=id.substringAfterLast('/')
        return leaf.startsWith("pickfiletype_") && leaf.endsWith("_holder")
    }
    fun conversationScope(id:String,collection:Boolean):Boolean {
        val words=PersonalCatalog.norm(id).split(' ').toSet()
        return words.any { it in setOf("inbox","conversation","conversations","thread","threads","chats","direct","chat") } &&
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
