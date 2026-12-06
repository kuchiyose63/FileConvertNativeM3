package com.diy.fileconvert.ui

import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.diy.fileconvert.engine.AnnotationType
import com.diy.fileconvert.engine.PdfAnnotationItem
import com.diy.fileconvert.engine.PdfEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PdfEditorScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(0) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var activeTool by remember { mutableStateOf(AnnotationType.PEN) }
    var activeColor by remember { mutableStateOf(Color(0xFFD32F2F)) }
    var annotations by remember { mutableStateOf(listOf<PdfAnnotationItem>()) }
    var currentStroke by remember { mutableStateOf(listOf<PointF>()) }
    var rotations by remember { mutableStateOf(mapOf<Int, Float>()) }
    var deletedPages by remember { mutableStateOf(setOf<Int>()) }
    var autoCropOnSave by remember { mutableStateOf(true) }

    var showTextDialog by remember { mutableStateOf(false) }
    var pendingTextRatio by remember { mutableStateOf(PointF(0.2f, 0.2f)) }
    var inputText by remember { mutableStateOf("") }
    var isExporting by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pdfUri = uri
            annotations = emptyList()
            rotations = emptyMap()
            deletedPages = emptySet()
            currentPage = 0
            scope.launch(Dispatchers.IO) {
                val count = PdfEngine.getPageCount(context, uri)
                val bmp = PdfEngine.renderPage(context, uri, 0, 1.8f)
                withContext(Dispatchers.Main) {
                    pageCount = count
                    pageBitmap = bmp
                }
            }
        }
    }

    LaunchedEffect(pdfUri, currentPage) {
        val uri = pdfUri ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val bmp = PdfEngine.renderPage(context, uri, currentPage, 1.8f)
            withContext(Dispatchers.Main) { pageBitmap = bmp }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header & Tombol Pilih PDF
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("PDF Editor Pro", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Edit teks, stabilo, tanda tangan & auto-crop", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Buka PDF")
            }
        }

        if (pdfUri == null) {
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(24.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.EditDocument, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text("Pilih file PDF untuk mulai mengedit", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                            Text("Pilih File PDF")
                        }
                    }
                }
            }
        } else {
            // Toolbar Alat Editor (Material 3 FilterChips)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tools = listOf(
                    Triple(AnnotationType.PEN, "Pena / TTD", Icons.Default.Draw),
                    Triple(AnnotationType.HIGHLIGHT, "Stabilo", Icons.Default.Highlight),
                    Triple(AnnotationType.TEXT, "Tambah Teks", Icons.Default.TextFields),
                    Triple(AnnotationType.RECT, "Kotak", Icons.Default.CropSquare),
                    Triple(AnnotationType.WHITEOUT, "Tutup Putih", Icons.Default.AutoFixNormal)
                )
                items(tools.size) { i ->
                    val (type, label, icon) = tools[i]
                    FilterChip(
                        selected = activeTool == type,
                        onClick = { activeTool = type },
                        label = { Text(label) },
                        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                }
            }

            // Pilihan Warna & Aksi Halaman
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val colors = listOf(Color(0xFFD32F2F), Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFFFBC02D), Color.Black)
                    colors.forEach { col ->
                        Surface(
                            onClick = { activeColor = col },
                            shape = RoundedCornerShape(50),
                            color = col,
                            modifier = Modifier.size(if (activeColor == col) 30.dp else 24.dp),
                            border = if (activeColor == col) ButtonDefaults.outlinedButtonBorder else null
                        ) {}
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = {
                        if (annotations.isNotEmpty()) annotations = annotations.dropLast(1)
                    }) { Icon(Icons.Default.Undo, "Undo") }

                    IconButton(onClick = {
                        val cur = rotations[currentPage] ?: 0f
                        rotations = rotations + (currentPage to (cur + 90f) % 360f)
                    }) { Icon(Icons.Default.RotateRight, "Putar 90°") }

                    IconButton(onClick = {
                        deletedPages = if (deletedPages.contains(currentPage)) deletedPages - currentPage else deletedPages + currentPage
                    }) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            "Hapus Halaman",
                            tint = if (deletedPages.contains(currentPage)) MaterialTheme.colorScheme.error else LocalContentColor.current
                        )
                    }
                }
            }

            // Kanvas Pratinjau & Gambar Halaman PDF
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(16.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0xFFE2E8F0)),
                    contentAlignment = Alignment.Center
                ) {
                    pageBitmap?.let { bmp ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                                .fillMaxSize()
                                .pointerInput(activeTool, activeColor, currentPage) {
                                    detectTapGestures { offset ->
                                        val rx = offset.x / size.width
                                        val ry = offset.y / size.height
                                        if (activeTool == AnnotationType.TEXT) {
                                            pendingTextRatio = PointF(rx, ry)
                                            inputText = ""
                                            showTextDialog = true
                                        } else if (activeTool == AnnotationType.WHITEOUT) {
                                            annotations = annotations + PdfAnnotationItem(
                                                pageIndex = currentPage,
                                                type = AnnotationType.WHITEOUT,
                                                xRatio = rx,
                                                yRatio = ry
                                            )
                                        }
                                    }
                                }
                                .pointerInput(activeTool, activeColor, currentPage) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            currentStroke = listOf(PointF(start.x / size.width, start.y / size.height))
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            val pt = PointF(
                                                (change.position.x / size.width).coerceIn(0f, 1f),
                                                (change.position.y / size.height).coerceIn(0f, 1f)
                                            )
                                            currentStroke = currentStroke + pt
                                        },
                                        onDragEnd = {
                                            if (currentStroke.size >= 2 &&
                                                (activeTool == AnnotationType.PEN || activeTool == AnnotationType.HIGHLIGHT || activeTool == AnnotationType.RECT)
                                            ) {
                                                annotations = annotations + PdfAnnotationItem(
                                                    pageIndex = currentPage,
                                                    type = activeTool,
                                                    points = currentStroke,
                                                    colorInt = activeColor.toArgb()
                                                )
                                            }
                                            currentStroke = emptyList()
                                        }
                                    )
                                }
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Halaman PDF",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds
                            )

                            // Overlay live anotasi di atas gambar PDF
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val w = size.width
                                val h = size.height
                                annotations.filter { it.pageIndex == currentPage }.forEach { ann ->
                                    when (ann.type) {
                                        AnnotationType.PEN, AnnotationType.HIGHLIGHT -> {
                                            if (ann.points.size >= 2) {
                                                val p = Path().apply {
                                                    moveTo(ann.points[0].x * w, ann.points[0].y * h)
                                                    ann.points.drop(1).forEach { lineTo(it.x * w, it.y * h) }
                                                }
                                                drawPath(
                                                    path = p,
                                                    color = Color(ann.colorInt).copy(alpha = if (ann.type == AnnotationType.HIGHLIGHT) 0.38f else 1f),
                                                    style = Stroke(width = if (ann.type == AnnotationType.HIGHLIGHT) 24f else 6f)
                                                )
                                            }
                                        }
                                        AnnotationType.RECT -> {
                                            if (ann.points.size >= 2) {
                                                val p1 = ann.points.first()
                                                val p2 = ann.points.last()
                                                drawRect(
                                                    color = Color(ann.colorInt),
                                                    topLeft = Offset(p1.x * w, p1.y * h),
                                                    size = androidx.compose.ui.geometry.Size((p2.x - p1.x) * w, (p2.y - p1.y) * h),
                                                    style = Stroke(width = 5f)
                                                )
                                            }
                                        }
                                        AnnotationType.WHITEOUT -> {
                                            drawRect(
                                                color = Color.White,
                                                topLeft = Offset(ann.xRatio * w, ann.yRatio * h),
                                                size = androidx.compose.ui.geometry.Size(w * 0.28f, h * 0.045f)
                                            )
                                        }
                                        AnnotationType.TEXT -> {
                                            drawCircle(Color(ann.colorInt), radius = 8f, center = Offset(ann.xRatio * w, ann.yRatio * h))
                                        }
                                    }
                                }
                                if (currentStroke.size >= 2) {
                                    val p = Path().apply {
                                        moveTo(currentStroke[0].x * w, currentStroke[0].y * h)
                                        currentStroke.drop(1).forEach { lineTo(it.x * w, it.y * h) }
                                    }
                                    drawPath(p, color = activeColor, style = Stroke(width = 6f))
                                }
                            }

                            if (deletedPages.contains(currentPage)) {
                                Box(Modifier.fillMaxSize().background(Color.Red.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                                    Text("HALAMAN AKAN DIHAPUS", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Navigasi Halaman & Opsi Simpan
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (currentPage > 0) currentPage-- }, enabled = currentPage > 0) {
                        Icon(Icons.Default.ChevronLeft, "Sebelumnya")
                    }
                    Text("Hal ${currentPage + 1} / $pageCount", fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { if (currentPage < pageCount - 1) currentPage++ }, enabled = currentPage < pageCount - 1) {
                        Icon(Icons.Default.ChevronRight, "Berikutnya")
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoCropOnSave, onCheckedChange = { autoCropOnSave = it })
                    Text("Auto-Crop Margin", style = MaterialTheme.typography.bodySmall)
                }
            }

            Button(
                onClick = {
                    val uri = pdfUri ?: return@Button
                    isExporting = true
                    scope.launch(Dispatchers.IO) {
                        val saved = PdfEngine.exportEditedPdf(
                            context, uri, annotations, rotations, deletedPages, autoCropOnSave,
                            "Edited_${System.currentTimeMillis()}.pdf"
                        )
                        withContext(Dispatchers.Main) {
                            isExporting = false
                            Toast.makeText(
                                context,
                                if (saved != null) "Tersimpan di Downloads/FileConvertPro" else "Gagal menyimpan PDF",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isExporting
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (isExporting) "Menyimpan PDF..." else "Simpan & Ekspor PDF")
            }
        }
    }

    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Sisipkan Teks di Halaman") },
            text = {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("Ketik teks...") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (inputText.isNotBlank()) {
                        annotations = annotations + PdfAnnotationItem(
                            pageIndex = currentPage,
                            type = AnnotationType.TEXT,
                            text = inputText,
                            xRatio = pendingTextRatio.x,
                            yRatio = pendingTextRatio.y,
                            colorInt = activeColor.toArgb()
                        )
                    }
                    showTextDialog = false
                }) { Text("Tambahkan") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Batal") }
            }
        )
    }
}
