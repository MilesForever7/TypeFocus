package com.typefocus.app

import kotlin.math.abs

/** Structural context only; no package allowlist, screen text or application-specific IDs. */
internal object XRayContext {
    data class Part(val index:Int,val id:String,val clazz:String,val collection:Boolean,val box:XRayBox) {
        val tokens=words(id)
    }
    data class Item(val index:Int,val path:List<Part>,val editable:Boolean,val functional:Boolean,val primaryReply:Boolean=false)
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
        "next","previous","settings","compose","reply","navigation","tab","tabs","overflow","filter","sort","refresh","add",
        "forward","download","upload","expand","collapse","edit","rename","undo","redo","copy","paste","select","archive","pin","unpin","mark","shuffle","repeat","skip","plugins","tools","folders","file","files")
    private val commandLabels=setOf("back","home","search","more","more options","send","send message","attach","attachment",
        "camera","like","unlike","comment","comments","share","repost","save","bookmark","play","pause","mute","unmute",
        "close","cancel","done","next","previous","settings","new message","reply","add","filter","sort","refresh",
        "forward","download","upload","expand","collapse","edit","rename","undo","redo","copy","paste","select","select all","archive","pin","unpin","mark as read","mark as unread","shuffle","repeat","next track","previous track","skip","plugins","tools","files","browse files")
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
    /** In-window sheets can leave the entire previous page exposed as clickable.
     * Require both a broad sibling scrim and a bounded, populated foreground branch.
     * Never infer modality from bounds alone (ordinary sidebars are not modal).
     */
    fun modal(items:List<Item>, viewport:XRayBox, density:Float):Int? {
        if(viewport.width<=0 || viewport.height<=0 || density<=0)return null
        val paths=items.flatMap { item->item.path.indices.map { i->item.path.take(i+1) } }.distinctBy { it.last().index }
        val candidates=paths.mapNotNull { path->
            val leaf=path.last()
            val id=leaf.index
            if(items.any { it.index==id && it.editable } || leaf.collection || leaf.box.width<viewport.width*.45f ||
                leaf.box.height<80*density || leaf.box.width*leaf.box.height>viewport.width*viewport.height*.87f)return@mapNotNull null
            val parent=path.dropLast(1).lastOrNull() ?: return@mapNotNull null
            val scrim=items.any { other->
                val path=other.path
                val box=path.last().box
                path.dropLast(1).lastOrNull()?.index==parent.index && other.index!=id &&
                    !other.editable && box.contains(leaf.box) && box.width>=viewport.width*.85f &&
                    box.height>=viewport.height*.75f && items.none { it.path.dropLast(1).any { p->p.index==other.index } }
            }
            if(!scrim)return@mapNotNull null
            val inside=items.filter { other->other.path.dropLast(1).any { it.index==id } && leaf.box.contains(other.path.last().box) }
            val hasCollection=inside.any { it.path.dropLast(1).any { p->p.collection && leaf.box.contains(p.box) } }
            val hasEditor=inside.any { it.editable }
            val simpleMenu=inside.filter { it.functional && !it.editable }.map { it.path.last().box }.sortedBy { it.top }
            val vertical=simpleMenu.size>=2 && simpleMenu.all { it.width>=leaf.box.width*.55f } &&
                simpleMenu.zipWithNext().all { (a,b)->a.bottom<=b.top && abs(a.left-b.left)<=12*density }
            if(inside.size>=2 && (hasCollection || hasEditor || leaf.has("dialog","sheet","panel","popup") || vertical))id else null
        }
        return candidates.singleOrNull() ?: candidates.singleOrNull { id->items.none { item->
            item.path.any { it.index==id } && item.path.any { it.index in candidates && it.index!=id &&
                item.path.indexOfFirst { p->p.index==it.index }>item.path.indexOfFirst { p->p.index==id } }
        } }
    }
    fun primaryReply(id:String,desc:String,text:String):Boolean {
        val tokens=words(id)
        return ("reply" in tokens && tokens.any { it in setOf("button","action","btn","comment") }) ||
            listOf(desc,text).any { v->v.trim().equals("reply",true) || v.trim().startsWith("reply to ",true) }
    }
    data class SurfaceAction(val item:Item,val scrollable:Boolean,val countOnly:Boolean,val named:Boolean,
        val checkable:Boolean=false,val profileKey:String="",val statistic:Boolean=false) {
        val leaf get()=item.path.last()
        val box get()=leaf.box
    }
    private val number="""[\p{Nd}]+(?:[.,'’\s\u00a0\u202f][\p{Nd}]+)*(?:\s?[kmb万亿])?\+?"""
    private val metric="""(?:likes?|comments?|reposts?|shares?|saves?|views?|reactions?|votes?|replies|bookmarks?|followers?|plays?|downloads?)"""
    private val count=Regex("""(?:$number(?:\s+$metric)?|$metric\s*[:·]?\s*$number)""",RegexOption.IGNORE_CASE)
    private val stat=Regex("""(?:(?:view|show|see)(?: all)?\s+)?(?:$number\s+$metric|$metric\s*[:·]?\s*$number)""",RegexOption.IGNORE_CASE)
    private val digits=Regex(number,RegexOption.IGNORE_CASE)
    private val volatileMetric=Regex("""(?i)\b$number(?=\s+$metric\b)|\b$metric\s*[:·]?\s*$number\b""")
    private val time=Regex("""(?i)\b\d+\s*(?:s|m|h|d|seconds?|minutes?|hours?|days?)\s+ago\b""")
    // Only for continuity of a badge. Never authorize dispatch with this relaxed identity.
    fun visualLabel(s:String):Int {
        if(s.length>160 || s.none { it.isDigit() })return s.hashCode()
        return time.replace(volatileMetric.replace(s){m->m.value.replace(digits,"#")},"# ago").hashCode()
    }
    fun countOnly(text:String,desc:String):Boolean {
        val labels=listOf(text.trim(),desc.trim()).filter { it.isNotEmpty() }
        return labels.isNotEmpty() && labels.all { it.length<=64 && (count.matches(it) || stat.matches(it)) }
    }
    fun statistic(text:String,desc:String)=listOf(text,desc).any { it.length<=64 && stat.matches(it.trim()) }
    fun profileKey(text:String,desc:String):String {
        val s=text.ifBlank { desc }.trim().lowercase(java.util.Locale.ROOT)
        if(s.length !in 2..80)return ""
        return s.removePrefix("profile picture of ").removeSuffix("'s profile picture")
            .removeSuffix(" profile picture").removePrefix("@").takeIf { it.matches(Regex("""[\p{L}\p{N}_.]+""")) }.orEmpty()
    }
    private fun SurfaceAction.metricId()=leaf.has("count","counter","stat","stats","badge","total")
    private fun SurfaceAction.primaryIcon()=!metricId() &&
        (leaf.has("icon","action","btn","button") && leaf.tokens.any { it in commands } ||
            leaf.clazz.endsWith("ImageButton") || leaf.has("tab","navigation","nav"))
    private fun SurfaceAction.protectedNumber()=checkable || item.editable || item.primaryReply || scrollable ||
        leaf.clazz.endsWith("Switch") || leaf.clazz.endsWith("CheckBox") || leaf.clazz.endsWith("RadioButton") ||
        item.path.takeLast(4).any { it.has("keypad","dialpad","calculator","digit","numberpad","numpad","pinpad","quantity",
            "price","amount","rating","stepper","option","choice","calendar","date","pagination","slider","seekbar","timer","size","variant","quantityselector") }
    private data class Pairing(val value:SurfaceAction,val icon:SurfaceAction,val vertical:Boolean)
    /** Compact icon + metadata pairs can live in separate layout wrappers. Ambiguous
     * anonymous items need a repeated pattern, never just a numeric label. */
    private fun counts(actions:List<SurfaceAction>,d:Float,hidden:MutableMap<Int,String>) {
        val small=actions.filter { it.box.width in 1f..96*d && it.box.height in 1f..76*d && !it.protectedNumber() }
        val pairs=mutableListOf<Pairing>()
        val icons=small.filter { (!it.countOnly || it.primaryIcon()) && !it.leaf.has("count","counter","stat","stats","badge","total","text","label") &&
            (it.item.functional || it.leaf.has("icon","button","btn","action") || it.leaf.clazz.endsWith("ImageView") || !it.named) }
        for(v in small) {
            if(v.primaryIcon())continue
            val metricId=v.metricId()
            val caption=v.leaf.has("text","label","caption") && !v.leaf.has("button","action","icon")
            val anonymous=v.leaf.id.isBlank() && !v.named && !v.leaf.clazz.endsWith("ImageView")
            if(!v.countOnly && !metricId && !caption && !anonymous)continue
            if(!v.countOnly && !metricId && v.leaf.tokens.any { it in commands })continue
            val b=v.box
            for(vertical in listOf(true,false)){
                val icon=icons.asSequence().filter { a->
                    val r=a.box
                    a.item.index!=v.item.index && a.item.path.first().index==v.item.path.first().index &&
                        a.item.path.none { it.index==v.item.index } && v.item.path.none { it.index==a.item.index } &&
                        (if(vertical) abs(b.cx-r.cx)<=12*d && b.top-r.bottom in -6*d..16*d && b.cy>r.cy
                        else abs(b.cy-r.cy)<=12*d && minOf(abs(b.left-r.right),abs(r.left-b.right))<=16*d &&
                            (b.left>=r.right-6*d || r.left>=b.right-6*d))
                }.minByOrNull { if(vertical)abs(it.box.bottom-b.top) else abs(it.box.cx-b.cx) } ?:continue
                val sameParent=v.item.path.getOrNull(v.item.path.lastIndex-1)?.index==icon.item.path.getOrNull(icon.item.path.lastIndex-1)?.index
                val narrowRow=sameParent && !vertical && v.item.path.dropLast(1).lastOrNull()?.box?.height?.let{it<=84*d}==true
                val compactValue=if(vertical)b.height<icon.box.height*.88f else b.width<icon.box.width*.93f
                if(metricId && (v.countOnly || !v.named || compactValue) || v.statistic && v.countOnly ||
                    v.countOnly && narrowRow && compactValue && icon.item.functional)
                    hidden[v.item.index]="secondary count"
                if(anonymous && (!vertical || !compactValue || !icon.leaf.clazz.endsWith("ImageView")))continue
                if(compactValue || metricId || v.statistic || v.countOnly && (icon.leaf.clazz.endsWith("ImageView") || !vertical && icon.item.functional))
                    pairs.add(Pairing(v,icon,vertical))
            }
        }
        for(p in pairs) {
            val peers=pairs.filter { q->
                p.vertical==q.vertical && (if(p.vertical)abs(p.value.box.cx-q.value.box.cx) else abs(p.value.box.cy-q.value.box.cy))<=12*d &&
                    similar(p.icon.box,q.icon.box) &&
                    (if(p.vertical)abs(p.value.box.cy-q.value.box.cy) else abs(p.value.box.cx-q.value.box.cx))<=228*d
            }.distinctBy { it.icon.item.index }
            val known=peers.count { it.value.countOnly || it.value.metricId() }
            val anonymousRun=p.vertical && peers.size>=4 && peers.all {
                it.icon.leaf.clazz.endsWith("ImageView") && !it.value.named && it.value.leaf.id.isBlank() &&
                    it.value.box.height<it.icon.box.height*.84f && abs(it.value.box.width-it.icon.box.width)<=8*d
            }
            if(peers.size>=3 && known>=2 || anonymousRun)
                hidden[p.value.item.index]="repeated action statistic"
        }
    }
    fun secondary(actions:List<SurfaceAction>,density:Float):Map<Int,String> {
        if(density<=0)return emptyMap()
        val hidden=linkedMapOf<Int,String>()
        counts(actions,density,hidden)
        val parents=actions.flatMap { a->a.item.path.dropLast(1).map { it.index to a } }.groupBy({it.first},{it.second})
        for(a in actions) {
            val item=a.item
            if(item.editable || item.primaryReply || a.checkable)continue
            val path=item.path;val leaf=path.last()
            val descendants=parents[item.index].orEmpty()
            val scope=path.dropLast(1).lastOrNull { it.collection }
            if((a.scrollable || leaf.collection) && descendants.size>=2)hidden[item.index]="collection container"
            else if(scope!=null && !a.named && !item.functional && leaf.box.width>=scope.box.width*.65f &&
                leaf.box.height>=180*density && descendants.none { it.item.editable })
                hidden[item.index]="content surface"
            else if(!a.named && !item.functional && !a.scrollable && !leaf.row() &&
                descendants.size>=2 && descendants.all { it.item.index in hidden || it.item.functional || it.leaf.clazz.endsWith("ImageView") } &&
                (leaf.has("wrapper","container","buttons","toolbar","actions") || descendants.any { it.item.index in hidden }))
                hidden[item.index]="action wrapper"
            if(a.profileKey.isNotEmpty() && path.none { it.has("story","stories") } && leaf.has("avatar","portrait","pic","photo","picture") &&
                !leaf.has("story","stories","edit","change","add") && actions.any { other->
                    other.item.index!=item.index && other.profileKey==a.profileKey &&
                        other.leaf.has("username","author","handle","name") && !other.item.editable &&
                        other.item.path.dropLast(1).lastOrNull()?.index==path.dropLast(1).lastOrNull()?.index &&
                        other.box.expand(18*density).overlaps(a.box)
                })hidden[item.index]="same profile"
        }
        return hidden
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
        fun hide(item:Item,why:String) { if(!item.editable && !item.primaryReply) result.putIfAbsent(item.index,why) }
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
                val replyRows=branches.filter { b->
                    b.part.box.width>=b.scope.box.width*.62f && b.part.box.height in 28*density..240*density &&
                        b.items.any { it.primaryReply } && b.items.any { !it.primaryReply && !it.editable } &&
                        b.items.none { it.editable }
                }.sortedBy { it.part.box.top }
                val repeatedReplies=branch in replyRows && replyRows.size>=2 &&
                    replyRows.zipWithNext().all { (a,b)->a.part.box.bottom<=b.part.box.top+4*density }
                when {
                    repeatedReplies -> branch.items.forEach { hide(it,"repeated reply group") }

                    commentContext && vertical && wide && !controlBand && (contentEvidence || branch.items.any { it.primaryReply }) && (itemEvidence || matching.size>=3 || branch.items.any { it.primaryReply }) ->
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
