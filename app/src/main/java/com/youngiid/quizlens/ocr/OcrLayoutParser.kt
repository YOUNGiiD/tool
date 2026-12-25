package com.youngiid.quizlens.ocr

import com.youngiid.quizlens.domain.model.ParsedScreenQuestion
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.normalize.TrueFalseNormalizer
import kotlin.math.abs

/**
 * Page-agnostic OCR layout parser.
 * Clusters OCR lines by vertical geometry, detects option anchors (A./B./C./D./A-/Ⓐ or
 * True/False polarity buttons), merges multiline options with union bounding boxes, and
 * falls back cleanly when non-standard layouts lack explicit option prefixes.
 */
object OcrLayoutParser {

    private val OPTION_ANCHOR_REGEX = Regex(
        """^\s*(?:[\(（\[]?\s*([A-Fa-f])\s*[\)）\]\.\-、:：]\s*(.*)|([A-Fa-f])\s+(.+)|([Ⓐ-Ⓕ])\s*(.*))$"""
    )

    private val INLINE_SECOND_OPTION_REGEX = Regex(
        """\s{2,}(?=[\(（\[]?[B-Fb-f][\)）\]\.\-、:：\s])"""
    )

    private val STATUS_BAR_NOISE_REGEX = Regex(
        """^(?:\d{1,2}:\d{2}|[45]G|Wi-?Fi|\d{1,3}%|中国移动|中国联通|中国电信|HD|VoLTE)$""",
        RegexOption.IGNORE_CASE
    )

    private val CIRCLE_TO_LETTER = mapOf(
        "Ⓐ" to "A", "Ⓑ" to "B", "Ⓒ" to "C", "Ⓓ" to "D", "Ⓔ" to "E", "Ⓕ" to "F"
    )

    fun parse(
        rawLines: List<OcrTextLine>,
        roiOffsetX: Int = 0,
        roiOffsetY: Int = 0
    ): ParsedScreenQuestion {
        val shifted = rawLines
            .map { line ->
                OcrTextLine(
                    text = line.text.trim(),
                    bbox = line.bbox.offset(roiOffsetX, roiOffsetY)
                )
            }
            .filter { it.text.isNotEmpty() && !STATUS_BAR_NOISE_REGEX.matches(it.text) }

        if (shifted.isEmpty()) {
            return ParsedScreenQuestion("", "", emptyList(), "", "", usedFallback = true)
        }

        val logicalLines = clusterIntoLogicalLines(shifted)
        val fullRaw = logicalLines.joinToString("\n") { it.text }
        val fullNorm = TextNormalizer.normalize(fullRaw)

        // Expand lines that contain two short options side-by-side (e.g. "A. 正确   B. 错误")
        val expandedLines = expandInlineSideBySideOptions(logicalLines)

        // Pass 1: Standard letter-prefixed option anchors (A./B./C./D./E./F.)
        val anchorMatches = expandedLines.map { line -> matchOptionAnchor(line.text) }
        val firstAnchorIndex = anchorMatches.indexOfFirst { it != null }
        val anchorCount = anchorMatches.count { it != null }

        if (firstAnchorIndex >= 0 && anchorCount >= 2) {
            val stemLines = expandedLines.subList(0, firstAnchorIndex)
            val stemRaw = stemLines.joinToString("") { it.text }.trim()

            val options = mutableListOf<ScreenOption>()
            var currentLabel: String? = null
            val currentText = StringBuilder()
            var currentBox: ScreenRect? = null

            fun flushOption() {
                val lbl = currentLabel ?: return
                val raw = currentText.toString().trim()
                val box = currentBox ?: return
                if (raw.isNotEmpty()) {
                    options.add(
                        ScreenOption(
                            label = lbl,
                            rawText = raw,
                            normText = TextNormalizer.normalizeOption(raw),
                            bbox = box
                        )
                    )
                }
            }

            // Stop absorbing trailing footer buttons (e.g., "上一题 / 下一题 / 提交") if huge vertical gap
            val medianHeight = medianLineHeight(expandedLines)
            var lastOptionBottom = expandedLines[firstAnchorIndex].bbox.bottom

            for (i in firstAnchorIndex until expandedLines.size) {
                val line = expandedLines[i]
                val anchor = anchorMatches[i]
                if (anchor != null) {
                    flushOption()
                    currentLabel = anchor.first
                    currentText.setLength(0)
                    currentText.append(anchor.second)
                    currentBox = line.bbox
                    lastOptionBottom = line.bbox.bottom
                } else if (currentLabel != null) {
                    val gap = line.bbox.top - lastOptionBottom
                    // Stop if there is a very large vertical gap or UI navigation footer text
                    if (gap > medianHeight * 3.5f || isFooterButtonNoise(line.text)) {
                        break
                    }
                    if (currentText.isNotEmpty()) currentText.append(" ")
                    currentText.append(line.text)
                    currentBox = currentBox?.union(line.bbox) ?: line.bbox
                    lastOptionBottom = maxOf(lastOptionBottom, line.bbox.bottom)
                }
            }
            flushOption()

            if (options.isNotEmpty()) {
                val stemNorm = TextNormalizer.normalizeStem(stemRaw)
                return ParsedScreenQuestion(
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    options = options,
                    fullRawText = fullRaw,
                    fullNormText = fullNorm,
                    usedFallback = stemNorm.isEmpty()
                )
            }
        }

        // Pass 2: True/False buttons without A/B prefixes (e.g. standalone "正确" / "错误" lines)
        val tfIndices = expandedLines.mapIndexedNotNull { idx, line ->
            val pol = TrueFalseNormalizer.parsePolarity(line.text)
            if (pol != null && line.text.length <= 6) idx to pol else null
        }
        if (tfIndices.size >= 2 && tfIndices.map { it.second }.toSet().size == 2) {
            val firstTfIdx = tfIndices.first().first
            val stemRaw = expandedLines.subList(0, firstTfIdx).joinToString("") { it.text }.trim()
            val tfOptions = tfIndices.take(2).mapIndexed { i, (lineIdx, _) ->
                val line = expandedLines[lineIdx]
                ScreenOption(
                    label = ('A'.code + i).toChar().toString(),
                    rawText = line.text,
                    normText = TextNormalizer.normalizeOption(line.text),
                    bbox = line.bbox
                )
            }
            val stemNorm = TextNormalizer.normalizeStem(stemRaw)
            if (stemNorm.isNotEmpty()) {
                return ParsedScreenQuestion(
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    options = tfOptions,
                    fullRawText = fullRaw,
                    fullNormText = fullNorm,
                    usedFallback = false
                )
            }
        }

        // Pass 3: Fallback — unable to cleanly detect option anchors (e.g. dual-column or no prefix).
        // Treat the entire ROI text as query text for full-text joint retrieval.
        val cleanedStemNorm = TextNormalizer.normalizeStem(fullRaw)
        return ParsedScreenQuestion(
            stemRaw = fullRaw,
            stemNorm = cleanedStemNorm,
            options = emptyList(),
            fullRawText = fullRaw,
            fullNormText = fullNorm,
            usedFallback = true
        )
    }

