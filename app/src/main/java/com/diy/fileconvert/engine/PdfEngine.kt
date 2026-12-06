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
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class PdfTextItem(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val text: String,
    val xRatio: Float,
    val yRatio: Float,
    val widthRatio: Float = 0.30f,
    val heightRatio: Float = 0.045f,
    val isEditReplacement: Boolean = false,
    val coverColorInt: Int = Color.WHITE,
    val textColorInt: Int = Color.BLACK,
    val fontSizeSp: Float = 16f,
    val isBold: Boolean = false
)

object PdfEngine {

    fun renderPage(context: Context, uri: Uri, pageIndex: Int, scale: Float = 2.0f): Bitmap? {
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

    // Ambil warna latar belakang kertas di sekitar titik agar penimpaan Edit Teks menyatu mulus
    fun samplePaperColor(bitmap: Bitmap, xRatio: Float, yRatio: Float): Int {
        val px = (xRatio * bitmap.width).toInt().coerceIn(2, bitmap.width - 3)
        val py = (yRatio * bitmap.height).toInt().coerceIn(2, bitmap.height - 3)
        val sample = bitmap.getPixel(px, py)
        val r = (sample shr 16) and 0xFF
        val g = (sample shr 8) and 0xFF
        val b = sample and 0xFF
        // Jika kebetulan mengenai huruf gelap, kembalikan putih bersih
        return if (r > 195 && g > 195 && b > 195) sample else Color.WHITE
    }

    // AUTO-CROP MARGIN PUTIH: Memotong margin putih berlebih & memberi tepi sama rata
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

    fun exportEditedPdf(
        context: Context,
        uri: Uri,
        textItems: List<PdfTextItem>,
        autoCropMargin: Boolean,
        outputName: String
    ): Uri? {
        val outDoc = PdfDocument()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        var outPageNum = 1

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        val scale = 2.4f
                        val bmp = Bitmap.createBitmap(
                            (page.width * scale).toInt(),
                            (page.height * scale).toInt(),
                            Bitmap.Config.ARGB_8888
                        )
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val canvas = Canvas(bmp)
                        textItems.filter { it.pageIndex == i }.forEach { item ->
                            drawTextItemOnCanvas(canvas, bmp.width.toFloat(), bmp.height.toFloat(), item)
                        }

                        val finalBmp = if (autoCropMargin) autoCropWhiteMargins(bmp, 40) else bmp

                        val info = PdfDocument.PageInfo.Builder(finalBmp.width, finalBmp.height, outPageNum++).create()
                        val outPage = outDoc.startPage(info)
                        outPage.canvas.drawBitmap(finalBmp, 0f, 0f, null)
                        outDoc.finishPage(outPage)

                        if (finalBmp != bmp) finalBmp.recycle()
                        bmp.recycle()
                    }
                }
            }
        }
        return savePdfToDownloads(context, outDoc, outputName)
    }

    fun drawTextItemOnCanvas(canvas: Canvas, w: Float, h: Float, item: PdfTextItem) {
        val left = item.xRatio * w
        val top = item.yRatio * h

        if (item.isEditReplacement) {
            val bgPaint = Paint().apply {
                color = item.coverColorInt
                style = Paint.Style.FILL
            }
            val boxW = (item.widthRatio * w).coerceAtLeast(40f)
            val boxH = (item.heightRatio * h).coerceAtLeast(24f)
            canvas.drawRect(left, top, left + boxW, top + boxH, bgPaint)
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.textColorInt
            textSize = item.fontSizeSp * (w / 600f)
            typeface = Typeface.create(
                Typeface.DEFAULT,
                if (item.isBold) Typeface.BOLD else Typeface.NORMAL
            )
        }

        val lines = item.text.split("\n")
        val lineHeight = textPaint.fontSpacing
        var baselineY = top + (textPaint.textSize * 0.95f)
        for (line in lines) {
            canvas.drawText(line, left + 4f, baselineY, textPaint)
            baselineY += lineHeight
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
