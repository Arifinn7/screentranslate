package com.gram.screentl

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<MainViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppContent()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun AppContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

        // --- STATE WARNA ---
        var primaryColor by remember { mutableStateOf(Color(Prefs.getPrimaryColor(context))) }
        var surfaceColor by remember { mutableStateOf(Color(Prefs.getSurfaceColor(context))) }

        var isOverlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
        var isNotifGranted by remember {
            mutableStateOf(
                if (Build.VERSION.SDK_INT >= 33) ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED else true
            )
        }
        var customIconUri by remember { mutableStateOf(Prefs.getCustomIconUri(context)) }
        var showGuideDialog by remember { mutableStateOf(false) }
        var currentLang by remember { mutableStateOf(Prefs.getTargetLanguage(context)) }

        // --- LAUNCHERS ---
        val overlayLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                isOverlayGranted = Settings.canDrawOverlays(context)
            }
        val notifLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                isNotifGranted = it
            }
        val iconPicker =
            rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) {
                    try {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: Exception) {
                    }
                    Prefs.saveCustomIconUri(context, uri.toString())
                    customIconUri = uri.toString()

                    // Update Warna Realtime
                    scope.launch(Dispatchers.IO) {
                        try {
                            context.contentResolver.openInputStream(uri)?.use { stream ->
                                val bitmap = BitmapFactory.decodeStream(stream)
                                val scaled = Bitmap.createScaledBitmap(bitmap, 150, 150, true)
                                // Panggil ekstensi dari OverlayService
                                val (newBg, newPrimary) = scaled.getSmartColors()

                                Prefs.saveThemeColors(context, newPrimary.toArgb(), newBg.toArgb())
                                OverlayService.instance?.reloadCustomIcon()

                                withContext(Dispatchers.Main) {
                                    primaryColor = newPrimary
                                    surfaceColor = newBg
                                    Toast.makeText(context, "Tema Diperbarui!", Toast.LENGTH_SHORT)
                                        .show()
                                }
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                }
            }
        val projectionLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    startOverlayService(context, result.resultCode, result.data!!)
                } else {
                    Toast.makeText(context, "Izin rekam layar ditolak.", Toast.LENGTH_SHORT).show()
                }
            }

        LaunchedEffect(Unit) {
            if (Prefs.isFirstRun(context)) showGuideDialog = true
        }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    isOverlayGranted = Settings.canDrawOverlays(context)
                    val savedPrimary = Color(Prefs.getPrimaryColor(context))
                    if (savedPrimary != primaryColor) {
                        primaryColor = savedPrimary
                        surfaceColor = Color(Prefs.getSurfaceColor(context))
                    }
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }

        // TEMA DINAMIS
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = primaryColor,
                onPrimary = if (primaryColor.luminance() > 0.5) Color.Black else Color.White,
                surface = surfaceColor,
                onSurface = if (surfaceColor.luminance() < 0.5) Color.White else Color.Black,
                background = Color.Black
            )
        ) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surface,
                        drawerContentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        DrawerContent(
                            context,
                            scope,
                            drawerState,
                            showGuide = { showGuideDialog = true })
                    }
                }
            ) {
                Scaffold(
                    topBar = {
                        CenterAlignedTopAppBar(
                            title = { Text("ScreenTL", fontWeight = FontWeight.Bold) },
                            navigationIcon = {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(
                                        Icons.Default.Menu,
                                        "Menu",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                containerColor = Color.Black,
                                titleContentColor = Color.White
                            )
                        )
                    },
                    containerColor = Color.Black
                ) { padding ->
                    Column(
                        modifier = Modifier.padding(padding).fillMaxSize()
                            .verticalScroll(rememberScrollState()).padding(16.dp)
                    ) {
                        val isPermissionsReady = isOverlayGranted && isNotifGranted

                        // STATUS CARD
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            )
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "Status Layanan",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val isRunning = OverlayService.instance != null
                                    val statusText = if (isRunning) "AKTIF" else "NONAKTIF"
                                    val statusColor =
                                        if (isRunning) Color(0xFFA6E3A1) else Color.Gray
                                    Box(
                                        Modifier.size(10.dp).clip(CircleShape)
                                            .background(statusColor)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(statusText, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }

                        if (!isPermissionsReady) {
                            SectionTitle("Izin Diperlukan", MaterialTheme.colorScheme.primary)
                            PermissionItem("Overlay (Tampil di atas aplikasi)", isOverlayGranted) {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                overlayLauncher.launch(intent)
                            }
                            PermissionItem("Notifikasi Service", isNotifGranted) {
                                if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        } else {
                            SectionTitle("Bahasa Terjemahan", MaterialTheme.colorScheme.primary)
                            LanguageSelector(
                                currentLang,
                                MaterialTheme.colorScheme.primary
                            ) { code ->
                                currentLang = code
                                Prefs.saveTargetLanguage(context, code)
                            }
                        }

                        Spacer(Modifier.height(24.dp))

                        SectionTitle("Kustomisasi Tampilan", MaterialTheme.colorScheme.primary)
                        CustomizationCard(
                            customIconUri,
                            MaterialTheme.colorScheme.primary,
                            onPickIcon = {
                                iconPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onResetIcon = {
                                Prefs.resetCustomIcon(context)
                                customIconUri = null
                                primaryColor = Color(0xFFFAB387)
                                surfaceColor = Color(0xFF1E1E1E)
                                Prefs.saveThemeColors(
                                    context,
                                    primaryColor.toArgb(),
                                    surfaceColor.toArgb()
                                )
                                OverlayService.instance?.reloadCustomIcon()
                                Toast.makeText(context, "Tema Direset", Toast.LENGTH_SHORT).show()
                            })

                        Spacer(Modifier.height(32.dp))

                        // ... kode sebelumnya ...

                        val hasApiKey = Prefs.getGoogleKey(context).isNotBlank() || Prefs.getDeepLKey(context).isNotBlank()
                        val canStart = isPermissionsReady && hasApiKey

                        // Tentukan warna border dan teks untuk tombol
                        val btnContainer = MaterialTheme.colorScheme.primary
                        // Jika container cerah, teks/border hitam. Jika gelap, putih.
                        val btnContent = if (btnContainer.luminance() > 0.5) Color.Black else Color.White

                        Button(
                            onClick = {
                                val mediaProjectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                projectionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
                            },
                            enabled = canStart,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(12.dp),
                            // FIX: Tambahkan Border agar kotak terlihat jelas di background terang
                            border = BorderStroke(1.dp, btnContent.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = btnContainer,
                                contentColor = btnContent,
                                disabledContainerColor = Color(0xFF1E1E2E).copy(alpha = 0.5f),
                                disabledContentColor = Color.Gray
                            )
                        ) {
                            Text(
                                text = if (!isPermissionsReady) "LENGKAPI IZIN DULU"
                                else if (!hasApiKey) "ISI API KEY DI MENU"
                                else "MULAI SERVICE",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }

                        if (!canStart && isPermissionsReady) {
                            Text(
                                "Buka Menu (Kiri Atas) > Konfigurasi API untuk mengisi kunci.",
                                color = if (MaterialTheme.colorScheme.background.luminance() > 0.5) Color.Red else Color.Red.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally),
                                textAlign = TextAlign.Center
                            )
                        }

                        // ... kode setelahnya ...
                    }
                }
            }

            if (showGuideDialog) {
                GuideDialog(color = MaterialTheme.colorScheme.primary, onDismiss = {
                    showGuideDialog = false
                    Prefs.setFirstRunDone(context)
                    if (Prefs.getGoogleKey(context).isBlank() && Prefs.getDeepLKey(context)
                            .isBlank()
                    ) {
                        scope.launch { drawerState.open() }
                    }
                })
            }
        }
    }

    private fun startOverlayService(context: Context, resultCode: Int, data: Intent) {
        val intent = Intent(context, OverlayService::class.java).apply {
            putExtra("RESULT_CODE", resultCode)
            putExtra("DATA", data)
        }
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
        Toast.makeText(context, "Service Dimulai", Toast.LENGTH_SHORT).show()
    }

    @Composable
    fun DrawerContent(
        context: Context,
        scope: CoroutineScope,
        drawerState: androidx.compose.material3.DrawerState,
        showGuide: () -> Unit
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(32.dp))
            Box(
                modifier = Modifier.size(80.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Translate,
                    null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "ScreenTL",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "Versi ${Prefs.getAppVersion()}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
            Divider(Modifier.padding(vertical = 24.dp), color = Color.Gray.copy(alpha = 0.3f))
            Text(
                "Konfigurasi API",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Start)
            )
            Spacer(Modifier.height(16.dp))

            // --- UI API SETTINGS YANG SUDAH DIPERBAIKI ---
            ApiSettings(context, MaterialTheme.colorScheme.primary)

            Spacer(Modifier.weight(1f))
            Button(
                onClick = showGuide,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Help, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Buka Panduan Lengkap", color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    @Composable
    fun LanguageSelector(currentLang: String, primary: Color, onLangSelected: (String) -> Unit) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.dp, Color(0xFF1E1E2E)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Terjemahkan ke:", color = Color.Gray, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                val langs = listOf(
                    "ID" to "Indonesia",
                    "EN-US" to "Inggris",
                    "JA" to "Jepang",
                    "ZH" to "Mandarin",
                    "KO" to "Korea"
                )
                Column {
                    langs.chunked(3).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { (code, name) ->
                                val isSelected = currentLang == code
                                val textColor =
                                    if (isSelected) (if (primary.luminance() > 0.5) Color.Black else Color.White) else Color.White
                                Box(
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) primary else Color(0xFF1E1E2E))
                                        .clickable { onLangSelected(code) }
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        name,
                                        color = textColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    @Composable
    fun CustomizationCard(
        customIconUri: String?,
        primary: Color,
        onPickIcon: () -> Unit,
        onResetIcon: () -> Unit
    ) {
        var showMenu by remember { mutableStateOf(false) }
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.dp, Color(0xFF1E1E2E)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Ikon & Tema", color = Color.White, fontWeight = FontWeight.Medium)
                    Text(
                        if (customIconUri != null) "Kustom (Warna Otomatis)" else "Default (Oranye)",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
                Box {
                    Box(
                        modifier = Modifier.size(50.dp).clip(CircleShape)
                            .background(Color(0xFF1E1E2E))
                            .border(1.dp, primary, CircleShape).clickable { showMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        if (customIconUri != null) Icon(
                            Icons.Default.Image,
                            null,
                            tint = Color.White
                        )
                        else Icon(Icons.Default.Translate, null, tint = primary)
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        modifier = Modifier.background(Color(0xFF000E14))
                    ) {
                        DropdownMenuItem(
                            text = { Text("Pilih Gambar", color = Color.White) },
                            onClick = { onPickIcon(); showMenu = false })
                        if (customIconUri != null) {
                            DropdownMenuItem(
                                text = { Text("Reset Default", color = primary) },
                                onClick = { onResetIcon(); showMenu = false })
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun GuideDialog(color: Color, onDismiss: () -> Unit) {
        var selectedTab by remember { mutableIntStateOf(0) }
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Color(0xFF000E14),
            title = { Text("Panduan Pengguna", color = color) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(Color(0xFF1E1E2E), RoundedCornerShape(8.dp)).padding(4.dp)
                    ) {
                        listOf("Umum", "Google", "DeepL").forEachIndexed { index, title ->
                            val isActive = selectedTab == index
                            val txtColor =
                                if (isActive) (if (color.luminance() > 0.5) Color.Black else Color.White) else Color.Gray
                            Box(
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                                    .background(if (isActive) color else Color.Transparent)
                                    .clickable { selectedTab = index }.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    title,
                                    color = txtColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Column(
                        modifier = Modifier.height(300.dp).verticalScroll(rememberScrollState())
                    ) {
                        when (selectedTab) {
                            0 -> {
                                GuideStep(
                                    1,
                                    "Berikan Izin",
                                    "Izin Overlay & Notifikasi wajib aktif.",
                                    color
                                )
                                GuideStep(
                                    2,
                                    "API Key",
                                    "Isi API Key di menu samping (Drawer).",
                                    color
                                )
                                GuideStep(
                                    3,
                                    "Mulai",
                                    "Klik 'Mulai Service', lalu 'Start Now' pada dialog sistem.",
                                    color
                                )
                            }

                            1 -> {
                                Text(
                                    "Gratis 500k char/bulan.",
                                    color = Color.Gray,
                                    fontSize = 12.sp
                                )
                                GuideStep(1, "Console", "Buka console.cloud.google.com", color)
                                GuideStep(2, "API", "Enable 'Cloud Translation API'", color)
                                GuideStep(3, "Key", "Create Credentials -> API Key", color)
                            }

                            2 -> {
                                Text("Akurat & Gratis.", color = Color.Gray, fontSize = 12.sp)
                                GuideStep(1, "Web", "Buka deepl.com/pro-api", color)
                                GuideStep(2, "Paket", "Pilih 'DeepL API Free'", color)
                                GuideStep(
                                    3,
                                    "Key",
                                    "Account Management -> Authentication Key",
                                    color
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = color,
                        contentColor = if (color.luminance() > 0.5) Color.Black else Color.White
                    )
                ) { Text("Saya Mengerti") }
            }
        )
    }

    @Composable
    fun GuideStep(num: Int, title: String, desc: String, color: Color) {
        Row(modifier = Modifier.padding(bottom = 12.dp)) {
            Box(
                modifier = Modifier.size(24.dp).background(Color(0xFF1E1E2E), CircleShape),
                contentAlignment = Alignment.Center
            ) { Text(num.toString(), color = color, fontSize = 12.sp) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold); Text(
                desc,
                color = Color.Gray,
                fontSize = 12.sp
            )
            }
        }
    }

    @Composable
    fun SectionTitle(text: String, color: Color) {
        Text(
            text,
            color = color,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
    }

    @Composable
    fun PermissionItem(title: String, granted: Boolean, onClick: () -> Unit) {
        val color = MaterialTheme.colorScheme.primary
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(
                1.dp,
                if (granted) Color(0xFF1E1E2E) else Color.Red.copy(alpha = 0.5f)
            ),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .clickable(enabled = !granted) { onClick() }) {
            Row(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    title,
                    color = if (granted) Color.White else Color.White.copy(alpha = 0.7f),
                    fontSize = 14.sp
                )
                Icon(
                    if (granted) Icons.Default.CheckCircle else Icons.Default.Cancel,
                    null,
                    tint = if (granted) color else Color.Red
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun ApiSettings(context: Context, primary: Color) {
        var engine by remember { mutableStateOf(Prefs.getEngine(context)) }
        var googleKey by remember { mutableStateOf(Prefs.getGoogleKey(context)) }
        var deepLKey by remember { mutableStateOf(Prefs.getDeepLKey(context)) }

        // Tentukan warna teks yang kontras berdasarkan luminance background (primary)
        // Jika background terang (luminance > 0.5), teks harus Hitam. Jika gelap, Putih.
        val contentColor =
            if (MaterialTheme.colorScheme.surface.luminance() > 0.5) Color.Black else Color.White
        val containerColor = MaterialTheme.colorScheme.surface

        Column {
            Row {
                FilterChip(
                    selected = engine == "GOOGLE",
                    onClick = { engine = "GOOGLE" },
                    label = { Text("Google") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = primary,
                        selectedLabelColor = if (primary.luminance() > 0.5) Color.Black else Color.White,
                        containerColor = containerColor.copy(alpha = 0.1f), // Transparan dikit
                        labelColor = contentColor
                    ),
                    border = FilterChipDefaults.filterChipBorder(borderColor = primary)
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = engine == "DEEPL",
                    onClick = { engine = "DEEPL" },
                    label = { Text("DeepL") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = primary,
                        selectedLabelColor = if (primary.luminance() > 0.5) Color.Black else Color.White,
                        containerColor = containerColor.copy(alpha = 0.1f),
                        labelColor = contentColor
                    ),
                    border = FilterChipDefaults.filterChipBorder(borderColor = primary)
                )
            }
            Spacer(Modifier.height(16.dp))

            // --- FIX UTAMA: Text Field Transparan & Kontras ---
            val inputColors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, // JANGAN PAKAI WARNA HARDCODED
                unfocusedContainerColor = Color.Transparent,
                focusedBorderColor = primary,
                unfocusedBorderColor = contentColor.copy(alpha = 0.5f),
                focusedTextColor = contentColor,
                unfocusedTextColor = contentColor,
                cursorColor = primary,
                focusedLabelColor = primary,
                unfocusedLabelColor = contentColor.copy(alpha = 0.7f)
            )

            if (engine == "GOOGLE") {
                OutlinedTextField(
                    value = googleKey,
                    onValueChange = { googleKey = it },
                    label = { Text("Google API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = inputColors
                )
            } else {
                OutlinedTextField(
                    value = deepLKey,
                    onValueChange = { deepLKey = it },
                    label = { Text("DeepL API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = inputColors
                )
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    Prefs.setEngine(context, engine)
                    Prefs.setGoogleKey(context, googleKey)
                    Prefs.setDeepLKey(context, deepLKey)
                    Toast.makeText(context, "Disimpan", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primary,
                    contentColor = if (primary.luminance() > 0.5) Color.Black else Color.White
                )
            ) {
                Text("SIMPAN API KEY")
            }
        }
    }
}