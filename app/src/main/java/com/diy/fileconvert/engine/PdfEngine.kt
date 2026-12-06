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

data class PdfAnnotationItem(
    val pageIndex: Int,
    val type: AnnotationType, // TEXT, HIGHLIGHT, PEN, RECT, SIGNATURE
    val points: List<PointF> = emptyList(),
    val text: String = "",
    val xRatio: Float = 0.2f,
    val yRatio: Float = 0.2f,
    val colorInt: Int = Color.RED,
    val strokeWidth: Float = 6f,
    val fontSize: Float = 24f
)

enum class AnnotationType { TEXT, HIGHLIGHT, PEN, RECT, WHITEOUT }

object PdfEngine {

    // Render 1 halaman PDF menjadi Bitmap resolusi tinggi
    fun renderPage(context: Context, uri: Uri, pageIndex: Int, scale: Float = 2.0f): Bitmap? {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
                renderer.openPage(pageIndex).use { page ->
                    val width = (page.width * scale).toInt()
                    val height = (page.height * scale).toInt()
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bitmap
                }
            }
        }
    }

    fun getPageCount(context: Context, uri: Uri): Int {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return 0
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                return renderer.pageCount
            }
        }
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

    // GABUNG PDF (JOIN) + Opsi Auto-Crop Margin Putih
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

    // PISAH PDF (SPLIT) berdasarkan daftar nomor halaman (0-based)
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

    // SIMPAN HASIL PDF EDITOR (Dengan Anotasi, Teks, Stabilo, Whiteout, Rotasi & Auto-Crop)
    fun exportEditedPdf(
        context: Context,
        uri: Uri,
        annotations: List<PdfAnnotationItem>,
        rotations: Map<Int, Float>,
        deletedPages: Set<Int>,
        autoCropMargin: Boolean,
        outputName: String
    ): Uri? {
        val outDoc = PdfDocument()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        var outPageNum = 1

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                for (i in 0 until renderer.pageCount) {
                    if (deletedPages.contains(i)) continue
                    renderer.openPage(i).use { page ->
                        val scale = 2.2f
                        val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val canvas = Canvas(bmp)
                        // Gambar seluruh anotasi pada halaman ini
                        annotations.filter { it.pageIndex == i }.forEach { ann ->
                            drawAnnotationOnCanvas(canvas, bmp.width.toFloat(), bmp.height.toFloat(), ann)
                        }

                        // Terapkan rotasi jika ada
                        val deg = rotations[i] ?: 0f
                        val rotatedBmp = if (deg != 0f) {
                            val matrix = Matrix().apply { postRotate(deg) }
                            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                        } else bmp

                        // Terapkan auto-crop margin jika diaktifkan
                        val finalBmp = if (autoCropMargin) autoCropWhiteMargins(rotatedBmp, 42) else rotatedBmp

                        val info = PdfDocument.PageInfo.Builder(finalBmp.width, finalBmp.height, outPageNum++).create()
                        val outPage = outDoc.startPage(info)
                        outPage.canvas.drawBitmap(finalBmp, 0f, 0f, null)
                        outDoc.finishPage(outPage)
                    }
                }
            }
        }
        return savePdfToDownloads(context, outDoc, outputName)
    }

    fun drawAnnotationOnCanvas(canvas: Canvas, w: Float, h: Float, ann: PdfAnnotationItem) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (ann.type) {
            AnnotationType.TEXT -> {
                paint.color = ann.colorInt
                paint.textSize = ann.fontSize * (w / 600f)
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText(ann.text, ann.xRatio * w, ann.yRatio * h, paint)
            }
            AnnotationType.WHITEOUT -> {
                paint.color = Color.WHITE
                paint.style = Paint.Style.FILL
                val left = ann.xRatio * w
                val top = ann.yRatio * h
                canvas.drawRect(left, top, left + (w * 0.28f), top + (h * 0.045f), paint)
            }
            AnnotationType.PEN, AnnotationType.HIGHLIGHT -> {
                if (ann.points.size >= 2) {
                    paint.color = ann.colorInt
                    paint.alpha = if (ann.type == AnnotationType.HIGHLIGHT) 95 else 255
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.strokeWidth = (if (ann.type == AnnotationType.HIGHLIGHT) 26f else ann.strokeWidth) * (w / 600f)
                    val path = Path()
                    path.moveTo(ann.points[0].x * w, ann.points[0].y * h)
                    for (idx in 1 until ann.points.size) {
                        path.lineTo(ann.points[idx].x * w, ann.points[idx].y * h)
                    }
                    canvas.drawPath(path, paint)
                }
            }
            AnnotationType.RECT -> {
                if (ann.points.size >= 2) {
                    paint.color = ann.colorInt
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = ann.strokeWidth * (w / 600f)
                    val p1 = ann.points.first()
                    val p2 = ann.points.last()
                    canvas.drawRect(p1.x * w, p1.y * h, p2.x * w, p2.y * h, paint)
                }
            }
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
