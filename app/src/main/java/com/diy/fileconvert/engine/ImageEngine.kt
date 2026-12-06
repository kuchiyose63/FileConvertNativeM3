package com.diy.fileconvert.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import kotlin.math.abs

object ImageEngine {

    enum class PasFotoSize(val label: String, val wPx: Int, val hPx: Int) {
        SIZE_2X3("2 × 3 cm (236×354 px)", 236, 354),
        SIZE_3X4("3 × 4 cm (354×472 px)", 354, 472),
        SIZE_4X6("4 × 6 cm (472×709 px)", 472, 709)
    }

    enum class BgColorPreset(val label: String, val colorInt: Int) {
        RED("Merah Pas Foto (#DB1514)", Color.parseColor("#DB1514")),
        BLUE("Biru Pas Foto (#0B4EA2)", Color.parseColor("#0B4EA2")),
        WHITE("Putih Bersih (#FFFFFF)", Color.WHITE)
    }

    fun loadBitmap(context: Context, uri: Uri): Bitmap? {
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        }
    }

    // Hapus latar belakang berbasis Flood-Fill dari 4 sudut & tepi gambar, lalu ganti warna Merah/Biru
    fun createPasFoto(
        source: Bitmap,
        size: PasFotoSize,
        bgColor: BgColorPreset,
        tolerance: Int = 42,
        create4RSheet: Boolean = false
    ): Bitmap {
        // 1. Scale & center-crop ke rasio pas foto terlebih dahulu
        val srcRatio = source.width.toFloat() / source.height
        val dstRatio = size.wPx.toFloat() / size.hPx
        val cropRect = if (srcRatio > dstRatio) {
            val newW = (source.height * dstRatio).toInt()
            val left = (source.width - newW) / 2
            Rect(left, 0, left + newW, source.height)
        } else {
            val newH = (source.width / dstRatio).toInt()
            val top = (source.height - newH) / 2
            Rect(0, top, source.width, top + newH)
        }

        val scaled = Bitmap.createBitmap(size.wPx, size.hPx, Bitmap.Config.ARGB_8888)
        Canvas(scaled).drawBitmap(source, cropRect, Rect(0, 0, size.wPx, size.hPx), Paint(Paint.FILTER_BITMAP_FLAG))

        // 2. Deteksi piksel background dari tepi gambar dengan BFS Flood-Fill
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()

        fun colorDist(c1: Int, c2: Int): Int {
            val dr = abs(((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF))
            val dg = abs(((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF))
            val db = abs((c1 and 0xFF) - (c2 and 0xFF))
            return (dr + dg + db) / 3
        }

        // Masukkan titik awal dari tepi kiri, kanan, dan atas
        for (x in 0 until w) {
            queue.add(x)
            visited[x] = true
        }
        for (y in 0 until h) {
            val leftIdx = y * w
            val rightIdx = y * w + (w - 1)
            if (!visited[leftIdx]) { queue.add(leftIdx); visited[leftIdx] = true }
            if (!visited[rightIdx]) { queue.add(rightIdx); visited[rightIdx] = true }
        }

        val dirs = intArrayOf(-1, 1, -w, w)
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val curColor = pixels[idx]
            pixels[idx] = bgColor.colorInt

            val cx = idx % w
            val cy = idx / w
            for (d in dirs) {
                val nx = if (d == -1) cx - 1 else if (d == 1) cx + 1 else cx
                val ny = if (d == -w) cy - 1 else if (d == w) cy + 1 else cy
                if (nx in 0 until w && ny in 0 until h) {
                    val nIdx = ny * w + nx
                    if (!visited[nIdx] && colorDist(curColor, pixels[nIdx]) <= tolerance) {
                        visited[nIdx] = true
                        queue.add(nIdx)
                    }
                }
            }
        }

        val singlePhoto = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        singlePhoto.setPixels(pixels, 0, w, 0, 0, w, h)

        if (!create4RSheet) return singlePhoto

        // 3. Susun ke lembar cetak 4R (1200 x 1800 px @300 DPI)
        val sheet = Bitmap.createBitmap(1200, 1800, Bitmap.Config.ARGB_8888)
        val sCanvas = Canvas(sheet)
        sCanvas.drawColor(Color.WHITE)
        val gap = 28
        val cols = (1200 - gap) / (w + gap)
        val rows = (1800 - gap) / (h + gap)
        val borderPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val left = gap + c * (w + gap)
                val top = gap + r * (h + gap)
                sCanvas.drawBitmap(singlePhoto, left.toFloat(), top.toFloat(), null)
                sCanvas.drawRect(left.toFloat(), top.toFloat(), (left + w).toFloat(), (top + h).toFloat(), borderPaint)
            }
        }
        return sheet
    }

    // Ubah Resolusi Foto
    fun resizeImage(source: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        return Bitmap.createScaledBitmap(source, targetWidth.coerceAtLeast(16), targetHeight.coerceAtLeast(16), true)
    }

    fun saveBitmapToGallery(context: Context, bitmap: Bitmap, fileName: String, isPng: Boolean = false, quality: Int = 92): Uri? {
        val ext = if (isPng) "png" else "jpg"
        val mime = if (isPng) "image/png" else "image/jpeg"
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val cleanName = if (fileName.endsWith(".$ext")) fileName else "$fileName.$ext"

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FileConvertPro")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    context.contentResolver.openOutputStream(it)?.use { out ->
                        bitmap.compress(format, quality, out)
                    }
                }
                uri
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "FileConvertPro")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, cleanName)
                FileOutputStream(file).use { out -> bitmap.compress(format, quality, out) }
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            null
        }
    }
}
