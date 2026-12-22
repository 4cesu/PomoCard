package com.pomocard.data

const val BLANK = "___"
const val MAX_WRONG_CHOICES = 3

/** What the user typed for a card, before it is checked and saved. */
data class CardDraft(
    val type: CardType = CardType.QuestionAnswer,
    val question: String = "",
    val answer: String = "",
    val wrongChoices: List<String> = List(MAX_WRONG_CHOICES) { "" },
) {
    fun cleaned() = copy(
        question = question.trim(),
        answer = answer.trim(),
        wrongChoices = if (type == CardType.MultipleChoice) {
            wrongChoices.map(String::trim).filter(String::isNotEmpty)
        } else {
            emptyList()
        },
    )

    /** A message telling the user what to fix, or null when the card is fine. */
    fun problem(): String? = with(cleaned()) {
        when {
            question.isEmpty() -> "Write the question."
            answer.isEmpty() -> "Write the answer."
            type == CardType.FillBlank && BLANK !in question ->
                "Type $BLANK (three underscores) where the missing word goes."
            type != CardType.MultipleChoice -> null
            wrongChoices.isEmpty() -> "Add at least one wrong choice."
            (wrongChoices + answer).distinctBy(String::lowercase).size <= wrongChoices.size ->
                "Two choices are the same. Make each one different."
            else -> null
        }
    }
}
