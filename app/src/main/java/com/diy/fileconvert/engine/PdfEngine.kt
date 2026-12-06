package com.diy.fileconvert.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class EditablePdfTextBlock(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val originalText: String,
    val currentText: String,
    val xRatio: Float,
    val yRatio: Float,
    val widthRatio: Float,
    val heightRatio: Float,
    val baselineRatio: Float,
    val fontSizePt: Float,
    val isNewBlock: Boolean = false,
    val isBold: Boolean = false,
    val textColorInt: Int = Color.BLACK,
    val paperColorInt: Int = Color.WHITE
) {
    val isModified: Boolean
        get() = isNewBlock || currentText != originalText
}

object PdfEngine {

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensurePdfBoxInit(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    fun renderPage(context: Context, uri: Uri, pageIndex: Int, scale: Float = 2.2f): Bitmap? {
        return try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
                    renderer.openPage(pageIndex).use { page ->
                        val width = (page.width * scale).toInt().coerceAtLeast(100)
                        val height = (page.height * scale).toInt().coerceAtLeast(100)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    fun getPageCount(context: Context, uri: Uri): Int {
        return try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return 0
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    renderer.pageCount
                }
            }
        } catch (e: Exception) {
            0
        }
    }

    // Ekstrak seluruh teks yang ada di halaman PDF menjadi blok interaktif siap klik & edit
    fun extractEditableTextBlocks(
        context: Context,
        uri: Uri,
        pageIndex: Int,
        renderedBitmap: Bitmap?
    ): List<EditablePdfTextBlock> {
        ensurePdfBoxInit(context)
        val blocks = mutableListOf<EditablePdfTextBlock>()

        try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                PDDocument.load(inputStream).use { doc ->
                    if (pageIndex < 0 || pageIndex >= doc.numberOfPages) return emptyList()
                    val page = doc.getPage(pageIndex)
                    val cropBox = page.cropBox ?: page.mediaBox
                    val pageW = cropBox.width.coerceAtLeast(1f)
                    val pageH = cropBox.height.coerceAtLeast(1f)

                    val stripper = object : PDFTextStripper() {
                        init {
                            sortByPosition = true
                            startPage = pageIndex + 1
                            endPage = pageIndex + 1
                        }

                        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
                            if (textPositions.isNullOrEmpty()) return

                            // Pecah baris jika ada jarak horizontal lebar (misal antar kolom tabel)
                            val segments = mutableListOf<MutableList<TextPosition>>()
                            var currentSeg = mutableListOf<TextPosition>()

                            for (pos in textPositions) {
                                if (currentSeg.isNotEmpty()) {
                                    val prev = currentSeg.last()
                                    val prevEnd = prev.xDirAdj + prev.widthDirAdj
                                    val gap = pos.xDirAdj - prevEnd
                                    val spaceThreshold = max(prev.widthOfSpace * 2.4f, prev.fontSizeInPt * 0.9f)
                                    if (gap > spaceThreshold) {
                                        segments.add(currentSeg)
                                        currentSeg = mutableListOf()
                                    }
                                }
                                currentSeg.add(pos)
                            }
                            if (currentSeg.isNotEmpty()) segments.add(currentSeg)

                            for (seg in segments) {
                                val segText = seg.joinToString("") { it.unicode ?: "" }.trim()
                                if (segText.isEmpty()) continue

                                val minX = seg.minOf { it.xDirAdj }
                                val maxX = seg.maxOf { it.xDirAdj + it.widthDirAdj }
                                val maxBaseline = seg.maxOf { it.yDirAdj }
                                val avgFontPt = seg.map { it.fontSizeInPt }.average().toFloat().coerceIn(6f, 72f)
                                val maxGlyphH = seg.maxOf { max(it.heightDir, it.fontSizeInPt * 0.9f) }

                                val topPt = (maxBaseline - maxGlyphH * 0.92f).coerceAtLeast(0f)
                                val boxH = (maxGlyphH * 1.25f).coerceAtLeast(avgFontPt * 1.15f)
                                val boxW = (maxX - minX).coerceAtLeast(avgFontPt * 0.8f)

                                val xR = (minX / pageW).coerceIn(0f, 0.98f)
                                val yR = (topPt / pageH).coerceIn(0f, 0.98f)
                                val wR = (boxW / pageW).coerceIn(0.02f, 1f - xR)
                                val hR = (boxH / pageH).coerceIn(0.015f, 1f - yR)
                                val baseR = (maxBaseline / pageH).coerceIn(0.01f, 0.99f)

                                val paperCol = renderedBitmap?.let {
                                    samplePaperColor(it, xR, yR)
                                } ?: Color.WHITE

                                val isBoldDetected = seg.any {
                                    it.font?.name?.lowercase()?.contains("bold") == true
                                }

                                blocks.add(
                                    EditablePdfTextBlock(
                                        pageIndex = pageIndex,
                                        originalText = segText,
                                        currentText = segText,
                                        xRatio = xR,
                                        yRatio = yR,
                                        widthRatio = wR,
                                        heightRatio = hR,
                                        baselineRatio = baseR,
                                        fontSizePt = avgFontPt,
                                        isNewBlock = false,
                                        isBold = isBoldDetected,
                                        textColorInt = Color.BLACK,
                                        paperColorInt = paperCol
                                    )
                                )
                            }
                        }
                    }
                    stripper.getText(doc)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return blocks
    }

