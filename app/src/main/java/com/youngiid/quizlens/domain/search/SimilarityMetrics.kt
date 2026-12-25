package com.youngiid.quizlens.domain.search

import com.youngiid.quizlens.domain.normalize.TextNormalizer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object SimilarityMetrics {

    /**
     * Normalized Levenshtein similarity in [0.0, 1.0].
     * Uses O(min(|a|, |b|)) memory to keep GC pressure negligible during reranking.
     */
    fun levenshteinSimilarity(a: String, b: String): Double {
        if (a == b) return if (a.isEmpty()) 0.0 else 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0

        val shortStr: String
        val longStr: String
        if (a.length <= b.length) {
            shortStr = a
            longStr = b
        } else {
            shortStr = b
            longStr = a
        }

        val m = shortStr.length
        val n = longStr.length
        var prev = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)

        for (i in 1..n) {
            curr[0] = i
            val lc = longStr[i - 1]
            for (j in 1..m) {
                val cost = if (lc == shortStr[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }

        val distance = prev[m]
        return (1.0 - distance.toDouble() / max(m, n).toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * Character multiset cosine similarity in [0.0, 1.0].
     * Robust against extraneous screenshot noise or minor word-order shifts.
     */
    fun charCosineSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0

        val freqA = HashMap<Char, Int>(a.length)
        for (c in a) {
            freqA[c] = (freqA[c] ?: 0) + 1
        }
        val freqB = HashMap<Char, Int>(b.length)
        for (c in b) {
            freqB[c] = (freqB[c] ?: 0) + 1
        }

        var dot = 0.0
        var normA = 0.0
        for ((ch, countA) in freqA) {
            normA += countA.toDouble() * countA.toDouble()
            val countB = freqB[ch]
            if (countB != null) {
                dot += countA.toDouble() * countB.toDouble()
            }
        }
        if (dot == 0.0) return 0.0

        var normB = 0.0
        for (countB in freqB.values) {
            normB += countB.toDouble() * countB.toDouble()
        }
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0.0, 1.0)
    }

    /**
     * Fraction of target's unique 2-grams contained in container.
     * Protects accuracy when the OCR screen text includes extra header/footer junk
     * surrounding the actual question stem.
     */
    fun bigramContainment(target: String, container: String): Double {
        if (target.isEmpty() || container.isEmpty()) return 0.0
        if (target == container) return 1.0
        val targetGrams = TextNormalizer.extractPackedBigrams(target)
        val containerGrams = TextNormalizer.extractPackedBigrams(container)
        if (targetGrams.isEmpty() || containerGrams.isEmpty()) return 0.0

        // Both arrays are sorted ascending -> linear two-pointer intersection
        var i = 0
        var j = 0
        var hits = 0
        while (i < targetGrams.size && j < containerGrams.size) {
            val tg = targetGrams[i]
            val cg = containerGrams[j]
            when {
                tg == cg -> {
                    hits++
                    i++
                    j++
                }
                tg < cg -> i++
                else -> j++
            }
        }
        return hits.toDouble() / targetGrams.size.toDouble()
    }

    /**
     * Combined stem similarity fusing Levenshtein (OCR typos), char cosine (extra noise),
     * and bigram containment (screen capture contains extra prefix/suffix text).
     */
    fun stemSimilarity(queryStemNorm: String, docStemNorm: String): Double {
        if (queryStemNorm.isEmpty() || docStemNorm.isEmpty()) return 0.0
        if (queryStemNorm == docStemNorm) return 1.0
        val lev = levenshteinSimilarity(queryStemNorm, docStemNorm)
        val cos = charCosineSimilarity(queryStemNorm, docStemNorm)
        val contain = bigramContainment(docStemNorm, queryStemNorm)
        return (0.45 * lev + 0.35 * cos + 0.20 * contain).coerceIn(0.0, 1.0)
    }

    /**
     * Combined option text similarity used for both option-set reranking and
     * shuffled answer mapping.
     */
    fun optionSimilarity(screenOptNorm: String, dbOptNorm: String): Double {
        if (screenOptNorm.isEmpty() || dbOptNorm.isEmpty()) return 0.0
        if (screenOptNorm == dbOptNorm) return 1.0
        val lev = levenshteinSimilarity(screenOptNorm, dbOptNorm)
        val cos = charCosineSimilarity(screenOptNorm, dbOptNorm)
        val contain = max(
            bigramContainment(dbOptNorm, screenOptNorm),
            bigramContainment(screenOptNorm, dbOptNorm)
        )
        return (0.50 * lev + 0.35 * cos + 0.15 * contain).coerceIn(0.0, 1.0)
    }
}
