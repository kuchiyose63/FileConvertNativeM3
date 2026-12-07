package com.diy.fileconvert.ui

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.diy.fileconvert.engine.EditablePdfTextBlock
import com.diy.fileconvert.engine.PdfEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class PdfAcrobatMode { EDIT_CURSOR, ADD_CURSOR, ZOOM_PAN }

@Composable
fun PdfEditorScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(0) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var mode by remember { mutableStateOf(PdfAcrobatMode.EDIT_CURSOR) }
    var extractedPages by remember { mutableStateOf(setOf<Int>()) }
    var textBlocks by remember { mutableStateOf(listOf<EditablePdfTextBlock>()) }
    var focusedBlockId by remember { mutableStateOf<String?>(null) }
    var activeFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var isScanningText by remember { mutableStateOf(false) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var autoCropOnSave by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }

    // Helper untuk mengaktifkan fokus + kursor berkedip + keyboard pada blok teks
    fun activateCursorOnBlock(block: EditablePdfTextBlock) {
        focusedBlockId = block.id
        activeFieldValue = TextFieldValue(
            text = block.currentText,
            selection = TextRange(block.currentText.length)
        )
        keyboardController?.show()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pdfUri = uri
            extractedPages = emptySet()
            textBlocks = emptyList()
            focusedBlockId = null
            currentPage = 0
            zoomScale = 1f
            panOffset = Offset.Zero
            scope.launch(Dispatchers.IO) {
                val count = PdfEngine.getPageCount(context, uri)
                withContext(Dispatchers.Main) { pageCount = count }
            }
        }
    }

    LaunchedEffect(pdfUri, currentPage) {
        val uri = pdfUri ?: return@LaunchedEffect
        zoomScale = 1f
        panOffset = Offset.Zero
        focusedBlockId = null
        isScanningText = true

        withContext(Dispatchers.IO) {
            val bmp = PdfEngine.renderPage(context, uri, currentPage, 2.2f)
            val alreadyLoaded = extractedPages.contains(currentPage)
            val detected = if (!alreadyLoaded) {
                PdfEngine.extractEditableTextBlocks(context, uri, currentPage, bmp)
            } else emptyList()

            withContext(Dispatchers.Main) {
                pageBitmap = bmp
                if (!alreadyLoaded) {
                    extractedPages = extractedPages + currentPage
                    textBlocks = textBlocks + detected
                }
                isScanningText = false
            }
        }
    }

    val currentPageBlocks = remember(textBlocks, currentPage) {
        textBlocks.filter { it.pageIndex == currentPage }
    }
    val focusedBlock = remember(textBlocks, focusedBlockId) {
        textBlocks.find { it.id == focusedBlockId }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("PDF Text Editor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        pdfUri == null -> "Ketuk teks di dalam PDF untuk munculkan kursor edit"
                        isScanningText -> "Memindai teks di halaman..."
                        currentPageBlocks.isEmpty() -> "PDF gambar/scan: ketuk tulisan mana saja untuk munculkan kursor"
                        mode == PdfAcrobatMode.EDIT_CURSOR -> "Ketuk kotak teks untuk kursor edit (${currentPageBlocks.size} teks terdeteksi)"
                        mode == PdfAcrobatMode.ADD_CURSOR -> "Ketuk area kosong untuk memunculkan kursor teks baru"
                        else -> "Cubit 2 jari atau geser untuk memperbesar halaman"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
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
                        Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(10.dp))
                        Text("Buka file PDF untuk mengedit teks langsung", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                            Text("Pilih File PDF")
                        }
                    }
                }
            }
        } else {
            // Mode Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = mode == PdfAcrobatMode.EDIT_CURSOR,
                    onClick = { mode = PdfAcrobatMode.EDIT_CURSOR },
                    label = { Text("Edit Teks", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.TextFormat, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = mode == PdfAcrobatMode.ADD_CURSOR,
                    onClick = { mode = PdfAcrobatMode.ADD_CURSOR },
                    label = { Text("Tambah Teks", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.AddComment, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = mode == PdfAcrobatMode.ZOOM_PAN,
                    onClick = { mode = PdfAcrobatMode.ZOOM_PAN },
                    label = { Text("Zoom ${String.format("%.1f", zoomScale)}x", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.ZoomIn, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Bilah Zoom & Toolbar Format Teks Saat Kursor Aktif
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            zoomScale = (zoomScale - 0.5f).coerceAtLeast(1f)
                            if (zoomScale == 1f) panOffset = Offset.Zero
                        },
                        modifier = Modifier.size(32.dp)
                    ) { Icon(Icons.Default.ZoomOut, "Perkecil") }

                    TextButton(
                        onClick = { zoomScale = 1f; panOffset = Offset.Zero },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) { Text("${(zoomScale * 100).roundToInt()}%") }

                    IconButton(
                        onClick = { zoomScale = (zoomScale + 0.5f).coerceAtMost(5f) },
                        modifier = Modifier.size(32.dp)
                    ) { Icon(Icons.Default.ZoomIn, "Perbesar") }
                }

                if (focusedBlock != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = {
                                textBlocks = textBlocks.map {
                                    if (it.id == focusedBlock.id) it.copy(fontSizePt = (it.fontSizePt - 1f).coerceAtLeast(6f)) else it
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) { Icon(Icons.Default.TextDecrease, "Perkecil Huruf", modifier = Modifier.size(17.dp)) }

                        Text("${focusedBlock.fontSizePt.roundToInt()}pt", style = MaterialTheme.typography.labelSmall)

                        IconButton(
                            onClick = {
                                textBlocks = textBlocks.map {
                                    if (it.id == focusedBlock.id) it.copy(fontSizePt = (it.fontSizePt + 1f).coerceAtMost(48f)) else it
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) { Icon(Icons.Default.TextIncrease, "Perbesar Huruf", modifier = Modifier.size(17.dp)) }

                        IconButton(
                            onClick = {
                                textBlocks = textBlocks.map {
                                    if (it.id == focusedBlock.id) it.copy(isBold = !it.isBold) else it
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.FormatBold,
                                "Tebal",
                                tint = if (focusedBlock.isBold) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                modifier = Modifier.size(17.dp)
                            )
                        }

                        val quickColors = listOf(Color.Black, Color(0xFF1E3A8A), Color(0xFFB91C1C))
                        quickColors.forEach { col ->
                            Surface(
                                onClick = {
                                    textBlocks = textBlocks.map {
                                        if (it.id == focusedBlock.id) it.copy(textColorInt = col.toArgb()) else it
                                    }
                                },
                                shape = CircleShape,
                                color = col,
                                modifier = Modifier.size(16.dp),
                                border = if (focusedBlock.textColorInt == col.toArgb()) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                            ) {}
                            Spacer(Modifier.width(3.dp))
                        }

                        // Tutup keyboard / selesai ketik blok ini
                        IconButton(
                            onClick = {
                                keyboardController?.hide()
                                focusedBlockId = null
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Check, "Selesai", tint = Color(0xFF2E7D32), modifier = Modifier.size(18.dp))
                        }

                        // Reset / Hapus blok
                        IconButton(
                            onClick = {
                                if (focusedBlock.isNewBlock) {
                                    textBlocks = textBlocks.filterNot { it.id == focusedBlock.id }
                                } else {
                                    textBlocks = textBlocks.map {
                                        if (it.id == focusedBlock.id) it.copy(currentText = it.originalText) else it
                                    }
                                }
                                keyboardController?.hide()
                                focusedBlockId = null
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                if (focusedBlock.isNewBlock) Icons.Default.Delete else Icons.Default.Restore,
                                "Hapus / Reset",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // Kanvas PDF dengan Kursor Ketik Langsung
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(16.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFCBD5E1))
                        .clipToBounds()
                        .pointerInput(mode) {
                            awaitEachGesture {
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2 || mode == PdfAcrobatMode.ZOOM_PAN) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (zoomChange != 1f || panChange != Offset.Zero) {
                                            zoomScale = (zoomScale * zoomChange).coerceIn(1f, 5f)
                                            panOffset = if (zoomScale == 1f) Offset.Zero else panOffset + panChange
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    pageBitmap?.let { bmp ->
                        BoxWithConstraints(
                            modifier = Modifier
                                .graphicsLayer(
                                    scaleX = zoomScale,
                                    scaleY = zoomScale,
                                    translationX = panOffset.x,
                                    translationY = panOffset.y
                                )
                                .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                                .fillMaxSize()
                                .pointerInput(mode, currentPage, currentPageBlocks) {
                                    detectTapGestures { tapOffset ->
                                        val rx = (tapOffset.x / size.width).coerceIn(0.01f, 0.92f)
                                        val ry = (tapOffset.y / size.height).coerceIn(0.01f, 0.95f)

                                        // Cek apakah titik ketuk mengenai salah satu blok teks yang ada (dengan toleransi jari 1.5%)
                                        val hitBlock = currentPageBlocks.firstOrNull { b ->
                                            val padX = 0.015f
                                            val padY = 0.012f
                                            rx >= (b.xRatio - padX) && rx <= (b.xRatio + b.widthRatio + padX) &&
                                                ry >= (b.yRatio - padY) && ry <= (b.yRatio + b.heightRatio + padY)
                                        }

                                        if (hitBlock != null) {
                                            activateCursorOnBlock(hitBlock)
                                        } else if (mode == PdfAcrobatMode.ADD_CURSOR) {
                                            // Buat blok teks baru di posisi ketukan dengan kursor aktif
                                            val newBlock = EditablePdfTextBlock(
                                                pageIndex = currentPage,
                                                originalText = "",
                                                currentText = "",
                                                xRatio = rx,
                                                yRatio = ry,
                                                widthRatio = 0.36f,
                                                heightRatio = 0.038f,
                                                baselineRatio = ry + 0.024f,
                                                fontSizePt = 13f,
                                                isNewBlock = true,
                                                isManualEditCover = false,
                                                isBold = false,
                                                textColorInt = android.graphics.Color.BLACK,
                                                paperColorInt = android.graphics.Color.TRANSPARENT
                                            )
                                            textBlocks = textBlocks + newBlock
                                            activateCursorOnBlock(newBlock)
                                        } else if (mode == PdfAcrobatMode.EDIT_CURSOR) {
                                            // Fallback untuk PDF gambar/scan: ketuk tulisan mana saja langsung memunculkan kursor edit berlatar kertas
                                            val paperCol = PdfEngine.samplePaperColor(bmp, rx, ry)
                                            val fallbackEditBlock = EditablePdfTextBlock(
                                                pageIndex = currentPage,
                                                originalText = "",
                                                currentText = "",
                                                xRatio = rx,
                                                yRatio = ry,
                                                widthRatio = 0.34f,
                                                heightRatio = 0.036f,
                                                baselineRatio = ry + 0.023f,
                                                fontSizePt = 13f,
                                                isNewBlock = true,
                                                isManualEditCover = true,
                                                isBold = false,
                                                textColorInt = android.graphics.Color.BLACK,
                                                paperColorInt = paperCol
                                            )
                                            textBlocks = textBlocks + fallbackEditBlock
                                            activateCursorOnBlock(fallbackEditBlock)
                                        } else {
                                            keyboardController?.hide()
                                            focusedBlockId = null
                                        }
                                    }
                                }
                        ) {
                            val boxWidthPx = constraints.maxWidth.toFloat()
                            val boxHeightPx = constraints.maxHeight.toFloat()

                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Halaman PDF",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds
                            )

                            currentPageBlocks.forEach { block ->
                                val isFocused = block.id == focusedBlockId
                                val xPx = (block.xRatio * boxWidthPx).roundToInt()
                                val yPx = (block.yRatio * boxHeightPx).roundToInt()
                                val minWidthDp = with(density) { (block.widthRatio * boxWidthPx).toDp() }.coerceAtLeast(48.dp)
                                val minHeightDp = with(density) { (block.heightRatio * boxHeightPx).toDp() }.coerceAtLeast(22.dp)
                                val scaledFontSp = with(density) {
                                    (block.fontSizePt * (boxWidthPx / 595f)).toSp()
                                }

                                val focusRequester = remember(block.id) { FocusRequester() }
                                LaunchedEffect(isFocused) {
                                    if (isFocused) {
                                        delay(40)
                                        try {
                                            focusRequester.requestFocus()
                                            keyboardController?.show()
                                        } catch (_: Exception) {
                                        }
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(xPx, yPx) }
                                        .defaultMinSize(minWidth = minWidthDp, minHeight = minHeightDp)
                                        .then(
                                            if (block.needsPaperCover && (isFocused || block.isModified)) {
                                                Modifier.background(Color(block.paperColorInt))
                                            } else if (block.isNewBlock && isFocused) {
                                                Modifier.background(Color.White.copy(alpha = 0.88f))
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .border(
                                            width = if (isFocused) 1.8.dp else if (block.isModified) 1.dp else 0.5.dp,
                                            color = when {
                                                isFocused -> Color(0xFF1565C0)
                                                block.isModified -> Color(0xFF2E7D32)
                                                else -> Color(0xFF1565C0).copy(alpha = 0.30f)
                                            },
                                            shape = RoundedCornerShape(3.dp)
                                        )
                                        .pointerInput(block.id) {
                                            detectTapGestures {
                                                activateCursorOnBlock(block)
                                            }
                                        }
                                        .then(
                                            if (block.isNewBlock) {
                                                Modifier.pointerInput(block.id, boxWidthPx, boxHeightPx) {
                                                    detectDragGestures(
                                                        onDragStart = { activateCursorOnBlock(block) },
                                                        onDrag = { change, drag ->
                                                            change.consume()
                                                            textBlocks = textBlocks.map { cur ->
                                                                if (cur.id == block.id) {
                                                                    cur.copy(
                                                                        xRatio = (cur.xRatio + drag.x / boxWidthPx).coerceIn(0f, 0.94f),
                                                                        yRatio = (cur.yRatio + drag.y / boxHeightPx).coerceIn(0f, 0.95f)
                                                                    )
                                                                } else cur
                                                            }
                                                        }
                                                    )
                                                }
                                            } else Modifier
                                        )
                                ) {
                                    if (isFocused) {
                                        BasicTextField(
                                            value = activeFieldValue,
                                            onValueChange = { updatedValue ->
                                                activeFieldValue = updatedValue
                                                textBlocks = textBlocks.map { cur ->
                                                    if (cur.id == block.id) cur.copy(currentText = updatedValue.text) else cur
                                                }
                                            },
                                            modifier = Modifier
                                                .focusRequester(focusRequester)
                                                .defaultMinSize(minWidth = minWidthDp, minHeight = minHeightDp)
                                                .padding(horizontal = 3.dp, vertical = 1.dp),
                                            textStyle = TextStyle(
                                                color = Color(block.textColorInt),
                                                fontSize = scaledFontSp,
                                                fontWeight = if (block.isBold) FontWeight.Bold else FontWeight.Normal
                                            ),
                                            cursorBrush = SolidColor(Color(0xFF1565C0))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = minWidthDp, minHeight = minHeightDp)
                                                .padding(horizontal = 2.dp, vertical = 1.dp)
                                        ) {
                                            if (block.isModified) {
                                                Text(
                                                    text = block.currentText,
                                                    color = Color(block.textColorInt),
                                                    fontSize = scaledFontSp,
                                                    lineHeight = scaledFontSp * 1.15f,
                                                    fontWeight = if (block.isBold) FontWeight.Bold else FontWeight.Normal
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Navigasi Halaman & Opsi Auto-Crop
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

            val modifiedCount = textBlocks.count { it.isModified }
            Button(
                onClick = {
                    val uri = pdfUri ?: return@Button
                    keyboardController?.hide()
                    focusedBlockId = null
                    isExporting = true
                    scope.launch(Dispatchers.IO) {
                        val res = PdfEngine.saveVectorEditedPdf(
                            context, uri, textBlocks, autoCropOnSave,
                            "Edited_${System.currentTimeMillis()}.pdf"
                        )
                        withContext(Dispatchers.Main) {
                            isExporting = false
                            res.onSuccess {
                                Toast.makeText(context, "PDF tersimpan di Downloads/FileConvertPro", Toast.LENGTH_LONG).show()
                            }.onFailure { err ->
                                Toast.makeText(context, "Gagal: ${err.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isExporting
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isExporting) "Menyimpan PDF..."
                    else "Simpan PDF (${modifiedCount} perubahan teks)"
                )
            }
        }
    }
}