    fun samplePaperColor(bitmap: Bitmap, xRatio: Float, yRatio: Float): Int {
        // Ambil sampel tepat di atas kotak teks agar tidak terkena tinta huruf
        val px = (xRatio * bitmap.width).toInt().coerceIn(2, bitmap.width - 3)
        val py = ((yRatio * bitmap.height).toInt() - 3).coerceIn(2, bitmap.height - 3)
        val sample = bitmap.getPixel(px, py)
        val r = (sample shr 16) and 0xFF
        val g = (sample shr 8) and 0xFF
        val b = sample and 0xFF
        return if (r > 200 && g > 200 && b > 200) sample else Color.WHITE
    }

    // Simpan perubahan teks langsung ke vektor PDF asli menggunakan PDFBox
    fun saveVectorEditedPdf(
        context: Context,
        uri: Uri,
        allBlocks: List<EditablePdfTextBlock>,
        autoCropMargin: Boolean,
        outputName: String
    ): Result<Uri> {
        ensurePdfBoxInit(context)
        return try {
            val tempFile = File(context.cacheDir, "edited_temp_${System.currentTimeMillis()}.pdf")

            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                PDDocument.load(inputStream).use { doc ->
                    val modifiedByPage = allBlocks.filter { it.isModified }.groupBy { it.pageIndex }

                    for ((pageIdx, pageBlocks) in modifiedByPage) {
                        if (pageIdx !in 0 until doc.numberOfPages) continue
                        val page = doc.getPage(pageIdx)
                        val box = page.cropBox ?: page.mediaBox
                        val pageW = box.width
                        val pageH = box.height

                        PDPageContentStream(
                            doc,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        ).use { cs ->
                            for (block in pageBlocks) {
                                val leftPdf = box.lowerLeftX + (block.xRatio * pageW)
                                val widthPdf = block.widthRatio * pageW
                                val heightPdf = block.heightRatio * pageH
                                val topFromBottomPdf = box.lowerLeftY + pageH - (block.yRatio * pageH)
                                val bottomPdf = topFromBottomPdf - heightPdf

                                // 1. Bersihkan area teks lama pada PDF jika ini edit teks existing
                                if (!block.isNewBlock) {
                                    val pr = (block.paperColorInt shr 16) and 0xFF
                                    val pg = (block.paperColorInt shr 8) and 0xFF
                                    val pb = block.paperColorInt and 0xFF
                                    cs.setNonStrokingColor(pr, pg, pb)
                                    cs.addRect(
                                        leftPdf - 1.5f,
                                        bottomPdf - 1.5f,
                                        widthPdf + 3f,
                                        heightPdf + 3f
                                    )
                                    cs.fill()
                                }

                                // 2. Tulis teks vektor pengganti / baru jika tidak dikosongkan
                                if (block.currentText.isNotEmpty()) {
                                    val font = if (block.isBold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA
                                    val tr = (block.textColorInt shr 16) and 0xFF
                                    val tg = (block.textColorInt shr 8) and 0xFF
                                    val tb = block.textColorInt and 0xFF
                                    cs.setNonStrokingColor(tr, tg, tb)

                                    val baselineY = if (!block.isNewBlock) {
                                        box.lowerLeftY + pageH - (block.baselineRatio * pageH)
                                    } else {
                                        topFromBottomPdf - (block.fontSizePt * 0.85f)
                                    }

                                    val lines = block.currentText.split("\n")
                                    val lineStep = block.fontSizePt * 1.2f
                                    lines.forEachIndexed { lineIndex, rawLine ->
                                        val safeLine = sanitizeWinAnsi(rawLine)
                                        cs.beginText()
                                        cs.setFont(font, block.fontSizePt)
                                        cs.newLineAtOffset(leftPdf, baselineY - (lineIndex * lineStep))
                                        cs.showText(safeLine)
                                        cs.endText()
                                    }
                                }
                            }
                        }
                    }

                    // Opsional: Auto-crop margin putih dengan menyesuaikan CropBox vektor halaman
                    if (autoCropMargin) {
                        for (i in 0 until doc.numberOfPages) {
                            val bmp = renderPage(context, uri, i, 1.0f) ?: continue
                            val cropRectRatio = detectContentBoundsRatio(bmp)
                            bmp.recycle()
                            if (cropRectRatio != null) {
                                val page = doc.getPage(i)
                                val mb = page.mediaBox
                                val padPt = 18f
                                val newX = (mb.lowerLeftX + cropRectRatio.left * mb.width - padPt).coerceAtLeast(mb.lowerLeftX)
                                val newTop = (mb.upperRightY - cropRectRatio.top * mb.height + padPt).coerceAtMost(mb.upperRightY)
                                val newRight = (mb.lowerLeftX + cropRectRatio.right * mb.width + padPt).coerceAtMost(mb.upperRightX)
                                val newBottom = (mb.upperRightY - cropRectRatio.bottom * mb.height - padPt).coerceAtLeast(mb.lowerLeftY)
                                if (newRight > newX + 50f && newTop > newBottom + 50f) {
                                    page.cropBox = PDRectangle(newX, newBottom, newRight - newX, newTop - newBottom)
                                }
                            }
                        }
                    }

                    doc.save(tempFile)
                }
            }

            val savedUri = copyFileToDownloads(context, tempFile, outputName)
            tempFile.delete()
            if (savedUri != null) {
                Result.success(savedUri)
            } else {
                Result.failure(IllegalStateException("Gagal menyimpan file PDF ke Downloads"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun sanitizeWinAnsi(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch.code in 0x20..0xFF) {
                sb.append(ch)
            } else {
                sb.append(' ')
            }
        }
        return sb.toString()
    }

    private fun detectContentBoundsRatio(source: Bitmap, whiteThreshold: Int = 242): RectF? {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        var found = false

        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val c = pixels[rowOffset + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r < whiteThreshold || g < whiteThreshold || b < whiteThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    found = true
                }
            }
        }
        if (!found || maxX <= minX || maxY <= minY) return null
        return RectF(minX.toFloat() / w, minY.toFloat() / h, maxX.toFloat() / w, maxY.toFloat() / h)
    }

    // AUTO-CROP MARGIN PUTIH BITMAP (untuk Join/Split & Excel->PDF)
    fun autoCropWhiteMargins(source: Bitmap, symmetricPaddingPx: Int = 36, whiteThreshold: Int = 242): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        var foundContent = false

        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val c = pixels[rowOffset + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r < whiteThreshold || g < whiteThreshold || b < whiteThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    foundContent = true
                }
            }
        }

        if (!foundContent || maxX <= minX || maxY <= minY) return source

        val contentW = maxX - minX + 1
        val contentH = maxY - minY + 1
        val outW = contentW + (symmetricPaddingPx * 2)
        val outH = contentH + (symmetricPaddingPx * 2)

        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.WHITE)

        val srcRect = Rect(minX, minY, maxX + 1, maxY + 1)
        val dstRect = Rect(symmetricPaddingPx, symmetricPaddingPx, symmetricPaddingPx + contentW, symmetricPaddingPx + contentH)
        canvas.drawBitmap(source, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
        return result
    }

    fun joinPdfs(context: Context, uris: List<Uri>, autoCropMargin: Boolean, outputName: String): Uri? {
        val outDoc = PdfDocument()
        var currentPageNum = 1

        for (uri in uris) {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: continue
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val rawBmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                            rawBmp.eraseColor(Color.WHITE)
                            page.render(rawBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            val finalBmp = if (autoCropMargin) autoCropWhiteMargins(rawBmp, 40) else rawBmp
                            val pageInfo = PdfDocument.PageInfo.Builder(finalBmp.width, finalBmp.height, currentPageNum++).create()
                            val newPage = outDoc.startPage(pageInfo)
                            newPage.canvas.drawBitmap(finalBmp, 0f, 0f, null)
                            outDoc.finishPage(newPage)

                            if (finalBmp != rawBmp) finalBmp.recycle()
                            rawBmp.recycle()
                        }
                    }
                }
            }
        }
        return savePdfToDownloads(context, outDoc, outputName)
    }

    fun splitPdf(context: Context, uri: Uri, selectedPages: List<Int>, autoCropMargin: Boolean, outputName: String): Uri? {
        val outDoc = PdfDocument()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        var pageNum = 1

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                for (idx in selectedPages.sorted()) {
                    if (idx in 0 until renderer.pageCount) {
                        renderer.openPage(idx).use { page ->
                            val rawBmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                            rawBmp.eraseColor(Color.WHITE)
                            page.render(rawBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                            val finalBmp = if (autoCropMargin) autoCropWhiteMargins(rawBmp, 40) else rawBmp
                            val pageInfo = PdfDocument.PageInfo.Builder(finalBmp.width, finalBmp.height, pageNum++).create()
                            val newPage = outDoc.startPage(pageInfo)
                            newPage.canvas.drawBitmap(finalBmp, 0f, 0f, null)
                            outDoc.finishPage(newPage)

                            if (finalBmp != rawBmp) finalBmp.recycle()
                            rawBmp.recycle()
                        }
                    }
                }
            }
        }
        return savePdfToDownloads(context, outDoc, outputName)
    }

    private fun copyFileToDownloads(context: Context, sourceFile: File, fileName: String): Uri? {
        val cleanName = if (fileName.endsWith(".pdf")) fileName else "$fileName.pdf"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FileConvertPro")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    context.contentResolver.openOutputStream(it)?.use { out ->
                        sourceFile.inputStream().use { input -> input.copyTo(out) }
                    }
                }
                uri
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FileConvertPro")
                if (!dir.exists()) dir.mkdirs()
                val dest = File(dir, cleanName)
                sourceFile.copyTo(dest, overwrite = true)
                Uri.fromFile(dest)
            }
        } catch (e: Exception) {
            null
        }
    }

    fun savePdfToDownloads(context: Context, pdfDocument: PdfDocument, fileName: String): Uri? {
        val cleanName = if (fileName.endsWith(".pdf")) fileName else "$fileName.pdf"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FileConvertPro")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    context.contentResolver.openOutputStream(it)?.use { out ->
                        pdfDocument.writeTo(out)
                    }
                }
                pdfDocument.close()
                uri
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FileConvertPro")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, cleanName)
                FileOutputStream(file).use { out -> pdfDocument.writeTo(out) }
                pdfDocument.close()
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            pdfDocument.close()
            null
        }
    }
}
