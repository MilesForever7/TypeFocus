package com.typefocus.app

/** Read-only structural analysis. No live nodes, app names or retained text. */
internal object ClusterEngine {
    const val PREF="cluster_xray"
    const val OFF="off"
    const val OBSERVE="observe"
    const val EXPERIMENTAL="experimental"
    data class Evidence(
        val path:List<XRayContext.Part>, val raw:XRayBox, val visible:XRayBox,
        val target:Boolean, val editor:Boolean, val role:Char?, val identity:Int,
        val native:Boolean, val fullyVisible:Boolean, val signature:Int=0
    ) {
        val index get()=path.last().index
    }
    enum class Kind { NAVIGATION, COLLECTION, COMPOSER, MODAL }
    data class Region(val kind:Kind,val box:XRayBox)
    data class Action(val key:Char,val node:Int,val box:XRayBox,val signature:Int)
    data class Item(val root:Int,val box:XRayBox,val identity:List<Int>,val actions:List<Action>)
    data class Plan(val regions:List<Region>,val items:List<Item>,val reason:String) {
        companion object { val EMPTY=Plan(emptyList(),emptyList(),"none") }
    }

    /** Deliberately narrow vocabulary: not a guess from the icon's position. */
    fun role(id:String,description:String,text:String):Char? {
        val label=PersonalCatalog.norm(description.ifBlank { text })
        val ids=PersonalCatalog.norm(id.substringAfterLast('/'))
        val risky=Regex("\\b(send|submit|confirm|pay|payment|buy|purchase|delete|remove|call|record|order|checkout|publish|approve|block|report)\\b")
        if(risky.containsMatchIn(label)||risky.containsMatchIn(ids))return null
        val meanings=mapOf('P' to setOf("play","pause","play audio","pause audio","play voice message","pause voice message"),
            'L' to setOf("like","unlike","like post","unlike post","like comment","unlike comment"),
            'C' to setOf("comment","comments","view comments","add comment"),
            'R' to setOf("reply","reply to message","reply to comment"),
            'F' to setOf("forward","forward message"),
            'S' to setOf("share","share post","share message"),
            'B' to setOf("bookmark","save post","remove bookmark"),
            'M' to setOf("mute","unmute"),
            'O' to setOf("more options","options","more"))
        // A nonempty unknown label might be an actual different action; don't override it.
        val exact=meanings.entries.singleOrNull { label in it.value }?.key
        if(exact!=null)return exact
        if(label.isNotBlank())return null
        val clean=ids.replace(Regex("\\b(button|btn|icon|action|control|toggle)\\b")," ").trim().replace(Regex("\\s+")," ")
        return meanings.entries.singleOrNull { clean in it.value }?.key
    }

