package com.youngiid.quizlens

import com.youngiid.quizlens.domain.model.OptionItem
import com.youngiid.quizlens.domain.model.ParsedScreenQuestion
import com.youngiid.quizlens.domain.model.QuestionRecord
import com.youngiid.quizlens.domain.model.QuestionType
import com.youngiid.quizlens.domain.model.ScreenOption
import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.domain.normalize.TextNormalizer
import com.youngiid.quizlens.domain.search.InMemoryBankIndex
import com.youngiid.quizlens.domain.search.QuestionMatcher
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * 10,000-question empirical benchmark specifically validating the blindspot:
 * 9,500 normal domain questions + 500 identical ultra-short generic-stem questions
 * ("下列说法正确的是" / "以下说法错误的是") under OCR noise, extra screenshot junk,
 * and completely shuffled options.
 */
class TenThousandQuestionBenchmarkTest {

    @Test
    fun benchmark10kWith500IdenticalShortGenericStems() {
        val rng = Random(42)
        val subjects = arrayOf(
            "变压器", "断路器", "继电保护", "有限空间", "脚手架", "高处作业",
            "安全带", "验电器", "接地线", "配电箱", "起重机", "倒闸操作",
            "防火墙", "数据库", "密钥管理", "渗透测试", "应急预案", "消防栓"
        )
        val actions = arrayOf(
            "应当定期校验", "严禁带负荷拉合", "必须双人监护", "应保持安全距离",
            "禁止跨越围栏", "应当先通风再检测", "应可靠接地保护", "必须持票规范作业",
            "禁止私拉乱接电源", "应实行分级管控", "必须脱敏后使用", "应保留六个月日志"
        )
        val environments = arrayOf(
            "变电站高压室", "地下电缆隧道", "户外铁塔顶部", "生产厂房内部",
            "研发仿真网区", "信息内网边界", "水电大坝廊道", "配电开关柜旁"
        )
        val genericStems = arrayOf(
            "下列说法正确的是（ ）。",
            "以下说法错误的是（ ）。",
            "下列说法不正确的是（ ）。",
            "关于安全规范，以下说法正确的是（ ）。"
        )

        val questions = ArrayList<QuestionRecord>(10_000)

        // 1. Generate 9,500 standard domain questions
        for (i in 1..9_500) {
            val s1 = subjects[i % subjects.size]
            val s2 = subjects[(i * 7 + 3) % subjects.size]
            val env = environments[(i * 3) % environments.size]
            val act = actions[(i * 5) % actions.size]
            val code = "规程第${i / 50 + 1}条第${i % 50 + 1}款"
            val stemRaw = "依据电力安全生产${code}，在${env}进行${s1}与${s2}联合作业时，${act}的具体要求是（ ）。"
            val stemNorm = TextNormalizer.normalizeStem(stemRaw)

            val optTexts = listOf(
                "${s1}在${env}中${act}且编号${i}核验通过",
                "${s2}允许跳过${env}审批流程直接操作${i}",
                "仅在夜间开展${s1}巡视无需${act}记录${i}",
                "由临时人员单独完成${env}内的${s2}拆除${i}"
            )
            val isMulti = i % 5 == 0
            val correctIdx = if (isMulti) setOf(0, 2) else setOf(0)
            val options = optTexts.mapIndexed { idx, txt ->
                OptionItem(
                    originalLabel = ('A'.code + idx).toChar().toString(),
                    rawText = txt,
                    normText = TextNormalizer.normalizeOption(txt),
                    isCorrect = idx in correctIdx
                )
            }
            questions.add(
                QuestionRecord(
                    id = i.toLong(),
                    bankId = 1L,
                    type = if (isMulti) QuestionType.MULTIPLE else QuestionType.SINGLE,
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    isGenericStem = TextNormalizer.isGenericOrShortStem(stemNorm),
                    options = options,
                    answerTexts = options.filter { it.isCorrect }.map { it.rawText }
                )
            )
        }

        // 2. Generate 500 IDENTICAL / ultra-short generic-stem questions ("下列说法正确的是")
        for (k in 0 until 500) {
            val id = 9_501L + k
            val stemRaw = genericStems[k % genericStems.size]
            val stemNorm = TextNormalizer.normalizeStem(stemRaw)

            val sA = subjects[(k * 3) % subjects.size]
            val sB = subjects[(k * 5 + 1) % subjects.size]
            val env = environments[(k * 7) % environments.size]
            val actA = actions[(k * 11) % actions.size]
            val actB = actions[(k * 13 + 2) % actions.size]
            val clauseTag = "专项标准${k + 100}号"

            val optTexts = listOf(
                "${clauseTag}规定${env}中的${sA}${actA}",
                "${clauseTag}允许${sB}在未断电时于${env}随意操作",
                "${sA}与${sB}在${clauseTag}检查中必须${actB}",
                "${env}现场发生异常时无需上报${clauseTag}负责人"
            )
            val options = optTexts.mapIndexed { idx, txt ->
                OptionItem(
                    originalLabel = ('A'.code + idx).toChar().toString(),
                    rawText = txt,
                    normText = TextNormalizer.normalizeOption(txt),
                    isCorrect = idx == 0
                )
            }
            questions.add(
                QuestionRecord(
                    id = id,
                    bankId = 1L,
                    type = QuestionType.SINGLE,
                    stemRaw = stemRaw,
                    stemNorm = stemNorm,
                    isGenericStem = TextNormalizer.isGenericOrShortStem(stemNorm),
                    options = options,
                    answerTexts = listOf(optTexts[0])
                )
            )
        }

        val buildStart = System.nanoTime()
        val index = InMemoryBankIndex.build(1L, questions)
        val buildMs = (System.nanoTime() - buildStart) / 1_000_000.0

        val matcher = QuestionMatcher()

        // Benchmark A: 200 standard domain questions with OCR typos + header junk + shuffled options
        var normalHits = 0
        var normalAnswerHits = 0
        var normalTotalMs = 0.0
        var normalRecallMs = 0.0

        for (t in 0 until 200) {
            val target = questions[rng.nextInt(9_500)]
            val shuffled = target.options.shuffled(rng)
            val screenOpts = shuffled.mapIndexed { idx, opt ->
                val noisy = injectOcrNoise(opt.rawText, rng)
                ScreenOption(
                    label = ('A'.code + idx).toChar().toString(),
                    rawText = noisy,
                    normText = TextNormalizer.normalizeOption(noisy),
                    bbox = ScreenRect(40, 350 + idx * 110, 980, 440 + idx * 110)
                )
            }
            val noisyStem = "${t + 1}.【单选题】" + injectOcrNoise(target.stemRaw, rng) + " 剩余时间12:30"
            val resp = matcher.search(
                index,
                ParsedScreenQuestion(
                    stemRaw = noisyStem,
                    stemNorm = TextNormalizer.normalizeStem(noisyStem),
                    options = screenOpts,
                    fullRawText = noisyStem,
                    fullNormText = TextNormalizer.normalize(noisyStem)
                )
            )
            normalTotalMs += resp.totalTimeMs
            normalRecallMs += resp.recallTimeMs
            val top = resp.candidates.firstOrNull()
            if (top != null && top.question.id == target.id) {
                normalHits++
                val expectedLabels = shuffled.mapIndexedNotNull { idx, opt ->
                    if (opt.isCorrect) ('A'.code + idx).toChar().toString() else null
                }.toSet()
                val mappedLabels = top.answerMapping.matchedOptions.map { it.screenOption.label }.toSet()
                if (expectedLabels == mappedLabels) normalAnswerHits++
            }
        }

        // Benchmark B: 200 ultra-short identical generic-stem questions ("下列说法正确的是")
        var shortHits = 0
        var shortAnswerHits = 0
        var shortTotalMs = 0.0
        var shortRecallMs = 0.0
        var jointTriggeredCount = 0

        for (t in 0 until 200) {
            val target = questions[9_500 + rng.nextInt(500)]
            val shuffled = target.options.shuffled(rng)
            val screenOpts = shuffled.mapIndexed { idx, opt ->
                val noisy = injectOcrNoise(opt.rawText, rng)
                ScreenOption(
                    label = ('A'.code + idx).toChar().toString(),
                    rawText = noisy,
                    normText = TextNormalizer.normalizeOption(noisy),
                    bbox = ScreenRect(40, 350 + idx * 110, 980, 440 + idx * 110)
                )
            }
            val noisyStem = "${t + 1}. " + target.stemRaw
            val resp = matcher.search(
                index,
                ParsedScreenQuestion(
                    stemRaw = noisyStem,
                    stemNorm = TextNormalizer.normalizeStem(noisyStem),
                    options = screenOpts,
                    fullRawText = noisyStem,
                    fullNormText = TextNormalizer.normalize(noisyStem)
                )
            )
            shortTotalMs += resp.totalTimeMs
            shortRecallMs += resp.recallTimeMs
            if (resp.usedJointOptionSearch) jointTriggeredCount++
            val top = resp.candidates.firstOrNull()
            if (top != null && top.question.id == target.id) {
                shortHits++
                val expectedLabel = shuffled.indexOfFirst { it.isCorrect }.let { ('A'.code + it).toChar().toString() }
                val mappedLabel = top.answerMapping.matchedOptions.firstOrNull()?.screenOption?.label
                if (expectedLabel == mappedLabel) shortAnswerHits++
            }
        }

        val normalAvgTotal = normalTotalMs / 200.0
        val normalAvgRecall = normalRecallMs / 200.0
        val shortAvgTotal = shortTotalMs / 200.0
        val shortAvgRecall = shortRecallMs / 200.0

        println(
            "=== 10,000-QUESTION BENCHMARK ===\n" +
                "Index build (10k dual-channel STEM+OPTION): ${"%.1f".format(buildMs)}ms\n" +
                "[Normal Stems x200] Top-1: $normalHits/200 (${normalHits / 2}%) | " +
                "Shuffled Answer Map: $normalAnswerHits/200 | " +
                "Avg Recall: ${"%.2f".format(normalAvgRecall)}ms | Avg Total: ${"%.2f".format(normalAvgTotal)}ms\n" +
                "[Identical Short Stems '下列说法正确的是' x200 (pool=500)] " +
                "JointTriggered: $jointTriggeredCount/200 | Top-1: $shortHits/200 (${shortHits / 2}%) | " +
                "Shuffled Answer Map: $shortAnswerHits/200 | " +
                "Avg Recall: ${"%.2f".format(shortAvgRecall)}ms | Avg Total: ${"%.2f".format(shortAvgTotal)}ms"
        )

        assertTrue("Normal stem accuracy should be >= 98%, got $normalHits/200", normalHits >= 196)
        assertTrue("Short generic stem joint-search accuracy should be >= 95%, got $shortHits/200", shortHits >= 190)
        assertTrue("Short generic stem shuffled answer mapping should be >= 95%, got $shortAnswerHits/200", shortAnswerHits >= 190)
        assertTrue("Normal avg query latency should be < 50ms, got ${normalAvgTotal}ms", normalAvgTotal < 50.0)
        assertTrue("Short generic stem avg query latency should be < 50ms, got ${shortAvgTotal}ms", shortAvgTotal < 50.0)
    }

    private fun injectOcrNoise(text: String, rng: Random): String {
        if (text.length < 10) return text
        val sb = StringBuilder(text)
        // Inject 2 random OCR corruptions (char substitution or deletion)
        repeat(2) {
            if (sb.length > 6) {
                val pos = rng.nextInt(sb.length)
                if (rng.nextBoolean()) sb.setCharAt(pos, '口') else sb.deleteCharAt(pos)
            }
        }
        return sb.toString()
    }
}
