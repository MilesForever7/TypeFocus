package com.typefocus.app
import java.util.Locale

/** Curated intent library; exact semantic aliases, never screen coordinates. */
internal object PersonalCatalog {
    data class Action(val id:String,val title:String,val key:Char,val recommended:Boolean,
        val labels:Set<String>,val ids:Set<String>,val editor:Boolean=false)
    data class Profile(val id:String,val title:String,val pkg:String?,val bg:String,val fg:String,
        val accent:String,val surface:String,val actions:List<Action>)
    private val camel=Regex("([a-z0-9])([A-Z])")
    private val separators=Regex("[^a-z0-9]+")
    fun norm(s:String)=s.replace(camel,"$1 $2")
        .lowercase(Locale.ROOT).replace(separators," ").trim()
    private fun a(id:String,title:String,key:Char,on:Boolean,labels:String,ids:String="",editor:Boolean=false)=
        Action(id,title,key,on,labels.split('|').filter { it.isNotBlank() }.map { norm(it) }.toSet(),
            ids.split('|').filter { it.isNotBlank() }.map { norm(it) }.toSet(),editor)
    private fun attachments()=a("attach","Attachments",'F',true,
        "attach|attachment|attachments|add attachment|add attachments|attach files|add files|add photos and files|add photos or files|add photo or file|add photos and documents|open attachment menu",
        "attach_button|attachment_button|attachment|button_attach|add_attachment|add_attachment_button|attach_media|composer_attach|input_attach_button",true)
    private fun search()=a("search","Search",'S',true,"search|search chats|search conversations|search messages|search music|search reddit|search posts|search for anything|search transactions",
        "search_button|action_search|search_menu_item|search_tab|search_icon|search|search_bar|search_box|search_field|search_container|search_input")
    private fun newChat()=a("new","New conversation",'N',true,"new chat|new message|start chat|start conversation|new conversation",
        "new_chat|new_chat_button|new_message|new_message_button|compose_button|fab_new_chat")
    private fun menu()=a("menu","More options",'M',false,"more options|overflow menu","menu_button|overflow_button|action_bar_overflow|menuitem_overflow")
    private fun home()=a("home","Home",'H',true,"home|home feed","home_tab|feed_tab|nav_home")
    private fun library()=a("library","Library",'L',false,"library|your library","library_tab|nav_library")
    private fun musicSearch()=search().copy(title="Search music",
        labels=search().labels+setOf("search library","search your library","search downloads","search downloaded music",
            "search in library","search in downloads","search in playlist","search songs","search this playlist",
            "filter songs","filter downloads","find in playlist","find in library","search in your library"),
        ids=search().ids+setOf("library search","downloads search","search library","playlist search","library search button","search downloads button","search in library button","search playlist button"))
    private fun play()=a("play","Play / pause",'P',true,"play|pause|play music|pause music|play playback|pause playback|play pause|play or pause|resume playback|pause song|play song|pause track|resume song|pause music playback|resume music|pause player|resume player|play current song|pause current song|pause audio|resume audio","play_pause|play_pause_button|player_play_pause|play_button|pause_button|play_pause_btn|btn_play_pause|player_play_button")
    private fun now()=a("now","Now playing",'O',true,"now playing|open player|expand player|open now playing|expand mini player|open full player|show player|expand now playing|show now playing|expand music player|open mini player","now_playing|mini_player|mini_player_container|now_playing_button|mini_player_button|mini_player_root|mini_player_bar|expand_player_button|open_player_button")
    private fun queue()=a("queue","Queue",'Q',false,"queue|play queue|up next","queue_button|queue_tab|up_next")
    private fun history()=a("history","History",'Y',false,"history|transaction history|payment history|transactions|view transaction history","history_tab|nav_history|history_button|transaction_history|transaction_history_tab|transactions_tab")
    private fun saved()=a("saved","Saved items",'B',false,"saved|saved posts|bookmarks","saved_tab|saved_posts|bookmarks_button")
    private fun inbox()=a("inbox","Inbox / messages",'D',true,"inbox|messages|direct messages|direct|open messages|open inbox","direct_tab|inbox_tab|messages_tab|nav_inbox|inbox_button")
    private fun info()=a("info","Conversation information",'I',false,"conversation info|chat info|contact info|group info","conversation_info|chat_info|contact_info|group_info")
    private fun chats()=a("inbox","Conversation list",'D',true,"chats|conversation list|conversations|messages|back to chats",
        "chats_tab|tab_chats|conversations_tab|chat_list_button|whatsapp_toolbar_home")
    private fun chatHome()=a("home","Main chats screen",'H',false,"chats|conversation list|conversations","chats_tab|tab_chats|conversations_tab")
    private fun back()=a("back","Back to conversations",'B',false,"back|back to chats|navigate up","whatsapp_toolbar_home|back_button|toolbar_back")
    private fun archived()=a("archived","Archived chats",'U',false,"archived|archived chats|archive","archived_chats|archived_chats_row")
    val profiles=listOf(
        Profile("whatsapp","WhatsApp","com.whatsapp","#F5EFE3","#183E32","#147D56","#E4ECDF",listOf(
            attachments(),search(),newChat(),chats(),
            a("once","View once",'O',true,"view once|set to view once|turn on view once|turn off view once|view once off|view once on","view_once_button|view_once_toggle|view_once|view_once_icon|once_view_button"),
            a("emoji","Emoji / sticker picker",'E',false,"emoji|emoji picker|stickers|open emoji picker","emoji_button|emoji_picker|emoji_btn|emoji_picker_btn",true),info(),menu(),back(),archived(),chatHome())),
        Profile("openbubbles","OpenBubbles",null,"#F5F8FF","#193C73","#2379EF","#E4EDFF",listOf(attachments(),search(),newChat(),chats(),info(),menu(),back(),archived(),chatHome())),
        Profile("instagram","Instagram","com.instagram.android","#FFF4F8","#582342","#C13584","#F8E1ED",listOf(
            a("stories","Choose a story",'T',false,"",""),
            inbox(),a("search","Explore / search",'S',true,"search|explore","search_tab|explore_tab"),home(),
            a("new","Create post",'N',false,"create|new post|create post","action_bar_left_button|create_button|new_post_button"),
            saved(),a("reels","Reels",'R',false,"reels","clips_tab|reels_tab"),
            a("profile","Profile",'I',false,"profile|your profile","profile_tab"),menu())),
        Profile("reddit","Reddit","com.reddit.frontpage","#FFF5EE","#572D20","#D93B0A","#FFE3D3",listOf(
            search(),home(),inbox().copy(labels=inbox().labels+setOf("notifications","open inbox","open notifications"),ids=inbox().ids+setOf("notifications tab","notification tab","navigation inbox")),saved(),a("new","Create post",'N',false,"create post|new post","create_post|create_post_button"),menu())),
        Profile("chrome","Chrome","com.android.chrome","#F3F7FF","#243D64","#2563C6","#E1EBFC",listOf(
            a("search","Address bar",'S',true,"search or type url|search or type web address|address bar","url_bar|search_box_text|omnibox"),
            a("new","New tab",'N',true,"new tab","new_tab_button|new_tab_menu_id"),
            a("tabs","Tab switcher",'T',true,"switch tabs|tab switcher|tabs|show tabs","tab_switcher_button|tab_switcher"),
            a("saved","Bookmarks",'B',false,"bookmarks","bookmarks_menu_id|bookmarks_button"),history(),menu())),
        Profile("chatgpt","ChatGPT","com.openai.chatgpt","#F4F3EF","#252525","#343434","#E7E6E1",listOf(
            newChat().copy(title="New chat"),search().copy(title="Search chats"),attachments(),
            a("list","Conversation list",'L',false,"open sidebar|open navigation menu|chat history|conversation list|show sidebar","sidebar_button|navigation_menu_button"),menu())),
        Profile("lastwave","LastWave",null,"#F4F3EA","#23351A","#70C918","#E1EDC9",listOf(
            musicSearch(),play(),now(),queue(),library())),
        Profile("ytmusic","YouTube Music","com.google.android.apps.youtube.music","#191919","#FFFFFF","#ED3333","#303030",listOf(
            musicSearch(),play(),now(),queue(),library(),home())),
        Profile("phonepe","PhonePe","com.phonepe.app","#F6EFFF","#462471","#6734AA","#E9DDFA",listOf(
            a("scan","Scan QR",'S',true,"scan|scan qr|scan qr code|qr scanner|open scanner|scanner|scan any qr|scan any qr code","scan_qr|qr_scanner|scan_button|scan_qr_code"),
            search().copy(key='F'),home(),history().copy(recommended=true),
            a("profile","Profile",'I',false,"profile|your profile","profile_button|profile_tab"),
            a("help","Help",'M',false,"help|support","help_button|support_button")))
    )
    private val risky=Regex("\\b(call|dial|delete|remove|discard|purchase|buy|pay|transfer|authorize|authorise|confirm payment|send money|otp|passcode|password|pin|verification|video call|voice call)\\b")
    fun riskyControl(id:String,label:String)=risky.containsMatchIn(norm(id.substringAfterLast('/'))) || risky.containsMatchIn(norm(label))
    fun matches(action:Action,id:String,description:String,buttonText:String):Boolean {
        if(riskyControl(id,description) || riskyControl("",buttonText))return false
        return norm(id.substringAfterLast('/')) in action.ids || norm(description) in action.labels || norm(buttonText) in action.labels
    }
    fun unique(indices:Collection<Int>):Int?=indices.distinct().singleOrNull()
    fun conflict(key:Char,active:Collection<Char>,reserved:Collection<Char>)=key !in 'A'..'Z' || key in active || key in reserved
}
