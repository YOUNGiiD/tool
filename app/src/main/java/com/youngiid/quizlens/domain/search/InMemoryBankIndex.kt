package com.youngiid.quizlens.domain.search

import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import kotlin.math.ln

/**
 * Compact, zero-boxing in-memory dual-channel 2-gram inverted index for one active question bank.
 *
 * - Channel 0 (STEM): packed 32-bit 2-gram -> sorted compact doc indices (0 until N)
 * - Channel 1 (OPTION): packed 32-bit 2-gram -> sorted compact doc indices (0 until N)
 *
 * Precomputed IDF weights automatically down-weight high-frequency generic stem phrases
 * (e.g. "下列说法正确的是") while giving strong signal to distinctive domain terms and
 * option texts.
 */
class InMemoryBankIndex private constructor(
    val bankId: Long,
    val questions: Array<QuestionRecord>,
    private val stemPostings: HashMap<Int, IntArray>,
    private val optionPostings: HashMap<Int, IntArray>,
    private val stemIdf: HashMap<Int, Float>,
    private val optionIdf: HashMap<Int, Float>
) {
    val size: Int get() = questions.size

    fun averageStemIdf(grams: IntArray): Float {
        if (grams.isEmpty()) return 0f
        var sum = 0f
        var matched = 0
        for (g in grams) {
            val idf = stemIdf[g]
            if (idf != null) {
                sum += idf
                matched++
            }
        }
        return if (matched == 0) 0f else sum / matched
    }

    /**
     * Executes IDF-weighted dual-channel 2-gram recall in pure primitive arrays.
     * Returns compact doc indices ordered by descending recall score.
     */
    fun recallTopK(
        stemGrams: IntArray,
        optionGrams: IntArray,
        stemWeight: Float,
        optionWeight: Float,
        topK: Int,
        fullTextFallbackGrams: IntArray? = null
    ): IntArray {
        val n = questions.size
        if (n == 0 || topK <= 0) return IntArray(0)

        val scores = FloatArray(n)
        val touched = IntArray(n)
        var touchedCount = 0

        fun accumulate(grams: IntArray, postingsMap: HashMap<Int, IntArray>, idfMap: HashMap<Int, Float>, weight: Float) {
            if (weight <= 0f || grams.isEmpty()) return
            for (g in grams) {
                val list = postingsMap[g] ?: continue
                val w = (idfMap[g] ?: 1f) * weight
                for (docIdx in list) {
                    if (scores[docIdx] == 0f) {
                        touched[touchedCount++] = docIdx
                    }
                    scores[docIdx] += w
                }
            }
        }

        if (fullTextFallbackGrams != null && fullTextFallbackGrams.isNotEmpty()) {
            accumulate(fullTextFallbackGrams, stemPostings, stemIdf, 0.8f)
            accumulate(fullTextFallbackGrams, optionPostings, optionIdf, 0.6f)
        } else {
            accumulate(stemGrams, stemPostings, stemIdf, stemWeight)
            accumulate(optionGrams, optionPostings, optionIdf, optionWeight)
        }

        if (touchedCount == 0) return IntArray(0)

        val limit = minOf(topK, touchedCount)
        // Partial selection via min-heap style or direct sort when touchedCount is small.
        // For N <= 20,000, sorting touched indices or maintaining top-K array is sub-millisecond.
        val topIndices = IntArray(limit)
        val topScores = FloatArray(limit) { -1f }
        var filled = 0
        var minPos = 0

        for (i in 0 until touchedCount) {
            val idx = touched[i]
            val sc = scores[idx]
            if (filled < limit) {
                topIndices[filled] = idx
                topScores[filled] = sc
                if (sc < topScores[minPos]) {
                    minPos = filled
                }
                filled++
            } else if (sc > topScores[minPos]) {
                topIndices[minPos] = idx
                topScores[minPos] = sc
                // Recompute minPos
                var newMin = 0
                var newMinVal = topScores[0]
                for (j in 1 until limit) {
                    if (topScores[j] < newMinVal) {
                        newMinVal = topScores[j]
                        newMin = j
                    }
                }
                minPos = newMin
            }
        }

        // Insertion sort descending on the small top-K buffer (K <= 50)
        for (i in 1 until filled) {
            val keyIdx = topIndices[i]
            val keyScore = topScores[i]
            var j = i - 1
            while (j >= 0 && topScores[j] < keyScore) {
                topIndices[j + 1] = topIndices[j]
                topScores[j + 1] = topScores[j]
                j--
            }
            topIndices[j + 1] = keyIdx
            topScores[j + 1] = keyScore
        }

        return if (filled == limit) topIndices else topIndices.copyOf(filled)
    }

    /**
     * Exports compacted postings (mapping gram -> questionId array) for Room persistence.
     */
    fun exportRawPostings(): List<PersistedPosting> {
        val result = ArrayList<PersistedPosting>(stemPostings.size + optionPostings.size)
        for ((gram, docIndices) in stemPostings) {
            val ids = LongArray(docIndices.size) { questions[docIndices[it]].id }
            result.add(PersistedPosting(FIELD_STEM, gram, ids))
        }
        for ((gram, docIndices) in optionPostings) {
            val ids = LongArray(docIndices.size) { questions[docIndices[it]].id }
            result.add(PersistedPosting(FIELD_OPTION, gram, ids))
        }
        return result
    }

    data class PersistedPosting(
        val fieldType: Int,
        val gramCode: Int,
        val questionIds: LongArray
    )

    companion object {
        const val FIELD_STEM = 0
        const val FIELD_OPTION = 1

        /**
         * Builds the dual-channel inverted index directly from a list of questions.
         */
        fun build(bankId: Long, questionList: List<QuestionRecord>): InMemoryBankIndex {
            val n = questionList.size
            val arr = questionList.toTypedArray()

            val stemBuilder = HashMap<Int, IntListBuilder>(n * 2)
            val optBuilder = HashMap<Int, IntListBuilder>(n * 2)

            for (docIdx in 0 until n) {
                val q = arr[docIdx]
                val stemGrams = TextNormalizer.extractPackedBigrams(q.stemNorm)
                for (g in stemGrams) {
                    stemBuilder.getOrPut(g) { IntListBuilder() }.add(docIdx)
                }

                // Collect unique option bigrams per question so a repeated word across 4 options
                // only increments this question's DF once.
                if (q.options.isNotEmpty()) {
                    val optGramsSet = HashSet<Int>(32)
                    for (opt in q.options) {
                        if (opt.normText.isNotEmpty()) {
                            for (g in TextNormalizer.extractPackedBigrams(opt.normText)) {
                                optGramsSet.add(g)
                            }
                        }
                    }
                    for (g in optGramsSet) {
                        optBuilder.getOrPut(g) { IntListBuilder() }.add(docIdx)
                    }
                }
            }

            val stemPostings = HashMap<Int, IntArray>(stemBuilder.size)
            val stemIdf = HashMap<Int, Float>(stemBuilder.size)
            val nDouble = n.toDouble().coerceAtLeast(1.0)
            for ((g, list) in stemBuilder) {
                val compact = list.toIntArray()
                stemPostings[g] = compact
                stemIdf[g] = ln(1.0 + nDouble / (compact.size + 1.0)).toFloat()
            }

            val optPostings = HashMap<Int, IntArray>(optBuilder.size)
            val optIdf = HashMap<Int, Float>(optBuilder.size)
            for ((g, list) in optBuilder) {
                val compact = list.toIntArray()
                optPostings[g] = compact
                optIdf[g] = ln(1.0 + nDouble / (compact.size + 1.0)).toFloat()
            }

            return InMemoryBankIndex(
                bankId = bankId,
                questions = arr,
                stemPostings = stemPostings,
                optionPostings = optPostings,
                stemIdf = stemIdf,
                optionIdf = optIdf
            )
        }

        /**
         * Hydrates the in-memory index directly from persisted SQLite posting blobs
         * without re-tokenizing text on app startup.
         */
        fun fromPersisted(
            bankId: Long,
            questionList: List<QuestionRecord>,
            postings: List<PersistedPosting>
        ): InMemoryBankIndex {
            if (postings.isEmpty()) {
                return build(bankId, questionList)
            }
            val n = questionList.size
            val arr = questionList.toTypedArray()
            val idToDocIdx = HashMap<Long, Int>(n * 2)
            for (i in 0 until n) {
                idToDocIdx[arr[i].id] = i
            }

            val stemPostings = HashMap<Int, IntArray>()
            val optPostings = HashMap<Int, IntArray>()
            val stemIdf = HashMap<Int, Float>()
            val optIdf = HashMap<Int, Float>()
            val nDouble = n.toDouble().coerceAtLeast(1.0)

            for (p in postings) {
                val mapped = IntArray(p.questionIds.size)
                var count = 0
                for (qid in p.questionIds) {
                    val docIdx = idToDocIdx[qid]
                    if (docIdx != null) {
                        mapped[count++] = docIdx
                    }
                }
                if (count == 0) continue
                val compact = if (count == mapped.size) mapped else mapped.copyOf(count)
                val idf = ln(1.0 + nDouble / (compact.size + 1.0)).toFloat()
                if (p.fieldType == FIELD_STEM) {
                    stemPostings[p.gramCode] = compact
                    stemIdf[p.gramCode] = idf
                } else {
                    optPostings[p.gramCode] = compact
                    optIdf[p.gramCode] = idf
                }
            }

            return InMemoryBankIndex(
                bankId = bankId,
                questions = arr,
                stemPostings = stemPostings,
                optionPostings = optPostings,
                stemIdf = stemIdf,
                optionIdf = optIdf
            )
        }
    }

    private class IntListBuilder(initialCapacity: Int = 4) {
        private var data = IntArray(initialCapacity)
        private var size = 0

        fun add(value: Int) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toIntArray(): IntArray = if (size == data.size) data else data.copyOf(size)
    }
}
