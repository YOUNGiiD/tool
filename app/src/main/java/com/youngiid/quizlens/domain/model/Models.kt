package com.youngiid.quizlens.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class QuestionType {
    SINGLE,
    MULTIPLE,
    TRUE_FALSE,
    SHORT_ANSWER;

    fun displayName(): String = when (this) {
        SINGLE -> "单选题"
        MULTIPLE -> "多选题"
        TRUE_FALSE -> "判断题"
        SHORT_ANSWER -> "简答题"
    }
}

@Serializable
data class OptionItem(
    val originalLabel: String,
    val rawText: String,
    val normText: String,
    val isCorrect: Boolean
)

data class QuestionRecord(
    val id: Long,
    val bankId: Long,
    val type: QuestionType,
    val stemRaw: String,
    val stemNorm: String,
    val isGenericStem: Boolean,
    val options: List<OptionItem>,
    val answerTexts: List<String>,
    val explanation: String? = null
)

data class QuestionBankSummary(
    val id: Long,
    val name: String,
    val sourceFileName: String,
    val questionCount: Int,
    val isActive: Boolean,
    val createdAt: Long
)

data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerY: Float get() = (top + bottom) / 2f

    fun union(other: ScreenRect): ScreenRect = ScreenRect(
        left = minOf(left, other.left),
        top = minOf(top, other.top),
        right = maxOf(right, other.right),
        bottom = maxOf(bottom, other.bottom)
    )

    fun offset(dx: Int, dy: Int): ScreenRect = ScreenRect(
        left = left + dx,
        top = top + dy,
        right = right + dx,
        bottom = bottom + dy
    )
}

data class ScreenOption(
    val label: String,
    val rawText: String,
    val normText: String,
    val bbox: ScreenRect
)

data class ParsedScreenQuestion(
    val stemRaw: String,
    val stemNorm: String,
    val options: List<ScreenOption>,
    val fullRawText: String,
    val fullNormText: String,
    val usedFallback: Boolean = false
)

data class MappedAnswerOption(
    val screenOption: ScreenOption,
    val matchedAnswerText: String,
    val similarity: Double
)

data class AnswerMappingResult(
    val matchedOptions: List<MappedAnswerOption>,
    val unmatchedAnswerTexts: List<String>,
    val trueFalseAnswer: Boolean? = null
)

enum class ConfidenceLevel {
    HIGH,
    MEDIUM,
    LOW
}

data class QuestionMatchCandidate(
    val question: QuestionRecord,
    val finalScore: Double,
    val stemScore: Double,
    val optionSetScore: Double,
    val confidence: ConfidenceLevel,
    val usedJointOptionSearch: Boolean,
    val answerMapping: AnswerMappingResult
)

data class SearchResponse(
    val candidates: List<QuestionMatchCandidate>,
    val recallTimeMs: Double,
    val rerankTimeMs: Double,
    val totalTimeMs: Double,
    val usedJointOptionSearch: Boolean
)
