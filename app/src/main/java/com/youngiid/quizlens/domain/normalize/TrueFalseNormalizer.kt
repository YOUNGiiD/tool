package com.youngiid.quizlens.domain.normalize

object TrueFalseNormalizer {

    private val FALSE_EXACT = setOf(
        "错", "错误", "不对", "不正确", "否", "不是", "假",
        "f", "false", "n", "no", "x", "×", "✗", "✘", "0", "b错", "b错误"
    )

    private val TRUE_EXACT = setOf(
        "对", "正确", "是", "真", "对的", "正确的",
        "t", "true", "y", "yes", "√", "✓", "✔", "1", "a对", "a正确"
    )

    /**
     * Parses semantic polarity of a True/False answer or screen option label.
     * Negative keywords are checked before positive keywords to prevent "不正确"
     * from matching "正确".
     */
    fun parsePolarity(raw: String): Boolean? {
        val cleaned = raw.trim()
            .lowercase()
            .replace(Regex("""[\s\.、\)）\(（\[\]【\]:：]"""), "")
        if (cleaned.isEmpty()) return null

        if (cleaned in FALSE_EXACT) return false
        if (cleaned in TRUE_EXACT) return true

        // Check negative indicators first
        if (cleaned.contains("不正确") || cleaned.contains("不对") ||
            cleaned.contains("错误") || cleaned.contains("×") ||
            cleaned.contains("✗") || cleaned.contains("false")
        ) {
            return false
        }
        if (cleaned.contains("正确") || cleaned.contains("√") ||
            cleaned.contains("✓") || cleaned.contains("true")
        ) {
            return true
        }
        return null
    }

    fun canonicalText(value: Boolean): String = if (value) "正确" else "错误"
}
