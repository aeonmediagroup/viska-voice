package se.idealvision.viska.voice.ui

import org.junit.Assert.*
import org.junit.Test

class PartialTextTailTest {
    @Test fun shortTextIsUnchanged() {
        assertEquals("Hej världen", partialTextTail("Hej världen"))
        assertEquals("a".repeat(110), partialTextTail("a".repeat(110)))
    }

    @Test fun longTextStartsOnWordBoundary() {
        val text = "Inledning " + "ord ".repeat(30)
        val tail = partialTextTail(text)
        assertTrue(tail.startsWith("…ord "))
        assertTrue(text.endsWith(tail.drop(1)))
        assertTrue(tail.length <= 111)
    }

    @Test fun unbrokenWordKeepsLastCharacters() {
        assertEquals("…" + "x".repeat(110), partialTextTail("x".repeat(120)))
    }
}