    private fun clusterIntoLogicalLines(lines: List<OcrTextLine>): List<OcrTextLine> {
        val sorted = lines.sortedWith(compareBy<OcrTextLine> { it.bbox.top }.thenBy { it.bbox.left })
        val medianH = medianLineHeight(sorted).coerceAtLeast(12f)
        val yTolerance = medianH * 0.52f

        val clusters = mutableListOf<MutableList<OcrTextLine>>()
        for (line in sorted) {
            val matchedCluster = clusters.lastOrNull { cluster ->
                val avgCenterY = cluster.map { it.bbox.centerY }.average().toFloat()
                abs(line.bbox.centerY - avgCenterY) <= yTolerance
            }
            if (matchedCluster != null) {
                matchedCluster.add(line)
            } else {
                clusters.add(mutableListOf(line))
            }
        }

        val result = ArrayList<OcrTextLine>(clusters.size)
        for (cluster in clusters) {
            val ordered = cluster.sortedBy { it.bbox.left }
            if (ordered.size >= 2 && ordered.drop(1).any { shouldKeepSplitHorizontally(ordered[0], it) }) {
                result.addAll(ordered)
            } else {
                val joinedText = ordered.joinToString(" ") { it.text }
                val unionBox = ordered.map { it.bbox }.reduce { acc, r -> acc.union(r) }
                result.add(OcrTextLine(joinedText, unionBox))
            }
        }
        return result
    }

    private fun shouldKeepSplitHorizontally(left: OcrTextLine, right: OcrTextLine): Boolean {
        val leftAnchor = matchOptionAnchor(left.text)
        val rightAnchor = matchOptionAnchor(right.text)
        if (leftAnchor != null && rightAnchor != null) return true

        val leftTf = TrueFalseNormalizer.parsePolarity(left.text)
        val rightTf = TrueFalseNormalizer.parsePolarity(right.text)
        if (leftTf != null && rightTf != null && leftTf != rightTf &&
            left.text.length <= 6 && right.text.length <= 6
        ) {
            return true
        }
        return false
    }

    private fun expandInlineSideBySideOptions(lines: List<OcrTextLine>): List<OcrTextLine> {
        val out = ArrayList<OcrTextLine>(lines.size)
        for (line in lines) {
            val parts = line.text.split(INLINE_SECOND_OPTION_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2 && parts.all { matchOptionAnchor(it) != null }) {
                val widthPerPart = (line.bbox.width / parts.size).coerceAtLeast(1)
                for ((i, part) in parts.withIndex()) {
                    val subLeft = line.bbox.left + i * widthPerPart
                    val subRight = if (i == parts.lastIndex) line.bbox.right else subLeft + widthPerPart
                    out.add(
                        OcrTextLine(
                            text = part,
                            bbox = ScreenRect(subLeft, line.bbox.top, subRight, line.bbox.bottom)
                        )
                    )
                }
            } else {
                out.add(line)
            }
        }
        return out
    }

    private fun matchOptionAnchor(text: String): Pair<String, String>? {
        val m = OPTION_ANCHOR_REGEX.matchEntire(text.trim()) ?: return null
        val letter1 = m.groupValues[1]
        if (letter1.isNotEmpty()) {
            return letter1.uppercase() to m.groupValues[2].trim()
        }
        val letter2 = m.groupValues[3]
        if (letter2.isNotEmpty()) {
            return letter2.uppercase() to m.groupValues[4].trim()
        }
        val circle = m.groupValues[5]
        if (circle.isNotEmpty()) {
            val mapped = CIRCLE_TO_LETTER[circle] ?: return null
            return mapped to m.groupValues[6].trim()
        }
        return null
    }

    private fun medianLineHeight(lines: List<OcrTextLine>): Float {
        if (lines.isEmpty()) return 24f
        val heights = lines.map { it.bbox.height.coerceAtLeast(1) }.sorted()
        return heights[heights.size / 2].toFloat()
    }

    private fun isFooterButtonNoise(text: String): Boolean {
        val t = text.trim()
        if (t.length > 16) return false
        return t == "上一题" || t == "下一题" || t == "提交" || t == "交卷" ||
            t == "答题卡" || t == "收藏" || t == "查看解析" ||
            (t.contains("上一题") && t.contains("下一题"))
    }
}
