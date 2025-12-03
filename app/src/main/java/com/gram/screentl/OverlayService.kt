package com.gram.screentl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// --- DATA CLASS ---
data class HistoryItem(val id: Long, val original: String, val translated: String, val time: String)

// --- HELPER WARNA CERDAS (DIPERBAIKI) ---
fun Bitmap.getSmartColors(): Pair<Color, Color> {
    try {
        val pixel = this.getPixel(0, 0)
        val dominant = Color(pixel)
        val luminance = dominant.luminance()

        // Logika Kontras:
        // Background Gelap (< 0.5) -> Primary Putih
        // Background Terang (> 0.5) -> Primary Hitam
        // Ini memastikan elemen UI selalu terlihat jelas
        return if (luminance < 0.5f) {
            Pair(dominant, Color.White)
        } else {
            Pair(dominant, Color.Black)
        }
    } catch (e: Exception) {
        return Pair(Color(0xFF1E1E1E), Color(0xFFFAB387))
    }
}

enum class OverlayState { IDLE_ICON, MENU, RESULT, SETTINGS, CROP }

class OverlayService : LifecycleService(), ViewModelStoreOwner, SavedStateRegistryOwner, TextToSpeech.OnInitListener {

    companion object {
        var instance: OverlayService? = null
        fun startCaptureFromActivity(resultCode: Int, data: Intent) {
            instance?.startCapture(resultCode, data)
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: ComposeView
    private lateinit var params: WindowManager.LayoutParams
    private var windowAnimator: ValueAnimator? = null

    // --- STATE UI ---
    private var currentScreen by mutableStateOf(OverlayState.IDLE_ICON)
    private var isContentVisible by mutableStateOf(true)

    private var isOnLeftSide by mutableStateOf(true)
    private var isIdle by mutableStateOf(false)
    private var idleJob: Job? = null

    private var translationResult by mutableStateOf("Memuat...")
    private var sourceText by mutableStateOf("")
    private var currentScreenshot by mutableStateOf<Bitmap?>(null)
    private var historyList = mutableStateListOf<HistoryItem>()

    // Custom Colors (Default)
    private var customIconBitmap by mutableStateOf<Bitmap?>(null)
    private var uiBackgroundColor by mutableStateOf(Color(0xFF1E1E1E))
    private var uiPrimaryColor by mutableStateOf(Color(0xFFFAB387))

    private var currentLangCode by mutableStateOf("ID")
    private var isAutoTTS by mutableStateOf(false)
    private var cropStart by mutableStateOf(Offset.Zero)
    private var cropCurrent by mutableStateOf(Offset.Zero)

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var mediaProjectionManager: MediaProjectionManager? = null
    private var backgroundHandler: Handler? = null

    @Volatile private var isCaptureRequested = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable {
        isCaptureRequested = false
        restoreContentVisibility()
        if (currentScreen == OverlayState.RESULT) translationResult = "Gagal (Timeout)."
    }

    private var permissionResultCode: Int = 0
    private var permissionResultData: Intent? = null
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        startForegroundServiceNotification()
        try {
            if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
            instance = this
            val thread = HandlerThread("ScreenCaptureThread")
            thread.start()
            backgroundHandler = Handler(thread.looper)
            tts = TextToSpeech(this, this)
            currentLangCode = Prefs.getTargetLanguage(this)
            isAutoTTS = Prefs.isAutoTTS(this)
            reloadCustomIcon()
            savedStateRegistryController.performRestore(null)
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            setupOverlayView()
            resetIdleTimer()
        } catch (e: Exception) { e.printStackTrace(); stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val resultCode = intent?.getIntExtra("RESULT_CODE", 0) ?: 0
        val resultData = intent?.getParcelableExtra<Intent>("DATA")
        if (resultCode == Activity.RESULT_OK && resultData != null) {
            startCapture(resultCode, resultData)
            startForegroundServiceNotification(withType = true)
        }
        return START_NOT_STICKY
    }

    fun startCapture(resultCode: Int, data: Intent) {
        permissionResultCode = resultCode
        permissionResultData = data
        cleanupProjection()
        initMediaProjectionAndDisplay()
    }

    private fun startForegroundServiceNotification(withType: Boolean = false) {
        val channelId = "overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Overlay Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("ScreenTL Aktif").setContentText("Siap").setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        if (withType && Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(1, notification)
    }

    private fun initMediaProjectionAndDisplay() {
        if (permissionResultData == null) return
        try {
            mediaProjection = mediaProjectionManager?.getMediaProjection(permissionResultCode, permissionResultData!!)
            mediaProjection?.registerCallback(object : MediaProjection.Callback() { override fun onStop() { super.onStop(); cleanupProjection() } }, backgroundHandler)
            createPersistentVirtualDisplay()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun createPersistentVirtualDisplay() {
        try {
            val metrics = DisplayMetrics()
            windowManager.defaultDisplay.getRealMetrics(metrics)
            imageReader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                var image: android.media.Image? = null
                try {
                    image = reader.acquireLatestImage()
                    if (image != null) {
                        if (isCaptureRequested) {
                            isCaptureRequested = false
                            mainHandler.removeCallbacks(timeoutRunnable)
                            processCapturedImage(image)
                            image = null
                        }
                    }
                } catch (e: Exception) { e.printStackTrace() } finally { image?.close() }
            }, backgroundHandler)
            virtualDisplay = mediaProjection?.createVirtualDisplay("ScreenCapture", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, null)
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun cleanupProjection() {
        try { virtualDisplay?.release(); imageReader?.close(); mediaProjection?.stop() } catch (e: Exception) {}
        virtualDisplay = null; imageReader = null; mediaProjection = null
    }

    private fun animateWindowAlpha(start: Float, end: Float, duration: Long, onEnd: () -> Unit = {}) {
        windowAnimator?.cancel()
        windowAnimator = ValueAnimator.ofFloat(start, end).apply {
            this.duration = duration
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                if (!::params.isInitialized || !::floatingView.isInitialized) return@addUpdateListener
                params.alpha = animator.animatedValue as Float
                try { windowManager.updateViewLayout(floatingView, params) } catch (e: Exception) {}
            }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { onEnd() } })
            start()
        }
    }

    private fun updateWindowParams(state: OverlayState) {
        if (!::params.isInitialized || !::floatingView.isInitialized) return
        val metrics = resources.displayMetrics
        val targetWidth = when(state) {
            OverlayState.IDLE_ICON -> WindowManager.LayoutParams.WRAP_CONTENT
            OverlayState.MENU -> WindowManager.LayoutParams.WRAP_CONTENT
            OverlayState.CROP -> WindowManager.LayoutParams.MATCH_PARENT
            else -> (320 * metrics.density).toInt()
        }
        params.width = targetWidth
        params.height = if (state == OverlayState.CROP) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT

        var flags = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (state == OverlayState.IDLE_ICON) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        else if (state == OverlayState.CROP) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        else flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

        params.flags = flags
        try { windowManager.updateViewLayout(floatingView, params) } catch (e: Exception) {}
    }

    private fun setupOverlayView() {
        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, layoutFlag, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 0; params.y = 100; params.alpha = 1.0f

        floatingView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@OverlayService)
            setViewTreeViewModelStoreOwner(this@OverlayService)
            setViewTreeSavedStateRegistryOwner(this@OverlayService)
            setContent {
                MaterialTheme(colorScheme = darkColorScheme(
                    primary = uiPrimaryColor,
                    surface = uiBackgroundColor,
                    onSurface = if (uiBackgroundColor.luminance() < 0.5) Color.White else Color.Black
                )) {
                    if (isContentVisible) OverlayContent() else Box(Modifier.size(1.dp).background(Color.Transparent))
                }
            }
        }
        windowManager.addView(floatingView, params)
    }

    @OptIn(ExperimentalAnimationApi::class)
    @Composable
    fun OverlayContent() {
        val alignment = if (isOnLeftSide) Alignment.TopStart else Alignment.TopEnd
        Box(modifier = Modifier.width(if (currentScreen != OverlayState.IDLE_ICON && currentScreen != OverlayState.CROP && currentScreen != OverlayState.MENU) 320.dp else Dp.Unspecified).wrapContentHeight(), contentAlignment = alignment) {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    val animSpecInt = tween<IntOffset>(durationMillis = 300, easing = FastOutSlowInEasing)
                    val animSpecFloat = tween<Float>(durationMillis = 300, easing = FastOutSlowInEasing)
                    if (targetState == OverlayState.IDLE_ICON) {
                        fadeIn(animationSpec = animSpecFloat) with (slideOutHorizontally(animationSpec = animSpecInt) { width -> if (isOnLeftSide) -width else width } + fadeOut(animationSpec = animSpecFloat))
                    } else {
                        val slideDir = if (isOnLeftSide) { w: Int -> -w } else { w: Int -> w }
                        (slideInHorizontally(animationSpec = animSpecInt, initialOffsetX = slideDir) + fadeIn(animationSpec = animSpecFloat)) with (fadeOut(animationSpec = animSpecFloat) + scaleOut(animationSpec = animSpecFloat, targetScale = 0.95f))
                    }
                },
                label = "OverlayTransition"
            ) { screen ->
                when (screen) {
                    OverlayState.IDLE_ICON -> FloatingIconUI()
                    OverlayState.MENU -> VerticalCapsuleMenuUI()
                    OverlayState.RESULT -> ResultWindowUI()
                    OverlayState.SETTINGS -> SettingsUI()
                    OverlayState.CROP -> if (currentScreenshot != null) CropScreenUI(currentScreenshot!!) else Box {}
                }
            }
        }
    }

    @Composable
    fun FloatingIconUI() {
        val alpha by animateFloatAsState(targetValue = if (isIdle) 0.5f else 1.0f, animationSpec = tween(300), label = "Alpha")
        Box(
            modifier = Modifier.size(60.dp).padding(8.dp).graphicsLayer { this.alpha = alpha }
                .clip(CircleShape).background(if (customIconBitmap != null) Color.Transparent else uiPrimaryColor)
                .pointerInput(Unit) { detectTapGestures(onTap = { isIdle=false; switchState(OverlayState.MENU) }, onDoubleTap = { isIdle=false; initiateCapture("FULL") }) }
                .pointerInput(Unit) { detectDragGestures(onDragStart = { isIdle=false; resetIdleTimer() }, onDragEnd = { handleSnapToEdge() }, onDrag = { change, dragAmount -> change.consume(); performDrag(dragAmount) }) },
            contentAlignment = Alignment.Center
        ) {
            if (customIconBitmap != null) Image(bitmap = customIconBitmap!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Default.Translate, "Menu", tint = MaterialTheme.colorScheme.surface)
        }
    }

    @Composable
    fun VerticalCapsuleMenuUI() {
        Card(
            shape = RoundedCornerShape(50),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
            modifier = Modifier.padding(4.dp).width(60.dp)
                .pointerInput(Unit) { detectDragGestures(onDragEnd = { handleSnapToEdge() }, onDrag = { change, dragAmount -> change.consume(); performDrag(dragAmount) }) }
        ) {
            Column(
                modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Fullscreen
                IconButton(onClick = { initiateCapture("FULL") }) {
                    Icon(Icons.Default.Fullscreen, "Full", tint = MaterialTheme.colorScheme.primary)
                }
                // Crop
                IconButton(onClick = { initiateCapture("CROP") }) {
                    Icon(Icons.Default.Crop, "Crop", tint = MaterialTheme.colorScheme.primary)
                }
                // Settings (FIX: Ubah dari Color.Gray ke Primary agar terlihat di tema terang)
                IconButton(onClick = { switchState(OverlayState.SETTINGS) }) {
                    Icon(Icons.Default.Settings, "Set", tint = MaterialTheme.colorScheme.primary)
                }
                // Close
                IconButton(onClick = { switchState(OverlayState.IDLE_ICON) }) {
                    Icon(Icons.Default.Close, "X", tint = Color.Red.copy(0.7f))
                }
            }
        }
    }
    @Composable
    fun ResultWindowUI() {
        val context = LocalContext.current
        var tab by remember { mutableIntStateOf(0) }
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(modifier = Modifier.fillMaxWidth().pointerInput(Unit) { detectDragGestures(onDragEnd = { handleSnapToEdge() }, onDrag = { change, dragAmount -> change.consume(); performDrag(dragAmount) }) }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DragHandle, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Hasil ($currentLangCode)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Row {
                        IconButton(onClick = { initiateCapture("FULL") }) { Icon(Icons.Default.Refresh, "Re-scan", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("Terjemahan", translationResult)
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, "Disalin!", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Default.ContentCopy, null, tint = Color.Gray) }
                        IconButton(onClick = { switchState(OverlayState.IDLE_ICON) }) { Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurface) }
                    }
                }
                Divider(modifier = Modifier.padding(vertical = 8.dp), color = Color.Gray.copy(0.3f))
                Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF2A2A2A), RoundedCornerShape(8.dp)).padding(2.dp)) {
                    val activeColor = MaterialTheme.colorScheme.primary.copy(alpha=0.2f)
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(if(tab==0) activeColor else Color.Transparent).clickable{tab=0}.padding(6.dp), contentAlignment=Alignment.Center) { Text("Hasil", fontSize=12.sp, color=if(tab==0) MaterialTheme.colorScheme.primary else Color.Gray) }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(if(tab==1) activeColor else Color.Transparent).clickable{tab=1}.padding(6.dp), contentAlignment=Alignment.Center) { Text("Riwayat", fontSize=12.sp, color=if(tab==1) MaterialTheme.colorScheme.primary else Color.Gray) }
                }
                Spacer(Modifier.height(8.dp))
                Box(modifier = Modifier.heightIn(max=250.dp).verticalScroll(rememberScrollState())) {
                    if (tab == 0) {
                        SelectionContainer {
                            Column {
                                Text(translationResult, style = MaterialTheme.typography.bodyLarge, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.height(8.dp))
                                Text("Asli: $sourceText", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.height(200.dp)) {
                            items(historyList) { item ->
                                Column(Modifier.padding(vertical=4.dp)) {
                                    Text(item.translated, maxLines=1, color=MaterialTheme.colorScheme.onSurface, fontSize=12.sp)
                                    Text(item.time, fontSize=10.sp, color=Color.Gray)
                                    Divider(color=Color.Gray.copy(0.2f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // --- SETTINGS UI DENGAN PERBAIKAN WARNA TEKS ---
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun SettingsUI() {
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Pengaturan", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Text("Bahasa Tujuan:", fontSize = 12.sp, color = Color.Gray)
                val langs = listOf("ID", "EN-US", "ZH", "JA", "KO")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    langs.forEach { code ->
                        val isSelected = currentLangCode == code
                        // LOGIKA WARNA TEKS CERDAS:
                        // Jika dipilih, teks harus kontras dengan Primary Color (hitam/putih)
                        // Jika tidak dipilih, teks default (abu-abu/putih)
                        val textColor = if (isSelected) {
                            if (uiPrimaryColor.luminance() > 0.5) Color.Black else Color.White
                        } else {
                            Color.Gray
                        }

                        FilterChip(
                            selected = isSelected,
                            onClick = { currentLangCode = code; Prefs.saveTargetLanguage(this@OverlayService, code) },
                            label = { Text(code, color = textColor, fontWeight = if(isSelected) FontWeight.Bold else FontWeight.Normal) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = textColor
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isAutoTTS, onCheckedChange = { isAutoTTS = it; Prefs.setAutoTTS(this@OverlayService, it) }, colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary))
                    Text("Auto TTS", color = MaterialTheme.colorScheme.onSurface)
                }
                Button(onClick = { switchState(OverlayState.MENU) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))) { Text("Kembali", color=Color.White) }
            }
        }
    }

    @Composable
    fun CropScreenUI(screenshot: Bitmap) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            Image(bitmap = screenshot.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectDragGestures(onDragStart = { cropStart = it; cropCurrent = it }, onDrag = { change, dragAmount -> change.consume(); cropCurrent += dragAmount }, onDragEnd = { performCropAndOCR(screenshot) }) }) {
                val topLeft = Offset(min(cropStart.x, cropCurrent.x), min(cropStart.y, cropCurrent.y))
                val size = Size(abs(cropCurrent.x - cropStart.x), abs(cropCurrent.y - cropStart.y))
                drawRect(Color.Black.copy(alpha = 0.6f))
                drawRect(color = uiPrimaryColor, topLeft = topLeft, size = size, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
            }
            IconButton(onClick = { cancelCrop() }, modifier = Modifier.align(Alignment.TopStart).padding(32.dp).background(Color.Black.copy(0.5f), CircleShape)) { Icon(Icons.Default.Close, null, tint = Color.White) }
        }
    }

    private fun performDrag(dragAmount: Offset) {
        val metrics = resources.displayMetrics
        val maxY = metrics.heightPixels - 100
        params.x += dragAmount.x.toInt()
        params.y = (params.y + dragAmount.y.toInt()).coerceIn(0, maxY)
        try { windowManager.updateViewLayout(floatingView, params) } catch(e:Exception){}
    }

    private fun handleSnapToEdge() {
        val metrics = resources.displayMetrics
        val width = floatingView.width.takeIf { it > 0 } ?: 100
        val centerX = params.x + (width / 2)
        val isLeft = centerX < metrics.widthPixels / 2
        isOnLeftSide = isLeft
        val targetX = if (isLeft) 0 else metrics.widthPixels - width
        val animator = ValueAnimator.ofInt(params.x, targetX)
        animator.duration = 300; animator.interpolator = AccelerateDecelerateInterpolator()
        animator.addUpdateListener { params.x = it.animatedValue as Int; try { windowManager.updateViewLayout(floatingView, params) } catch (e: Exception) {} }
        animator.start()
    }

    private fun switchState(newState: OverlayState) {
        updateWindowParams(newState)
        currentScreen = newState
    }

    private fun initiateCapture(mode: String) {
        if (mediaProjection == null) { Toast.makeText(this, "Restart service.", Toast.LENGTH_SHORT).show(); return }
        animateWindowAlpha(1.0f, 0.01f, 1250L) { // Fade out ke 0.01f (bukan 0.0) agar surface tetap hidup
            isContentVisible = false
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { windowManager.updateViewLayout(floatingView, params) } catch (e: Exception) {}
            if (mode == "CROP") switchState(OverlayState.CROP)
            mainHandler.removeCallbacks(timeoutRunnable)
            mainHandler.postDelayed(timeoutRunnable, 5000)
            Handler(Looper.getMainLooper()).postDelayed({ isCaptureRequested = true }, 250)
        }
    }

    private fun restoreContentVisibility() {
        isContentVisible = true
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        updateWindowParams(currentScreen)
        animateWindowAlpha(0.01f, 1.0f, 1250L)
    }

    private fun processCapturedImage(image: android.media.Image) {
        try {
            val planes = image.planes
            val buffer = planes[0].buffer
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val fullBitmap = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
            fullBitmap.copyPixelsFromBuffer(buffer)
            image.close()
            Handler(Looper.getMainLooper()).post {
                restoreContentVisibility()
                if (currentScreen == OverlayState.CROP) {
                    currentScreenshot = fullBitmap
                    updateWindowParams(OverlayState.CROP)
                } else {
                    val cropTop = 100
                    val safeHeight = if (fullBitmap.height > cropTop) fullBitmap.height - cropTop else fullBitmap.height
                    val cropped = Bitmap.createBitmap(fullBitmap, 0, if(fullBitmap.height > cropTop) cropTop else 0, fullBitmap.width, safeHeight)
                    if (!fullBitmap.isRecycled && fullBitmap != cropped) fullBitmap.recycle()
                    runOCR(cropped)
                }
            }
        } catch (e: Exception) {
            image.close()
            e.printStackTrace()
            Handler(Looper.getMainLooper()).post { restoreContentVisibility() }
        }
    }

    private fun performCropAndOCR(fullBitmap: Bitmap) {
        val left = min(cropStart.x, cropCurrent.x).toInt()
        val top = min(cropStart.y, cropCurrent.y).toInt()
        val width = abs(cropCurrent.x - cropStart.x).toInt()
        val height = abs(cropCurrent.y - cropStart.y).toInt()
        if (width < 50 || height < 50) { if (!fullBitmap.isRecycled) fullBitmap.recycle(); return }
        val cropped = Bitmap.createBitmap(fullBitmap, max(0, left), max(0, top), min(width, fullBitmap.width - left), min(height, fullBitmap.height - top))
        if (!fullBitmap.isRecycled) fullBitmap.recycle()
        currentScreenshot = null
        runOCR(cropped)
    }

    private fun runOCR(bitmap: Bitmap) {
        switchState(OverlayState.RESULT)
        translationResult = "Membaca teks..."
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(inputImage).addOnSuccessListener { visionText ->
            val sb = StringBuilder()
            val minLen = if (currentScreen == OverlayState.CROP) 2 else 3
            for (block in visionText.textBlocks) { if (block.text.length > minLen) sb.append(block.text).append("\n\n") }
            val cleanText = sb.toString().trim()
            if (cleanText.isNotBlank()) { sourceText = cleanText; translateText(cleanText) } else { translationResult = "Teks tidak ditemukan." }
            if (!bitmap.isRecycled) bitmap.recycle()
        }.addOnFailureListener { e -> translationResult = "Gagal OCR: ${e.message}"; if (!bitmap.isRecycled) bitmap.recycle() }
    }

    private fun translateText(text: String) {
        translationResult = "Menerjemahkan..."
        val engine = Prefs.getEngine(this)
        val deepLKey = Prefs.getDeepLKey(this)
        val googleKey = Prefs.getGoogleKey(this)
        serviceScope.launch(Dispatchers.IO) {
            try {
                val translated = if (engine == "GOOGLE") {
                    val res = RetrofitInstance.googleApi.translateText(googleKey, text, if(currentLangCode=="ZH") "zh-CN" else currentLangCode.lowercase())
                    res.data.translations.firstOrNull()?.translatedText ?: "Gagal"
                } else {
                    val res = RetrofitInstance.deepLApi.translateText("DeepL-Auth-Key $deepLKey", text, currentLangCode)
                    res.translations.firstOrNull()?.text ?: "Gagal"
                }
                withContext(Dispatchers.Main) {
                    translationResult = translated
                    historyList.add(0, HistoryItem(System.currentTimeMillis(), text, translated, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())))
                    if (isAutoTTS) tts?.speak(translated, TextToSpeech.QUEUE_FLUSH, null, null)
                }
            } catch (e: Exception) { withContext(Dispatchers.Main) { translationResult = "Error: ${e.message}" } }
        }
    }

    fun reloadCustomIcon() {
        val uriString = Prefs.getCustomIconUri(this)
        if (uriString == null) {
            customIconBitmap = null; uiPrimaryColor = Color(0xFFFAB387); uiBackgroundColor = Color(0xFF1E1E1E)
            // Reset to default in Prefs
            Prefs.saveThemeColors(this, uiPrimaryColor.toArgb(), uiBackgroundColor.toArgb())
            return
        }
        serviceScope.launch(Dispatchers.IO) {
            try {
                contentResolver.openInputStream(Uri.parse(uriString))?.use {
                    val bmp = BitmapFactory.decodeStream(it)
                    val scaled = Bitmap.createScaledBitmap(bmp, 150, 150, true)
                    val colors = scaled.getSmartColors()
                    withContext(Dispatchers.Main) {
                        customIconBitmap = scaled
                        uiBackgroundColor = colors.first
                        uiPrimaryColor = colors.second
                        // Save to Prefs Global
                        Prefs.saveThemeColors(this@OverlayService, uiPrimaryColor.toArgb(), uiBackgroundColor.toArgb())
                    }
                }
            } catch (e: Exception) { withContext(Dispatchers.Main) { customIconBitmap = null } }
        }
    }

    private fun cancelCrop() { currentScreenshot=null; switchState(OverlayState.IDLE_ICON) }
    private fun resetIdleTimer() { idleJob?.cancel(); isIdle=false; idleJob=CoroutineScope(Dispatchers.Main).launch{ delay(3000); isIdle=true } }
    override fun onInit(status: Int) { if (status == TextToSpeech.SUCCESS) isTtsReady = true }
    override fun onDestroy() { super.onDestroy(); cleanupProjection(); if(::floatingView.isInitialized) windowManager.removeView(floatingView); tts?.shutdown() }
}