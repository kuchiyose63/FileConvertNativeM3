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
import kotlin.math.ceil
import kotlin.math.max

object ExcelToPdfEngine {

    enum class PaperSize(val widthPt: Int, val heightPt: Int, val label: String) {
        A4_PORTRAIT(1654, 2339, "A4 Portrait"),
        A4_LANDSCAPE(2339, 1654, "A4 Landscape"),
        A3_PORTRAIT(2339, 3308, "A3 Portrait"),
        A3_LANDSCAPE(3308, 2339, "A3 Landscape")
    }

    fun convertExcelToPdf(
        context: Context,
        uri: Uri,
        paperSize: PaperSize,
        autoCropMargin: Boolean,
        fitFullPage: Boolean,
        outputName: String
    ): Result<Uri> {
        return try {
            val rows = readSpreadsheetRows(context, uri)
            if (rows.isEmpty()) {
                return Result.failure(IllegalStateException("Isi file kosong atau format tidak didukung (gunakan .xlsx atau .csv)"))
            }

            val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
            val colWidths = IntArray(colCount) { 130 }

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

            // Hitung lebar tiap kolom berdasarkan teks terpanjang (dibatasi agar tidak meluap)
            for (r in rows) {
                for (c in 0 until colCount) {
                    val cellVal = r.getOrElse(c) { "" }
                    val measured = textPaint.measureText(cellVal).toInt() + 40
                    colWidths[c] = max(colWidths[c], measured.coerceAtMost(520))
                }
            }

            val totalTableWidth = colWidths.sum().coerceAtLeast(300)
            val rowHeight = 48

            // Bagi baris menjadi halaman jika data banyak agar memori aman dan tidak FC
            val maxRowsPerPage = if (fitFullPage) {
                rows.size.coerceAtMost(75)
            } else {
                if (paperSize.heightPt > paperSize.widthPt) 42 else 28
            }
            val chunks = rows.chunked(maxRowsPerPage.coerceAtLeast(1))
            val headerRow = rows.first()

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

            chunks.forEachIndexed { chunkIndex, chunkRows ->
                val pageRows = if (chunkIndex > 0) listOf(headerRow) + chunkRows else chunkRows
                val rawH = (pageRows.size * rowHeight) + 4
                val rawW = totalTableWidth + 4

                // Batasi ukuran kanvas mentah maksimal 3200px agar bebas OutOfMemoryError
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

                // Auto-crop tepi putih berlebih agar margin sama rata
                val croppedBmp = if (autoCropMargin) {
                    PdfEngine.autoCropWhiteMargins(pageRawBmp, symmetricPaddingPx = 22)
                } else pageRawBmp

                val marginEqual = 28
                val targetW = paperSize.widthPt
                val targetH = paperSize.heightPt
                val availW = targetW - (marginEqual * 2)
                val availH = targetH - (marginEqual * 2)

                val scale = if (fitFullPage && chunks.size == 1) {
                    minOf(availW.toFloat() / croppedBmp.width, availH.toFloat() / croppedBmp.height)
                } else {
                    minOf(availW.toFloat() / croppedBmp.width, availH.toFloat() / croppedBmp.height)
                }

                val scaledW = (croppedBmp.width * scale).toInt()
                val scaledH = (croppedBmp.height * scale).toInt()

                val pageInfo = PdfDocument.PageInfo.Builder(targetW, targetH, chunkIndex + 1).create()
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

    private fun clipTextToWidth(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        val count = paint.breakText(text, true, maxWidth - 12f, null)
        return if (count > 0) text.substring(0, count) + "…" else ""
    }

    private fun readSpreadsheetRows(context: Context, uri: Uri): List<List<String>> {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        if (bytes.isEmpty()) return emptyList()

        // Cek signature ZIP (PK\x03\x04) untuk file .xlsx
        val isZipXlsx = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

        return if (isZipXlsx) {
            parseXlsxNative(bytes)
        } else {
            parseCsvNative(bytes)
        }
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

    // Parser .xlsx murni menggunakan ZipInputStream + XmlPullParser bawaan Android
    private fun parseXlsxNative(zipBytes: ByteArray): List<List<String>> {
        var sharedStringsXml: ByteArray? = null
        var firstSheetXml: ByteArray? = null
        var firstSheetName = ""

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.lowercase()
                if (!entry.isDirectory) {
                    if (name == "xl/sharedstrings.xml") {
                        sharedStringsXml = zis.readBytes()
                    } else if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) {
                        if (firstSheetXml == null || name < firstSheetName) {
                            firstSheetName = name
                            firstSheetXml = zis.readBytes()
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val sheetData = firstSheetXml ?: return emptyList()
        val sharedStrings = sharedStringsXml?.let { parseSharedStrings(it) } ?: emptyList()
        return parseWorksheetXml(sheetData, sharedStrings)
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
                        "si" -> {
                            inSi = true
                            sb.clear()
                        }
                        "t" -> if (inSi) inT = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inSi && inT) sb.append(parser.text ?: "")
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "t" -> inT = false
                        "si" -> {
                            strings.add(sb.toString())
                            inSi = false
                        }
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
                        "row" -> {
                            currentRowMap = sortedMapOf()
                            currentColIdx = 0
                        }
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r")
                            if (!ref.isNullOrBlank()) {
                                currentColIdx = columnRefToIndex(ref)
                            }
                            cellType = parser.getAttributeValue(null, "t") ?: ""
                            valueBuilder.clear()
                        }
                        "v" -> {
                            inValue = true
                            valueBuilder.clear()
                        }
                        "t" -> {
                            if (cellType == "inlineStr") {
                                inInlineText = true
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) {
                        valueBuilder.append(parser.text ?: "")
                    }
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
                            if (resolved.isNotEmpty()) {
                                currentRowMap[currentColIdx] = resolved
                            }
                            currentColIdx++
                        }
                        "row" -> {
                            if (currentRowMap.isNotEmpty()) {
                                val maxCol = currentRowMap.lastKey()
                                val rowList = (0..maxCol).map { idx -> currentRowMap[idx] ?: "" }
                                if (rowList.any { it.isNotBlank() }) {
                                    rows.add(rowList)
                                }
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
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }
}
