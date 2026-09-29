package se.idealvision.viska.voice.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextInsertionTest {
    private fun p(t: String, b: String?) = TextInsertion.prepare(t, b)

    @Test fun emptyFieldCapitalizesNoSpace() {
        assertEquals("Hej där", p("hej där", ""))
        assertEquals("Hej där", p("hej där", null))
    }
    @Test fun emptyText() { assertEquals("", p("   ", "abc")); assertEquals("", p("", null)) }
    @Test fun midSentenceAddsSpace() = assertEquals(" och sen", p("och sen", "Hej"))
    @Test fun afterSpaceNoExtraSpace() = assertEquals("och sen", p("och sen", "Hej "))
    @Test fun afterSentenceCapitalizes() {
        assertEquals("Nästa sak", p("nästa sak", "Klart. "))
        assertEquals("Nästa", p("nästa", "Va? "))
        assertEquals("Nästa", p("nästa", "Nej! "))
    }
    @Test fun periodWithoutSpaceStillSpacedButLowercase() = assertEquals(" nästa", p("nästa", "Klart."))
    @Test fun afterNewlineCapitalizes() = assertEquals("Ny rad", p("ny rad", "rad ett\n"))
    @Test fun openingBracketsNoSpace() {
        assertEquals("text", p("text", "("))
        assertEquals("text", p("text", "säger \""))
        assertEquals("text", p("text", "a «"))
    }
    @Test fun leadingPunctuationNoSpace() {
        assertEquals(". Och", p(". Och", "Hej"))
        assertEquals(", men", p(", men", "Hej"))
    }
    @Test fun trimsWhitespace() = assertEquals(" hej", p("  hej \n", "a"))
    @Test fun doesNotCapitalizeAfterDigit() = assertEquals("3 km", p("3 km", ""))
    @Test fun alreadyCapitalized() = assertEquals("Åsa kom", p("Åsa kom", ""))
    @Test fun swedishCapital() = assertEquals("Åke", p("åke", null))
    @Test fun whitespaceOnlyBeforeCapitalizes() = assertEquals("Hej", p("hej", "  "))
}
