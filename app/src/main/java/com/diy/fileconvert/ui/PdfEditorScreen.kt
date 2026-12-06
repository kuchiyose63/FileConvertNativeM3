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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.diy.fileconvert.engine.PdfEngine
import com.diy.fileconvert.engine.PdfTextItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class TextEditorMode { EDIT_TEXT, ADD_TEXT, PAN_ZOOM }

@Composable
fun PdfEditorScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(0) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var editorMode by remember { mutableStateOf(TextEditorMode.EDIT_TEXT) }
    var textItems by remember { mutableStateOf(listOf<PdfTextItem>()) }
    var selectedItemId by remember { mutableStateOf<String?>(null) }

    // State Zoom & Pan
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    // State drag area untuk Edit Teks (menimpa teks lama)
    var dragStartRatio by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentRatio by remember { mutableStateOf<Offset?>(null) }

    // Dialog Input / Edit Teks
    var showDialog by remember { mutableStateOf(false) }
    var editingExistingId by remember { mutableStateOf<String?>(null) }
    var draftText by remember { mutableStateOf("") }
    var draftFontSize by remember { mutableFloatStateOf(15f) }
    var draftColor by remember { mutableStateOf(Color.Black) }
    var draftBold by remember { mutableStateOf(false) }
    var draftIsEditBox by remember { mutableStateOf(false) }
    var draftRect by remember { mutableStateOf(floatArrayOf(0.2f, 0.2f, 0.30f, 0.045f)) }

    var autoCropOnSave by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pdfUri = uri
            textItems = emptyList()
            selectedItemId = null
            currentPage = 0
            zoomScale = 1f
            panOffset = Offset.Zero
            scope.launch(Dispatchers.IO) {
                val count = PdfEngine.getPageCount(context, uri)
                val bmp = PdfEngine.renderPage(context, uri, 0, 2.2f)
                withContext(Dispatchers.Main) {
                    pageCount = count
                    pageBitmap = bmp
                }
            }
        }
    }

    LaunchedEffect(pdfUri, currentPage) {
        val uri = pdfUri ?: return@LaunchedEffect
        zoomScale = 1f
        panOffset = Offset.Zero
        selectedItemId = null
        withContext(Dispatchers.IO) {
            val bmp = PdfEngine.renderPage(context, uri, currentPage, 2.2f)
            withContext(Dispatchers.Main) { pageBitmap = bmp }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header Ringkas
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("PDF Text Editor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    when (editorMode) {
                        TextEditorMode.EDIT_TEXT -> "Seret kotak di atas teks lama untuk mengganti"
                        TextEditorMode.ADD_TEXT -> "Ketuk halaman untuk tambah teks, seret teks untuk geser"
                        TextEditorMode.PAN_ZOOM -> "Cubit 2 jari / geser untuk memperbesar halaman"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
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
                        Text("Pilih file PDF untuk Edit & Tambah Teks", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { picker.launch(arrayOf("application/pdf")) }) {
                            Text("Pilih File PDF")
                        }
                    }
                }
            }
        } else {
            // 3 Mode Utama: Edit Teks, Tambah Teks, Zoom/Geser
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = editorMode == TextEditorMode.EDIT_TEXT,
                    onClick = { editorMode = TextEditorMode.EDIT_TEXT },
                    label = { Text("Edit Teks", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.FindReplace, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = editorMode == TextEditorMode.ADD_TEXT,
                    onClick = { editorMode = TextEditorMode.ADD_TEXT },
                    label = { Text("Tambah Teks", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.TextFields, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = editorMode == TextEditorMode.PAN_ZOOM,
                    onClick = { editorMode = TextEditorMode.PAN_ZOOM },
                    label = { Text("Zoom (${String.format("%.1f", zoomScale)}x)", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Default.ZoomIn, null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Bilah Kontrol Zoom & Aksi Teks Terpilih
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(
                        onClick = {
                            zoomScale = (zoomScale - 0.5f).coerceAtLeast(1f)
                            if (zoomScale == 1f) panOffset = Offset.Zero
                        },
                        modifier = Modifier.size(34.dp)
                    ) { Icon(Icons.Default.ZoomOut, "Perkecil") }

                    TextButton(
                        onClick = { zoomScale = 1f; panOffset = Offset.Zero },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("${(zoomScale * 100).roundToInt()}%") }

                    IconButton(
                        onClick = { zoomScale = (zoomScale + 0.5f).coerceAtMost(5f) },
                        modifier = Modifier.size(34.dp)
                    ) { Icon(Icons.Default.ZoomIn, "Perbesar") }
                }

                val selectedItem = textItems.find { it.id == selectedItemId }
                if (selectedItem != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = {
                                editingExistingId = selectedItem.id
                                draftText = selectedItem.text
                                draftFontSize = selectedItem.fontSizeSp
                                draftColor = Color(selectedItem.textColorInt)
                                draftBold = selectedItem.isBold
                                draftIsEditBox = selectedItem.isEditReplacement
                                draftRect = floatArrayOf(selectedItem.xRatio, selectedItem.yRatio, selectedItem.widthRatio, selectedItem.heightRatio)
                                showDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("Ubah Kata", style = MaterialTheme.typography.labelMedium) }

                        IconButton(
                            onClick = {
                                textItems = textItems.filterNot { it.id == selectedItem.id }
                                selectedItemId = null
                            },
                            modifier = Modifier.size(34.dp)
                        ) { Icon(Icons.Default.Delete, "Hapus Teks", tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            // Area Kanvas PDF dengan Pinch-to-Zoom 2 Jari + WYSIWYG Teks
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
                        .pointerInput(editorMode) {
                            awaitEachGesture {
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2 || editorMode == TextEditorMode.PAN_ZOOM) {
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
                                .pointerInput(editorMode, currentPage) {
                                    detectTapGestures { tapOffset ->
                                        val rx = (tapOffset.x / size.width).coerceIn(0.02f, 0.90f)
                                        val ry = (tapOffset.y / size.height).coerceIn(0.02f, 0.94f)
                                        selectedItemId = null

                                        if (editorMode == TextEditorMode.ADD_TEXT) {
                                            editingExistingId = null
                                            draftText = ""
                                            draftFontSize = 15f
                                            draftColor = Color.Black
                                            draftBold = false
                                            draftIsEditBox = false
                                            draftRect = floatArrayOf(rx, ry, 0.32f, 0.045f)
                                            showDialog = true
                                        } else if (editorMode == TextEditorMode.EDIT_TEXT) {
                                            editingExistingId = null
                                            draftText = ""
                                            draftFontSize = 14f
                                            draftColor = Color.Black
                                            draftBold = false
                                            draftIsEditBox = true
                                            draftRect = floatArrayOf(rx, ry, 0.28f, 0.038f)
                                            showDialog = true
                                        }
                                    }
                                }
                                .pointerInput(editorMode, currentPage) {
                                    if (editorMode == TextEditorMode.EDIT_TEXT) {
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                val pt = Offset(
                                                    (start.x / size.width).coerceIn(0f, 1f),
                                                    (start.y / size.height).coerceIn(0f, 1f)
                                                )
                                                dragStartRatio = pt
                                                dragCurrentRatio = pt
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                dragCurrentRatio = Offset(
                                                    (change.position.x / size.width).coerceIn(0f, 1f),
                                                    (change.position.y / size.height).coerceIn(0f, 1f)
                                                )
                                            },
                                            onDragEnd = {
                                                val p1 = dragStartRatio
                                                val p2 = dragCurrentRatio
                                                dragStartRatio = null
                                                dragCurrentRatio = null
                                                if (p1 != null && p2 != null) {
                                                    val left = min(p1.x, p2.x)
                                                    val top = min(p1.y, p2.y)
                                                    val wR = max(0.08f, abs(p2.x - p1.x))
                                                    val hR = max(0.028f, abs(p2.y - p1.y))

                                                    editingExistingId = null
                                                    draftText = ""
                                                    draftFontSize = (hR * 360f).coerceIn(10f, 34f)
                                                    draftColor = Color.Black
                                                    draftBold = false
                                                    draftIsEditBox = true
                                                    draftRect = floatArrayOf(left, top, wR, hR)
                                                    showDialog = true
                                                }
                                            }
                                        )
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

                            // Render seluruh blok teks secara WYSIWYG dan bisa digeser (drag)
                            textItems.filter { it.pageIndex == currentPage }.forEach { item ->
                                val isSelected = item.id == selectedItemId
                                val xPx = (item.xRatio * boxWidthPx).roundToInt()
                                val yPx = (item.yRatio * boxHeightPx).roundToInt()
                                val scaledFontSp = with(density) {
                                    (item.fontSizeSp * (boxWidthPx / 600f)).toSp()
                                }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(xPx, yPx) }
                                        .then(
                                            if (item.isEditReplacement) {
                                                Modifier
                                                    .width(with(density) { (item.widthRatio * boxWidthPx).toDp() })
                                                    .defaultMinSize(minHeight = with(density) { (item.heightRatio * boxHeightPx).toDp() })
                                                    .background(Color(item.coverColorInt))
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .border(
                                            width = if (isSelected) 1.5.dp else 0.6.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                            shape = RoundedCornerShape(3.dp)
                                        )
                                        .clickable {
                                            selectedItemId = item.id
                                        }
                                        .pointerInput(item.id, boxWidthPx, boxHeightPx) {
                                            detectDragGestures(
                                                onDragStart = { selectedItemId = item.id },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    textItems = textItems.map { current ->
                                                        if (current.id == item.id) {
                                                            current.copy(
                                                                xRatio = (current.xRatio + (dragAmount.x / boxWidthPx)).coerceIn(0f, 0.95f),
                                                                yRatio = (current.yRatio + (dragAmount.y / boxHeightPx)).coerceIn(0f, 0.96f)
                                                            )
                                                        } else current
                                                    }
                                                }
                                            )
                                        }
                                        .padding(horizontal = 2.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = item.text,
                                        color = Color(item.textColorInt),
                                        fontSize = scaledFontSp,
                                        lineHeight = scaledFontSp * 1.15f,
                                        fontWeight = if (item.isBold) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }

                            // Pratinjau kotak seleksi saat menyeret area Edit Teks
                            val sPt = dragStartRatio
                            val cPt = dragCurrentRatio
                            if (sPt != null && cPt != null) {
                                val lPx = (min(sPt.x, cPt.x) * boxWidthPx).roundToInt()
                                val tPx = (min(sPt.y, cPt.y) * boxHeightPx).roundToInt()
                                val wDp = with(density) { (abs(cPt.x - sPt.x) * boxWidthPx).toDp() }
                                val hDp = with(density) { (abs(cPt.y - sPt.y) * boxHeightPx).toDp() }
                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(lPx, tPx) }
                                        .size(wDp, hDp)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                                        .border(1.5.dp, MaterialTheme.colorScheme.primary)
                                )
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

            Button(
                onClick = {
                    val uri = pdfUri ?: return@Button
                    isExporting = true
                    scope.launch(Dispatchers.IO) {
                        val saved = PdfEngine.exportEditedPdf(
                            context, uri, textItems, autoCropOnSave,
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

    // Dialog Input Teks & Pengaturan Font
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(if (draftIsEditBox) "Edit / Ganti Teks PDF" else "Tambah Teks Baru") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        label = { Text("Tulis teks di sini...") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4
                    )

                    Text("Ukuran Huruf: ${draftFontSize.roundToInt()} pt", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = draftFontSize,
                        onValueChange = { draftFontSize = it },
                        valueRange = 8f..42f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val palette = listOf(Color.Black, Color(0xFF1E3A8A), Color(0xFFB91C1C), Color(0xFF15803D))
                            palette.forEach { col ->
                                Surface(
                                    onClick = { draftColor = col },
                                    shape = CircleShape,
                                    color = col,
                                    modifier = Modifier.size(if (draftColor == col) 30.dp else 24.dp),
                                    border = if (draftColor == col) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                                ) {}
                            }
                        }
                        FilterChip(
                            selected = draftBold,
                            onClick = { draftBold = !draftBold },
                            label = { Text("Tebal", fontWeight = FontWeight.Bold) }
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (draftText.isNotBlank()) {
                        val existingId = editingExistingId
                        if (existingId != null) {
                            textItems = textItems.map { item ->
                                if (item.id == existingId) {
                                    item.copy(
                                        text = draftText,
                                        fontSizeSp = draftFontSize,
                                        textColorInt = draftColor.toArgb(),
                                        isBold = draftBold
                                    )
                                } else item
                            }
                        } else {
                            val paperBg = pageBitmap?.let {
                                PdfEngine.samplePaperColor(it, draftRect[0], draftRect[1])
                            } ?: android.graphics.Color.WHITE

                            val newItem = PdfTextItem(
                                pageIndex = currentPage,
                                text = draftText,
                                xRatio = draftRect[0],
                                yRatio = draftRect[1],
                                widthRatio = draftRect[2],
                                heightRatio = draftRect[3],
                                isEditReplacement = draftIsEditBox,
                                coverColorInt = paperBg,
                                textColorInt = draftColor.toArgb(),
                                fontSizeSp = draftFontSize,
                                isBold = draftBold
                            )
                            textItems = textItems + newItem
                            selectedItemId = newItem.id
                        }
                    }
                    showDialog = false
                }) { Text("Terapkan") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Batal") }
            }
        )
    }
}
