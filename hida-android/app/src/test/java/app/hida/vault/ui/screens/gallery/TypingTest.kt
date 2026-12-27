package app.hida.vault.ui.screens.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

/** Backspace on Hida's keyboard removes what a person sees as one character. */
class TypingTest {

    @Test
    fun plainLettersGoOneAtATime() {
        assertEquals("holida", dropLastCharacter("holiday"))
        assertEquals("", dropLastCharacter("a"))
        assertEquals("", dropLastCharacter(""))
    }

    @Test
    fun anEmojiGoesWhole() {
        // U+1F600 is two UTF-16 units; both go together.
        assertEquals("trip ", dropLastCharacter("trip 😀"))
    }

    @Test
    fun aLetterGoesWithItsAccent() {
        // "e" followed by a combining acute accent is one character on screen.
        assertEquals("caf", dropLastCharacter("café"))
        assertEquals("caf", dropLastCharacter("café"))
    }

    @Test
    fun otherScriptsAreDeletedNotMangled() {
        assertEquals("日本", dropLastCharacter("日本語"))
        assertEquals("Привет", dropLastCharacter("Привет!"))
    }

    @Test
    fun charactersBeforeTheLastOneStayAsTheyWere() {
        val name = "🎉 party ü"
        assertEquals("🎉 party ", dropLastCharacter(name))
        assertEquals("🎉 party", dropLastCharacter(dropLastCharacter(name)))
    }
}
