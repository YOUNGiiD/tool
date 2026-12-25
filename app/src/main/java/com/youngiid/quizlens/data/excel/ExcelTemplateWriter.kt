package com.youngiid.quizlens.data.excel

import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Generates a valid, clean standard .xlsx template file with sample Single, Multiple,
 * and True/False rows using only standard ZipOutputStream (zero external libraries).
 */
object ExcelTemplateWriter {

    private val SAMPLE_ROWS: List<List<String>> = listOf(
        listOf("题型", "题干", "选项", "答案", "解析"),
        listOf(
            "单选题",
            "根据安全工作规程，作业中断超过（ ）分钟再次进入有限空间前应重新通风检测。",
            "A-15|B-20|C-30|D-40",
            "C",
            "安全规程 7.2.15"
        ),
        listOf(
            "多选题",
            "关于现场安全防护措施，以下做法正确的有（ ）。",
            "A-佩戴合格安全帽|B-严禁无票作业|C-酒后可以登高|D-做好验电接地",
            "ABD",
            "多选题答案直接连写字母即可"
        ),
        listOf(
            "判断题",
            "人在梯子上时，禁止移动梯子。",
            "A-正确|B-错误",
            "A",
            "判断题答案可填 A/B 或 正确/错误"
        )
    )

    fun writeTemplate(outputStream: OutputStream) {
        ZipOutputStream(outputStream).use { zip ->
            writeEntry(zip, "[Content_Types].xml", CONTENT_TYPES_XML)
            writeEntry(zip, "_rels/.rels", ROOT_RELS_XML)
            writeEntry(zip, "xl/workbook.xml", WORKBOOK_XML)
            writeEntry(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS_XML)
            writeEntry(zip, "xl/worksheets/sheet1.xml", buildSheetXml(SAMPLE_ROWS))
        }
    }

    private fun buildSheetXml(rows: List<List<String>>): String {
        val sb = StringBuilder(2048)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        for ((rIdx, row) in rows.withIndex()) {
            val rowNum = rIdx + 1
            sb.append("""<row r="$rowNum">""")
            for ((cIdx, value) in row.withIndex()) {
                val colRef = "${StreamingXlsxParser.columnLetter(cIdx)}$rowNum"
                sb.append("""<c r="$colRef" t="inlineStr"><is><t>""")
                sb.append(escapeXml(value))
                sb.append("</t></is></c>")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

    private const val CONTENT_TYPES_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>"""

    private const val ROOT_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private const val WORKBOOK_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="标准题库模板" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>"""

    private const val WORKBOOK_RELS_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>"""
}
