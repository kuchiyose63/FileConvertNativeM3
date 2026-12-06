package com.diy.fileconvert

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.diy.fileconvert.engine.ExcelSheetInfo
import com.diy.fileconvert.engine.ExcelToPdfEngine
import com.diy.fileconvert.engine.ImageEngine
import com.diy.fileconvert.engine.PdfEngine
import com.diy.fileconvert.ui.PdfEditorScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context)
            } else {
                lightColorScheme()
            }

            MaterialTheme(colorScheme = colorScheme) {
                MainAppScaffold()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScaffold() {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    val versionName = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (e: Exception) {
            "1.0.0"
        }
    }

    val navItems = listOf(
        Pair("PDF Editor", Icons.Default.EditNote),
        Pair("Join/Split", Icons.Default.PictureAsPdf),
        Pair("Excel→PDF", Icons.Default.TableChart),
        Pair("Pas Foto", Icons.Default.Badge),
        Pair("Resolusi", Icons.Default.PhotoSizeSelectLarge)
    )

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("FileConvert Pro M3", fontWeight = FontWeight.Bold)
                        Text("Versi $versionName", style = MaterialTheme.typography.labelSmall)
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        bottomBar = {
            NavigationBar {
                navItems.forEachIndexed { index, (label, icon) ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, maxLines = 1) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                0 -> PdfEditorScreen()
                1 -> PdfJoinSplitScreen()
                2 -> ExcelToPdfScreen()
                3 -> PasFotoScreen()
                4 -> ImageResizeScreen()
            }
        }
    }
}