    fun analyze(evidence:List<Evidence>,viewport:XRayBox,modal:XRayBox?,density:Float):Plan {
        if(evidence.isEmpty() || density<=0)return Plan.EMPTY
        // Bound additional work even on unusually dense trees.
        if(evidence.size>520)return Plan(emptyList(),emptyList(),"dense")
        val nodes=evidence.associateBy { it.index }
        val children=evidence.groupBy { it.path.dropLast(1).lastOrNull()?.index }
        val members=mutableMapOf<Int,MutableList<Evidence>>()
        evidence.forEach { e-> e.path.dropLast(1).forEach { p->members.getOrPut(p.index){ mutableListOf() }.add(e) } }
        val targets=evidence.filter { it.target }
        val regions=mutableListOf<Region>()
        if(modal!=null)regions.add(Region(Kind.MODAL,modal))
        val collections=evidence.filter { it.path.last().collection && it.visible.width>0 && it.visible.height>0 }
        // Nested collections are not merged into a global list.
        val outer=collections.filter { e->e.path.dropLast(1).none { p->p.collection && p.index in nodes } }
        outer.forEach { regions.add(Region(Kind.COLLECTION,it.visible)) }
        val editorParents=targets.filter { it.editor }.mapNotNull { e->
            e.path.dropLast(1).asReversed().firstOrNull { p->
                val b=nodes[p.index] ?:return@firstOrNull false
                !p.collection && b.fullyVisible && b.raw.height<=viewport.height*.28f &&
                    b.raw.width>=viewport.width*.45f &&
                    members[p.index].orEmpty().count { it.target && !it.editor }>=1
            }?.let { nodes[it.index] }
        }.distinctBy { it.index }
        editorParents.forEach { regions.add(Region(Kind.COMPOSER,it.raw)) }
        evidence.filter { e->
            val p=e.path.last()
            e.fullyVisible && !p.collection && p.tokens.any { it in setOf("toolbar","navigation","navbar","header","appbar") } &&
                (e.raw.height<=viewport.height*.25f || e.raw.width<=viewport.width*.25f) &&
                members[e.index].orEmpty().count { it.target && !it.editor }>=2 &&
                e.path.dropLast(1).none { it.collection }
        }.filter { e->editorParents.none { it.raw.overlaps(e.raw) } }
            .forEach { e->if(regions.none { it.kind==Kind.NAVIGATION && it.box.overlaps(e.raw) })regions.add(Region(Kind.NAVIGATION,e.raw)) }
        val groups=outer.mapNotNull { col->
            // Each item is a native direct child of one collection, never a synthetic bounding box.
            val branches=children[col.index].orEmpty().filter { it.visible.width>0 && it.visible.height>0 }
            if(branches.size<2 || branches.size>60)return@mapNotNull null
            val items=branches.mapNotNull item@{ branch->
                if(!branch.fullyVisible || !col.visible.contains(branch.raw) || branch.raw.height<density*32 ||
                    branches.any { it.index!=branch.index && it.visible.overlaps(branch.raw) })return@item null
                val owned=members[branch.index].orEmpty()
                if(owned.any { it.path.last().collection || it.editor })return@item null
                val controls=owned.filter { it.target }
                // A different native owner's control crossing the object boundary is disqualifying.
                if(targets.any { t->t.index!=branch.index && t.path.none { it.index==branch.index } &&
                    branch.path.none { it.index==t.index } && t.visible.overlaps(branch.raw) })return@item null
                val identities=(listOf(branch)+owned).filter { it.identity!=0 && it.role==null && !it.editor }
                    .map { it.identity }.distinct().sorted()
                if(identities.isEmpty())return@item null
                val actions=controls.filter { c->
                    c.role!=null && c.native && c.fullyVisible && branch.raw.contains(c.raw) &&
                        controls.none { t->t.index!=c.index && (t.path.dropLast(1).any { it.index==c.index } ||
                            (!c.path.dropLast(1).any { it.index==t.index } && t.visible.overlaps(c.raw))) }
                }.groupBy { it.role!! }.filterValues { it.size==1 }.map { (key,v)->Action(key,v.single().index,v.single().raw,v.single().signature) }
                    .sortedBy { it.key }
                if(actions.isEmpty())return@item null
                Item(branch.index,branch.raw,identities,actions)
            }
            // Don't compress gaps: if some fully-visible children cannot be identified,
            // the user's ordinal would be misleading. Partial edge children are skipped.
            val full=branches.filter { it.fullyVisible && col.visible.contains(it.raw) }
            if(items.size<2 || items.size!=full.size || items.distinctBy { it.identity }.size!=items.size ||
                items.map { i->i.actions.map { it.key }.toSet() }.reduce { a,b->a intersect b }.isEmpty())return@mapNotNull null
            // Only proven single-column ordering in this first experiment.
            val sorted=items.sortedBy { it.box.top }
            if(sorted.zipWithNext().any { (a,b)->a.box.bottom>b.box.top })return@mapNotNull null
            sorted.take(6)
        }
        return Plan(regions.distinct(),groups.singleOrNull().orEmpty(),when {
            groups.size>1->"multiple collections"
            groups.size==1->"verified sibling objects"
            outer.isEmpty()->"no native collection"
            else->"ownership or identity not proven"
        })
    }
}
