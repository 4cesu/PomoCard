package com.pomocard

import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CardDraftTest {
    private val choice = CardDraft(CardType.MultipleChoice, "Capital of France?", "Paris", listOf("Rome", "Oslo", ""))

    @Test
    fun `accepts complete cards of every type`() {
        assertNull(CardDraft(CardType.QuestionAnswer, "Q", "A").problem())
        assertNull(CardDraft(CardType.FillBlank, "Leaves are ___.", "green").problem())
        assertNull(choice.problem())
    }

    @Test
    fun `asks for missing question or answer`() {
        assertEquals("Write the question.", CardDraft(question = "  ", answer = "A").problem())
        assertEquals("Write the answer.", CardDraft(question = "Q").problem())
    }

    @Test
    fun `fill in the blank needs a blank`() = assertNotNull(CardDraft(CardType.FillBlank, "Leaves", "green").problem())

    @Test
    fun `multiple choice needs a wrong choice and no repeats`() {
        assertNotNull(choice.copy(wrongChoices = listOf("", " ")).problem())
        assertNotNull(choice.copy(wrongChoices = listOf("Rome", " paris ")).problem())
        assertNotNull(choice.copy(wrongChoices = listOf("Rome", "rome")).problem())
    }

    @Test
    fun `cleaning trims text and drops choices that do not belong`() {
        assertEquals(listOf("Rome", "Oslo"), choice.cleaned().wrongChoices)
        assertEquals(emptyList<String>(), choice.copy(type = CardType.QuestionAnswer).cleaned().wrongChoices)
    }
}
