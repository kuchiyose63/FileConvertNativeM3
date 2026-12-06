package com.diy.fileconvert.engine

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import org.dhatim.fastexcel.reader.ReadableWorkbook
import java.io.BufferedReader
import java.io.InputStreamReader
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
    ): Uri? {
        val rows = readSpreadsheetRows(context, uri)
        if (rows.isEmpty()) return null

        val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
        val colWidths = IntArray(colCount) { 140 }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 26f
            typeface = Typeface.DEFAULT
        }
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 27f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        // Hitung lebar kolom otomatis berdasarkan isi terpanjang
        for (r in rows) {
            for (c in r.indices) {
                val measured = textPaint.measureText(r[c]).toInt() + 44
                colWidths[c] = max(colWidths[c], measured.coerceAtMost(560))
            }
        }

        val totalTableWidth = colWidths.sum()
        val rowHeight = 52
        val totalTableHeight = rows.size * rowHeight

        // Gambar seluruh tabel ke Bitmap master resolusi tinggi terlebih dahulu
        val masterBmp = Bitmap.createBitmap(totalTableWidth + 4, totalTableHeight + 4, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(masterBmp)
        canvas.drawColor(Color.WHITE)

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

        var y = 2f
        rows.forEachIndexed { rowIndex, row ->
            var x = 2f
            for (c in 0 until colCount) {
                val cellW = colWidths[c].toFloat()
                val rect = RectF(x, y, x + cellW, y + rowHeight)
                if (rowIndex == 0) {
                    canvas.drawRect(rect, headerBgPaint)
                } else if (rowIndex % 2 == 1) {
                    canvas.drawRect(rect, zebraPaint)
                }
                canvas.drawRect(rect, borderPaint)

                val value = row.getOrElse(c) { "" }
                val p = if (rowIndex == 0) headerPaint else textPaint
                canvas.drawText(value, x + 16f, y + (rowHeight * 0.68f), p)
                x += cellW
            }
            y += rowHeight
        }

        // Auto-crop tepi putih berlebih pada hasil render tabel
        val croppedMaster = if (autoCropMargin) {
            PdfEngine.autoCropWhiteMargins(masterBmp, symmetricPaddingPx = 24)
        } else masterBmp

        // Sesuaikan penuh (Full Page Fit) ke ukuran kertas A4 / A3 dengan margin sama rata
        val marginEqual = 32
        val targetW = paperSize.widthPt
        val targetH = paperSize.heightPt
        val availW = targetW - (marginEqual * 2)
        val availH = targetH - (marginEqual * 2)

        val scale = if (fitFullPage) {
            minOf(availW.toFloat() / croppedMaster.width, availH.toFloat() / croppedMaster.height)
        } else {
            availW.toFloat() / croppedMaster.width
        }

        val scaledW = (croppedMaster.width * scale).toInt()
        val scaledH = (croppedMaster.height * scale).toInt()

        val pdfDoc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(targetW, targetH, 1).create()
        val page = pdfDoc.startPage(pageInfo)
        page.canvas.drawColor(Color.WHITE)

        // Posisikan simetris dengan margin atas-bawah-kiri-kanan yang proporsional & tidak lebar
        val leftOffset = (targetW - scaledW) / 2
        val topOffset = if (fitFullPage) (targetH - scaledH) / 2 else marginEqual

        val dstRect = Rect(leftOffset, topOffset, leftOffset + scaledW, topOffset + scaledH)
        page.canvas.drawBitmap(croppedMaster, null, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
        pdfDoc.finishPage(page)

        return PdfEngine.savePdfToDownloads(context, pdfDoc, outputName)
    }

    private fun readSpreadsheetRows(context: Context, uri: Uri): List<List<String>> {
        val result = mutableListOf<List<String>>()
        val mime = context.contentResolver.getType(uri) ?: ""
        val path = uri.toString().lowercase()

        if (mime.contains("csv") || path.endsWith(".csv") || path.endsWith(".txt")) {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream)).forEachLine { line ->
                    if (line.isNotBlank()) {
                        val sep = if (line.contains(";")) ";" else ","
                        result.add(line.split(sep).map { it.trim().removeSurrounding("\"") })
                    }
                }
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ReadableWorkbook(stream).use { wb ->
                    val sheet = wb.firstSheet
                    sheet.openStream().use { rowStream ->
                        rowStream.forEach { row ->
                            val cells = (0 until row.cellCount).map { idx ->
                                row.getCellText(idx) ?: ""
                            }
                            if (cells.any { it.isNotBlank() }) {
                                result.add(cells)
                            }
                        }
                    }
                }
            }
        }
        return result
    }
}
