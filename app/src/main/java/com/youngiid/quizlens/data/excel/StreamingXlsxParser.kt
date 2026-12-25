package com.youngiid.quizlens.data.excel

import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

data class SheetInfo(
    val index: Int,
    val name: String,
    val entryPath: String
)

data class SheetPreview(
    val sheet: SheetInfo,
    val rows: List<List<String>>,
    val maxColumns: Int
)

/**
 * Pure streaming OOXML (.xlsx) parser built on ZipFile + SAXParser.
 * Zero third-party dependencies, works identically on Android (API 26+) and standard JVM.
 */
class StreamingXlsxParser(private val file: File) : AutoCloseable {

    private val zipFile = ZipFile(file)
    private val saxFactory: SAXParserFactory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
    }

    private var cachedSharedStrings: List<String>? = null
    private var cachedSheets: List<SheetInfo>? = null

    fun listSheets(): List<SheetInfo> {
        cachedSheets?.let { return it }

        val relsMap = parseWorkbookRels()
        val sheets = mutableListOf<SheetInfo>()

        val wbEntry = zipFile.getEntry("xl/workbook.xml")
            ?: throw IllegalArgumentException("无效的 .xlsx 文件：缺少 xl/workbook.xml")

        zipFile.getInputStream(wbEntry).use { stream ->
            val parser = saxFactory.newSAXParser()
            parser.parse(stream, object : DefaultHandler() {
                override fun startElement(
                    uri: String?,
                    localName: String?,
                    qName: String?,
                    attributes: Attributes?
                ) {
                    val tag = localTag(qName)
                    if (tag == "sheet" && attributes != null) {
                        val name = attributes.getValue("name") ?: "Sheet${sheets.size + 1}"
                        val relId = attributes.getValue("r:id")
                            ?: attributes.getValue("id")
                            ?: return
                        val rawTarget = relsMap[relId] ?: return
                        val entryPath = normalizeZipTarget(rawTarget)
                        if (zipFile.getEntry(entryPath) != null) {
                            sheets.add(SheetInfo(sheets.size, name, entryPath))
                        }
                    }
                }
            })
        }

        cachedSheets = sheets
        return sheets
    }

    fun previewSheet(sheet: SheetInfo, maxRows: Int = 8): SheetPreview {
        val rawRows = mutableListOf<Map<Int, String>>()
        var maxCol = 0
        streamSheet(sheet, maxRows = maxRows) { _, cells ->
            if (cells.values.any { it.isNotBlank() }) {
                rawRows.add(cells)
                val rowMax = (cells.keys.maxOrNull() ?: -1) + 1
                if (rowMax > maxCol) maxCol = rowMax
            }
        }
        val normalized = rawRows.map { map ->
            List(maxCol) { colIdx -> map[colIdx].orEmpty() }
        }
        return SheetPreview(sheet = sheet, rows = normalized, maxColumns = maxCol)
    }

    fun streamSheet(
        sheet: SheetInfo,
        maxRows: Int = Int.MAX_VALUE,
        onRow: (rowIndex1Based: Int, cells: Map<Int, String>) -> Unit
    ) {
        val sharedStrings = getSharedStrings()
        val entry = zipFile.getEntry(sheet.entryPath) ?: return

        zipFile.getInputStream(entry).use { stream ->
            val parser = saxFactory.newSAXParser()
            try {
                parser.parse(stream, SheetRowHandler(sharedStrings, maxRows, onRow))
            } catch (_: StopParsingException) {
                // Expected early termination when maxRows reached.
            }
        }
    }

    private fun getSharedStrings(): List<String> {
        cachedSharedStrings?.let { return it }
        val entry = zipFile.getEntry("xl/sharedStrings.xml")
        if (entry == null) {
            cachedSharedStrings = emptyList()
            return emptyList()
        }
        val list = ArrayList<String>(4096)
        zipFile.getInputStream(entry).use { stream ->
            val parser = saxFactory.newSAXParser()
            parser.parse(stream, SharedStringsHandler(list))
        }
        cachedSharedStrings = list
        return list
    }

    private fun parseWorkbookRels(): Map<String, String> {
        val entry = zipFile.getEntry("xl/_rels/workbook.xml.rels") ?: return emptyMap()
        val map = HashMap<String, String>()
        zipFile.getInputStream(entry).use { stream ->
            val parser = saxFactory.newSAXParser()
            parser.parse(stream, object : DefaultHandler() {
                override fun startElement(
                    uri: String?,
                    localName: String?,
                    qName: String?,
                    attributes: Attributes?
                ) {
                    if (localTag(qName) == "Relationship" && attributes != null) {
                        val id = attributes.getValue("Id")
                        val target = attributes.getValue("Target")
                        if (id != null && target != null) {
                            map[id] = target
                        }
                    }
                }
            })
        }
        return map
    }

    private fun normalizeZipTarget(rawTarget: String): String {
        val trimmed = rawTarget.trim().removePrefix("/")
        return if (trimmed.startsWith("xl/")) trimmed else "xl/$trimmed"
    }

    override fun close() {
        zipFile.close()
    }

    private class StopParsingException : SAXException("Stopped early at row limit")

    private class SharedStringsHandler(
        private val out: MutableList<String>
    ) : DefaultHandler() {
        private var inSi = false
        private var inT = false
        private var inPhonetic = false
        private val sb = StringBuilder()

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            when (localTag(qName)) {
                "si" -> {
                    inSi = true
                    sb.setLength(0)
                }
                "rPh" -> inPhonetic = true
                "t" -> if (inSi && !inPhonetic) inT = true
            }
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if (inT && ch != null) {
                sb.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (localTag(qName)) {
                "t" -> inT = false
                "rPh" -> inPhonetic = false
                "si" -> {
                    if (inSi) {
                        out.add(sb.toString())
                        inSi = false
                    }
                }
            }
        }
    }

    private class SheetRowHandler(
        private val sharedStrings: List<String>,
        private val maxRows: Int,
        private val onRow: (Int, Map<Int, String>) -> Unit
    ) : DefaultHandler() {

        private var emittedRows = 0
        private var currentRowNumber = 0
        private var currentRowCells = HashMap<Int, String>()
        private var nextAutoColIndex = 0

        private var inCell = false
        private var cellColIndex = 0
        private var cellType: String? = null
        private var inValue = false
        private var inInlineStr = false
        private var inInlineT = false
        private val cellText = StringBuilder()

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            when (localTag(qName)) {
                "row" -> {
                    currentRowNumber = attributes?.getValue("r")?.toIntOrNull() ?: (currentRowNumber + 1)
                    currentRowCells = HashMap()
                    nextAutoColIndex = 0
                }
                "c" -> {
                    inCell = true
                    val ref = attributes?.getValue("r")
                    cellColIndex = if (ref != null) parseColumnIndex(ref) else nextAutoColIndex
                    nextAutoColIndex = cellColIndex + 1
                    cellType = attributes?.getValue("t")
                    cellText.setLength(0)
                }
                "v" -> if (inCell) inValue = true
                "is" -> if (inCell) inInlineStr = true
                "t" -> if (inInlineStr) inInlineT = true
            }
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if ((inValue || inInlineT) && ch != null) {
                cellText.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (localTag(qName)) {
                "v" -> inValue = false
                "t" -> inInlineT = false
                "is" -> inInlineStr = false
                "c" -> {
                    if (inCell) {
                        val raw = cellText.toString()
                        val resolved = when (cellType) {
                            "s" -> {
                                val idx = raw.trim().toIntOrNull()
                                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                            }
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> raw
                        }.trim()
                        if (resolved.isNotEmpty()) {
                            currentRowCells[cellColIndex] = resolved
                        }
                        inCell = false
                    }
                }
                "row" -> {
                    if (currentRowCells.isNotEmpty()) {
                        onRow(currentRowNumber, currentRowCells)
                        emittedRows++
                        if (emittedRows >= maxRows) {
                            throw StopParsingException()
                        }
                    }
                }
            }
        }
    }

    companion object {
        fun copyStreamToTempFile(inputStream: InputStream, cacheDir: File, extension: String): File {
            val outFile = File.createTempFile("quizlens_import_", ".$extension", cacheDir)
            inputStream.use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            return outFile
        }

        fun columnLetter(colIndex: Int): String {
            var n = colIndex
            val sb = StringBuilder()
            do {
                sb.append(('A'.code + (n % 26)).toChar())
                n = n / 26 - 1
            } while (n >= 0)
            return sb.reverse().toString()
        }

        internal fun parseColumnIndex(cellRef: String): Int {
            var col = 0
            for (c in cellRef) {
                if (c in 'A'..'Z') {
                    col = col * 26 + (c - 'A' + 1)
                } else if (c in 'a'..'z') {
                    col = col * 26 + (c - 'a' + 1)
                } else {
                    break
                }
            }
            return (col - 1).coerceAtLeast(0)
        }

        private fun localTag(qName: String?): String {
            if (qName == null) return ""
            val idx = qName.indexOf(':')
            return if (idx >= 0) qName.substring(idx + 1) else qName
        }
    }
}
