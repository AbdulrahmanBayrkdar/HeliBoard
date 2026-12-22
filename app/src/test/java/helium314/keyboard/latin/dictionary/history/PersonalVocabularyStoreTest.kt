// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary.history

import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersonalVocabularyStoreTest {
    private lateinit var tempFile: File

    @Before
    fun setUp() {
        tempFile = File.createTempFile("personal_vocab_test_", ".json")
        tempFile.delete()
        PersonalVocabularyStore.initForTest(tempFile)
    }

    @After
    fun tearDown() {
        PersonalVocabularyStore.clearAll()
        tempFile.delete()
    }

    @Test
    fun frequentWordsRankHighestAcrossGermanEnglishAndArabic() {
        val now = 1_800_000_000L
        repeat(8) {
            PersonalVocabularyStore.recordWord(Locale.GERMAN, "Tastatur", "die", false, now + it)
        }
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "Tasche", "die", false, now)

        val deMatches = PersonalVocabularyStore.matchWords(Locale.GERMAN, "tas", "die", 5, now + 20)
        assertTrue(deMatches.isNotEmpty())
        assertEquals("Tastatur", deMatches[0].word)
        assertEquals(8, deMatches[0].count)

        // Arabic without bundled main dictionary learns immediately and ranks by usage
        repeat(5) {
            PersonalVocabularyStore.recordWord(Locale("ar"), "السلام", "", false, now + it)
            PersonalVocabularyStore.recordWord(Locale("ar"), "عليكم", "السلام", false, now + it)
        }
        val arPrefix = PersonalVocabularyStore.matchWords(Locale("ar"), "الس", "", 3, now + 20)
        assertEquals("السلام", arPrefix.firstOrNull()?.word)

        val arNext = PersonalVocabularyStore.getNextWordPredictions(Locale("ar"), "السلام", 3, now + 20)
        assertEquals("عليكم", arNext.firstOrNull()?.word)
    }

    @Test
    fun personalNextWordBigramPredictionsPrioritizeUserHabits() {
        val now = 1_800_000_000L
        repeat(6) {
            PersonalVocabularyStore.recordWord(Locale.GERMAN, "geht", "wie", false, now + it)
        }
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "spät", "wie", false, now)

        val next = PersonalVocabularyStore.getNextWordPredictions(Locale.GERMAN, "wie", 3, now + 20)
        assertEquals(listOf("geht", "spät"), next.map { it.word })
    }

    @Test
    fun learnsAndSuggestsEmailsInEmailAndGeneralFields() {
        val now = 1_800_000_000L
        assertTrue(PersonalVocabularyStore.recordEmailFromTextBeforeCursor("abdulrahmanbayrkdar@mein.gmx ", now))
        assertTrue(PersonalVocabularyStore.recordEmailFromTextBeforeCursor("abdulrahmanbayrkdar@mein.gmx", now + 5))
        assertTrue(PersonalVocabularyStore.recordEmailFromTextBeforeCursor("work.test@gmail.com,", now + 10))

        // Empty email field suggests top saved emails immediately for 1-tap input
        val emptyField = PersonalVocabularyStore.matchEmails("", isEmailField = true, limit = 3, nowSec = now + 20)
        assertEquals("abdulrahmanbayrkdar@mein.gmx", emptyField[0].word)
        assertEquals("work.test@gmail.com", emptyField[1].word)

        // Partial prefix + partial @domain matching
        val prefixMatch = PersonalVocabularyStore.matchEmails("abdulrahman@m", isEmailField = true, limit = 3, nowSec = now + 20)
        assertEquals("abdulrahmanbayrkdar@mein.gmx", prefixMatch.first().word)

        // General text field suggests saved email for >= 3 char prefix
        val generalMatch = PersonalVocabularyStore.matchEmails("abd", isEmailField = false, limit = 3, nowSec = now + 20)
        assertEquals("abdulrahmanbayrkdar@mein.gmx", generalMatch.first().word)

        // Typing a new local@ offers user's own domain first, then popular domains
        val domainSuggest = PersonalVocabularyStore.matchEmails("hello@gm", isEmailField = true, limit = 3, nowSec = now + 20)
        assertTrue(domainSuggest.any { it.word == "hello@gmail.com" })
    }

    @Test
    fun privacyGuardsUndoRemoveAndPersistenceWork() {
        val now = 1_800_000_000L
        // Reject OTP / PIN / pure numbers
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "1081535788", "", false, now)
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "2026", "", false, now)
        assertEquals(0, PersonalVocabularyStore.getPersonalWordCount(Locale.GERMAN, "1081535788"))

        // Undo recent typo on backspace revert
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "Tasttaur", "", false, now)
        assertEquals(1, PersonalVocabularyStore.getPersonalWordCount(Locale.GERMAN, "Tasttaur"))
        PersonalVocabularyStore.unlearnRecentWord(Locale.GERMAN, "Tasttaur")
        assertEquals(0, PersonalVocabularyStore.getPersonalWordCount(Locale.GERMAN, "Tasttaur"))

        // Persistence round-trip
        PersonalVocabularyStore.recordWord(Locale.GERMAN, "HeliBoard", "", false, now)
        PersonalVocabularyStore.recordEmail("user@example.de", now)
        PersonalVocabularyStore.flushNow()
        assertTrue(tempFile.isFile)

        PersonalVocabularyStore.initForTest(tempFile)
        assertEquals(1, PersonalVocabularyStore.getPersonalWordCount(Locale.GERMAN, "HeliBoard"))
        assertTrue(PersonalVocabularyStore.hasSavedEmails())

        // Long-press remove suggestion deletes word/email permanently
        PersonalVocabularyStore.removeWordOrEmail("user@example.de")
        assertFalse(PersonalVocabularyStore.hasSavedEmails())
    }

    @Test
    fun extractEmailTokenBeforeCursorHandlesDotsAndAt() {
        assertEquals(
            "abdulrahman@mein.",
            PersonalVocabularyStore.extractEmailTokenBeforeCursor("Hallo abdulrahman@mein.")
        )
        assertEquals(
            "abdulrahmanbayrkdar@mein.gmx",
            PersonalVocabularyStore.extractCompletedEmailFromTail("Mail: abdulrahmanbayrkdar@mein.gmx, ")
        )
    }
}
