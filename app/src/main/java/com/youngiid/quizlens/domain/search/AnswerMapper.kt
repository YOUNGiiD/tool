package com.youngiid.quizlens.domain.search

import com.youngiid.quizlens.domain.model.AnswerMappingResult
import com.youngiid.quizlens.domain.model.MappedAnswerOption
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.normalize.TrueFalseNormalizer

/**
 * Content-based answer mapper that resolves the correct screen options by matching
 * canonical answer texts (NOT stored A/B/C/D letters) against the OCR-extracted screen options.
 * Completely immune to shuffled option ordering.
 */
object AnswerMapper {

    const val DEFAULT_OPTION_MATCH_THRESHOLD = 0.55

    fun mapAnswers(
        question: QuestionRecord,
        screenOptions: List<ScreenOption>,
        matchThreshold: Double = DEFAULT_OPTION_MATCH_THRESHOLD
    ): AnswerMappingResult {
        return when (question.type) {
            QuestionType.TRUE_FALSE -> mapTrueFalse(question, screenOptions)
            QuestionType.SHORT_ANSWER -> AnswerMappingResult(
                matchedOptions = emptyList(),
                unmatchedAnswerTexts = question.answerTexts
            )
            QuestionType.SINGLE -> mapSingleChoice(question, screenOptions, matchThreshold)
            QuestionType.MULTIPLE -> mapMultipleChoice(question, screenOptions, matchThreshold)
        }
    }

    private fun mapTrueFalse(
        question: QuestionRecord,
        screenOptions: List<ScreenOption>
    ): AnswerMappingResult {
        val expectedPolarity = question.answerTexts
            .firstNotNullOfOrNull { TrueFalseNormalizer.parsePolarity(it) }
            ?: question.options.firstOrNull { it.isCorrect }?.let { TrueFalseNormalizer.parsePolarity(it.rawText) }

        if (expectedPolarity == null) {
            return mapSingleChoice(question, screenOptions, DEFAULT_OPTION_MATCH_THRESHOLD)
        }

        val canonicalText = TrueFalseNormalizer.canonicalText(expectedPolarity)
        val matched = screenOptions.firstOrNull { opt ->
            TrueFalseNormalizer.parsePolarity(opt.rawText) == expectedPolarity
        }

        return if (matched != null) {
            AnswerMappingResult(
                matchedOptions = listOf(
                    MappedAnswerOption(
                        screenOption = matched,
                        matchedAnswerText = canonicalText,
                        similarity = 1.0
                    )
                ),
                unmatchedAnswerTexts = emptyList(),
                trueFalseAnswer = expectedPolarity
            )
        } else {
            AnswerMappingResult(
                matchedOptions = emptyList(),
                unmatchedAnswerTexts = listOf(canonicalText),
                trueFalseAnswer = expectedPolarity
            )
        }
    }

    private fun mapSingleChoice(
        question: QuestionRecord,
        screenOptions: List<ScreenOption>,
        threshold: Double
    ): AnswerMappingResult {
        val targetRaw = question.answerTexts.firstOrNull()
            ?: question.options.firstOrNull { it.isCorrect }?.rawText
            ?: return AnswerMappingResult(emptyList(), emptyList())

        if (screenOptions.isEmpty()) {
            return AnswerMappingResult(emptyList(), listOf(targetRaw))
        }

        val targetNorm = TextNormalizer.normalizeOption(targetRaw)
        var bestOpt: ScreenOption? = null
        var bestSim = -1.0

        for (opt in screenOptions) {
            val sim = SimilarityMetrics.optionSimilarity(opt.normText, targetNorm)
            if (sim > bestSim) {
                bestSim = sim
                bestOpt = opt
            }
        }

        return if (bestOpt != null && bestSim >= threshold) {
            AnswerMappingResult(
                matchedOptions = listOf(
                    MappedAnswerOption(
                        screenOption = bestOpt,
                        matchedAnswerText = targetRaw,
                        similarity = bestSim
                    )
                ),
                unmatchedAnswerTexts = emptyList()
            )
        } else {
            AnswerMappingResult(
                matchedOptions = emptyList(),
                unmatchedAnswerTexts = listOf(targetRaw)
            )
        }
    }

    /**
     * One-to-one greedy maximum-weight bipartite matching between standard answer texts
     * and OCR screen options, ensuring two distinct answers never map to the same screen option.
     */
    private fun mapMultipleChoice(
        question: QuestionRecord,
        screenOptions: List<ScreenOption>,
        threshold: Double
    ): AnswerMappingResult {
        val answerRawList = question.answerTexts.ifEmpty {
            question.options.filter { it.isCorrect }.map { it.rawText }
        }
        if (answerRawList.isEmpty()) {
            return AnswerMappingResult(emptyList(), emptyList())
        }
        if (screenOptions.isEmpty()) {
            return AnswerMappingResult(emptyList(), answerRawList)
        }

        val answerNormList = answerRawList.map { TextNormalizer.normalizeOption(it) }

        data class PairScore(val ansIdx: Int, val optIdx: Int, val sim: Double)

        val pairs = ArrayList<PairScore>(answerRawList.size * screenOptions.size)
        for (aIdx in answerNormList.indices) {
            val ansNorm = answerNormList[aIdx]
            for (oIdx in screenOptions.indices) {
                val sim = SimilarityMetrics.optionSimilarity(screenOptions[oIdx].normText, ansNorm)
                if (sim >= threshold) {
                    pairs.add(PairScore(aIdx, oIdx, sim))
                }
            }
        }
        pairs.sortByDescending { it.sim }

        val usedAnswers = BooleanArray(answerRawList.size)
        val usedOptions = BooleanArray(screenOptions.size)
        val matched = ArrayList<MappedAnswerOption>(answerRawList.size)

        for (pair in pairs) {
            if (!usedAnswers[pair.ansIdx] && !usedOptions[pair.optIdx]) {
                usedAnswers[pair.ansIdx] = true
                usedOptions[pair.optIdx] = true
                matched.add(
                    MappedAnswerOption(
                        screenOption = screenOptions[pair.optIdx],
                        matchedAnswerText = answerRawList[pair.ansIdx],
                        similarity = pair.sim
                    )
                )
            }
        }

        // Keep screen option order (A, B, C, D...) for clean display
        val orderByLabel = screenOptions.withIndex().associate { it.value to it.index }
        matched.sortBy { orderByLabel[it.screenOption] ?: Int.MAX_VALUE }

        val unmatched = ArrayList<String>()
        for (aIdx in answerRawList.indices) {
            if (!usedAnswers[aIdx]) {
                unmatched.add(answerRawList[aIdx])
            }
        }

        return AnswerMappingResult(
            matchedOptions = matched,
            unmatchedAnswerTexts = unmatched
        )
    }
}
