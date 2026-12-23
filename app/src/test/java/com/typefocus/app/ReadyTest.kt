package com.typefocus.app
import org.junit.Test
import org.junit.Assert.*
class ReadyTest {
 @Test fun oldUnpinnedRemapYields(){assertFalse(PersonalSettings.manual(false,null,'Q'))}
 @Test fun explicitPickWins(){assertTrue(PersonalSettings.manual(true,null,'Q'))}
 @Test fun teachMoveDoesNotInheritPin(){assertFalse(PersonalSettings.manual(true,"Q",'Q'))}
 @Test fun otherLetterNotBlocked(){assertTrue(PersonalSettings.manual(true,"W",'Q'))}
}
