package com.youngiid.quizlens.domain.normalize

object TextNormalizer {

    private val LEADING_NOISE_REGEX = Regex(
        """^\s*(?:第\s*\d+\s*题[\.、:：\s]*|\d+\s*[\.、\)）:：]\s*|[\(（【\[]\s*(?:单选|多选|判断|不定项|单选题|多选题|判断题|是非题|填空题?|简答题?)\s*[\)）】\]]\s*|\d+\s*/\s*\d+\s*)+"""
    )

    private val LEADING_OPTION_PREFIX_REGEX = Regex(
        """^\s*(?:[\(（\[]?\s*[A-Fa-f]\s*[\)）\]\.、:：\s]+|[Ⓐ-Ⓕ]\s*)"""
    )

    private val GENERIC_STEM_PATTERNS = listOf(
        "下列说法正确的是",
        "下列说法不正确的是",
        "下列说法错误的是",
        "以下说法正确的是",
        "以下说法不正确的是",
        "以下说法错误的是",
        "下列描述正确的是",
        "下列描述不正确的是",
        "下列描述错误的是",
        "下列表述正确的是",
        "下列表述不正确的是",
        "下列表述错误的是",
        "下列叙述正确的是",
        "下列叙述不正确的是",
        "下列叙述错误的是",
        "下列选项正确的是",
        "下列选项不正确的是",
        "下列选项错误的是",
        "以下选项正确的是",
        "以下选项错误的是",
        "正确的是",
        "不正确的是",
        "错误的是"
    )

    /**
     * Converts full-width ASCII / spaces to half-width, lowercases ASCII letters,
     * and keeps only CJK Unified Ideographs, ASCII letters, and ASCII digits.
     */
    fun normalize(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (i in raw.indices) {
            val c = toHalfWidth(raw[i])
            when {
                c in '\u4E00'..'\u9FFF' -> sb.append(c)
                c in '0'..'9' -> sb.append(c)
                c in 'a'..'z' -> sb.append(c)
                c in 'A'..'Z' -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    fun normalizeStem(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = raw.trim()
        // Repeatedly strip combined prefixes like "12. 【单选题】 ..."
        repeat(3) {
            val next = LEADING_NOISE_REGEX.replace(cleaned, "").trimStart()
            if (next == cleaned) return@repeat
            cleaned = next
        }
        return normalize(cleaned)
    }

    fun normalizeOption(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = LEADING_OPTION_PREFIX_REGEX.replace(raw.trim(), "")
        return normalize(stripped)
    }

    fun stripOptionPrefixRaw(raw: String): String {
        return LEADING_OPTION_PREFIX_REGEX.replace(raw.trim(), "").trim()
    }

    /**
     * Detects short or generic stems like "下列说法正确的是" where stem-only
     * retrieval cannot disambiguate candidates and joint option search is required.
     */
    fun isGenericOrShortStem(stemNorm: String): Boolean {
        if (stemNorm.length <= 12) return true
        for (pattern in GENERIC_STEM_PATTERNS) {
            if (stemNorm == pattern) return true
            if (stemNorm.endsWith(pattern) && stemNorm.length - pattern.length <= 4) {
                return true
            }
        }
        return false
    }

    /**
     * Extracts deduplicated 32-bit packed 2-grams from a normalized string.
     * For single-character strings (e.g. "对", "错"), emits a single packed unigram.
     */
    fun extractPackedBigrams(normText: String): IntArray {
        val len = normText.length
        if (len == 0) return IntArray(0)
        if (len == 1) {
            return intArrayOf(packGram(normText[0], '\u0000'))
        }
        val count = len - 1
        val raw = IntArray(count)
        for (i in 0 until count) {
            raw[i] = packGram(normText[i], normText[i + 1])
        }
        raw.sort()
        var unique = 1
        for (i in 1 until count) {
            if (raw[i] != raw[unique - 1]) {
                raw[unique++] = raw[i]
            }
        }
        return if (unique == count) raw else raw.copyOf(unique)
    }

    fun packGram(c1: Char, c2: Char): Int = (c1.code shl 16) or (c2.code and 0xFFFF)

    private fun toHalfWidth(c: Char): Char = when {
        c == '\u3000' -> ' '
        c in '\uFF01'..'\uFF5E' -> (c.code - 0xFEE0).toChar()
        else -> c
    }
}
