package com.pomocard

import com.pomocard.study.sameAnswer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerCheckTest {
    @Test
    fun `small differences in writing still count as right`() {
        listOf(
            "mitochondria" to "Mitochondria", " Paris. " to "Paris", "cafe" to "Café", "the nucleus" to "nucleus",
            "light dependent" to "light-dependent", "world  war 2" to "World War 2", "-5" to "\u22125", "c++" to "C++", "a" to "A",
        ).forEach { (typed, answer) -> assertTrue("$typed / $answer", sameAnswer(typed, answer)) }
    }

    @Test
    fun `a different answer is never called right`() {
        listOf(
            "ileum" to "ilium", "efferent" to "afferent", "5" to "-5", "1914" to "1915", "C" to "C++", "" to "Paris", "cell" to "cells",
        ).forEach { (typed, answer) -> assertFalse("$typed / $answer", sameAnswer(typed, answer)) }
    }
}
