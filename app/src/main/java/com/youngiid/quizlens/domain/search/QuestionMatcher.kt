package com.youngiid.quizlens.domain.search

import com.youngiid.quizlens.domain.model.ConfidenceLevel
import com.youngiid.quizlens.domain.model.ParsedScreenQuestion
import com.youngiid.quizlens.domain.model.QuestionMatchCandidate
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.model.SearchResponse
import com.youngiid.quizlens.domain.normalize.TextNormalizer

/**
 * Two-stage offline question matcher:
 * - Stage 1: IDF-weighted dual-channel 2-gram inverted index recall (< 5ms for 10k+ questions).
 *   Automatically switches to joint STEM + OPTION recall for short or high-DF generic stems
 *   (e.g. "下列说法正确的是").
 * - Stage 2: Fine-grained reranking combining Levenshtein similarity, character multiset cosine,
 *   bigram containment, and order-invariant option-set similarity, followed by content-based
 *   answer mapping.
 */
class QuestionMatcher(
    private val highConfidenceThreshold: Double = 0.78,
    private val mediumConfidenceThreshold: Double = 0.55,
    private val optionMatchThreshold: Double = AnswerMapper.DEFAULT_OPTION_MATCH_THRESHOLD
) {

    fun search(
        index: InMemoryBankIndex,
        query: ParsedScreenQuestion,
        topResultCount: Int = 3
    ): SearchResponse {
        val totalStart = System.nanoTime()
        if (index.size == 0) {
            return SearchResponse(emptyList(), 0.0, 0.0, 0.0, false)
        }

        val stemNorm = query.stemNorm
        val stemGrams = TextNormalizer.extractPackedBigrams(stemNorm)
        val screenOptions = query.options

        val optionGrams = extractUniqueOptionGrams(screenOptions)
        val avgStemIdf = index.averageStemIdf(stemGrams)

        // Decide whether we need joint STEM + OPTION search
        val isShortOrGeneric = TextNormalizer.isGenericOrShortStem(stemNorm) ||
            (stemNorm.length < 18 && avgStemIdf < 2.6f)
        val useJointOptionSearch = screenOptions.isNotEmpty() &&
            (isShortOrGeneric || query.usedFallback || stemGrams.size < 4)

        val recallTopK = if (useJointOptionSearch) 40 else 20

        val recallStart = System.nanoTime()
        val recalledDocIndices = if (query.usedFallback && screenOptions.isEmpty()) {
            val fullGrams = TextNormalizer.extractPackedBigrams(query.fullNormText)
            index.recallTopK(
                stemGrams = IntArray(0),
                optionGrams = IntArray(0),
                stemWeight = 0f,
                optionWeight = 0f,
                topK = 30,
                fullTextFallbackGrams = fullGrams
            )
        } else if (useJointOptionSearch) {
            index.recallTopK(
                stemGrams = stemGrams,
                optionGrams = optionGrams,
                stemWeight = 0.25f,
                optionWeight = 1.0f,
                topK = recallTopK
            )
        } else {
            index.recallTopK(
                stemGrams = stemGrams,
                optionGrams = optionGrams,
                stemWeight = 1.0f,
                optionWeight = if (optionGrams.isNotEmpty()) 0.30f else 0f,
                topK = recallTopK
            )
        }
        val recallEnd = System.nanoTime()

        val rerankStart = System.nanoTime()
        val scored = ArrayList<QuestionMatchCandidate>(recalledDocIndices.size)

        for (docIdx in recalledDocIndices) {
            val q = index.questions[docIdx]

            val stemScore = if (query.usedFallback && stemNorm.isEmpty()) {
                SimilarityMetrics.stemSimilarity(query.fullNormText, q.stemNorm)
            } else {
                val direct = SimilarityMetrics.stemSimilarity(stemNorm, q.stemNorm)
                // If screenshot contained unsegmented header/option text, containment on full text helps
                if (query.fullNormText.length > stemNorm.length) {
                    val fullContain = SimilarityMetrics.bigramContainment(q.stemNorm, query.fullNormText)
                    maxOf(direct, 0.70 * direct + 0.30 * fullContain)
                } else {
                    direct
                }
            }

            val optSetScore = if (screenOptions.isNotEmpty() && q.options.isNotEmpty()) {
                computeOptionSetSimilarity(screenOptions, q)
            } else {
                0.0
            }

            val finalScore = when {
                screenOptions.isEmpty() || q.options.isEmpty() -> stemScore
                useJointOptionSearch || q.isGenericStem -> 0.25 * stemScore + 0.75 * optSetScore
                else -> 0.72 * stemScore + 0.28 * optSetScore
            }.coerceIn(0.0, 1.0)

            val confidence = when {
                finalScore >= highConfidenceThreshold -> ConfidenceLevel.HIGH
                finalScore >= mediumConfidenceThreshold -> ConfidenceLevel.MEDIUM
                else -> ConfidenceLevel.LOW
            }

            val answerMapping = AnswerMapper.mapAnswers(q, screenOptions, optionMatchThreshold)
            scored.add(
                QuestionMatchCandidate(
                    question = q,
                    finalScore = finalScore,
                    stemScore = stemScore,
                    optionSetScore = optSetScore,
                    confidence = confidence,
                    usedJointOptionSearch = useJointOptionSearch || q.isGenericStem,
                    answerMapping = answerMapping
                )
            )
        }

        scored.sortByDescending { it.finalScore }
        val topResults = if (scored.size > topResultCount) {
            scored.subList(0, topResultCount)
        } else {
            scored
        }
        val rerankEnd = System.nanoTime()

        return SearchResponse(
            candidates = topResults,
            recallTimeMs = (recallEnd - recallStart) / 1_000_000.0,
            rerankTimeMs = (rerankEnd - rerankStart) / 1_000_000.0,
            totalTimeMs = (rerankEnd - totalStart) / 1_000_000.0,
            usedJointOptionSearch = useJointOptionSearch
        )
    }

    /**
     * Order-invariant option-set similarity: average over screen options of the best
     * matching option in the candidate question.
     */
    private fun computeOptionSetSimilarity(
        screenOptions: List<ScreenOption>,
        candidate: QuestionRecord
    ): Double {
        if (screenOptions.isEmpty() || candidate.options.isEmpty()) return 0.0
        var sum = 0.0
        var validCount = 0
        for (so in screenOptions) {
            if (so.normText.isEmpty()) continue
            var best = 0.0
            for (co in candidate.options) {
                if (co.normText.isEmpty()) continue
                val sim = SimilarityMetrics.optionSimilarity(so.normText, co.normText)
                if (sim > best) best = sim
            }
            sum += best
            validCount++
        }
        return if (validCount == 0) 0.0 else sum / validCount
    }

    private fun extractUniqueOptionGrams(screenOptions: List<ScreenOption>): IntArray {
        if (screenOptions.isEmpty()) return IntArray(0)
        val set = HashSet<Int>(64)
        for (opt in screenOptions) {
            if (opt.normText.isNotEmpty()) {
                for (g in TextNormalizer.extractPackedBigrams(opt.normText)) {
                    set.add(g)
                }
            }
        }
        return set.toIntArray()
    }
}
