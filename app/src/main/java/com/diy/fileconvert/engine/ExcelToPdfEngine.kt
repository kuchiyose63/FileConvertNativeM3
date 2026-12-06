package com.diy.fileconvert.engine

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream
import kotlin.math.max

data class ExcelSheetInfo(
    val name: String,
    val xmlPath: String
)

object ExcelToPdfEngine {

    enum class PaperFormat(val shortDim: Int, val longDim: Int, val label: String) {
        A4(1654, 2339, "A4"),
        A3(2339, 3308, "A3")
    }

    enum class PageOrientation(val label: String) {
        PORTRAIT("Portrait (Tegak)"),
        LANDSCAPE("Landscape (Mendatar)")
    }

    // Ambil daftar seluruh nama sheet yang ada di file Excel (.xlsx)
    fun getWorkbookSheets(context: Context, uri: Uri): List<ExcelSheetInfo> {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
            val isZip = bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()

            if (!isZip) {
                return listOf(ExcelSheetInfo("Data CSV / Teks", ""))
            }

            var workbookXml: ByteArray? = null
            var relsXml: ByteArray? = null
            val fallbackSheets = sortedMapOf<String, String>()

            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val lower = entry.name.lowercase()
                    if (!entry.isDirectory) {
                        when {
                            lower == "xl/workbook.xml" -> workbookXml = zis.readBytes()
                            lower == "xl/_rels/workbook.xml.rels" -> relsXml = zis.readBytes()
                            lower.startsWith("xl/worksheets/sheet") && lower.endsWith(".xml") -> {
                                fallbackSheets[entry.name] = entry.name
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val wbBytes = workbookXml ?: return fallbackSheets.keys.mapIndexed { idx, path ->
                ExcelSheetInfo("Sheet ${idx + 1}", path)
            }
            val relMap = relsXml?.let { parseWorkbookRels(it) } ?: emptyMap()
            val parsedSheets = parseWorkbookSheetList(wbBytes, relMap)

            if (parsedSheets.isNotEmpty()) parsedSheets
            else fallbackSheets.keys.mapIndexed { idx, path -> ExcelSheetInfo("Sheet ${idx + 1}", path) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun convertExcelToPdf(
        context: Context,
        uri: Uri,
        paperFormat: PaperFormat,
        orientation: PageOrientation,
        selectedSheetPath: String?, // null = konversi semua sheet
        autoCropMargin: Boolean,
        fitFullPage: Boolean,
        outputName: String
    ): Result<Uri> {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalStateException("File tidak dapat dibaca"))

            val targetW = if (orientation == PageOrientation.PORTRAIT) paperFormat.shortDim else paperFormat.longDim
            val targetH = if (orientation == PageOrientation.PORTRAIT) paperFormat.longDim else paperFormat.shortDim

            val isZipXlsx = bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()

            val sheetsToRender: List<Pair<String, List<List<String>>>> = if (!isZipXlsx) {
                listOf("Data" to parseCsvNative(bytes))
            } else {
                val allSheets = getWorkbookSheets(context, uri)
                val chosen = if (selectedSheetPath.isNullOrBlank()) {
                    allSheets
                } else {
                    allSheets.filter { it.xmlPath.equals(selectedSheetPath, ignoreCase = true) }
                        .ifEmpty { allSheets.take(1) }
                }
                readMultipleXlsxSheets(bytes, chosen)
            }

            val nonEmptySheets = sheetsToRender.filter { it.second.isNotEmpty() }
            if (nonEmptySheets.isEmpty()) {
                return Result.failure(IllegalStateException("Sheet kosong atau tidak memiliki data sel"))
            }

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 24f
                typeface = Typeface.DEFAULT
            }
            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 25f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val borderPaint = Paint().apply {
                color = Color.parseColor("#CBD5E1")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val headerBgPaint = Paint().apply {
                color = Color.parseColor("#1E3A8A")
                style = Paint.Style.FILL
            }
            val zebraPaint = Paint().apply {
                color = Color.parseColor("#F8FAFC")
                style = Paint.Style.FILL
            }

            val pdfDoc = PdfDocument()
            var pdfPageNumber = 1

            for ((_, rows) in nonEmptySheets) {
                val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
                val colWidths = IntArray(colCount) { 130 }

                for (r in rows) {
                    for (c in 0 until colCount) {
                        val cellVal = r.getOrElse(c) { "" }
                        val measured = textPaint.measureText(cellVal).toInt() + 40
                        colWidths[c] = max(colWidths[c], measured.coerceAtMost(520))
                    }
                }

                val totalTableWidth = colWidths.sum().coerceAtLeast(300)
                val rowHeight = 48

                val maxRowsPerPage = if (fitFullPage) {
                    rows.size.coerceAtMost(75)
                } else {
                    if (orientation == PageOrientation.PORTRAIT) 44 else 28
                }
                val chunks = rows.chunked(maxRowsPerPage.coerceAtLeast(1))
                val headerRow = rows.first()

                chunks.forEachIndexed { chunkIndex, chunkRows ->
                    val pageRows = if (chunkIndex > 0) listOf(headerRow) + chunkRows else chunkRows
                    val rawH = (pageRows.size * rowHeight) + 4
                    val rawW = totalTableWidth + 4

                    val downScale = max(1f, max(rawW / 3200f, rawH / 3200f))
                    val bmpW = (rawW / downScale).toInt().coerceAtLeast(100)
                    val bmpH = (rawH / downScale).toInt().coerceAtLeast(100)

                    val pageRawBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(pageRawBmp)
                    canvas.drawColor(Color.WHITE)
                    canvas.scale(1f / downScale, 1f / downScale)

                    var y = 2f
                    pageRows.forEachIndexed { rIdx, row ->
                        var x = 2f
                        for (c in 0 until colCount) {
                            val cellW = colWidths[c].toFloat()
                            val rect = RectF(x, y, x + cellW, y + rowHeight)
                            if (rIdx == 0) {
                                canvas.drawRect(rect, headerBgPaint)
                            } else if (rIdx % 2 == 1) {
                                canvas.drawRect(rect, zebraPaint)
                            }
                            canvas.drawRect(rect, borderPaint)

                            val value = row.getOrElse(c) { "" }
                            val p = if (rIdx == 0) headerPaint else textPaint
                            val clippedText = clipTextToWidth(value, p, cellW - 24f)
                            canvas.drawText(clippedText, x + 12f, y + (rowHeight * 0.68f), p)
                            x += cellW
                        }
                        y += rowHeight
                    }

                    val croppedBmp = if (autoCropMargin) {
                        PdfEngine.autoCropWhiteMargins(pageRawBmp, symmetricPaddingPx = 22)
                    } else pageRawBmp

                    val marginEqual = 28
                    val availW = targetW - (marginEqual * 2)
                    val availH = targetH - (marginEqual * 2)

                    val scale = minOf(availW.toFloat() / croppedBmp.width, availH.toFloat() / croppedBmp.height)
                    val scaledW = (croppedBmp.width * scale).toInt()
                    val scaledH = (croppedBmp.height * scale).toInt()

                    val pageInfo = PdfDocument.PageInfo.Builder(targetW, targetH, pdfPageNumber++).create()
                    val pdfPage = pdfDoc.startPage(pageInfo)
                    pdfPage.canvas.drawColor(Color.WHITE)

                    val leftOffset = (targetW - scaledW) / 2
                    val topOffset = if (fitFullPage) (targetH - scaledH) / 2 else marginEqual

                    val dstRect = Rect(leftOffset, topOffset, leftOffset + scaledW, topOffset + scaledH)
                    pdfPage.canvas.drawBitmap(croppedBmp, null, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
                    pdfDoc.finishPage(pdfPage)

                    if (croppedBmp != pageRawBmp) croppedBmp.recycle()
                    pageRawBmp.recycle()
                }
            }

            val savedUri = PdfEngine.savePdfToDownloads(context, pdfDoc, outputName)
            if (savedUri != null) {
                Result.success(savedUri)
            } else {
                Result.failure(IllegalStateException("Gagal menyimpan file PDF ke folder Downloads"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parseWorkbookRels(xmlBytes: ByteArray): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id") ?: ""
                val target = parser.getAttributeValue(null, "Target") ?: ""
                if (id.isNotEmpty() && target.isNotEmpty()) {
                    val clean = target.removePrefix("/")
                    val fullPath = if (clean.startsWith("xl/")) clean else "xl/$clean"
                    map[id] = fullPath
                }
            }
            event = parser.next()
        }
        return map
    }

    private fun parseWorkbookSheetList(xmlBytes: ByteArray, relMap: Map<String, String>): List<ExcelSheetInfo> {
        val list = mutableListOf<ExcelSheetInfo>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var index = 1
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                var sheetName = ""
                var relId = ""
                for (i in 0 until parser.attributeCount) {
                    val attrName = parser.getAttributeName(i)
                    val attrVal = parser.getAttributeValue(i)
                    if (attrName == "name") sheetName = attrVal
                    if (attrName.endsWith("id")) relId = attrVal
                }
                val resolvedPath = relMap[relId] ?: "xl/worksheets/sheet$index.xml"
                if (sheetName.isNotEmpty()) {
                    list.add(ExcelSheetInfo(sheetName, resolvedPath))
                }
                index++
            }
            event = parser.next()
        }
        return list
    }

    private fun readMultipleXlsxSheets(
        zipBytes: ByteArray,
        chosenSheets: List<ExcelSheetInfo>
    ): List<Pair<String, List<List<String>>>> {
        var sharedStringsXml: ByteArray? = null
        val xmlEntries = mutableMapOf<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val lower = entry.name.lowercase()
                if (!entry.isDirectory) {
                    if (lower == "xl/sharedstrings.xml") {
                        sharedStringsXml = zis.readBytes()
                    } else if (lower.startsWith("xl/worksheets/") && lower.endsWith(".xml")) {
                        xmlEntries[lower] = zis.readBytes()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val sharedStrings = sharedStringsXml?.let { parseSharedStrings(it) } ?: emptyList()
        return chosenSheets.mapNotNull { info ->
            val sheetBytes = xmlEntries[info.xmlPath.lowercase()] ?: return@mapNotNull null
            info.name to parseWorksheetXml(sheetBytes, sharedStrings)
        }
    }

    private fun clipTextToWidth(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        val count = paint.breakText(text, true, maxWidth - 12f, null)
        return if (count > 0) text.substring(0, count) + "…" else ""
    }

    private fun parseCsvNative(bytes: ByteArray): List<List<String>> {
        val result = mutableListOf<List<String>>()
        BufferedReader(InputStreamReader(ByteArrayInputStream(bytes), Charsets.UTF_8)).forEachLine { line ->
            if (line.isNotBlank()) {
                val sep = when {
                    line.contains("\t") -> "\t"
                    line.contains(";") -> ";"
                    else -> ","
                }
                result.add(line.split(sep).map { it.trim().removeSurrounding("\"") })
            }
        }
        return result
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val strings = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var inSi = false
        var inT = false
        val sb = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "si" -> { inSi = true; sb.clear() }
                        "t" -> if (inSi) inT = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inSi && inT) sb.append(parser.text ?: "")
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "t" -> inT = false
                        "si" -> { strings.add(sb.toString()); inSi = false }
                    }
                }
            }
            event = parser.next()
        }
        return strings
    }

    private fun parseWorksheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        var currentRowMap = sortedMapOf<Int, String>()
        var currentColIdx = 0
        var cellType = ""
        var inValue = false
        var inInlineText = false
        val valueBuilder = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> { currentRowMap = sortedMapOf(); currentColIdx = 0 }
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r")
                            if (!ref.isNullOrBlank()) currentColIdx = columnRefToIndex(ref)
                            cellType = parser.getAttributeValue(null, "t") ?: ""
                            valueBuilder.clear()
                        }
                        "v" -> { inValue = true; valueBuilder.clear() }
                        "t" -> if (cellType == "inlineStr") inInlineText = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) valueBuilder.append(parser.text ?: "")
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "v" -> inValue = false
                        "t" -> inInlineText = false
                        "c" -> {
                            val raw = valueBuilder.toString().trim()
                            val resolved = when (cellType) {
                                "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: ""
                                "b" -> if (raw == "1") "TRUE" else "FALSE"
                                else -> raw
                            }
                            if (resolved.isNotEmpty()) currentRowMap[currentColIdx] = resolved
                            currentColIdx++
                        }
                        "row" -> {
                            if (currentRowMap.isNotEmpty()) {
                                val maxCol = currentRowMap.lastKey()
                                val rowList = (0..maxCol).map { idx -> currentRowMap[idx] ?: "" }
                                if (rowList.any { it.isNotBlank() }) rows.add(rowList)
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun columnRefToIndex(cellRef: String): Int {
        var col = 0
        for (ch in cellRef) {
            if (ch in 'A'..'Z') col = col * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') col = col * 26 + (ch - 'a' + 1)
            else break
        }
        return (col - 1).coerceAtLeast(0)
    }
}
