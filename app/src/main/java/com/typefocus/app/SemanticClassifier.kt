package com.typefocus.app

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Pure Kotlin: the same candidate-selection logic is exercised by the XML fixture runner. */
internal object SemanticClassifier {
    enum class Intent { COMPOSER, SEARCH, OTHER }
    data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
        val area: Long get() = max(0L, r.toLong()-l) * max(0L, b.toLong()-t)
        fun intersection(o: Box): Long = max(0L, min(r,o.r).toLong()-max(l,o.l)) *
            max(0L, min(b,o.b).toLong()-max(t,o.t))
        fun covers(o: Box): Boolean = o.area > 0 && intersection(o) * 100 >= o.area * 85
        fun overlaps(o: Box): Boolean = min(area,o.area) > 0 &&
            intersection(o)*100 >= min(area,o.area)*85 && min(area,o.area)*100 >= max(area,o.area)*65
    }
    data class Item(val index: Int, val parent: Int, val clazz: String, val id: String,
                    val hint: String, val desc: String, val label: String, val box: Box,
                    val enabled: Boolean, val visible: Boolean, val password: Boolean,
                    val editable: Boolean, val setText: Boolean, val focusable: Boolean,
                    val focused: Boolean, val focusAction: Boolean, val click: Boolean,
                    val selected: Boolean, val scrollable: Boolean) {
        val real: Boolean get() = editable || setText
        val editorClass: Boolean get() = clazz.endsWith("EditText") || clazz.endsWith("AutoCompleteTextView")
        val safe: Boolean get() = enabled && visible && !password && box.r.toLong()-box.l >= 4 && box.b.toLong()-box.t >= 4
    }
    data class Candidate(val index: Int, val source: Int, val intent: Intent,
                         val native: Boolean, val score: Int, val reason: String,
                         val alternate: Int? = null)
    data class Result(val fields: List<Candidate>, val openers: List<Candidate>)
    private val deny = Regex("\\b(voice|camera|lens|image|microphone|send|submit|post|publish|delete|remove|clear|cancel|close|dismiss|share|forward|report|block|filter|sort|history|recent|result|results|suggestion|suggestions|settings button|advanced|call|attach|upload|download|payment|buy|purchase|checkout|password|pin|otp|verification)\\b")
    private val search = Regex("^search(?: (?:in|for|within) [a-z0-9 &]{1,32}| [a-z0-9 &]{1,32})?$")
    private val compose = Regex("^(?:join the conversation|(?:add|write|type|enter|leave|start) (?:a |your )?(?:comment|reply|message|response|conversation|prompt|caption)|(?:ask|message) (?:anything|chatgpt|a question)|what s on your mind)$")
    private fun norm(s: String) = s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9&]+"), " ").trim().replace(Regex(" +"), " ")
    private fun idWords(s: String) = norm(s.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"), "$1 $2"))
    private fun storyReply(n:Item):Boolean {
        val words=listOf(n.hint,n.desc,n.label).map { norm(it) }
        val id=idWords(n.id)
        return words.any { it in setOf("send message","send a message","reply to story","reply to this story") } &&
            (n.editorClass || id.contains("reply") || id.contains("message input") || id.contains("composer"))
    }
    private fun explicitlyBlocked(n: Item): Boolean = listOf(n.hint,n.desc,n.label,idWords(n.id)).any {
        val value=norm(it)
        deny.containsMatchIn(value) && !(storyReply(n) && value in setOf("send message","send a message"))
    }
    private fun meaning(raw: String, hint: Boolean = false): Intent? {
        if (raw.length > 80) return null
        val s = norm(raw)
        if (s.isEmpty() || deny.containsMatchIn(s)) return null
        if (compose.matches(s) || (s in setOf("comment","reply","message","prompt") &&
                    (hint || raw.endsWith("...") || raw.endsWith("…")))) return Intent.COMPOSER
        if (search.matches(s) || (s.startsWith("double tap to ") && search.matches(s.removePrefix("double tap to "))) || s in setOf("search or type url","search google or type url","search or enter address")) return Intent.SEARCH
        return null
    }
    private fun labelIntent(n: Item): Intent? = if(storyReply(n)) Intent.COMPOSER else meaning(n.hint,true) ?: meaning(n.desc) ?: meaning(n.label)
    private fun metadataIntent(n: Item): Intent? {
        val id = idWords(n.id)
        if (deny.containsMatchIn(id)) return null
        if (Regex("\\b(?:composer|compose|message input|comment input|chat input|prompt input|reply input|text message input|comment composer|message composer|caption input|media caption)\\b").containsMatchIn(id)) return Intent.COMPOSER
        if (Regex("\\b(?:search|omnibox|url bar|address bar)\\b").containsMatchIn(id)) return Intent.SEARCH
        return null
    }
    private val inputId = Regex("\\b(?:search bar|search box|search action bar|app bar search|open search|search edit text|composer|comment input|message input|prompt input)\\b")
    private fun explicitInputId(n: Item) = inputId.containsMatchIn(idWords(n.id)) && !explicitlyBlocked(n)
    private fun wide(n: Item, screen: Box) = (n.box.r-n.box.l).toLong()*100 >= (screen.r-screen.l).toLong()*45
    private fun bar(n: Item, screen: Box) = compact(n,screen) && wide(n,screen) &&
        (n.box.b-n.box.t).toLong()*100 <= (screen.b-screen.t).toLong()*20
    private fun quotedPlaceholder(n: Item): Boolean = listOf(n.hint,n.desc,n.label).any {
        it.trim().matches(Regex("""(?i)^search(?: for)? ["“'][^"”']{1,45}["”']$"""))
    }
    // Ignore animation-only text changes only when a fresh classification still supports this target.
    fun stableNode(old: Item, fresh: Item): Boolean = old.clazz==fresh.clazz && old.id==fresh.id &&
        old.parent==fresh.parent && old.box.overlaps(fresh.box) && fresh.safe &&
        old.real==fresh.real && old.click==fresh.click && old.selected==fresh.selected &&
        old.scrollable==fresh.scrollable && intent(old)==intent(fresh) && !explicitlyBlocked(fresh)
    fun stableEditor(old: Item, fresh: Item): Boolean = old.clazz==fresh.clazz && old.id==fresh.id &&
        old.box.overlaps(fresh.box) && fresh.safe && fresh.real
    fun intent(n: Item): Intent = labelIntent(n) ?: metadataIntent(n) ?: Intent.OTHER
    private fun compact(n: Item, screen: Box): Boolean = n.box.area > 0 && !n.scrollable &&
        n.box.area * 100 <= screen.area * 38 && (n.box.b-n.box.t).toLong()*100 <= (screen.b-screen.t).toLong()*45
    fun safeProxy(n: Item, screen: Box): Boolean = n.safe && n.editorClass && !n.real && n.click &&
        !explicitlyBlocked(n) && compact(n,screen) && (intent(n)!=Intent.OTHER ||
            (n.box.r-n.box.l).toLong()*100 >= (screen.r-screen.l).toLong()*25)
    private fun actionable(n: Item, screen: Box): Boolean = n.safe && n.click && !n.selected &&
        !explicitlyBlocked(n) && compact(n,screen)
    private fun fieldScore(n: Item, i: Intent): Int = (if (n.real) 220 else 135) +
        (if (n.editable) 20 else 0) + (if (n.setText) 10 else 0) +
        (if (n.focused && n.real) 1000 else 0) + (if (n.focusable || n.focusAction) 10 else 0) +
        when(i) { Intent.COMPOSER -> 40; Intent.SEARCH -> 15; Intent.OTHER -> 0 }
    fun ambiguousNative(fields: List<Candidate>): Boolean {
        val native=fields.filter { it.native }
        if(native.size<2) return false
        val first=native[0]
        if(first.score>=1000) return false // real input already focused
        if(first.score-native[1].score<5) return true
        // A search/address bar should not win an unrelated multi-field form by score alone.
        return first.intent==Intent.SEARCH && native.count { it.intent==Intent.OTHER }>=2
    }
    fun classify(nodes: List<Item>, allowOpeners: Boolean): Result {
        if (nodes.isEmpty()) return Result(emptyList(),emptyList())
        val screen = nodes[0].box
        val fields = nodes.filter { it.safe && (it.real || it.editorClass) &&
            (it.focusable || it.focused || it.focusAction || it.click) }.map {
            val i = intent(it)
            Candidate(it.index,it.index,i,it.real,fieldScore(it,i),if (it.real) "editor" else "proxy")
        }
        if (!allowOpeners) return Result(fields.sortedByDescending { it.score },emptyList())
        val byTarget = mutableMapOf<Int,Candidate>()
        fun offer(c: Candidate) {
            if ((byTarget[c.index]?.score ?: -1) < c.score) byTarget[c.index] = c
        }
        for (n in nodes) {
            if (!n.safe || n.real || n.editorClass || explicitlyBlocked(n)) continue
            val fromLabel = labelIntent(n)
            val fromId = metadataIntent(n)
            val i = fromLabel ?: fromId ?: continue
            var ancestor=n.parent
            var inScroll=false
            while(ancestor in nodes.indices) {
                if(nodes[ancestor].scrollable) { inScroll=true; break }
                ancestor=nodes[ancestor].parent
            }
            // An input-shaped ID on a non-clickable child can identify a compact parent.
            // Do not promote generic IDs from content or arbitrary list rows.
            if (fromLabel == null && !explicitInputId(n)) continue
            var target = n
            var hops = 0
            while (hops <= 4) {
                if (!target.safe || target.real || target.editorClass || target.selected || target.scrollable || explicitlyBlocked(target)) break
                if (actionable(target,screen) && target.box.covers(n.box)) {
                    val strongBar = bar(target,screen) && (explicitInputId(n) || explicitInputId(target) || quotedPlaceholder(n))
                    val exactSearch = listOf(n.hint,n.desc,n.label).any { norm(it)=="search" }
                    if (fromLabel==null && (!target.focusable || (hops>0 && (!strongBar || !target.box.overlaps(n.box))))) break
                    if (inScroll && i==Intent.SEARCH && !exactSearch && !strongBar) break
                    if (inScroll && fromLabel==null && !strongBar) break
                    // Prefer explicit composer placeholders and full search bars to generic search icons/tabs.
                    val wide = (target.box.r-target.box.l).toLong()*100 >= (screen.r-screen.l).toLong()*45
                    val base = if (i == Intent.COMPOSER) 175 else if (wide) 115 else 95
                    offer(Candidate(target.index,n.index,i,false,base + (if (fromLabel != null) 10 else 0) - hops,
                        if (hops>0) "ancestor:$hops" else if (fromLabel!=null) "label" else "id"))
                    break
                }
                if (target.click || target.parent !in nodes.indices) break
                target = nodes[target.parent]; hops++
            }
        }
        // A clickable sibling may be the real activation surface of a proxy editor.
        // Retain it as a fallback to the field, not as a second independent target.
        val grouped = fields.map { f ->
            val n = nodes[f.index]
            val alt = byTarget.values.filter { o -> o.intent == f.intent && f.intent != Intent.OTHER &&
                nodes[o.index].parent == n.parent && nodes[o.index].box.overlaps(n.box) }.maxByOrNull { it.score }
            if (alt != null) f.copy(alternate=alt.index,reason=f.reason+"+overlap") else f
        }
        val linked = grouped.mapNotNull { it.alternate }.toSet()
        return Result(grouped.sortedByDescending { it.score },byTarget.values.filter { it.index !in linked }.sortedByDescending { it.score })
    }
}
