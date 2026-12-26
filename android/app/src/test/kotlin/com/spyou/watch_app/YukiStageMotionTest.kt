package com.spyou.watch_app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YukiStageMotionTest {
    @Test fun supportedHindiAndEnglishCommands() {
        assertEquals("wave", YukiStageMotion.parse("Yuki, हाथ हिलाओ!"))
        assertEquals("dance", YukiStageMotion.parse("डांस करो"))
        assertEquals("turnRight", YukiStageMotion.parse("दाईं तरफ घूमो"))
        assertEquals("nod", YukiStageMotion.parse("Yuki nod"))
        assertEquals("spin", YukiStageMotion.parse("360 घूमो"))
    }
    @Test fun regularChatAndUntrustedCommandsAreNotMotion() {
        assertNull(YukiStageMotion.parse("why do you dance?"))
        assertNull(YukiStageMotion.parse("wave'); fetch('evil')"))
        assertNull(YukiStageMotion.parse(""))
    }
}
