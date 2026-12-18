package com.typefocus.app
import org.junit.Assert.*
import org.junit.Test

class ExperienceTest {
    @Test fun holdBoundary() {
        assertFalse(Spatial.ready(2499,2500))
        assertTrue(Spatial.ready(2500,2500))
        assertFalse(Spatial.ready(999,0))
        assertTrue(Spatial.ready(3000,Long.MAX_VALUE))
    }
    @Test fun keyboardCoverage() {
        assertEquals(27,ScrollKeys.keys.toSet().size)
        assertEquals(11,ScrollKeys.defaults.size)
        assertEquals((1..11).toSet(),ScrollKeys.defaults.values.toSet())
        assertTrue(ScrollKeys.mirror.keys.none { it in ScrollKeys.defaults })
        assertEquals("Space",ScrollKeys.label(' '))
    }
    @Test fun rowOrder() {
        assertEquals("QWERTY",Spatial.vertical(3).take(6))
        assertEquals("QWRTYU",Spatial.vertical(5).take(6))
        assertEquals("WRTY",Spatial.vertical(5,setOf('Q')).take(4))
    }
    @Test fun collisionFree() {
        for(n in 0..26) {
            val letters=Spatial.vertical(n)
            assertEquals(26-n,letters.toSet().size)
            assertTrue(letters.all { it-'A'>=n })
        }
    }
    @Test fun gallery() {
        assertEquals(listOf('Q','A','Z',null),(0..3).map { Spatial.grid(it,0) })
        assertNull(Spatial.grid(2,7))
    }
    @Test fun noOnceOverride() {
        val app=PersonalCatalog.profiles.single { it.id=="whatsapp" }
        assertFalse(app.actions.any { it.key=='O' || it.id=="once" })
        assertEquals('F',app.actions.single { it.id=="attach" }.key)
        assertTrue(PersonalFlowPolicy.protectEditing('A'))
    }
    @Test fun encryptedRoundTrip() {
        val plain="test-settings".toByteArray()
        val cipher=BackupCipher.crypt(plain,"key",true)
        assertFalse(cipher.contentEquals(BackupCipher.crypt(plain,"key",true)))
        assertArrayEquals(plain,BackupCipher.crypt(cipher,"key",false))
        assertTrue(runCatching { BackupCipher.crypt(cipher,"wrong",false) }.isFailure)
        cipher[28]=(cipher[28].toInt() xor 1).toByte()
        assertTrue(runCatching { BackupCipher.crypt(cipher,"key",false) }.isFailure)
    }
    @Test fun musicStates() {
        for(app in PersonalCatalog.profiles.filter { it.id in setOf("lastwave","ytmusic") }) {
            val p=app.actions.single { it.id=="play" }
            for(s in listOf("Play","Pause","Resume playback"))assertTrue(PersonalCatalog.matches(p,"",s,""))
            assertFalse(PersonalCatalog.matches(p,"","Play next",""))
            assertTrue(PersonalCatalog.matches(app.actions.single { it.id=="search" },"","Search downloads",""))
            assertTrue(PersonalCatalog.matches(app.actions.single { it.id=="now" },"mini_player_container","",""))
            assertNull(PersonalCatalog.unique(listOf(1,2)))
        }
    }
}
