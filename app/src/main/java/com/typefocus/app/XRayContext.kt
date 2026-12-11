package com.typefocus.app

import kotlin.math.abs

/** Structural context only; no package allowlist, screen text or application-specific IDs. */
internal object XRayContext {
    data class Part(val index:Int,val id:String,val clazz:String,val collection:Boolean,val box:XRayBox) {
        val tokens=words(id)
    }
    data class Item(val index:Int,val path:List<Part>,val editable:Boolean,val functional:Boolean)
    private val camel=Regex("([a-z0-9])([A-Z])")
    private val separator=Regex("[^a-z0-9]+")
    private fun words(id:String):Set<String> = id.substringAfterLast('/')
        .replace(camel,"$1 $2").lowercase(java.util.Locale.ROOT).split(separator).filter { it.isNotEmpty() }.toSet()
    private fun Part.has(vararg values:String)=values.any { it in tokens }
    private fun Part.row()=has("row","item","entry","cell","tile","card")
    private fun Part.comment()=has("comment","comments")
    private fun Part.picker()=has("sticker","stickers","emoji","emojis","gif","gifs")
    private fun Part.conversation()=has("conversation","conversations","chat","chats","thread","threads","inbox")
    private fun Part.media()=has("media","photo","photos","video","videos","image","images","thumbnail","thumb","reel","reels")
    private fun Part.avatar()=has("avatar","profile","portrait","photo") || clazz.endsWith("ImageView")
    private fun Part.isContentItem()=row() || has("thumbnail","thumb","result","preview","message","bubble")
    private fun Part.isContentScope()=collection || has("list","grid","picker","panel","section","collection","results")
    private val commands=setOf("back","home","search","menu","more","send","attach","attachment","camera","like","unlike",
        "comment","comments","share","repost","save","bookmark","play","pause","mute","unmute","close","cancel","done",
        "next","previous","settings","compose","reply","navigation","tab","tabs","overflow","filter","sort","refresh","add")
    private val commandLabels=setOf("back","home","search","more","more options","send","send message","attach","attachment",
        "camera","like","unlike","comment","comments","share","repost","save","bookmark","play","pause","mute","unmute",
        "close","cancel","done","next","previous","settings","new message","reply","add","filter","sort","refresh")
    fun functional(id:String,description:String,clazz:String,editable:Boolean):Boolean {
        if(editable) return true
        val tokens=words(id)
        if(tokens.any { it in setOf("row","item","cell","tile","thumbnail","thumb","avatar","message","bubble") } &&
            tokens.none { it in setOf("button","btn","action","tab","icon") }) return false
        val normalized=description.trim().lowercase(java.util.Locale.ROOT)
        if(normalized in commandLabels) return true
        if(tokens.any { it in commands } && (tokens.size==1 ||
                tokens.any { it in setOf("button","btn","action","icon","tab","nav","control","toggle","menu") })) return true
        return clazz.endsWith("Button") || clazz.endsWith("Switch") ||
            clazz.endsWith("CheckBox") || clazz.endsWith("RadioButton") || clazz.endsWith("Tab")
    }
    private data class Branch(val scope:Part,val part:Part,val items:List<Item>)
    private fun similar(a:XRayBox,b:XRayBox):Boolean {
        if(a.width<=0 || a.height<=0 || b.width<=0 || b.height<=0) return false
        return minOf(a.width,b.width)>=maxOf(a.width,b.width)*0.60f &&
            minOf(a.height,b.height)>=maxOf(a.height,b.height)*0.60f
    }
    private fun groups(items:List<Item>):Map<Int,List<Branch>> {
        val map=linkedMapOf<Int,MutableMap<Int,MutableList<Item>>>()
        val parts=hashMapOf<Int,Part>()
        for(item in items) {
            item.path.forEach { parts[it.index]=it }
            for(i in 0 until item.path.lastIndex) {
                val scope=item.path[i]
                if(!scope.collection && !(scope.isContentScope() && (scope.comment() || scope.picker() || scope.conversation() || scope.media()))) continue
                val branch=item.path[i+1]
                map.getOrPut(scope.index){linkedMapOf()}.getOrPut(branch.index){arrayListOf()}.add(item)
            }
        }
        return map.mapValues { (scope,branches) ->
            branches.map { (branch,members) -> Branch(parts.getValue(scope),parts.getValue(branch),members) }
        }
    }
    /** Returns omitted candidate indices and reasons. All decisions are reversible in Extended. */
    fun hidden(items:List<Item>,density:Float):Map<Int,String> {
        if(density<=0f) return emptyMap()
        val result=linkedMapOf<Int,String>()
        fun hide(item:Item,why:String) { if(!item.editable) result.putIfAbsent(item.index,why) }
        for(item in items) {
            val path=item.path
            // Explicit semantic row/tile markers, not just the name of the containing screen.
            if(path.any { it.comment() && it.isContentItem() && !it.has("button","btn","action","send","input","composer") })
                hide(item,"comment item")
            if(path.any { it.picker() && it.isContentItem() && !it.has("button","btn","action","tab","category","pack","search") })
                hide(item,"picker item")
            // Generic message bubbles remain content, but chat/conversation list rows stay accessible.
            val messageItem=path.any { it.has("message","messages","bubble") && it.row() &&
                !it.conversation() && !it.has("input","composer","button","btn","action") }
            val messageScope=path.any { it.has("message","messages") && it.isContentScope() && !it.conversation() }
            if(messageItem && (messageScope || path.any { it.has("bubble") && it.row() }))
                hide(item,"message content")
            if(path.last().has("bubble") && !item.functional)hide(item,"message bubble")
            if(path.last().has("quoted") && path.last().has("message") && !item.functional)hide(item,"quoted message")
        }
        for((_,branches) in groups(items)) {
            if(branches.size<2) continue
            val mediaBranches=branches.filter { b ->
                b.part.media() || b.items.any { m ->
                    val leaf=m.path.last()
                    !m.functional && (leaf.media() || leaf.clazz.endsWith("ImageView")) &&
                        leaf.box.width/density>=48f && leaf.box.height/density>=40f
                }
            }.map { it.part.index }.toSet()
            for(branch in branches) {
                val scopePath=branch.items.first().path.takeWhile { it.index!=branch.part.index }
                val matching=branches.filter { similar(it.part.box,branch.part.box) }
                if(matching.size<2) continue
                val commentContext=scopePath.any { it.comment() && it.isContentScope() }
                val pickerContext=scopePath.any { it.picker() && it.isContentScope() }
                val conversationContext=scopePath.any { it.conversation() && it.isContentScope() } ||
                    branch.part.conversation() && branch.part.row()
                val wide=branch.part.box.width>=branch.scope.box.width*0.62f
                val tile=branch.part.box.width/density>=48f && branch.part.box.height/density>=40f &&
                    branch.part.box.width<branch.scope.box.width*0.8f
                val vertical=matching.any { abs(it.part.box.cy-branch.part.box.cy)>12f*density }
                val horizontal=matching.any { abs(it.part.box.cx-branch.part.box.cx)>12f*density }
                val itemEvidence=branch.part.row() || branch.part.isContentItem() ||
                    branch.items.any { it.path.last().isContentItem() }
                val tileMedia=matching.count { it.part.index in mediaBranches }
                val controlBand=branch.part.has("category","categories","tab","tabs","pack","packs","search","toolbar","header","filter","navigation","composer","input") ||
                    branch.items.all { it.functional }
                val contentEvidence=branch.items.any { !it.functional && !it.editable } ||
                    branch.part.row() && (branch.part.comment() || branch.part.picker())
                when {
                    commentContext && vertical && wide && !controlBand && contentEvidence && (itemEvidence || matching.size>=3) ->
                        branch.items.forEach { hide(it,"repeated comment row") }
                    pickerContext && tile && !controlBand && contentEvidence && (itemEvidence || matching.size>=4 && horizontal && vertical) ->
                        branch.items.forEach { hide(it,"repeated picker tile") }
                    conversationContext && wide && vertical -> {
                        // Keep one actual broad click target per conversation. If the row
                        // itself has no action, keep its children rather than invent a click.
                        val row=branch.items.filter { !it.editable && it.path.last().box.width>=branch.part.box.width*0.75f }
                            .minByOrNull { it.path.size }
                        if(row!=null) branch.items.filter { it.index!=row.index &&
                            it.path.last().avatar() && !it.functional }.forEach { hide(it,"conversation secondary image") }
                    }
                    tile && horizontal && vertical && !controlBand && matching.size>=4 && tileMedia>=4 &&
                        branch.part.index in mediaBranches ->
                        branch.items.forEach { hide(it,"repeated media grid") }
                }
            }
        }
        return result
    }
}
