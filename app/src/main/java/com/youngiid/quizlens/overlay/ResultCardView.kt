package com.youngiid.quizlens.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.youngiid.quizlens.domain.model.ConfidenceLevel
import com.youngiid.quizlens.domain.model.QuestionMatchCandidate
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.model.SearchResponse
import java.util.Locale

/**
 * Draggable floating result card showing mapped screen answer letters, canonical answer text,
 * confidence badge, timing telemetry, candidate switching (Top 1..3), and quick bank toggle.
 */
@SuppressLint("ViewConstructor")
class ResultCardView(
    context: Context,
    private val onDragMove: (dx: Int, dy: Int) -> Unit,
    private val onSelectCandidate: (QuestionMatchCandidate) -> Unit,
    private val onSwitchBank: () -> Unit,
    private val onToggleRoi: () -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    private val bankTitleView: TextView
    private val confidenceChip: TextView
    private val answerBannerView: TextView
    private val answerDetailView: TextView
    private val stemPreviewView: TextView
    private val warningView: TextView
    private val metaView: TextView
    private val candidatesRow: LinearLayout

    private var currentCandidates: List<QuestionMatchCandidate> = emptyList()
    private var selectedIndex: Int = 0

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#F5FFFFFF"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#DDE0E5"))
        }
        elevation = dp(8).toFloat()
        setPadding(dp(12), dp(10), dp(12), dp(10))

        // Top drag header
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        bankTitleView = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#37474F"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onSwitchBank() }
        }

        confidenceChip = TextView(context).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(7), dp(2), dp(7), dp(2))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            }
        }

        val roiBtn = makeHeaderPill("选区") { onToggleRoi() }
        val closeBtn = makeHeaderPill("×") { onClose() }

        header.addView(bankTitleView)
        header.addView(confidenceChip)
        header.addView(roiBtn)
        header.addView(closeBtn)
        attachDragHandle(header)
        addView(header)

        // Primary answer banner
        answerBannerView = TextView(context).apply {
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1B5E20"))
            setPadding(0, dp(6), 0, dp(2))
        }
        addView(answerBannerView)

        // Scrollable detail container
        val scroll = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        }
        val contentBox = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        answerDetailView = TextView(context).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#212121"))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        contentBox.addView(answerDetailView)

        warningView = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#D84315"))
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }
        contentBox.addView(warningView)

        stemPreviewView = TextView(context).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#616161"))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(5), 0, 0)
        }
        contentBox.addView(stemPreviewView)

        scroll.addView(contentBox)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            // Cap height so the card never covers the whole quiz screen
        })

        // Candidate switcher pills (Top 1 / Top 2 / Top 3)
        candidatesRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        addView(candidatesRow)

        metaView = TextView(context).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#78909C"))
            setPadding(0, dp(4), 0, 0)
        }
        addView(metaView)
    }

    fun showStatus(bankName: String, message: String, isError: Boolean = false) {
        bankTitleView.text = "题库：$bankName ▾"
        setConfidenceChip(if (isError) "提示" else "识别中", if (isError) "#D84315" else "#1565C0")
        answerBannerView.text = message
        answerBannerView.setTextColor(if (isError) Color.parseColor("#C62828") else Color.parseColor("#1565C0"))
        answerDetailView.text = ""
        warningView.visibility = View.GONE
        stemPreviewView.text = ""
        candidatesRow.visibility = View.GONE
        metaView.text = ""
        currentCandidates = emptyList()
    }

    fun showSearchResult(
        bankName: String,
        response: SearchResponse,
        ocrMs: Double
    ) {
        bankTitleView.text = "题库：$bankName ▾"
        currentCandidates = response.candidates
        selectedIndex = 0

        if (response.candidates.isEmpty()) {
            setConfidenceChip("未命中", "#757575")
            answerBannerView.text = "未匹配到题目"
            answerBannerView.setTextColor(Color.parseColor("#C62828"))
            answerDetailView.text = "请尝试双击悬浮球框定题目区域，或点击顶部切换题库。"
            warningView.visibility = View.GONE
            stemPreviewView.text = ""
            candidatesRow.visibility = View.GONE
            metaView.text = String.format(
                Locale.US,
                "OCR %.0fms · 检索 %.1fms",
                ocrMs,
                response.totalTimeMs
            )
            return
        }

        renderCandidate(response.candidates[0], response, ocrMs)
        rebuildCandidatePills(response, ocrMs)
    }

    private fun renderCandidate(
        candidate: QuestionMatchCandidate,
        response: SearchResponse,
        ocrMs: Double
    ) {
        val pct = (candidate.finalScore * 100).toInt()
        when (candidate.confidence) {
            ConfidenceLevel.HIGH -> setConfidenceChip("高置信 $pct%", "#2E7D32")
            ConfidenceLevel.MEDIUM -> setConfidenceChip("中置信 $pct%", "#EF6C00")
            ConfidenceLevel.LOW -> setConfidenceChip("低置信 $pct%", "#C62828")
        }

        val q = candidate.question
        val mapping = candidate.answerMapping

        val bannerText = when (q.type) {
            QuestionType.TRUE_FALSE -> {
                val tf = mapping.trueFalseAnswer
                val matchedLabel = mapping.matchedOptions.firstOrNull()?.screenOption?.label
                when {
                    tf == true && matchedLabel != null -> "✓ 正确（屏幕选项 $matchedLabel）"
                    tf == false && matchedLabel != null -> "✗ 错误（屏幕选项 $matchedLabel）"
                    tf == true -> "✓ 正确"
                    tf == false -> "✗ 错误"
                    else -> q.answerTexts.joinToString(" / ")
                }
            }

            QuestionType.SHORT_ANSWER -> "【简答题】参考答案"

            QuestionType.SINGLE, QuestionType.MULTIPLE -> {
                if (mapping.matchedOptions.isNotEmpty()) {
                    val labels = mapping.matchedOptions.joinToString(", ") { it.screenOption.label }
                    "当前屏幕选：$labels"
                } else {
                    "参考答案（请对照选项内容）"
                }
            }
        }

        answerBannerView.text = bannerText
        answerBannerView.setTextColor(
            if (candidate.confidence == ConfidenceLevel.LOW) Color.parseColor("#C62828")
            else Color.parseColor("#1B5E20")
        )

        val detailBuilder = StringBuilder()
        if (mapping.matchedOptions.isNotEmpty()) {
            for (m in mapping.matchedOptions) {
                if (detailBuilder.isNotEmpty()) detailBuilder.append('\n')
                detailBuilder.append("${m.screenOption.label}. ${m.matchedAnswerText}")
            }
        } else {
            detailBuilder.append(q.answerTexts.joinToString("\n• ", prefix = "• "))
        }
        answerDetailView.text = detailBuilder.toString()

        if (mapping.unmatchedAnswerTexts.isNotEmpty() && mapping.matchedOptions.isNotEmpty()) {
            warningView.visibility = View.VISIBLE
            warningView.text = "⚠ 以下正确项未在当前屏幕显示：${mapping.unmatchedAnswerTexts.joinToString("；")}"
        } else if (candidate.confidence == ConfidenceLevel.LOW) {
            warningView.visibility = View.VISIBLE
            warningView.text = "匹配度偏低，建议核对下方原题或使用选区框重扫"
        } else {
            warningView.visibility = View.GONE
        }

        val stemPrefix = "[${q.type.displayName()}] "
        stemPreviewView.text = stemPrefix + q.stemRaw

        val modeTag = if (candidate.usedJointOptionSearch) "联合选项检索" else "题干主检索"
        metaView.text = String.format(
            Locale.US,
            "%s · OCR %.0fms · 检索 %.1fms (召回 %.1fms)",
            modeTag,
            ocrMs,
            response.totalTimeMs,
            response.recallTimeMs
        )
    }

    private fun rebuildCandidatePills(response: SearchResponse, ocrMs: Double) {
        candidatesRow.removeAllViews()
        if (currentCandidates.size <= 1) {
            candidatesRow.visibility = View.GONE
            return
        }
        candidatesRow.visibility = View.VISIBLE
        for (i in currentCandidates.indices) {
            val c = currentCandidates[i]
            val active = i == selectedIndex
            val pill = TextView(context).apply {
                text = "候选${i + 1} (${(c.finalScore * 100).toInt()}%)"
                textSize = 11f
                setTextColor(if (active) Color.WHITE else Color.parseColor("#37474F"))
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    setColor(if (active) Color.parseColor("#1565C0") else Color.parseColor("#ECEFF1"))
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    selectedIndex = i
                    renderCandidate(c, response, ocrMs)
                    rebuildCandidatePills(response, ocrMs)
                    onSelectCandidate(c)
                }
            }
            candidatesRow.addView(pill)
        }
    }

    private fun setConfidenceChip(label: String, hexColor: String) {
        confidenceChip.text = label
        confidenceChip.background = GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = dp(8).toFloat()
        }
    }

    private fun makeHeaderPill(text: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(Color.parseColor("#37474F"))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#ECEFF1"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragHandle(handle: View) {
        var lastX = 0f
        var lastY = 0f
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    if (dx != 0 || dy != 0) {
                        lastX = event.rawX
                        lastY = event.rawY
                        onDragMove(dx, dy)
                    }
                    true
                }
                else -> false
            }
        }
    }
}
