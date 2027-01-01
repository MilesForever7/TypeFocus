package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test
import android.content.SharedPreferences
import java.lang.reflect.Proxy

class UnboundTest {
    private val store=mutableMapOf<String,Any>()
    private fun prefs():SharedPreferences{
        val ed=SharedPreferences.Editor::class.java
        val api=SharedPreferences::class.java
        val editor=Proxy.newProxyInstance(ed.classLoader,arrayOf(ed)){ self,m,args->
            when(m.name){
                "putString","putStringSet","putBoolean"->{val k=args!![0] as String;val value=args[1];if(value==null)store.remove(k) else store[k]=value;self}
                "apply"->null
                else->error(m.name)
            }
        }
        return Proxy.newProxyInstance(api.classLoader,arrayOf(api)){_,m,args->
            when(m.name){
                "getAll"->store.toMap()
                "getString","getBoolean","getInt","getStringSet"->store[args!![0]] ?:args[1]
                "contains"->store.containsKey(args!![0])
                "edit"->editor
                else->error(m.name)
            }
        } as SharedPreferences
    }
    @Test fun bulkLeavesOtherResultsAlone(){
        val saved=setOf("a","b");val shown=setOf("b","c")
        assertEquals(setOf("a","b","c"),Unbound.bulk(saved,shown,0))
        assertEquals(setOf("a"),Unbound.bulk(saved,shown,1))
        assertEquals(setOf("a","c"),Unbound.bulk(saved,shown,2))
    }
    @Test fun accessModes(){
        val p=prefs()
        store[ShortcutConfig.EXCLUDED]=setOf("a")
        assertFalse(Unbound.allows(p,"a"));assertTrue(Unbound.allows(p,"new"))
        store[Unbound.ONLY]=true;store[Unbound.IN]=setOf("a")
        assertFalse(Unbound.allows(p,null));assertFalse(Unbound.allows(p,"new"));assertTrue(Unbound.allows(p,"a"))
        store[Unbound.ONLY]=false;assertFalse(Unbound.allows(p,"a"))
    }
    @Test fun recognizedActions(){
        assertEquals('S',Unbound.match("test:id/search_bar","",""))
        assertEquals('N',Unbound.match("","Compose",""))
        assertEquals('P',Unbound.match("","Play / Pause",""))
        assertEquals('D',Unbound.match("","","Direct messages"))
        assertEquals('M',Unbound.match("","Microphone",""))
        assertEquals(setOf('S','F','N','P','B','H','D','G','L','M','I','U','O'),Unbound.actions.keys)
    }
    @Test fun ambiguityAndSubstrings(){
        assertNull(Unbound.match("test:id/search","Play",""))
        assertNull(Unbound.match("","Delete search results",""))
        assertNull(Unbound.match("","Send",""))
    }
    @Test fun pointPlacement(){
        val a=Spot("A",90,10,100,100)
        assertEquals(a,Spot.read(a.encoded()))
        assertEquals(190 to 10,a.position(200,200))
        assertEquals(180 to 20,a.copy(mode="R").position(200,200))
        assertEquals(90 to 10,a.copy(mode="E").position(200,200))
        assertNull(a.copy(mode="E").position(50,50))
    }
    @Test fun rejectCorruptPoints(){
        for(v in listOf("pt,R,5,5,0,0","pt,A,-1,0,8,8","pt,E,9,5,9,9","pt,Z,1,1,2,2","pt,A,0,x,2,2"))assertNull(Spot.read(v))
        assertTrue(Unbound.validSaved("pt,A,3,3,8,8:hold"))
        assertFalse(Unbound.validSaved("pt,A,3,3,8,8:send"))
        assertFalse(Unbound.validSaved("pt,A,3,3,8,8:hold:long"))
    }
    @Test fun macroGrammar(){
        assertTrue(Unbound.validSteps("tapF,waitG,tapG,map"))
        assertTrue(Unbound.validSteps("up,left,right,down,back,end"))
        for(v in listOf("","map,up","end,back","tap","send","wait1","tapS,,tapQ",List(13){"up"}.joinToString(",")))assertFalse(Unbound.validSteps(v))
    }
    @Test fun savedBindingDisplacementAndUndo(){
        val p=prefs();val app="test.mail";val b=KeyDictionary.base(app)
        val a="1".repeat(64)+":finish";val m="2".repeat(64)+":hold"
        store[b+"M"]=a
        store[Unbound.chain(app)+"Y"]="tapM,waitM"
        val msg=BindingEdit.save(p,app,b,'M',m,setOf('M','B','D'),'R')
        assertTrue(msg!!.contains("M → R"));assertEquals(m,store[b+"M"]);assertEquals(a,store[b+"R"])
        assertEquals("tapR,waitR",store[Unbound.chain(app)+"Y"])
        assertTrue(BindingEdit.undo(p));assertEquals(a,store[b+"M"]);assertNull(store[b+"R"])
        assertEquals("tapM,waitM",store[Unbound.chain(app)+"Y"])
        assertFalse(BindingEdit.undo(p))
    }
    @Test fun twoWaySwap(){
        val p=prefs();val app="test.mail";val b=KeyDictionary.base(app)
        val a="1".repeat(64)+":finish";val m="2".repeat(64)+":finish"
        store[b+"M"]=a;store[b+"R"]=m;store[Unbound.chain(app)+"Y"]="tapM,waitR"
        BindingEdit.save(p,app,b,'M',m,setOf('M','R'),'R')
        assertEquals(a,store[b+"R"]);assertEquals(m,store[b+"M"])
        assertEquals("tapR,waitM",store[Unbound.chain(app)+"Y"])
    }
    @Test fun protectedKeysStayNative(){
        val p=prefs()
        for(k in "ACXZVK")assertNull(BindingEdit.save(p,"test.app","learned/test.app/",k,"a".repeat(64)+":finish"))
        assertTrue(store.isEmpty())
    }
    @Test fun noOverwritingChangedState(){
        val p=prefs();val app="test.app";val b=KeyDictionary.base(app)
        BindingEdit.save(p,app,b,'R',"1".repeat(64)+":finish")
        store[b+"R"]="new"
        assertFalse(BindingEdit.undo(p));assertEquals("new",store[b+"R"])
    }
    @Test fun curatedMoves(){
        val p=prefs();val app="com.whatsapp";val b=KeyDictionary.base(app)
        val profile=PersonalSettings.profile(p,app)!!
        val a=profile.actions.first { it.id=="attach" }
        assertEquals('F',PersonalSettings.key(p,profile,a))
        BindingEdit.save(p,app,b,'F',"b".repeat(64)+":long")
        assertNotEquals('F',PersonalSettings.key(p,profile,a))
        assertTrue(BindingEdit.undo(p));assertEquals('F',PersonalSettings.key(p,profile,a))
    }
    @Test fun galleryMatchesPhysicalKeyboard(){
        assertEquals("QWERTASDFGZXCVB",Unbound.gridLetters(listOf(5,5,5)).joinToString(""))
        for(n in 3..7){
            val grid=Unbound.gridLetters(List(7){n})
            assertEquals(minOf(26,7*n),grid.toSet().size)
        }
    }
    @Test fun mediaSignals(){
        assertTrue(RefinedPolicy.attachmentSend("Send file"))
        assertTrue(RefinedPolicy.pendingMedia("","Remove selected file"))
        assertTrue(RefinedPolicy.bubbleComposer("iMessage",""))
        listOf("Send money","Delete file","Send later","Share file","").forEach { assertFalse(RefinedPolicy.attachmentSend(it)) }
    }
    @Test fun protectedContexts(){
        for(pkg in listOf("com.android.systemui","com.phonepe.app","com.android.settings","com.bank.app"))assertTrue(Unbound.lockedApp(pkg))
        assertFalse(Unbound.lockedApp("com.whatsapp"))
    }
    @Test fun localAndProtectedContextsWinOverSharedPoints(){
        val p=prefs()
        val point="pt,A,10,20,100,100:hold"
        store[Unbound.WORLD+"F"]=point
        assertEquals(point,Unbound.global(p,"demo.mail",'F'))
        assertNull(Unbound.global(p,"com.whatsapp",'F'))
        assertNull(Unbound.global(p,"com.phonepe.app",'F'))
        store[KeyDictionary.base("demo.mail")+"F"]="b".repeat(64)+":finish"
        assertNull(Unbound.global(p,"demo.mail",'F'))
        store[Unbound.ONLY]=true
        assertNull(Unbound.global(p,"demo.other",'F'))
    }
}