@Composable
fun PdfJoinSplitScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedPdfs by remember { mutableStateOf(listOf<Uri>()) }
    var autoCropMargin by remember { mutableStateOf(true) }
    var splitRangeInput by remember { mutableStateOf("1,2") }
    var isProcessing by remember { mutableStateOf(false) }

    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) selectedPdfs = uris
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("PDF Join & Split", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Gabungkan beberapa file PDF atau pisah halaman tertentu dengan auto-crop margin.", style = MaterialTheme.typography.bodyMedium)

        OutlinedButton(
            onClick = { multiPicker.launch(arrayOf("application/pdf")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.UploadFile, null)
            Spacer(Modifier.width(8.dp))
            Text("Pilih File PDF (${selectedPdfs.size} dipilih)")
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = autoCropMargin, onCheckedChange = { autoCropMargin = it })
            Spacer(Modifier.width(10.dp))
            Text("Auto-Crop Margin Putih Sama Rata")
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. Gabung PDF (Merge)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Menyatukan semua file PDF terpilih menjadi 1 dokumen.", style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = {
                        isProcessing = true
                        scope.launch(Dispatchers.IO) {
                            val res = PdfEngine.joinPdfs(context, selectedPdfs, autoCropMargin, "Joined_${System.currentTimeMillis()}.pdf")
                            withContext(Dispatchers.Main) {
                                isProcessing = false
                                Toast.makeText(context, if (res != null) "PDF digabung ke Downloads/FileConvertPro" else "Gagal", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = selectedPdfs.size >= 2 && !isProcessing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Gabungkan Sekarang") }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("2. Pisah PDF (Split Halaman)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = splitRangeInput,
                    onValueChange = { splitRangeInput = it },
                    label = { Text("Nomor halaman (contoh: 1,3,5)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val firstUri = selectedPdfs.firstOrNull() ?: return@Button
                        val pages = splitRangeInput.split(",").mapNotNull { it.trim().toIntOrNull()?.minus(1) }
                        isProcessing = true
                        scope.launch(Dispatchers.IO) {
                            val res = PdfEngine.splitPdf(context, firstUri, pages, autoCropMargin, "Split_${System.currentTimeMillis()}.pdf")
                            withContext(Dispatchers.Main) {
                                isProcessing = false
                                Toast.makeText(context, if (res != null) "Halaman diekstrak ke Downloads/FileConvertPro" else "Gagal", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = selectedPdfs.isNotEmpty() && !isProcessing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Ekstrak Halaman PDF") }
            }
        }
    }
}

@Composable
fun ExcelToPdfScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fileUri by remember { mutableStateOf<Uri?>(null) }
    var sheetList by remember { mutableStateOf(listOf<ExcelSheetInfo>()) }
    var selectedSheetPath by remember { mutableStateOf<String?>(null) } // null = Semua Sheet

    var selectedPaper by remember { mutableStateOf(ExcelToPdfEngine.PaperFormat.A4) }
    var selectedOrientation by remember { mutableStateOf(ExcelToPdfEngine.PageOrientation.LANDSCAPE) }
    var autoCrop by remember { mutableStateOf(true) }
    var fitFullPage by remember { mutableStateOf(true) }
    var isWorking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            fileUri = uri
            statusMessage = null
            scope.launch(Dispatchers.IO) {
                val sheets = ExcelToPdfEngine.getWorkbookSheets(context, uri)
                withContext(Dispatchers.Main) {
                    sheetList = sheets
                    selectedSheetPath = sheets.firstOrNull()?.xmlPath
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Excel / CSV ke PDF", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Pilih sheet yang akan dikonversi, atur ukuran kertas & orientasi, serta auto-crop margin sama rata.", style = MaterialTheme.typography.bodyMedium)

        FilledTonalButton(
            onClick = { picker.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.TableView, null)
            Spacer(Modifier.width(8.dp))
            Text(if (fileUri == null) "Pilih File Excel (.xlsx) atau CSV" else "File Terpilih (${sheetList.size} Sheet) ✓")
        }

        // Pemilih Sheet dari Workbook Excel
        if (sheetList.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pilih Sheet yang Dikonversi:", fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sheetList.size) { index ->
                        val sheet = sheetList[index]
                        FilterChip(
                            selected = selectedSheetPath == sheet.xmlPath,
                            onClick = { selectedSheetPath = sheet.xmlPath },
                            label = { Text(sheet.name) },
                            leadingIcon = if (selectedSheetPath == sheet.xmlPath) {
                                { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                    }
                    if (sheetList.size > 1) {
                        item {
                            FilterChip(
                                selected = selectedSheetPath == null,
                                onClick = { selectedSheetPath = null },
                                label = { Text("Semua Sheet (${sheetList.size})") },
                                leadingIcon = if (selectedSheetPath == null) {
                                    { Icon(Icons.Default.SelectAll, null, modifier = Modifier.size(16.dp)) }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // Pilihan Ukuran Kertas (A4 / A3)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Ukuran Kertas:", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExcelToPdfEngine.PaperFormat.entries.forEach { format ->
                    FilterChip(
                        selected = selectedPaper == format,
                        onClick = { selectedPaper = format },
                        label = { Text(format.label) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Pilihan Orientasi Kertas (Portrait / Landscape)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Orientasi Halaman:", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExcelToPdfEngine.PageOrientation.entries.forEach { orient ->
                    FilterChip(
                        selected = selectedOrientation == orient,
                        onClick = { selectedOrientation = orient },
                        label = { Text(orient.label, maxLines = 1) },
                        leadingIcon = {
                            Icon(
                                if (orient == ExcelToPdfEngine.PageOrientation.PORTRAIT) Icons.Default.StayCurrentPortrait else Icons.Default.StayCurrentLandscape,
                                null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = autoCrop, onCheckedChange = { autoCrop = it })
            Text("Auto-Crop Margin Putih (Tepi Sama Rata)")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = fitFullPage, onCheckedChange = { fitFullPage = it })
            Text("Sesuaikan Penuh Halaman (Fit Full Page)")
        }

        Button(
            onClick = {
                val uri = fileUri ?: return@Button
                isWorking = true
                statusMessage = null
                val sheetLabel = sheetList.find { it.xmlPath == selectedSheetPath }?.name ?: "AllSheets"
                val cleanSheetName = sheetLabel.replace(Regex("[^a-zA-Z0-9_-]"), "_")

                scope.launch(Dispatchers.IO) {
                    val result = ExcelToPdfEngine.convertExcelToPdf(
                        context = context,
                        uri = uri,
                        paperFormat = selectedPaper,
                        orientation = selectedOrientation,
                        selectedSheetPath = selectedSheetPath,
                        autoCropMargin = autoCrop,
                        fitFullPage = fitFullPage,
                        outputName = "Excel_${cleanSheetName}_${selectedPaper.name}_${selectedOrientation.name}_${System.currentTimeMillis()}.pdf"
                    )
                    withContext(Dispatchers.Main) {
                        isWorking = false
                        result.onSuccess {
                            statusMessage = "Berhasil tersimpan di Downloads/FileConvertPro"
                            Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
                        }.onFailure { err ->
                            statusMessage = "Gagal: ${err.message ?: "Terjadi kesalahan membaca file"}"
                            Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            },
            enabled = fileUri != null && !isWorking,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isWorking) "Memproses Sheet..." else "Konversi ke PDF Sekarang")
        }

        statusMessage?.let { msg ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (msg.startsWith("Berhasil")) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(msg, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun PasFotoScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var selectedSize by remember { mutableStateOf(ImageEngine.PasFotoSize.SIZE_3X4) }
    var selectedBg by remember { mutableStateOf(ImageEngine.BgColorPreset.RED) }
    var tolerance by remember { mutableFloatStateOf(42f) }
    var make4RSheet by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            rawBitmap = ImageEngine.loadBitmap(context, uri)
        }
    }

    LaunchedEffect(rawBitmap, selectedSize, selectedBg, tolerance, make4RSheet) {
        val src = rawBitmap ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val out = ImageEngine.createPasFoto(src, selectedSize, selectedBg, tolerance.toInt(), make4RSheet)
            withContext(Dispatchers.Main) { previewBitmap = out }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Studio Pas Foto", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        FilledTonalButton(onClick = { picker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.PersonSearch, null)
            Spacer(Modifier.width(8.dp))
            Text("Pilih Foto Wajah")
        }

        previewBitmap?.let { bmp ->
            Card(modifier = Modifier.fillMaxWidth().height(240.dp), shape = RoundedCornerShape(16.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = "Pratinjau Pas Foto", modifier = Modifier.fillMaxHeight())
                }
            }
        }

        Text("Warna Latar:", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageEngine.BgColorPreset.entries.forEach { preset ->
                FilterChip(
                    selected = selectedBg == preset,
                    onClick = { selectedBg = preset },
                    label = { Text(preset.label.substringBefore(" ")) }
                )
            }
        }

        Text("Ukuran Standar (300 DPI):", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageEngine.PasFotoSize.entries.forEach { sz ->
                FilterChip(
                    selected = selectedSize == sz,
                    onClick = { selectedSize = sz },
                    label = { Text(sz.label.substringBefore(" (")) }
                )
            }
        }

        Text("Toleransi Hapus Latar: ${tolerance.toInt()}")
        Slider(value = tolerance, onValueChange = { tolerance = it }, valueRange = 15f..90f)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = make4RSheet, onCheckedChange = { make4RSheet = it })
            Text("Susun ke Lembar Cetak 4R Siap Potong")
        }

        Button(
            onClick = {
                val bmp = previewBitmap ?: return@Button
                val saved = ImageEngine.saveBitmapToGallery(context, bmp, "PasFoto_${System.currentTimeMillis()}.jpg")
                Toast.makeText(context, if (saved != null) "Tersimpan di Pictures/FileConvertPro" else "Gagal menyimpan", Toast.LENGTH_LONG).show()
            },
            enabled = previewBitmap != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Simpan Pas Foto ke Galeri") }
    }
}

@Composable
fun ImageResizeScreen() {
    val context = LocalContext.current
    var srcBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var targetW by remember { mutableStateOf("1080") }
    var targetH by remember { mutableStateOf("1080") }
    var quality by remember { mutableFloatStateOf(90f) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val bmp = ImageEngine.loadBitmap(context, uri)
            srcBitmap = bmp
            if (bmp != null) {
                targetW = bmp.width.toString()
                targetH = bmp.height.toString()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Ubah Resolusi Foto", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        FilledTonalButton(onClick = { picker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Image, null)
            Spacer(Modifier.width(8.dp))
            Text("Pilih Foto dari Galeri")
        }

        srcBitmap?.let { bmp ->
            Text("Resolusi Asli: ${bmp.width} × ${bmp.height} px", style = MaterialTheme.typography.bodySmall)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = targetW,
                onValueChange = { targetW = it },
                label = { Text("Lebar (px)") },
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = targetH,
                onValueChange = { targetH = it },
                label = { Text("Tinggi (px)") },
                modifier = Modifier.weight(1f)
            )
        }

        Text("Kualitas JPEG: ${quality.toInt()}%")
        Slider(value = quality, onValueChange = { quality = it }, valueRange = 30f..100f)

        Button(
            onClick = {
                val src = srcBitmap ?: return@Button
                val w = targetW.toIntOrNull() ?: src.width
                val h = targetH.toIntOrNull() ?: src.height
                val resized = ImageEngine.resizeImage(src, w, h)
                val saved = ImageEngine.saveBitmapToGallery(context, resized, "Resized_${w}x${h}_${System.currentTimeMillis()}.jpg", quality = quality.toInt())
                Toast.makeText(context, if (saved != null) "Tersimpan di Pictures/FileConvertPro" else "Gagal menyimpan", Toast.LENGTH_LONG).show()
            },
            enabled = srcBitmap != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Proses & Simpan Foto") }
    }
}
