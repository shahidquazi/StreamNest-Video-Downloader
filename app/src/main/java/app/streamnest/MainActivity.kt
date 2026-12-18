package app.streamnest

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.VideoView
import android.widget.MediaController
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.provider.MediaStore
import android.content.ContentValues
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.text.DateFormat
import java.util.Date

private val Night = Color(0xFFEEF3FB)
private val Panel = Color(0xFFFFFFFF)
private val Panel2 = Color(0xFFE3EBF8)
private val Cyan = Color(0xFF0876C9)
private val Blue = Color(0xFF0869D7)
private val Violet = Color(0xFF7546D4)
private val Ink = Color(0xFF09101B)
private val Quiet = Color(0xFF53647C)
private val Glows = listOf(Color(0xFF0876C9), Color(0xFF3659B9), Color(0xFF7546D4), Color(0xFFB74173))

class MainActivity : ComponentActivity() {
    internal var clipboardCandidate by mutableStateOf("")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && getSharedPreferences("streamnest", MODE_PRIVATE).getBoolean("auto-paste", true)) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboardCandidate = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty() }.getOrDefault("")
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply { isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true }
        val shared = if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty() else ""
        setContent { StreamNest(context = this, initialUrl = shared) }
    }
}

@Composable
private fun StreamNest(context: Context, initialUrl: String) {
    val prefs = remember { context.getSharedPreferences("streamnest", Context.MODE_PRIVATE) }
    var accentIndex by remember { mutableIntStateOf(prefs.getInt("accent", 0).coerceIn(0, Glows.lastIndex)) }
    val accent = Glows[accentIndex]
    MaterialTheme(colorScheme = lightColorScheme(primary = accent, secondary = Violet, background = Night, surface = Panel, onSurface = Ink, onBackground = Ink, onPrimary = Color.White)) {
        StreamNestApp(context, prefs, initialUrl, accent, accentIndex) { selected -> accentIndex = selected; prefs.edit().putInt("accent", selected).apply() }
    }
}

@Composable
private fun StreamNestApp(
    context: Context,
    prefs: android.content.SharedPreferences,
    initialUrl: String,
    accent: Color,
    accentIndex: Int,
    onAccent: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val output = remember { File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "Video Downloads").apply { mkdirs() } }
    var tab by remember { mutableIntStateOf(0) }
    var toolMode by remember { mutableStateOf("hub") }
    var editorSource by remember { mutableStateOf<File?>(null) }
    var editorUrl by remember { mutableStateOf("") }
    var editorReturn by remember { mutableIntStateOf(2) }
    var lastBack by remember { mutableLongStateOf(0L) }
    fun openEditor(file: File? = null, link: String = "") { editorReturn = tab; editorSource = file; editorUrl = link; toolMode = "editor"; tab = 2 }
    BackHandler {
        if (tab == 2 && toolMode != "hub") { toolMode = "hub"; tab = editorReturn; lastBack = 0L }
        else if (tab != 0) { tab = 0; lastBack = 0L }
        else { val now = android.os.SystemClock.elapsedRealtime(); if (lastBack != 0L && now - lastBack < 2000) (context as? ComponentActivity)?.finish() else { lastBack = now; Toast.makeText(context, "Press back again to exit", Toast.LENGTH_SHORT).show() } }
    }
    var url by remember { mutableStateOf(initialUrl) }
    var title by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var thumbUrl by remember { mutableStateOf("") }
    var duration by remember { mutableLongStateOf(0L) }
    var formats by remember { mutableStateOf(listOf<Int>()) }
    var sizeByHeight by remember { mutableStateOf(emptyMap<Int, Long>()) }
    var quality by remember { mutableIntStateOf(0) }
    var audioOnly by remember { mutableStateOf(false) }
    var withSound by remember { mutableStateOf(true) }
    var embedSubs by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var engineReady by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("Ready when you are") }
    var detail by remember { mutableStateOf("") }
    var files by remember { mutableStateOf(emptyList<File>()) }
    var clearDialog by remember { mutableStateOf(false) }
    var engineUpdateNote by remember { mutableStateOf("") }

    fun resetLink(next: String) { url = next; title = ""; thumbUrl = ""; duration = 0L; formats = emptyList(); sizeByHeight = emptyMap(); quality = 0; fileName = ""; progress = 0f; detail = ""; status = "Ready when you are" }
    val candidate = (context as? MainActivity)?.clipboardCandidate.orEmpty()
    var lastClipboard by remember { mutableStateOf("") }
    LaunchedEffect(candidate, tab, busy) {
        if (tab == 0 && !busy && candidate != lastClipboard && (candidate.startsWith("https://") || candidate.startsWith("http://"))) {
            lastClipboard = candidate
            // Reopening StreamNest after copying a new URL should replace the old link.
            // The setting remains opt-out, and an unchanged clipboard is ignored.
            if (candidate != url) resetLink(candidate)
        }
    }

    fun refreshFiles() { files = output.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedByDescending { it.lastModified() } ?: emptyList() }

    LaunchedEffect(Unit) {
        try {
            engineUpdateNote = withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context.applicationContext)
                FFmpeg.getInstance().init(context.applicationContext)
                val lastCheck = prefs.getLong("ytdlp-last-check", 0L)
                if (System.currentTimeMillis() - lastCheck > 24L * 60 * 60 * 1000) {
                    try {
                        YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext)
                        prefs.edit().putLong("ytdlp-last-check", System.currentTimeMillis()).apply()
                        "Downloader engine updated"
                    } catch (e: Exception) { "Downloader update will retry · ${e.localizedMessage?.take(80).orEmpty()}" }
                } else ""
            }
            engineReady = true
            refreshFiles()
            if (engineUpdateNote.isNotBlank()) status = engineUpdateNote
        } catch (e: Exception) { status = "Media engine could not start · ${e.localizedMessage?.take(90).orEmpty()}" }
    }

    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val validLink = url.trim().startsWith("https://") || url.trim().startsWith("http://")

    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Ink) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFE9F0FC), Night, Color(0xFFEEF3FB))))) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                AppHeader(accent, busy)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AnimatedContent(targetState = tab, label = "main tabs") { page ->
                        when (page) {
                            0 -> HomeScreen(
                                url, { next -> resetLink(next) }, { val next = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty(); resetLink(next) },
                                title, thumbUrl, duration, formats, quality, { quality = it }, sizeByHeight,
                                audioOnly, { audioOnly = it }, withSound, { withSound = it }, embedSubs, { embedSubs = it },
                                fileName, { fileName = it }, files, busy, engineReady, progress, status, detail,
                                onAnalyze = {
                                    if (!validLink) { status = "Paste a valid video link first"; return@HomeScreen }
                                    busy = true; status = "Analyzing video link…"
                                    scope.launch {
                                        try {
                                            val info = withContext(Dispatchers.IO) { YoutubeDL.getInstance().getInfo(url.trim()) }
                                            title = info.title.orEmpty().ifBlank { "Video ready" }
                                            thumbUrl = info.thumbnail.orEmpty()
                                            duration = info.duration?.toLong() ?: 0L
                                            formats = info.formats.orEmpty().mapNotNull { it.height?.takeIf { h -> h > 0 } }.distinct().sortedDescending()
                                            sizeByHeight = info.formats.orEmpty().mapNotNull { f ->
                                                val size = listOf(f.fileSize, f.fileSizeApproximate).maxOrNull() ?: 0L
                                                if (f.height > 0 && size > 0) f.height to size else null
                                            }.groupBy({ it.first }, { it.second }).mapValues { it.value.maxOrNull() ?: 0L }
                                            quality = formats.firstOrNull() ?: 0
                                            fileName = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
                                            status = "Video analyzed · choose options below"
                                        } catch (e: Exception) { title = ""; formats = emptyList(); thumbUrl = ""; status = friendlyError(e.localizedMessage.orEmpty()) }
                                        finally { busy = false }
                                    }
                                },
                                onDownload = {
                                    if (!validLink) { status = "Paste a supported video link first"; return@HomeScreen }
                                    val base = nextMediaStem(output)
                                    val request = YoutubeDLRequest(url.trim()).apply {
                                        addOption("-o", File(output, "$base.%(ext)s").absolutePath)
                                        addOption("--no-playlist")
                                        // Do not repeatedly hit a site returning HTTP 429.
                                        // Recoverable network failures get one explicit retry below.
                                        addOption("--retries", "0")
                                        addOption("--fragment-retries", "0")
                                        addOption("--concurrent-fragments", if (prefs.getBoolean("fast-download", false)) "4" else "2")
                                        if (audioOnly) { addOption("-x"); addOption("--audio-format", "mp3") }
                                        else {
                                            val cap = if (quality > 0) "[height<=$quality]" else ""
                                            addOption("-f", if (withSound) "bestvideo$cap+bestaudio/best$cap/best" else "bestvideo$cap/bestvideo/best")
                                            addOption("--merge-output-format", "mp4")
                                            if (embedSubs) { addOption("--write-subs"); addOption("--write-auto-subs"); addOption("--embed-subs") }
                                        }
                                    }
                                    busy = true; progress = 0f; detail = ""; status = "Starting download…"
                                    scope.launch {
                                        try {
                                            val downloadStarted = android.os.SystemClock.elapsedRealtime()
                                            withContext(Dispatchers.IO) {
                                                val lastFailure = java.util.concurrent.atomic.AtomicReference("")
                                                var networkAttempts = 0
                                                while (true) {
                                                    try {
                                                        YoutubeDL.getInstance().execute(request, callback = { pct, eta, line ->
                                                            if (DownloaderDiagnostics.classify(line) != DownloadIssue.OTHER) {
                                                                lastFailure.set(line)
                                                            }
                                                            scope.launch(Dispatchers.Main) {
                                                                progress = (pct / 100f).coerceIn(0f, 1f)
                                                                val matches = Regex("(?i)([0-9.]+(?:KiB|MiB|GiB|KB|MB|GB)/s|[0-9.]+%|[0-9.]+(?:KiB|MiB|GiB|KB|MB|GB))")
                                                                    .findAll(line).map { it.value }.toList()
                                                                detail = matches.joinToString(" · ")
                                                                status = "${pct.toInt()}%${if (eta > 0) " · ${eta}s remaining" else ""}"
                                                            }
                                                        })
                                                        break
                                                    } catch (failure: Exception) {
                                                        val sourceError = lastFailure.get().ifBlank {
                                                            failure.localizedMessage.orEmpty()
                                                        }
                                                        val issue = DownloaderDiagnostics.classify(sourceError)
                                                        if (networkAttempts >= 1 || !DownloaderDiagnostics.mayAutoRetry(issue)) {
                                                            throw IllegalStateException(sourceError, failure)
                                                        }
                                                        networkAttempts++
                                                        scope.launch(Dispatchers.Main) {
                                                            status = "Temporary network error · retrying once"
                                                        }
                                                        delay(3000)
                                                    }
                                                }
                                            }
                                            prefs.edit().putString("source:$base", url.trim()).putString("thumb:$base", thumbUrl).apply()
                                            val saved = output.listFiles().orEmpty().filter { it.nameWithoutExtension == base && it.extension.lowercase() in listOf("mp4", "webm", "mkv", "mp3", "m4a") }
                                            check(saved.isNotEmpty()) { "No downloaded media file was found." }
                                            val downloadSeconds = ((android.os.SystemClock.elapsedRealtime() - downloadStarted) / 1000.0).coerceAtLeast(0.1)
                                            val downloadedBytes = saved.sumOf { it.length() }
                                            val transferMbps = downloadedBytes * 8.0 / downloadSeconds / 1_000_000.0
                                            detail = "Average download: ${"%.1f".format(java.util.Locale.US, transferMbps)} Mbps"

                                            if (!audioOnly) { status = "Preparing editor-compatible MP4…"; progress = 0f }
                                            withContext(Dispatchers.IO) {
                                                saved.forEach { file ->
                                                    val ready = if (audioOnly) file else normalizeForEditors(file, withSound, prefs.getBoolean("fast-remux", false)) { pct -> scope.launch(Dispatchers.Main) { progress = pct / 100f } }
                                                    publishMedia(context, ready, prefs)
                                                }
                                            }
                                            refreshFiles(); progress = 1f; status = "Download complete · saved to Gallery"
                                        } catch (e: Exception) { status = "Download failed · ${friendlyError(e.localizedMessage.orEmpty())}"; progress = 0f }
                                        finally { busy = false }
                                    }
                                },
                                onTools = { editorReturn = 0; toolMode = "merge"; tab = 2 }, onStudio = { toolMode = "hub"; tab = 2 }, onToolEditor = { openEditor(); toolMode = "editor:$it" }, onQuickEdit = { file -> openEditor(file, if (file == null && title.isNotBlank()) url.trim() else "") }, onEditFile = { openEditor(it) }, onFiles = { tab = 3 }, prefs, output, context, accent,
                            )
                            1 -> DownloadsScreen(files, busy, progress, status, detail, prefs, context, ::refreshFiles, { file -> openEditor(file) })
                            2 -> ToolsScreen(context, output, prefs, accent, ::refreshFiles, { status = it }, toolMode, { toolMode = it; if (it != "hub") { editorReturn = 2; editorSource = null; editorUrl = "" } }, editorSource, editorUrl, { toolMode = "hub"; tab = editorReturn })
                            3 -> FilesScreen(files, prefs, context, ::refreshFiles, { file -> openEditor(file) })
                            else -> SettingsScreen(output, prefs, context, accentIndex, onAccent, onClearFiles = { clearDialog = true }, onCacheCleared = { status = it })
                        }
                    }
                }
                Text(status, Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 5.dp), color = Quiet, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.navigationBarsPadding().fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val labels = listOf("Home", "Downloads", "Tools", "Files", "Settings")
                    val icons = listOf(Icons.Filled.Home, Icons.Filled.Downloading, Icons.Filled.Apps, Icons.Filled.Folder, Icons.Filled.Settings)
                    labels.forEachIndexed { i, label ->
                        val selected = tab == i
                        val bg by animateColorAsState(if (selected) Blue else Color.White, label = "nav color")
                        val lift by animateDpAsState(if (selected) 4.dp else 1.dp, label = "nav lift")
                        val fg = if (selected) Color.White else Quiet
                        Column(Modifier.weight(1f).height(62.dp).shadow(lift, RoundedCornerShape(17.dp)).clip(RoundedCornerShape(17.dp)).background(bg).clickable { if (tab != i) { toolMode = "hub"; lastBack = 0L }; tab = i; if (i == 1 || i == 3) refreshFiles() }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icons[i], label, tint = fg, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.height(4.dp)); Text(label, color = fg, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
            if (clearDialog) AlertDialog(
                onDismissRequest = { clearDialog = false },
                title = { Text("Clear downloaded files?") },
                text = { Text("This permanently removes videos saved by StreamNest.") },
                confirmButton = { TextButton(onClick = { output.listFiles()?.forEach { it.delete() }; prefs.edit().remove("hidden-download-records").apply(); refreshFiles(); status = "Downloads cleared"; clearDialog = false }) { Text("Delete", color = Color(0xFFB5234A)) } },
                dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel", color = accent) } },
                containerColor = Panel, titleContentColor = Ink, textContentColor = Quiet,
            )
        }
    }
}

@Composable
private fun AppHeader(accent: Color, busy: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_streamnest), "StreamNest logo", Modifier.size(48.dp))
        Column(Modifier.padding(start = 10.dp).weight(1f)) { Row { Text("Stream", fontSize = 23.sp, fontWeight = FontWeight.Bold); Text("Nest", color = Blue, fontSize = 23.sp, fontWeight = FontWeight.Bold) }; Text("Download · Compose · Create", color = Quiet, fontSize = 12.sp) }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
    }
}

@Composable
private fun HomeScreen(
    url: String, onUrl: (String) -> Unit, onPaste: () -> Unit,
    title: String, thumbUrl: String, duration: Long, qualities: List<Int>, quality: Int, onQuality: (Int) -> Unit, sizes: Map<Int, Long>,
    audioOnly: Boolean, onAudioOnly: (Boolean) -> Unit, withSound: Boolean, onSound: (Boolean) -> Unit, subtitles: Boolean, onSubtitles: (Boolean) -> Unit,
    fileName: String, onFileName: (String) -> Unit, files: List<File>, busy: Boolean, ready: Boolean, progress: Float, status: String, detail: String,
    onAnalyze: () -> Unit, onDownload: () -> Unit, onTools: () -> Unit, onStudio: () -> Unit, onToolEditor: (Int) -> Unit, onQuickEdit: (File?) -> Unit, onEditFile: (File) -> Unit, onFiles: () -> Unit,
    prefs: android.content.SharedPreferences, output: File, context: Context, accent: Color,
) {
    var qualityMenu by remember { mutableStateOf(false) }
    val previewScope = rememberCoroutineScope()
    var previewFile by remember(url) { mutableStateOf<File?>(null) }
    var previewBusy by remember { mutableStateOf(false) }
    var previewError by remember(url) { mutableStateOf("") }
    
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(20.dp)).background(Brush.horizontalGradient(listOf(Color(0xFF12234F), Color(0xFF254DAD))))) {
            Image(painterResource(R.drawable.studio_art), null, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.47f), contentScale = ContentScale.Crop)
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.61f).padding(14.dp)) {
                Text("ALL-IN-ONE", color = Color(0xFFB8D6FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Media Studio", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Download, edit, merge and create amazing videos.", color = Color(0xFFE2EAFF), fontSize = 12.sp, lineHeight = 16.sp)
            }
        } }
        item { Column(Modifier.fillMaxWidth().shadow(3.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(Panel).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(39.dp).clip(RoundedCornerShape(12.dp)).background(Blue), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Link, null, tint = Color.White) }; Column(Modifier.padding(start = 10.dp).weight(1f)) { Text("Download from Link", fontSize = 17.sp, fontWeight = FontWeight.Bold); Text("Paste a video link to analyze and download", color = Quiet, fontSize = 11.sp) } }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(url, onUrl, Modifier.fillMaxWidth(), enabled = !busy && !previewBusy, singleLine = true, placeholder = { Text("Paste a video link…", fontSize = 13.sp) }, trailingIcon = { if (url.isNotEmpty()) IconButton(onClick = { onUrl(""); previewFile = null; previewError = "" }) { Icon(Icons.Filled.Close, "Clear link", tint = accent) } else IconButton(onClick = onPaste) { Icon(Icons.Filled.ContentPaste, "Paste link", tint = accent) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), shape = RoundedCornerShape(13.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, unfocusedBorderColor = Panel2, focusedContainerColor = Color.White, unfocusedContainerColor = Color.White, focusedTextColor = Ink, unfocusedTextColor = Ink, focusedPlaceholderColor = Color.Gray, unfocusedPlaceholderColor = Color.Gray))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAnalyze, modifier = Modifier.weight(1f).height(45.dp), enabled = ready && !busy, shape = RoundedCornerShape(13.dp), colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Color.White)) { Icon(Icons.Filled.Search, null); Spacer(Modifier.width(5.dp)); Text("Analyze", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1) }
                Button(onClick = { onQuality(0); onSound(true); onAudioOnly(false); onDownload() }, modifier = Modifier.weight(1f).height(45.dp), enabled = ready && !busy && (url.startsWith("https://") || url.startsWith("http://")), shape = RoundedCornerShape(13.dp), contentPadding = PaddingValues(horizontal = 8.dp), colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White)) { Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text("Download", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
        } }
        if (title.isNotBlank()) item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (thumbUrl.isNotBlank()) RemoteThumb(thumbUrl, Modifier.size(74.dp, 88.dp).clip(RoundedCornerShape(12.dp))) else Box(Modifier.size(74.dp, 88.dp).clip(RoundedCornerShape(12.dp)).background(Panel2), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Movie, null, tint = accent) }
                Column(Modifier.weight(1f).padding(start = 11.dp)) { Text("READY TO SAVE", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold); Text(title, Modifier.padding(top = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis); Text("${duration.toDuration()} · ${qualities.size} source qualities", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 10.sp) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Quality", Modifier.weight(1f), color = Quiet); Box { TextButton(onClick = { qualityMenu = true }) { Text(if (quality == 0) "Best available" else "${quality}p", color = accent); Icon(Icons.Filled.ExpandMore, null, tint = accent) }; DropdownMenu(qualityMenu, { qualityMenu = false }) { (listOf(0) + qualities).distinct().forEach { h -> DropdownMenuItem(text = { Text(if (h == 0) "Best available" else "${h}p") }, onClick = { onQuality(h); qualityMenu = false }) } } } }
            val estimateHeight = if (quality > 0) quality else qualities.firstOrNull() ?: 0
            Text("Estimated size · ${sizes[estimateHeight]?.takeIf { it > 0 }?.toHumanSize() ?: "Source does not report it"}", color = Quiet, fontSize = 10.sp)
            Text("Automatic filename · DDMMYY-HH.mm-number", color = Quiet, fontSize = 11.sp)
            OutlinedButton(onClick = { previewBusy = true; previewError = ""; previewScope.launch { try { previewFile = fetchVideo(url.trim(), File(context.cacheDir, "preview-${System.nanoTime()}"), "preview") { } } catch (e: Exception) { previewError = friendlyError(e.localizedMessage.orEmpty()) } finally { previewBusy = false } } }, enabled = !previewBusy && !busy && previewFile == null, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Filled.PlayArrow, null); Text(if (previewBusy) "Preparing preview…" else "Preview video") }
            if (previewFile != null) LocalVideoPreview(previewFile!!)
            if (previewError.isNotBlank()) Text(previewError, color = Color(0xFFB5234A), fontSize = 11.sp)
            OutlinedButton(onClick = { onQuickEdit(previewFile) }, enabled = !busy && !previewBusy, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Filled.Edit, null); Spacer(Modifier.width(6.dp)); Text("Quick edit this video") }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(audioOnly, onAudioOnly, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Audio only · MP3", fontSize = 12.sp); Spacer(Modifier.weight(1f)); if (!audioOnly) { Checkbox(withSound, onSound, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("With sound", fontSize = 12.sp) } }
            if (!audioOnly) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(subtitles, onSubtitles, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Include available subtitles", fontSize = 12.sp) }
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth(), enabled = !busy && ready, colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Color.White), shape = RoundedCornerShape(12.dp)) { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(8.dp)); Text("Download selected quality") }
        } }
        if (busy || progress > 0f) item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel2).padding(12.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { LinearProgressIndicator(progress = { progress }, Modifier.weight(1f).height(6.dp).clip(CircleShape), color = accent, trackColor = Panel); Text(" ${(progress * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold) }; Text("$status${if (detail.isNotBlank()) " · $detail" else ""}", Modifier.padding(top = 5.dp), color = Quiet, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Media Tools", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold); TextButton(onClick = onStudio) { Text("See all ›", color = Blue) } } }
        item {
            val names = listOf("Video Editor", "Background Merge", "Trim & Cut", "Resize & Crop", "Enhance", "Region Patch", "Compress", "Change Speed")
            val icons = listOf(Icons.Filled.Movie, Icons.Filled.Layers, Icons.Filled.ContentCut, Icons.Filled.Crop, Icons.Filled.AutoFixHigh, Icons.Filled.AutoFixHigh, Icons.Filled.ArrowDownward, Icons.Filled.Speed)
            val colors = listOf(Violet, Blue, Color(0xFFC95D24), Color(0xFF087D91), Color(0xFFB74173), Blue, Color(0xFF7546D4), Color(0xFF00845F))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (r in 0..1) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { for (c in 0..3) { val i = r*4+c; Column(Modifier.weight(1f).heightIn(min = 88.dp).shadow(2.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color.White, colors[i].copy(alpha = .12f)))).clickable { if (i == 1) onTools() else onToolEditor(i) }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Icon(icons[i], null, tint = colors[i], modifier = Modifier.size(26.dp)); Spacer(Modifier.height(5.dp)); Text(names[i], modifier = Modifier.fillMaxWidth(), color = Ink, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis) } } } }
        }
        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Recent Downloads", Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold); TextButton(onClick = onFiles) { Text("See all ›", color = Blue) } } }
        if (files.isEmpty()) item { EmptyCard("Your media will appear here", "Analyze a link or open the editor to begin.") }
        items(files.take(3), key = { it.absolutePath }) { file -> MediaFileCard(file, prefs, context, onEdit = { onEditFile(file) }) }
    }
}

@Composable
private fun DownloadsScreen(files: List<File>, busy: Boolean, progress: Float, status: String, detail: String, prefs: android.content.SharedPreferences, context: Context, refresh: () -> Unit, onEdit: (File) -> Unit) {
    val hiddenRecords = prefs.getStringSet("hidden-download-records", emptySet()).orEmpty()
    val downloadFiles = files.filterNot { it.absolutePath in hiddenRecords }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
        ScreenTitle("Downloads", "Progress, saved media and quick sharing")
        if (busy) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(13.dp)) { LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth(), color = Cyan); Text("${(progress * 100).toInt()}% · $status $detail", color = Quiet, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (downloadFiles.isEmpty()) EmptyCard("No downloads yet", "Finished downloads will show up here.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(downloadFiles, key = { it.absolutePath }) { file -> MediaFileCard(file, prefs, context, onDeleted = refresh, onHideRecord = { val next = prefs.getStringSet("hidden-download-records", emptySet()).orEmpty().toMutableSet().apply { add(file.absolutePath) }; prefs.edit().putStringSet("hidden-download-records", next).apply(); refresh() }, onEdit = { onEdit(file) }) } }
    }
}

@Composable
private fun FilesScreen(files: List<File>, prefs: android.content.SharedPreferences, context: Context, refresh: () -> Unit, onEdit: (File) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
        ScreenTitle("My videos", "On-device library · sorted by date")
        if (files.isEmpty()) EmptyCard("Nothing saved yet", "Your downloaded and edited files will appear here.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var day = ""
            items(files, key = { it.absolutePath }) { file ->
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.lastModified()))
                if (day != date) { Text(date, Modifier.padding(top = 7.dp, start = 3.dp), color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold); day = date }
                MediaFileCard(file, prefs, context, onDeleted = refresh, onHideRecord = { val next = prefs.getStringSet("hidden-download-records", emptySet()).orEmpty().toMutableSet().apply { add(file.absolutePath) }; prefs.edit().putStringSet("hidden-download-records", next).apply(); refresh() }, onEdit = { onEdit(file) })
            }
        }
    }
}

@Composable
private fun ToolsScreen(context: Context, output: File, prefs: android.content.SharedPreferences, accent: Color, refresh: () -> Unit, onStatus: (String) -> Unit, mode: String, setMode: (String) -> Unit, initialSource: File?, initialUrl: String, onBack: () -> Unit) {
    AnimatedContent(mode, label = "tools") { page ->
        when (page) {
            "merge" -> MergeScreen(context, output, prefs, accent, onBack = onBack, onComplete = { refresh(); onStatus("Layered video saved · text/audio preserved") })
            "editor", "editor:0", "editor:2", "editor:3", "editor:4", "editor:5", "editor:6", "editor:7" -> EditorScreen(context, output, accent, enhancer = page == "editor:4", watermark = true, onBack = onBack, onComplete = { refresh(); onStatus("Edited video saved") }, initialSource = initialSource, initialUrl = initialUrl, shortcut = page.substringAfter(":", "0").toIntOrNull() ?: 0)


            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                item { ScreenTitle("Studio tools", "Real on-device processing · keep the original") }
                item { ToolCard("Background + text/voice", "Remove black, layer the changing text over nature, keep voice audio", Icons.Filled.Layers, accent) { setMode("merge") } }
                item { ToolCard("All-in-one video studio", "Trim · transform · enhance · region patch · export", Icons.Filled.Edit, Blue) { setMode("editor") } }


                item { Text("Exports are saved as new MP4 files. Long exports need free storage and battery.", color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
            }
        }
    }
}

@Composable
private fun MergeScreen(context: Context, output: File, prefs: android.content.SharedPreferences, accent: Color, onBack: () -> Unit, onComplete: () -> Unit) {
    val scope = rememberCoroutineScope()
    var bgMode by remember { mutableStateOf("Link") }
    var voiceMode by remember { mutableStateOf("Link") }
    var bgUrl by remember { mutableStateOf("") }
    var voiceUrl by remember { mutableStateOf("") }
    var bgFile by remember { mutableStateOf<File?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    var overlayColor by remember { mutableStateOf("Original") }
    var backgroundVolume by remember { mutableFloatStateOf(0.25f) }
    var voiceVolume by remember { mutableFloatStateOf(1f) }
    var muteBackground by remember { mutableStateOf(false) }
    var muteVoice by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var progressText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { try { bgFile = copyPickedVideo(context, uri, File(context.cacheDir, "merge-picker/background_${System.nanoTime()}.mp4")) } catch (e: Exception) { error = e.localizedMessage.orEmpty() } }
    }
    val voicePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { try { voiceFile = copyPickedVideo(context, uri, File(context.cacheDir, "merge-picker/text_voice_${System.nanoTime()}.mp4")) } catch (e: Exception) { error = e.localizedMessage.orEmpty() } }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back", tint = accent) }; Column { Text("Layered background", fontWeight = FontWeight.Bold, fontSize = 17.sp); Text("Choose each source independently", fontSize = 10.sp, color = Quiet) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { SourcePanel("1 · Background video", "This clip loops if it is shorter than your voice/text.", bgMode, { bgMode = it }, bgUrl, { bgUrl = it }, bgFile, accent, { bgPicker.launch("video/*") }) }
            item { SourcePanel("2 · Voice + text video", "Its sound is kept; its black pixels become transparent.", voiceMode, { voiceMode = it }, voiceUrl, { voiceUrl = it }, voiceFile, Violet, { voicePicker.launch("video/*") }) }
            item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Panel).padding(13.dp)) {
                Text("Text color", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Original keeps the video's orange/white text. Other colors recolor all text strokes.", color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Original", "White", "Gold", "Cyan", "Pink").forEach { c -> FilterChip(overlayColor == c, { overlayColor = c }, label = { Text(c, fontSize = 10.sp) }) } }
            } }
            item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Panel).padding(13.dp)) {
                Text("Audio mix", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Background music", Modifier.weight(1f), fontSize = 11.sp); Checkbox(muteBackground, { muteBackground = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Mute", fontSize = 10.sp) }
                SliderSetting("Background level", backgroundVolume, 0f..1.5f, { backgroundVolume = it }, accent, "${(backgroundVolume * 100).toInt()}%")
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Voice/text clip audio", Modifier.weight(1f), fontSize = 11.sp); Checkbox(muteVoice, { muteVoice = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Mute", fontSize = 10.sp) }
                SliderSetting("Voice level", voiceVolume, 0f..1.5f, { voiceVolume = it }, Violet, "${(voiceVolume * 100).toInt()}%")
                Text("Both source tracks are mixed when present. The voice/text track sets the final video length; background video loops if shorter.", color = Quiet, fontSize = 10.sp)
            } }
            if (error.isNotBlank()) item { Text(error, color = Color(0xFFB5234A), fontSize = 11.sp) }
            item {
                Button(onClick = {
                    error = ""
                    if (bgMode == "Link" && bgUrl.isBlank() || voiceMode == "Link" && voiceUrl.isBlank()) { error = "Add a link or choose a gallery video in both boxes."; return@Button }
                    if (bgMode == "Gallery" && bgFile == null || voiceMode == "Gallery" && voiceFile == null) { error = "Choose a gallery video in each box set to Gallery."; return@Button }
                    running = true; progress = 0f; progressText = "Preparing sources…"
                    scope.launch {
                        var result: File? = null
                        try {
                            val work = File(context.cacheDir, "merge-${System.currentTimeMillis()}").apply { mkdirs() }
                            val bg = if (bgMode == "Link") fetchVideo(bgUrl, File(work, "background"), "background") { p -> progressText = "Getting background · ${p.toInt()}%" } else requireNotNull(bgFile)
                            val voice = if (voiceMode == "Link") fetchVideo(voiceUrl, File(work, "voice"), "voice_text") { p -> progressText = "Getting voice/text · ${p.toInt()}%" } else requireNotNull(voiceFile)
                            result = File(output, "${nextMediaStem(output)}.mp4")
                            progressText = "Removing black and rendering overlay…"
                            withContext(Dispatchers.IO) { mergeBlackTextOverVideo(bg, voice, result!!, overlayColor, if (muteBackground) 0.0 else backgroundVolume.toDouble(), if (muteVoice) 0.0 else voiceVolume.toDouble()) { p -> scope.launch(Dispatchers.Main) { progress = p / 100f; progressText = "Rendering · ${p.toInt()}%" } } }
                            withContext(Dispatchers.IO) { publishMedia(context, requireNotNull(result), prefs) }; progress = 1f; progressText = "Saved · ${result.length().toHumanSize()}"; onComplete()
                        } catch (e: Exception) { result?.delete(); error = friendlyError(e.localizedMessage.orEmpty()); progressText = "Merge failed" }
                        finally { running = false }
                    }
                }, modifier = Modifier.fillMaxWidth().height(47.dp), enabled = !running, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White), shape = RoundedCornerShape(14.dp)) { if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Ink) else Icon(Icons.Filled.Layers, null); Spacer(Modifier.width(8.dp)); Text(if (running) "Processing…" else "Preview-ready export", fontWeight = FontWeight.Bold) }
            }
            if (running || progressText.isNotBlank()) item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel2).padding(12.dp)) { LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth(), color = accent); Text(progressText, color = Quiet, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) } }
        }
    }
}

@Composable
private fun SourcePanel(title: String, hint: String, mode: String, onMode: (String) -> Unit, url: String, onUrl: (String) -> Unit, file: File?, accent: Color, onPick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold); Icon(Icons.Filled.Movie, null, tint = accent) }
        Text(hint, color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { listOf("Link", "Gallery").forEach { choice -> FilterChip(mode == choice, { onMode(choice) }, label = { Text(choice) }, leadingIcon = { Icon(if (choice == "Link") Icons.Filled.Link else Icons.Filled.PhotoLibrary, null, modifier = Modifier.size(14.dp)) }) } }
        if (mode == "Link") OutlinedTextField(url, onUrl, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("https://…", fontSize = 11.sp) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), shape = RoundedCornerShape(12.dp))
        else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (file != null) LocalThumb(file, Modifier.size(46.dp, 60.dp).clip(RoundedCornerShape(9.dp))) else Box(Modifier.size(46.dp, 60.dp).clip(RoundedCornerShape(9.dp)).background(Panel2), contentAlignment = Alignment.Center) { Icon(Icons.Filled.VideoFile, null, tint = accent) }
                Text(file?.name ?: "No gallery video selected", Modifier.weight(1f).padding(horizontal = 8.dp), color = if (file == null) Quiet else Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                OutlinedButton(onClick = onPick) { Text("Choose", fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun EditorScreen(context: Context, output: File, accent: Color, enhancer: Boolean, watermark: Boolean, onBack: () -> Unit, onComplete: () -> Unit, initialSource: File? = null, initialUrl: String = "", shortcut: Int = 0) {
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<File?>(initialSource) }
    var start by remember { mutableStateOf("0") }
    var end by remember { mutableStateOf("") }
    var splitSecond by remember { mutableStateOf("") }
    var rotate by remember { mutableIntStateOf(0) }
    var hflip by remember { mutableStateOf(false) }
    var vflip by remember { mutableStateOf(false) }
    var mute by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(if (enhancer) 0.04f else 0f) }
    var brightnessKeyframesEnabled by remember { mutableStateOf(false) }
    var brightnessKeyframeEnd by remember { mutableFloatStateOf(0f) }
    var timeline by remember { mutableStateOf(TimelineSequence.default(60.0)) }
    var previewPosition by remember { mutableDoubleStateOf(0.0) }
    var previewPlaying by remember { mutableStateOf(false) }
    var requestedSeek by remember { mutableDoubleStateOf(0.0) }
    var contrast by remember { mutableFloatStateOf(if (enhancer) 1.08f else 1f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var sharpen by remember { mutableFloatStateOf(0f) }
    var resolution by remember { mutableIntStateOf(0) }
    var cropAspect by remember { mutableStateOf("Original") }
    var patchRegion by remember { mutableStateOf(shortcut == 5) }
    var speed by remember { mutableFloatStateOf(if (shortcut == 7) 1.25f else 1f) }
    var compression by remember { mutableFloatStateOf(if (shortcut == 6) 30f else 24f) }
    var audioFormat by remember { mutableStateOf("mp3") }
    var musicFile by remember { mutableStateOf<File?>(null) }
    var musicVolume by remember { mutableFloatStateOf(0.55f) }
    var musicStart by remember { mutableStateOf("0") }
    var musicEnd by remember { mutableStateOf("") }
    var pipFile by remember { mutableStateOf<File?>(null) }
    var pipXFrames by remember { mutableStateOf(emptyList<TimelineKeyframe>()) }
    var extraOverlays by remember { mutableStateOf(emptyList<VideoOverlayLayer>()) }
    var pipStart by remember { mutableStateOf("0") }
    var pipEnd by remember { mutableStateOf("") }
    var pipX by remember { mutableFloatStateOf(0.70f) }
    var pipY by remember { mutableFloatStateOf(0.07f) }
    var pipWidth by remember { mutableFloatStateOf(0.28f) }
    var overlayText by remember { mutableStateOf("") }
    var overlayColor by remember { mutableStateOf("white") }
    var overlayFont by remember { mutableStateOf("Sans") }
    var stabilize by remember { mutableStateOf(false) }
    var interpolateFrames by remember { mutableStateOf(false) }
    var videoFadeIn by remember { mutableFloatStateOf(0f) }
    var videoFadeOut by remember { mutableFloatStateOf(0f) }
    var overlaySize by remember { mutableFloatStateOf(36f) }
    var overlayPosition by remember { mutableStateOf("Bottom") }
    var overlayStart by remember { mutableStateOf("0") }
    var overlayEnd by remember { mutableStateOf("") }
    var denoise by remember { mutableStateOf(false) }
    var vignette by remember { mutableStateOf(false) }
    var filterPreset by remember { mutableStateOf("Original") }
    var effect by remember { mutableStateOf("None") }
    var exportFps by remember { mutableIntStateOf(30) }
    var audioVolume by remember { mutableFloatStateOf(1f) }
    var fadeIn by remember { mutableFloatStateOf(0f) }
    var temperature by remember { mutableFloatStateOf(0f) }
    var tint by remember { mutableFloatStateOf(0f) }
    var gamma by remember { mutableFloatStateOf(1f) }
    var previewResult by remember { mutableStateOf<File?>(null) }
    var showEditedPreview by remember { mutableStateOf(false) }
    var authorized by remember { mutableStateOf(false) }
    var aiModel by remember { mutableStateOf(InpaintModel.installed(context)) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var regionX by remember { mutableFloatStateOf(0.35f) }
    var regionY by remember { mutableFloatStateOf(0.35f) }
    var regionWidth by remember { mutableFloatStateOf(0.25f) }
    var regionHeight by remember { mutableFloatStateOf(0.14f) }
    var overlayWidth by remember { mutableFloatStateOf(1f) }
    var overlayHeight by remember { mutableFloatStateOf(1f) }
    var resizingRegion by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    // Release previews and locally copied Gallery/link sources on navigation.
    // Do not delete a user's original video from the Downloads library.
    val latestPreview by rememberUpdatedState(previewResult)
    val latestSource by rememberUpdatedState(source)
    val latestMusic by rememberUpdatedState(musicFile)
    val latestPip by rememberUpdatedState(pipFile)
    val latestExtraOverlays by rememberUpdatedState(extraOverlays)
    DisposableEffect(Unit) {
        onDispose {
            (listOfNotNull(latestPreview, latestSource, latestMusic, latestPip) + latestExtraOverlays.map { File(it.path) }).forEach { file ->
                runCatching {
                    val cacheRoot = context.cacheDir.canonicalFile
                    val candidate = file.canonicalFile
                    if (candidate.path.startsWith(cacheRoot.path + File.separator)) candidate.delete()
                }
            }
        }
    }
    var previewFrameWidth by remember { mutableIntStateOf(16) }
    var previewFrameHeight by remember { mutableIntStateOf(9) }
    LaunchedEffect(source?.absolutePath) {
        val selected = source ?: return@LaunchedEffect
        val frame = withContext(Dispatchers.IO) {
            runCatching {
                readMediaMetadata(selected) { retriever ->
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 16
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 9
                    val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rotation % 180 != 0) h to w else w to h
                }
            }.getOrDefault(16 to 9)
        }
        previewFrameWidth = frame.first.coerceAtLeast(1)
        previewFrameHeight = frame.second.coerceAtLeast(1)
    }

    // Remember concrete edit configurations rather than UI events, so undo/redo also
    // restores linked settings such as crop and the selected patch rectangle.
    var undoHistory by remember { mutableStateOf(listOf<EditSettings>()) }
    var redoHistory by remember { mutableStateOf(listOf<EditSettings>()) }
    var lastEdit by remember { mutableStateOf<EditSettings?>(null) }
    var restoringEdit by remember { mutableStateOf(false) }
    fun captureEdit(): EditSettings = EditSettings(
        start.toDoubleOrNull() ?: 0.0, end.toDoubleOrNull(), rotate, hflip, vflip, mute,
        brightness.toDouble(), contrast.toDouble(), saturation.toDouble(), sharpen.toDouble(),
        cropAspect, watermark && patchRegion,
        regionX.toDouble() * (1.0 - regionWidth), regionY.toDouble() * (1.0 - regionHeight),
        regionWidth.toDouble(), regionHeight.toDouble(), resolution, speed.toDouble(),
        compression.toInt(), overlayText, overlayColor, overlaySize.toInt(), overlayPosition,
        overlayStart.toDoubleOrNull() ?: 0.0, overlayEnd.toDoubleOrNull(), denoise, vignette,
        exportFps, audioVolume.toDouble(), fadeIn.toDouble(),
        temperature.toDouble(), tint.toDouble(), gamma.toDouble(), effect, overlayFont,
        stabilize, interpolateFrames, videoFadeIn.toDouble(), videoFadeOut.toDouble(),
        if (brightnessKeyframesEnabled) brightnessKeyframeEnd.toDouble() else null,
        timeline.clips.firstOrNull { it.id == "color-effects" }?.keyframes.orEmpty(),
        musicFile?.absolutePath, musicVolume.toDouble(), musicStart.toDoubleOrNull() ?: 0.0,
        timeline.clips.firstOrNull { it.id == "source-audio" }?.keyframes.orEmpty(),
        pipFile?.absolutePath, pipX.toDouble(), pipY.toDouble(), pipWidth.toDouble(),
        pipStart.toDoubleOrNull() ?: 0.0, pipEnd.toDoubleOrNull(), extraOverlays,
        musicEnd.toDoubleOrNull(), pipXFrames
    )
    fun restoreEdit(value: EditSettings) {
        start = value.startSeconds.toString()
        end = value.endSeconds?.toString().orEmpty()
        rotate = value.rotation; hflip = value.flipHorizontal; vflip = value.flipVertical; mute = value.mute
        brightness = value.brightness.toFloat(); contrast = value.contrast.toFloat()
        saturation = value.saturation.toFloat(); sharpen = value.sharpen.toFloat()
        cropAspect = value.cropAspect; patchRegion = value.patchRegion
        regionWidth = value.regionWidth.toFloat(); regionHeight = value.regionHeight.toFloat()
        regionX = (value.regionX / (1.0 - value.regionWidth)).toFloat().coerceIn(0f, 1f)
        regionY = (value.regionY / (1.0 - value.regionHeight)).toFloat().coerceIn(0f, 1f)
        resolution = value.outputHeight; speed = value.speed.toFloat(); compression = value.crf.toFloat()
        overlayText = value.overlayText; overlayColor = value.overlayColor; overlayFont = value.overlayFont
        overlaySize = value.overlaySize.toFloat(); overlayPosition = value.overlayPosition
        overlayStart = value.overlayStart.toString(); overlayEnd = value.overlayEnd?.toString().orEmpty()
        denoise = value.denoise; vignette = value.vignette
        exportFps = value.outputFps; audioVolume = value.audioVolume.toFloat(); fadeIn = value.fadeInSeconds.toFloat()
        temperature = value.temperature.toFloat(); tint = value.tint.toFloat(); gamma = value.gamma.toFloat(); effect = value.effect
        stabilize = value.stabilize; interpolateFrames = value.interpolateFrames
        videoFadeIn = value.videoFadeInSeconds.toFloat(); videoFadeOut = value.videoFadeOutSeconds.toFloat()
        brightnessKeyframesEnabled = value.endBrightnessKeyframe != null
        brightnessKeyframeEnd = value.endBrightnessKeyframe?.toFloat() ?: 0f
        musicFile = value.musicPath?.let(::File)
        musicVolume = value.musicVolume.toFloat()
        musicStart = value.musicStartSeconds.toString()
        musicEnd = value.musicEndSeconds?.toString().orEmpty()
        pipFile = value.pictureInPicturePath?.let(::File)
        pipX = value.pictureInPictureX.toFloat()
        pipY = value.pictureInPictureY.toFloat()
        pipWidth = value.pictureInPictureWidth.toFloat()
        pipStart = value.pictureInPictureStartSeconds.toString()
        pipEnd = value.pictureInPictureEndSeconds?.toString().orEmpty()
        extraOverlays = value.extraVideoOverlays
        pipXFrames = value.pictureInPictureXFrames
        timeline.clips.firstOrNull { it.id == "source-audio" }?.let { clip ->
            timeline = timeline.update(clip.copy(keyframes = value.volumeFrames))
        }
        timeline.clips.firstOrNull { it.id == "color-effects" }?.let { clip ->
            timeline = timeline.update(clip.copy(keyframes = value.brightnessFrames))
        }
    }
    val currentEdit = captureEdit()
    LaunchedEffect(currentEdit) {
        if (!restoringEdit) {
            lastEdit?.let { previous -> undoHistory = (undoHistory + previous).takeLast(30); redoHistory = emptyList() }
        }
        lastEdit = currentEdit
        restoringEdit = false
    }

    LaunchedEffect(source?.absolutePath) {
        val selected = source ?: return@LaunchedEffect
        val duration = withContext(Dispatchers.IO) {
            runCatching {
                readMediaMetadata(selected) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull()?.div(1000.0) }
            }.getOrNull()
        }?.takeIf { it.isFinite() && it > 0.1 } ?: 60.0
        timeline = TimelineSequence.default(duration)
    }
    LaunchedEffect(extraOverlays, timeline.durationSeconds) {
        val old = timeline.clips.filter { it.id.startsWith("pip-extra-") }
        old.forEach { timeline = timeline.remove(it.id) }
        extraOverlays.forEach { layer ->
            val begin = layer.startSeconds.coerceIn(0.0,
                (timeline.durationSeconds - 0.1).coerceAtLeast(0.0))
            val finish = (layer.endSeconds ?: timeline.durationSeconds)
                .coerceIn(begin + 0.1, timeline.durationSeconds)
            timeline = timeline.add(TimelineClip(layer.id, TrackType.VIDEO,
                layer.path, begin, finish - begin, layer.xFrames))
        }
    }
    LaunchedEffect(pipFile?.absolutePath, pipStart, pipEnd, pipXFrames, timeline.durationSeconds) {
        timeline = timeline.remove("pip-video")
        pipFile?.let { file ->
            val begin = (pipStart.toDoubleOrNull() ?: 0.0)
                .coerceIn(0.0, (timeline.durationSeconds - 0.1).coerceAtLeast(0.0))
            val finish = (pipEnd.toDoubleOrNull() ?: timeline.durationSeconds)
                .coerceIn(begin + 0.1, timeline.durationSeconds)
            timeline = timeline.add(TimelineClip("pip-video", TrackType.VIDEO,
                file.absolutePath, begin, finish - begin, pipXFrames))
        }
    }
    LaunchedEffect(musicFile?.absolutePath, musicStart, musicEnd, timeline.durationSeconds) {
        timeline = timeline.remove("background-music")
        musicFile?.let { file ->
            val startAt = (musicStart.toDoubleOrNull() ?: 0.0)
                .coerceIn(0.0, (timeline.durationSeconds - 0.1).coerceAtLeast(0.0))
            val endAt = (musicEnd.toDoubleOrNull() ?: timeline.durationSeconds)
                .coerceIn(startAt + 0.1, timeline.durationSeconds)
            timeline = timeline.add(TimelineClip("background-music", TrackType.AUDIO,
                file.absolutePath, startAt, endAt - startAt))
        }
    }
    LaunchedEffect(overlayText, overlayStart, overlayEnd, timeline.durationSeconds) {
        timeline = if (overlayText.isBlank()) timeline.remove("text-overlay") else {
            val startAt = (overlayStart.toDoubleOrNull() ?: 0.0).coerceIn(0.0, (timeline.durationSeconds - 0.1).coerceAtLeast(0.0))
            val until = (overlayEnd.toDoubleOrNull() ?: timeline.durationSeconds).coerceIn(startAt + 0.1, timeline.durationSeconds)
            val clip = TimelineClip("text-overlay", TrackType.TEXT, "text", startAt, until - startAt)
            timeline.remove("text-overlay").add(clip)
        }
    }

    val aiModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true; error = ""; message = "Validating neural AI model…"; progress = 0f
            try {
                aiModel = InpaintModel.importFile(context, uri)
                message = "LaMa AI model verified and installed."
                progress = 1f
            } catch (e: Exception) {
                error = friendlyError(e.localizedMessage.orEmpty())
                message = "AI model import failed"
            } finally {
                busy = false
            }
        }
    }
    val extraOverlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && extraOverlays.size < 3) scope.launch {
            try {
                val copied = withContext(Dispatchers.IO) {
                    copyPickedVideo(context, uri, File(context.cacheDir, "video-track-${System.nanoTime()}.mp4"))
                }
                val layer = VideoOverlayLayer(
                    "pip-extra-${System.nanoTime()}",
                    copied.absolutePath,
                    x = 0.05 + 0.20 * extraOverlays.size,
                    y = 0.05 + 0.15 * extraOverlays.size
                )
                extraOverlays = extraOverlays + layer
                error = ""
            } catch (e: Exception) {
                error = friendlyError(e.localizedMessage.orEmpty())
            }
        }
    }
    val pipPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val picked = withContext(Dispatchers.IO) {
                    copyPickedVideo(context, uri, File(context.cacheDir,
                        "picture-in-picture-${System.nanoTime()}.mp4"))
                }
                pipFile?.takeIf { it.absolutePath.startsWith(context.cacheDir.absolutePath) }?.delete()
                pipFile = picked
                error = ""
            } catch (e: Exception) {
                error = friendlyError(e.localizedMessage.orEmpty())
            }
        }
    }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val mime = context.contentResolver.getType(uri).orEmpty()
                val extension = when (mime) {
                    "audio/mpeg" -> "mp3"
                    "audio/mp4", "audio/x-m4a" -> "m4a"
                    "audio/wav", "audio/x-wav" -> "wav"
                    "audio/aac" -> "aac"
                    "audio/ogg" -> "ogg"
                    else -> "audio"
                }
                val saved = withContext(Dispatchers.IO) {
                    copyPickedVideo(context, uri, File(context.cacheDir,
                        "music-${System.nanoTime()}.$extension"))
                }
                musicFile?.takeIf { it.absolutePath.startsWith(context.cacheDir.absolutePath) }?.delete()
                musicFile = saved
                error = ""
            } catch (e: Exception) {
                error = friendlyError(e.localizedMessage.orEmpty())
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) scope.launch { try { source = copyPickedVideo(context, uri, File(context.cacheDir, "edit-source-${System.nanoTime()}.mp4")); error = "" } catch (e: Exception) { error = e.localizedMessage.orEmpty() } } }

    LaunchedEffect(initialUrl) { if (initialUrl.isNotBlank() && source == null) { busy = true; message = "Preparing linked video…"; try { source = fetchVideo(initialUrl, File(context.cacheDir, "linked-${System.nanoTime()}"), "source", if (context.getSharedPreferences("streamnest", Context.MODE_PRIVATE).getBoolean("fast-download", false)) 4 else 2) { pct -> scope.launch(Dispatchers.Main) { progress = pct / 100f } }; message = "Video ready" } catch (e: Exception) { error = friendlyError(e.localizedMessage.orEmpty()); message = "Could not prepare video" } finally { busy = false } } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back", tint = accent) }; Column { Text("Video studio", fontWeight = FontWeight.Bold, fontSize = 16.sp); Text("Local video tools", color = Quiet, fontSize = 10.sp) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { if (source != null) LocalThumb(source!!, Modifier.size(66.dp, 88.dp).clip(RoundedCornerShape(10.dp))) else Box(Modifier.size(66.dp, 88.dp).clip(RoundedCornerShape(10.dp)).background(Panel2), contentAlignment = Alignment.Center) { Icon(Icons.Filled.VideoFile, null, tint = accent) }; Column(Modifier.weight(1f).padding(horizontal = 9.dp)) { Text(source?.name ?: "Choose a video from Gallery", fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold); Text("Source remains untouched; export creates a new MP4.", color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)) }; OutlinedButton(onClick = { picker.launch("video/*") }) { Text("Choose", fontSize = 10.sp) } } } }
            if (source != null) item {
                MultiTrackTimeline(
                    timeline = timeline,
                    brightness = brightness,
                    audioVolume = audioVolume,
                    onTimelineChange = { updated ->
                        requestedSeek = updated.playheadSeconds
                        timeline = updated
                        updated.clips.firstOrNull { it.id == "pip-video" }?.let { clip ->
                            if (pipXFrames != clip.keyframes) pipXFrames = clip.keyframes
                        }
                        val videoLayers = extraOverlays.map { layer ->
                            val frames = updated.clips.firstOrNull { it.id == layer.id }?.keyframes
                            if (frames != null && frames != layer.xFrames)
                                layer.copy(xFrames = frames) else layer
                        }
                        if (videoLayers != extraOverlays) extraOverlays = videoLayers
                    },
                    overlayXForTrack = { id ->
                        if (id == "pip-video") pipX.toDouble()
                        else extraOverlays.firstOrNull { it.id == id }?.x ?: 0.7
                    },
                    onTrackEdit = { trackId, clip ->
                        when (trackId) {
                            "pip-video" -> {
                                if (clip == null) pipFile = null else {
                                    pipStart = clip.inSeconds.toString()
                                    pipEnd = clip.endSeconds.toString()
                                }
                            }
                            "text-overlay" -> {
                                if (clip == null) overlayText = "" else {
                                    overlayStart = clip.inSeconds.toString()
                                    overlayEnd = clip.endSeconds.toString()
                                }
                            }
                            "background-music" -> {
                                if (clip == null) musicFile = null else {
                                    musicStart = clip.inSeconds.toString()
                                    musicEnd = clip.endSeconds.toString()
                                }
                            }
                            else -> {
                                if (trackId.startsWith("pip-extra-")) {
                                    extraOverlays = if (clip == null)
                                        extraOverlays.filterNot { it.id == trackId }
                                    else extraOverlays.map { layer ->
                                        if (layer.id == trackId) layer.copy(
                                            startSeconds = clip.inSeconds, endSeconds = clip.endSeconds
                                        ) else layer
                                    }
                                }
                            }
                        }
                    }
                )
            }
            if (previewResult?.exists() == true) item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!showEditedPreview, { showEditedPreview = false }, label = { Text("Original") })
                    FilterChip(showEditedPreview, { showEditedPreview = true }, label = { Text("Edited preview") })
                    Text("5-second preview", Modifier.align(Alignment.CenterVertically), fontSize = 10.sp, color = Quiet)
                }
                Text("Preview shows settings used when it was rendered. Render again after making changes.", fontSize = 10.sp, color = Quiet)
            }
            if (source != null) item {
                BoxWithConstraints(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(16.dp))) {
                    if (showEditedPreview && previewResult?.exists() == true) {
                        LocalVideoPreview(previewResult!!)
                    } else {
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            val liveBrightness = timeline.clips.firstOrNull { it.id == "color-effects" }
                                ?.valueAt(previewPosition, brightness.toDouble())?.toFloat() ?: brightness
                            val liveVolume = timeline.clips.firstOrNull { it.id == "source-audio" }
                                ?.valueAt(previewPosition, audioVolume.toDouble())?.toFloat() ?: audioVolume
                            LiveColorVideoPreview(
                                source!!, liveBrightness, contrast, saturation, temperature, tint, effect,
                                seekSeconds = requestedSeek,
                                onPosition = { position, playing ->
                                    previewPosition = position
                                    previewPlaying = playing
                                    if (playing && kotlin.math.abs(timeline.playheadSeconds - position) > 0.12)
                                        timeline = timeline.seek(position)
                                },
                                volume = if (mute) 0f else liveVolume,
                                rotation = rotate, flipHorizontal = hflip,
                                flipVertical = vflip, cropAspect = cropAspect,
                                playbackSpeed = speed
                            )
                        } else {
                            LocalVideoPreview(source!!)
                        }
                    }
                    if (!showEditedPreview && android.os.Build.VERSION.SDK_INT >= 29) {
                        pipFile?.let { overlay ->
                            val width = maxWidth * pipWidth
                            val animatedX = timeline.clips.firstOrNull { it.id == "pip-video" }
                                ?.valueAt(previewPosition, pipX.toDouble())?.toFloat() ?: pipX
                            val left = (maxWidth - width) * animatedX.coerceIn(0f, .9f)
                            val displayHeight = 190.dp * pipWidth
                            val top = (190.dp - displayHeight) * pipY
                            LivePipVideoPreview(
                                overlay, previewPosition, previewPlaying,
                                pipStart.toDoubleOrNull() ?: 0.0,
                                pipEnd.toDoubleOrNull(),
                                modifier = Modifier.offset(x = left, y = top)
                                    .width(width).height(displayHeight)
                                    .clip(RoundedCornerShape(6.dp))
                            )
                        }
                        extraOverlays.forEach { layer ->
                            val width = maxWidth * layer.width.toFloat().coerceIn(.10f, .75f)
                            val animatedX = timeline.clips.firstOrNull { it.id == layer.id }
                                ?.valueAt(previewPosition, layer.x)?.toFloat() ?: layer.x.toFloat()
                            val left = (maxWidth - width) * animatedX.coerceIn(0f, .9f)
                            val height = 190.dp * layer.width.toFloat().coerceIn(.10f, .75f)
                            val top = (190.dp - height) * layer.y.toFloat().coerceIn(0f, .9f)
                            LivePipVideoPreview(
                                File(layer.path), previewPosition, previewPlaying,
                                layer.startSeconds, layer.endSeconds,
                                modifier = Modifier.offset(x = left, y = top).width(width)
                                    .height(height).clip(RoundedCornerShape(6.dp))
                            )
                        }
                        musicFile?.let { audio ->
                            LiveMusicPreview(
                                audio, previewPosition, previewPlaying,
                                musicStart.toDoubleOrNull() ?: 0.0,
                                musicVolume, musicEnd.toDoubleOrNull()
                            )
                        }
                    }
                    if (!showEditedPreview && (videoFadeIn > 0f || videoFadeOut > 0f)) {
                        val outputTime = previewPosition / speed.toDouble().coerceAtLeast(0.25)
                        val outputLength = timeline.durationSeconds / speed.toDouble().coerceAtLeast(0.25)
                        val fadeInAlpha = if (videoFadeIn > 0f)
                            (1.0 - outputTime / videoFadeIn).coerceIn(0.0, 1.0)
                        else 0.0
                        val fadeOutAlpha = if (videoFadeOut > 0f)
                            ((outputTime - (outputLength - videoFadeOut)) / videoFadeOut)
                                .coerceIn(0.0, 1.0)
                        else 0.0
                        val shade = maxOf(fadeInAlpha, fadeOutAlpha).toFloat()
                        if (shade > 0f) Canvas(Modifier.fillMaxSize()) {
                            drawRect(Color.Black.copy(alpha = shade))
                        }
                    }
                    if (!showEditedPreview && (vignette || effect == "Film Grain")) {
                        val grainSeed = (previewPosition * 8.0).toLong()
                        Canvas(Modifier.fillMaxSize()) {
                            if (vignette) {
                                drawRect(
                                    brush = Brush.radialGradient(
                                        listOf(Color.Transparent, Color.Transparent,
                                            Color.Black.copy(alpha = 0.48f)),
                                        center = center, radius = size.maxDimension * 0.70f
                                    )
                                )
                            }
                            if (effect == "Film Grain") {
                                val random = java.util.Random(grainSeed)
                                repeat(280) {
                                    val x = random.nextFloat() * size.width
                                    val y = random.nextFloat() * size.height
                                    drawCircle(
                                        if (random.nextBoolean()) Color.White.copy(alpha = .18f)
                                        else Color.Black.copy(alpha = .16f),
                                        radius = (0.25f + random.nextFloat() * 1.4f).dp.toPx(),
                                        center = Offset(x, y)
                                    )
                                }
                            }
                        }
                    }
                    if (watermark && patchRegion && !showEditedPreview) Canvas(
                        modifier = Modifier.fillMaxSize()
                            .onSizeChanged { overlayWidth = it.width.toFloat().coerceAtLeast(1f); overlayHeight = it.height.toFloat().coerceAtLeast(1f) }
                            .pointerInput(patchRegion) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val viewport = EditorValidation.videoViewport(overlayWidth, overlayHeight, previewFrameWidth, previewFrameHeight)
                                        val right = viewport.left + (regionX * (1f - regionWidth) + regionWidth) * viewport.width
                                        val bottom = viewport.top + (regionY * (1f - regionHeight) + regionHeight) * viewport.height
                                        resizingRegion = kotlin.math.abs(start.x - right) < 56f && kotlin.math.abs(start.y - bottom) < 56f
                                    },
                                    onDrag = { change, delta ->
                                        change.consume()
                                        val viewport = EditorValidation.videoViewport(overlayWidth, overlayHeight, previewFrameWidth, previewFrameHeight)
                                        if (resizingRegion) {
                                            regionWidth = (regionWidth + delta.x / viewport.width.coerceAtLeast(1f)).coerceIn(0.05f, 0.45f)
                                            regionHeight = (regionHeight + delta.y / viewport.height.coerceAtLeast(1f)).coerceIn(0.05f, 0.45f)
                                        } else {
                                            regionX = (regionX + delta.x / viewport.width.coerceAtLeast(1f) / (1f - regionWidth)).coerceIn(0f, 1f)
                                            regionY = (regionY + delta.y / viewport.height.coerceAtLeast(1f) / (1f - regionHeight)).coerceIn(0f, 1f)
                                        }
                                    }
                                )
                            }
                    ) {
                        if (patchRegion) {
                            val viewport = EditorValidation.videoViewport(size.width, size.height, previewFrameWidth, previewFrameHeight)
                            val x = viewport.left + regionX * (1f - regionWidth) * viewport.width
                            val y = viewport.top + regionY * (1f - regionHeight) * viewport.height
                            val w = regionWidth * viewport.width
                            val h = regionHeight * viewport.height
                            drawRect(Color(0x99000000), topLeft = Offset(x, y), size = androidx.compose.ui.geometry.Size(w, h))
                            drawRect(Color(0xFFFFD42A), topLeft = Offset(x, y), size = androidx.compose.ui.geometry.Size(w, h), style = Stroke(width = 4.dp.toPx()))
                            drawCircle(Color(0xFFFFD42A), radius = 11.dp.toPx(), center = Offset(x + w, y + h))
                        }
                    }
                    if (overlayText.isNotBlank() && !showEditedPreview &&
                        previewPosition >= (overlayStart.toDoubleOrNull() ?: 0.0) &&
                        (overlayEnd.toDoubleOrNull() == null ||
                            previewPosition <= (overlayEnd.toDoubleOrNull() ?: Double.MAX_VALUE))) {
                        val textAlignment = when (overlayPosition) {
                            "Top" -> Alignment.TopCenter
                            "Left" -> Alignment.CenterStart
                            "Right" -> Alignment.CenterEnd
                            "Center" -> Alignment.Center
                            else -> Alignment.BottomCenter
                        }
                        val textColor = when (overlayColor) {
                            "black" -> Color.Black
                            "yellow" -> Color.Yellow
                            "cyan" -> Color.Cyan
                            "red" -> Color.Red
                            else -> Color.White
                        }
                        Text(overlayText, Modifier.align(textAlignment).padding(9.dp)
                            .background(Color.Black.copy(alpha = .28f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                            color = textColor, fontWeight = FontWeight.Bold,
                            fontFamily = when (overlayFont) { "Serif" -> androidx.compose.ui.text.font.FontFamily.Serif; "Mono" -> androidx.compose.ui.text.font.FontFamily.Monospace; else -> androidx.compose.ui.text.font.FontFamily.SansSerif },
                            fontSize = overlaySize.coerceIn(16f, 96f).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val previous = undoHistory.lastOrNull()
                            if (previous != null) {
                                lastEdit?.let { redoHistory = (redoHistory + it).takeLast(30) }
                                undoHistory = undoHistory.dropLast(1)
                                restoringEdit = true
                                restoreEdit(previous)
                            }
                        },
                        enabled = undoHistory.isNotEmpty() && !busy, modifier = Modifier.weight(1f)
                    ) { Icon(Icons.Filled.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text("Undo") }
                    OutlinedButton(
                        onClick = {
                            val next = redoHistory.lastOrNull()
                            if (next != null) {
                                lastEdit?.let { undoHistory = (undoHistory + it).takeLast(30) }
                                redoHistory = redoHistory.dropLast(1)
                                restoringEdit = true
                                restoreEdit(next)
                            }
                        },
                        enabled = redoHistory.isNotEmpty() && !busy, modifier = Modifier.weight(1f)
                    ) { Icon(Icons.Filled.Redo, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text("Redo") }
                }
            }
            item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(start, { start = it }, Modifier.weight(1f).height(60.dp), label = { Text("Start (sec)", fontSize = 11.sp) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true); OutlinedTextField(end, { end = it }, Modifier.weight(1f).height(60.dp), label = { Text("End (sec)", fontSize = 11.sp) }, placeholder = { Text("Full video", fontSize = 11.sp) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true) } }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        splitSecond, { splitSecond = it }, modifier = Modifier.weight(1f),
                        label = { Text("Split at (seconds)", fontSize = 10.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true
                    )
                    OutlinedButton(
                        enabled = source != null && !busy,
                        onClick = {
                            val input = source
                            val second = splitSecond.toDoubleOrNull()
                            if (input == null || second == null || second <= 0.0) {
                                error = "Enter a valid split time greater than zero."
                            } else if (watermark && patchRegion && !authorized) {
                                error = "Confirm you may edit the selected video."
                            } else {
                                busy = true; error = ""; message = "Preparing two split clips…"; progress = 0f
                                scope.launch {
                                    val first = File(output, "${nextMediaStem(output)}-part1.mp4")
                                    val secondFile = File(output, "${nextMediaStem(output)}-part2.mp4")
                                    try {
                                        val duration = withContext(Dispatchers.IO) {
                                            readMediaMetadata(input) {
                                                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull()?.div(1000.0)
                                            }
                                        } ?: throw IllegalStateException("Unable to read source duration.")
                                        EditorValidation.validateSplit(second, duration)
                                        val base = captureEdit()
                                        withContext(Dispatchers.IO) {
                                            editVideo(input, first, base.copy(startSeconds = 0.0, endSeconds = second)) { pct ->
                                                scope.launch(Dispatchers.Main) { progress = pct / 200f }
                                            }
                                            editVideo(input, secondFile, base.copy(startSeconds = second, endSeconds = duration)) { pct ->
                                                scope.launch(Dispatchers.Main) { progress = 0.5f + pct / 200f }
                                            }
                                            val shared = context.getSharedPreferences("streamnest", Context.MODE_PRIVATE)
                                            publishMedia(context, first, shared)
                                            publishMedia(context, secondFile, shared)
                                        }
                                        progress = 1f; message = "Two clips saved"; onComplete()
                                    } catch (e: Exception) {
                                        first.delete(); secondFile.delete()
                                        error = friendlyError(e.localizedMessage.orEmpty()); message = "Split failed"
                                    } finally { busy = false }
                                }
                            }
                        }
                    ) { Icon(Icons.Filled.ContentCut, null); Spacer(Modifier.width(5.dp)); Text("Split into 2") }
                }
            }
            item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                Text("Transform", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(0, 90, 180, 270).forEach { degrees -> FilterChip(rotate == degrees, { rotate = degrees }, label = { Text(if (degrees == 0) "Original" else "${degrees}°", fontSize = 10.sp) }) } }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(hflip, { hflip = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Flip H", fontSize = 11.sp); Checkbox(vflip, { vflip = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Flip V", fontSize = 11.sp); Spacer(Modifier.weight(1f)); Checkbox(mute, { mute = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("Mute", fontSize = 11.sp) }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {  listOf(0, 1080, 720, 480).forEach { h -> FilterChip(resolution == h, { resolution = h }, label = { Text(if (h == 0) "Source" else "${h}p", fontSize = 9.sp) }) } }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {  listOf("Original", "9:16", "16:9", "1:1", "4:5").forEach { ratio -> FilterChip(cropAspect == ratio, { cropAspect = ratio }, label = { Text(ratio, fontSize = 9.sp) }) } }
            } }
            item { SliderSetting("Playback speed", speed, 0.5f..2f, { speed = it }, accent, "%.2fx".format(speed)); SliderSetting("Compression (higher = smaller)", compression, 18f..35f, { compression = it }, accent, compression.toInt().toString()) }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Export settings", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(24, 30, 60).forEach { fps ->
                            FilterChip(exportFps == fps, { exportFps = fps }, label = { Text("${fps} FPS", fontSize = 10.sp) })
                        }
                    }
                    SliderSetting("Audio volume", audioVolume, 0f..2f, { audioVolume = it }, accent, "${(audioVolume*100).toInt()}%")
                    SliderSetting("Audio fade-in", fadeIn, 0f..5f, { fadeIn = it }, accent, "%.1fs".format(fadeIn))
                    Text("MP4 · H.264 AVC · AAC-LC · YUV420P · fast start for editor compatibility", fontSize = 10.sp, color = Quiet)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Color looks", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Original", "Cinematic", "Warm", "Vintage").forEach { choice ->
                            FilterChip(filterPreset == choice, {
                                filterPreset = choice
                                when (choice) {
                                    "Cinematic" -> { brightness = -0.03f; contrast = 1.17f; saturation = 0.82f; sharpen = 0.25f }
                                    "Warm" -> { brightness = 0.04f; contrast = 1.06f; saturation = 1.20f; sharpen = 0.12f }
                                    "Vintage" -> { brightness = 0.04f; contrast = 0.94f; saturation = 0.65f; sharpen = 0f }
                                    else -> { brightness = 0f; contrast = 1f; saturation = 1f; sharpen = 0f }
                                }
                            }, label = { Text(choice, fontSize = 9.sp) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(denoise, { denoise = it }); Text("Noise reduction", fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Checkbox(vignette, { vignette = it }); Text("Vignette", fontSize = 11.sp)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Video effects", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("None", "Monochrome", "Soft Glow", "Film Grain").forEach { choice ->
                            FilterChip(effect == choice, { effect = choice }, label = { Text(choice, fontSize = 10.sp) })
                        }
                    }
                    Text("For accurate effect playback, tap Render 5-second preview.", color = Quiet, fontSize = 10.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Motion correction", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Stabilize handheld shake", Modifier.weight(1f), fontSize = 11.sp)
                        Switch(stabilize, { stabilize = it })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Optical-flow 60 FPS", fontSize = 11.sp)
                            Text("Slower export. May produce artifacts.", fontSize = 10.sp, color = Quiet)
                        }
                        Switch(interpolateFrames, { interpolateFrames = it; if (it) exportFps = 60 })
                    }
                    Text("Video timeline keyframes", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    SliderSetting("Fade in", videoFadeIn, 0f..5f, { videoFadeIn = it }, accent, "%.1fs".format(videoFadeIn))
                    SliderSetting("Fade out", videoFadeOut, 0f..5f, { videoFadeOut = it }, accent, "%.1fs".format(videoFadeOut))
                    Text("Fade keyframes apply to the rendered output. Full multi-track keyframe editing is not available yet.", fontSize = 10.sp, color = Quiet)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Brightness keyframes", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Switch(brightnessKeyframesEnabled, { brightnessKeyframesEnabled = it })
                    }
                    Text("Two-point timeline · smooth change from clip start to clip end. Render preview to verify.", fontSize = 10.sp, color = Quiet)
                    if (brightnessKeyframesEnabled) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("◉ START  ${"%.2f".format(brightness)}", fontSize = 10.sp, color = accent)
                            Text("END  ${"%.2f".format(brightnessKeyframeEnd)} ◉", fontSize = 10.sp, color = accent)
                        }
                        SliderSetting("End brightness", brightnessKeyframeEnd, -0.3f..0.3f, { brightnessKeyframeEnd = it }, accent, "%.2f".format(brightnessKeyframeEnd))
                        Text("This is a two-point brightness animation, not a multi-track keyframe editor.", color = Quiet, fontSize = 9.sp)
                    }
                }
            }
            item { SliderSetting("Brightness", brightness, -0.3f..0.3f, { brightness = it }, accent, "%.2f".format(brightness)); SliderSetting("Contrast", contrast, 0.6f..1.5f, { contrast = it }, accent, "%.2f".format(contrast)); SliderSetting("Saturation", saturation, 0f..1.8f, { saturation = it }, accent, "%.2f".format(saturation)); SliderSetting("Sharpen", sharpen, 0f..1f, { sharpen = it }, accent, "%.2f".format(sharpen)) }
            item { SliderSetting("Temperature (cool / warm)", temperature, -0.5f..0.5f, { temperature = it }, accent, "%.2f".format(temperature)); SliderSetting("Tint (magenta / green)", tint, -0.5f..0.5f, { tint = it }, accent, "%.2f".format(tint)); SliderSetting("Gamma", gamma, 0.5f..1.8f, { gamma = it }, accent, "%.2f".format(gamma)) }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Add text overlay", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    OutlinedTextField(overlayText, { overlayText = it.take(140) }, Modifier.fillMaxWidth(), label = { Text("Text on video") }, maxLines = 2)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("white", "black", "yellow", "cyan", "red").forEach { color ->
                            FilterChip(overlayColor == color, { overlayColor = color }, label = { Text(color.take(1).uppercase() + color.drop(1), fontSize = 9.sp) })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Top", "Center", "Bottom", "Left", "Right").forEach { position ->
                            FilterChip(overlayPosition == position, { overlayPosition = position }, label = { Text(position, fontSize = 9.sp) })
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Sans", "Bold", "Serif", "Mono").forEach { family ->
                            FilterChip(overlayFont == family, { overlayFont = family }, label = { Text(family, fontSize = 10.sp) })
                        }
                    }
                    SliderSetting("Text size", overlaySize, 16f..96f, { overlaySize = it }, accent, overlaySize.toInt().toString())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(overlayStart, { overlayStart = it }, Modifier.weight(1f), label = { Text("Text starts (sec)", fontSize = 10.sp) }, singleLine = true)
                        OutlinedTextField(overlayEnd, { overlayEnd = it }, Modifier.weight(1f), label = { Text("Text ends (sec)", fontSize = 10.sp) }, placeholder = { Text("End of clip") }, singleLine = true)
                    }
                    Text("Burned-in text appears in the exported video. Overlay preview is not yet rendered live.", fontSize = 10.sp, color = Quiet)
                }
            }
            if (watermark) item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Patch selected rectangle", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 12.sp); Checkbox(patchRegion, { patchRegion = it }, colors = CheckboxDefaults.colors(checkedColor = accent)) }
                Text("Drag the yellow rectangle on the preview to move it. Drag its bottom-right handle to resize. The patch blends surrounding pixels; it is not AI removal.", color = Quiet, fontSize = 10.sp)
                SliderSetting("Position X", regionX, 0f..1f, { regionX = it }, accent, "${(regionX * 100).toInt()}%")
                SliderSetting("Position Y", regionY, 0f..1f, { regionY = it }, accent, "${(regionY * 100).toInt()}%")
                SliderSetting("Width", regionWidth, 0.05f..0.45f, { regionWidth = it }, accent, "${(regionWidth * 100).toInt()}%")
                SliderSetting("Height", regionHeight, 0.05f..0.45f, { regionHeight = it }, accent, "${(regionHeight * 100).toInt()}%")
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(authorized, { authorized = it }, colors = CheckboxDefaults.colors(checkedColor = accent)); Text("I own or have permission to edit this video", fontSize = 10.sp) }
            } }
            if (watermark) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Panel).padding(12.dp)) {
                    Text("AI Object Removal · Offline LaMa", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Neural inpainting runs on your phone without uploading video. Model is a separate ~208 MB download. Use only on footage you own or can edit.",
                        fontSize = 10.sp, color = Quiet)
                    Text(if (aiModel != null) "✓ AI model imported" else "Model required: LaMa FP32 ONNX (512 × 512)",
                        fontSize = 11.sp, color = if (aiModel != null) Color(0xFF218D72) else Quiet)
                    if (aiModel == null) {
                        Button(
                            onClick = {
                                busy = true
                                error = ""
                                progress = 0f
                                message = "Downloading verified 208 MB AI model…"
                                aiJob = scope.launch {
                                    try {
                                        val installed = InpaintModel.download(context) { pct ->
                                            scope.launch(Dispatchers.Main) {
                                                progress = pct / 100f
                                                message = "Downloading AI model ${pct.toInt()}%"
                                            }
                                        }
                                        aiModel = installed
                                        message = "AI model verified and installed"
                                        progress = 1f
                                    } catch (cancelled: CancellationException) {
                                        message = "AI model download cancelled"
                                        throw cancelled
                                    } catch (e: Exception) {
                                        error = friendlyError(e.localizedMessage.orEmpty())
                                        message = "AI model download failed"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = accent)
                        ) { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Download verified AI model (~208 MB)") }
                        if (aiJob?.isActive == true) {
                            OutlinedButton(onClick = { aiJob?.cancel() }, Modifier.fillMaxWidth()) {
                                Text("Cancel model download")
                            }
                        }
                    }
                    OutlinedButton(onClick = { aiModelPicker.launch("*/*") },
                        modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                        Icon(Icons.Filled.FolderOpen, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Import verified LaMa ONNX model", fontSize = 11.sp)
                    }
                    TextButton(onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(InpaintModel.REFERENCE_URL))
                        runCatching { context.startActivity(intent) }.onFailure {
                            error = "Browser unavailable; model site: ${InpaintModel.REFERENCE_URL}"
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("Open official LaMa model download page", fontSize = 10.sp)
                    }
                    Text("AI output samples 12 fps, produces H.264/AAC MP4 and may show flicker. Maximum 3-minute input; use a short clip for best performance.",
                        fontSize = 10.sp, color = Quiet)
                    Button(
                        onClick = {
                            val video = source
                            val model = aiModel
                            if (video == null || model == null) {
                                error = "Choose a video and import the supported LaMa model."
                            } else if (!patchRegion) {
                                error = "Enable the selected rectangle before AI object removal."
                            } else if (!authorized) {
                                error = "Confirm you have permission to modify this footage."
                            } else {
                                busy = true; error = ""; message = "AI inpainting frames on device…"; progress = 0f
                                aiJob = scope.launch {
                                    val file = File(output, "${nextMediaStem(output)}-AI.mp4")
                                    try {
                                        withContext(Dispatchers.IO) {
                                            neuralInpaintVideo(video, model, file,
                                                regionX.toDouble() * (1.0 - regionWidth),
                                                regionY.toDouble() * (1.0 - regionHeight),
                                                regionWidth.toDouble(), regionHeight.toDouble()) { pct ->
                                                scope.launch(Dispatchers.Main) {
                                                    progress = pct / 100f
                                                    message = "AI processing ${pct.toInt()}%"
                                                }
                                            }
                                            publishMedia(context, file,
                                                context.getSharedPreferences("streamnest", Context.MODE_PRIVATE))
                                        }
                                        progress = 1f
                                        message = "AI-edited video saved"
                                        onComplete()
                                    } catch (cancelled: CancellationException) {
                                        file.delete()
                                        message = "AI export cancelled"
                                        throw cancelled
                                    } catch (e: Exception) {
                                        file.delete()
                                        error = friendlyError(e.localizedMessage.orEmpty())
                                        message = "AI object removal failed"
                                    } finally { busy = false }
                                }
                            }
                        },
                        enabled = !busy && aiModel != null && source != null,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = accent)
                    ) { Icon(Icons.Filled.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("Export AI-Corrected Video") }
                    if (aiJob?.isActive == true) {
                        OutlinedButton(onClick = { aiJob?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Close, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel AI processing")
                        }
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    OutlinedButton(
                        onClick = { extraOverlayPicker.launch("video/*") },
                        enabled = !busy && (if (pipFile != null) extraOverlays.size < 3 else extraOverlays.size < 3),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Add, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Add video layer (${extraOverlays.size + (if (pipFile != null) 1 else 0)} / 4)")
                    }
                    extraOverlays.forEach { layer ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(File(layer.path).name, Modifier.weight(1f),
                                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = {
                                    extraOverlays = extraOverlays.filterNot { it.id == layer.id }
                                }, enabled = !busy) { Icon(Icons.Filled.Close, "Remove video layer") }
                            }
                            SliderSetting("Layer width", layer.width.toFloat(), .1f..0.75f,
                                { v -> extraOverlays = extraOverlays.map {
                                    if (it.id == layer.id) it.copy(width = v.toDouble()) else it
                                } }, accent, "${(layer.width * 100).toInt()}%")
                            SliderSetting("Layer X", layer.x.toFloat(), 0f..0.9f,
                                { v -> extraOverlays = extraOverlays.map {
                                    if (it.id == layer.id) it.copy(x = v.toDouble()) else it
                                } }, accent, "${(layer.x * 100).toInt()}%")
                            SliderSetting("Layer Y", layer.y.toFloat(), 0f..0.9f,
                                { v -> extraOverlays = extraOverlays.map {
                                    if (it.id == layer.id) it.copy(y = v.toDouble()) else it
                                } }, accent, "${(layer.y * 100).toInt()}%")
                        }
                    }
                    Text("Video Overlay · Picture in Picture", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Independent second video track in the export. Use the 5-second rendered preview for exact placement.",
                        color = Quiet, fontSize = 10.sp)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(pipFile?.name ?: "No overlay video selected", Modifier.weight(1f),
                            fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        OutlinedButton(onClick = { pipPicker.launch("video/*") }, enabled = !busy) {
                            Text(if (pipFile == null) "Add" else "Change", fontSize = 10.sp)
                        }
                        if (pipFile != null) IconButton(onClick = { pipFile = null }) {
                            Icon(Icons.Filled.Close, "Remove picture-in-picture video")
                        }
                    }
                    if (pipFile != null) {
                        SliderSetting("Overlay width", pipWidth, .10f..0.75f,
                            { pipWidth = it }, accent, "${(pipWidth * 100).toInt()}%")
                        SliderSetting("Overlay X", pipX, 0f..0.9f,
                            { pipX = it }, accent, "${(pipX * 100).toInt()}%")
                        SliderSetting("Overlay Y", pipY, 0f..0.9f,
                            { pipY = it }, accent, "${(pipY * 100).toInt()}%")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(pipStart, { pipStart = it },
                                Modifier.weight(1f), singleLine = true,
                                label = { Text("Start (sec)", fontSize = 10.sp) })
                            OutlinedTextField(pipEnd, { pipEnd = it },
                                Modifier.weight(1f), singleLine = true,
                                label = { Text("End (sec)", fontSize = 10.sp) })
                        }
                        Text("The second track loops when necessary. Its audio is not mixed; use Background Music for that.",
                            fontSize = 10.sp, color = Quiet)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Panel).padding(12.dp)) {
                    Text("Background music track", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Mixes with the source audio on export. Music loops to match the video.",
                        color = Quiet, fontSize = 10.sp)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(musicFile?.name ?: "No music selected",
                            Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                        OutlinedButton(onClick = { musicPicker.launch("audio/*") }, enabled = !busy) {
                            Text(if (musicFile == null) "Add" else "Change", fontSize = 10.sp)
                        }
                        if (musicFile != null) IconButton(onClick = { musicFile = null }, enabled = !busy) {
                            Icon(Icons.Filled.Close, "Remove music")
                        }
                    }
                    if (musicFile != null) {
                        SliderSetting("Music volume", musicVolume, 0f..1.5f,
                            { musicVolume = it }, accent, "${(musicVolume * 100).toInt()}%")
                        OutlinedTextField(musicStart, { musicStart = it }, Modifier.fillMaxWidth(),
                            label = { Text("Music starts at (seconds)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true)
                        OutlinedTextField(musicEnd, { musicEnd = it }, Modifier.fillMaxWidth(),
                            label = { Text("Music ends at (seconds, blank = full clip)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true)
                        Text("The live player previews source audio and music; check the rendered export for exact audio mix.",
                            color = Quiet, fontSize = 10.sp)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(12.dp)) {
                    Text("Extract audio", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Save a separate audio-only copy. Your original video is unchanged.", color = Quiet, fontSize = 10.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("mp3", "aac", "wav").forEach { format ->
                            FilterChip(audioFormat == format, { audioFormat = format }, label = { Text(format.uppercase(), fontSize = 10.sp) })
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val selected = source
                            if (selected == null) { error = "Choose a video before extracting audio." }
                            else {
                                busy = true; error = ""; message = "Extracting audio…"; progress = 0f
                                scope.launch {
                                    val destination = File(output, "${nextMediaStem(output)}.$audioFormat")
                                    try {
                                        withContext(Dispatchers.IO) { extractAudioTrack(selected, destination, audioFormat); publishMedia(context, destination, context.getSharedPreferences("streamnest", Context.MODE_PRIVATE)) }
                                        message = "Audio saved · ${destination.length().toHumanSize()}"
                                        progress = 1f; onComplete()
                                    } catch (e: Exception) { destination.delete(); error = friendlyError(e.localizedMessage.orEmpty()); message = "Audio export failed" }
                                    finally { busy = false }
                                }
                            }
                        },
                        enabled = !busy && source != null, modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Filled.MusicNote, null); Spacer(Modifier.width(7.dp)); Text("Export ${audioFormat.uppercase()} audio") }
                }
            }
            item {
                OutlinedButton(
                    onClick = {
                        val input = source
                        if (input == null) { error = "Choose a video first."; }
                        else {
                            busy = true; error = ""; message = "Rendering a 5-second preview…"; progress = 0f
                            val out = File(context.cacheDir, "edit-preview-${System.nanoTime()}.mp4")
                            scope.launch {
                                try {
                                    val from = (start.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                                    val until = minOf(end.toDoubleOrNull() ?: (from + 5.0), from + 5.0)
                                    val opts = captureEdit().copy(startSeconds = from, endSeconds = until, outputHeight = 480, crf = 28)
                                    withContext(Dispatchers.IO) { editVideo(input, out, opts) { pct -> scope.launch(Dispatchers.Main) { progress = pct / 100f } } }
                                    previewResult?.delete()
                                    previewResult = out
                                    showEditedPreview = true
                                    progress = 1f
                                    message = "Preview ready"
                                } catch (e: Exception) { out.delete(); error = friendlyError(e.localizedMessage.orEmpty()); message = "Preview failed" }
                                finally { busy = false }
                            }
                        }
                    },
                    enabled = source != null && !busy, modifier = Modifier.fillMaxWidth()
                ) { Icon(Icons.Filled.Visibility, null); Spacer(Modifier.width(8.dp)); Text("Render 5-second preview · Before / After") }
            }
            if (error.isNotBlank()) item { Text(error, color = Color(0xFFB5234A), fontSize = 11.sp) }
            item { Button(onClick = {
                val input = source
                if (input == null) { error = "Choose a video first."; return@Button }
                if (watermark && patchRegion && !authorized) { error = "Confirm that you own or may edit this video first."; return@Button }
                val startValue = start.toDoubleOrNull() ?: 0.0
                val endValue = end.toDoubleOrNull()
                val out = File(output, "${nextMediaStem(output)}.mp4")
                busy = true; error = ""; progress = 0f; message = "Preparing export…"
                scope.launch { try {
                    val settings = captureEdit().copy(startSeconds = startValue, endSeconds = endValue)
                    withContext(Dispatchers.IO) { editVideo(input, out, settings) { value -> scope.launch(Dispatchers.Main) { progress = value / 100f; message = "Rendering · ${value.toInt()}%" } } }
                    withContext(Dispatchers.IO) { publishMedia(context, out, context.getSharedPreferences("streamnest", Context.MODE_PRIVATE)) }; progress = 1f; message = "Export complete · ${out.length().toHumanSize()}"; onComplete()
                } catch (e: Exception) { out.delete(); error = e.localizedMessage ?: "Export failed"; message = "Export failed" } finally { busy = false } }
            }, modifier = Modifier.fillMaxWidth().height(46.dp), enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White), shape = RoundedCornerShape(13.dp)) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.dp) else Icon(Icons.Filled.MovieFilter, null); Spacer(Modifier.width(7.dp)); Text(if (busy) "Exporting…" else "Export edited copy") }
            }
            if (busy || message.isNotBlank()) item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Panel2).padding(11.dp)) { LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth(), color = accent); Text(message, Modifier.padding(top = 5.dp), color = Quiet, fontSize = 10.sp) } }
            item { Text(when { watermark -> "The selected rectangle is patched from surrounding pixels only after you confirm edit permission. Original media is kept."; enhancer -> "Adjustments are standard video filters; no AI upscaling or missing-detail recovery is claimed."; else -> "Supported here: trim, quarter-turn rotate, flips, crop, mute, brightness, contrast, saturation, sharpen and resolution resize." }, color = Quiet, fontSize = 10.sp) }
        }
    }
}

@Composable
private fun SettingsScreen(output: File, prefs: android.content.SharedPreferences, context: Context, accentIndex: Int, onAccent: (Int) -> Unit, onClearFiles: () -> Unit, onCacheCleared: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var autoPaste by remember { mutableStateOf(prefs.getBoolean("auto-paste", true)) }
    var fastDownload by remember { mutableStateOf(prefs.getBoolean("fast-download", false)) }
    var fastRemux by remember { mutableStateOf(prefs.getBoolean("fast-remux", false)) }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) { runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }; prefs.edit().putString("download-tree", uri.toString()).apply() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenTitle("Settings", "Privacy · storage · appearance") }
        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Auto-paste copied links", Modifier.weight(1f)); Switch(autoPaste, { autoPaste = it; prefs.edit().putBoolean("auto-paste", it).apply() }) } }
        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Fast segmented download"); Text("Up to 4 concurrent fragments. Turn off if the site rate-limits requests.", fontSize = 10.sp, color = Quiet) }; Switch(fastDownload, { fastDownload = it; prefs.edit().putBoolean("fast-download", it).apply() }) } }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Skip conversion for compatible MP4s")
                    Text("OFF is recommended: always creates a constant-frame-rate AVC/AAC MP4 for CapCut. ON is faster but may reduce compatibility.",
                        fontSize = 10.sp, color = Quiet)
                }
                Switch(fastRemux, { fastRemux = it; prefs.edit().putBoolean("fast-remux", it).apply() })
            }
        }
        item { ToolCard("Accent color", "Choose a live accent for the StreamNest interface", Icons.Filled.Palette, Glows[accentIndex]) { onAccent((accentIndex + 1) % Glows.size) } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { Glows.forEachIndexed { index, color -> Box(Modifier.size(34.dp).clip(CircleShape).background(color).clickable { onAccent(index) }, contentAlignment = Alignment.Center) { if (index == accentIndex) Icon(Icons.Filled.Check, null, tint = Ink, modifier = Modifier.size(18.dp)) } } } }
        item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp)) { Text("Gallery folder · Movies/Downloaded Videos", fontWeight = FontWeight.Bold, fontSize = 12.sp); Text(output.absolutePath, color = Quiet, fontSize = 9.sp, modifier = Modifier.padding(top = 4.dp)) } }
        item { Text("Public Gallery copies use Movies/Downloaded Videos on Android 10+. The path above is the private working library. A chosen external folder receives an additional copy of new exports.", color = Quiet, fontSize = 10.sp) }
        item { OutlinedButton(onClick = { treePicker.launch(null) }, Modifier.fillMaxWidth()) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(7.dp)); Text("Choose external folder") } }
        item { Button(onClick = onClearFiles, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9C3D59), contentColor = Color.White)) { Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Clear downloaded files") } }
        item { OutlinedButton(onClick = { scope.launch { withContext(Dispatchers.IO) { context.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }; onCacheCleared("Temporary cache cleared") } }) { Text("Clear cache") } }
        item { Text("WhatsApp sharing requires WhatsApp or WhatsApp Business to be installed. Share remains available through Android's chooser.", color = Quiet, fontSize = 10.sp) }
        item { Text("Downloads stay on this device. Save or edit media only when you have permission; keep creator marks and attribution.", color = Quiet, fontSize = 10.sp) }
    }
}

@Composable
private fun MediaFileCard(file: File, prefs: android.content.SharedPreferences, context: Context, onDeleted: () -> Unit = {}, onHideRecord: () -> Unit = {}, onEdit: (() -> Unit)? = null) {
    var playing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    val base = file.nameWithoutExtension
    val source = prefs.getString("source:$base", null)
    val remote = prefs.getString("thumb:$base", null).orEmpty()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        LocalThumb(file, Modifier.size(56.dp, 64.dp).clip(RoundedCornerShape(10.dp)).clickable { playing = true })
        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) { Text(file.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text("${file.length().toHumanSize()} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.lastModified()))}", color = Quiet, fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp)); if (!source.isNullOrBlank()) Text(source, color = Cyan, fontSize = 8.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { val clip = android.content.ClipData.newPlainText("Video source", source); (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip); Toast.makeText(context, "Source link copied", Toast.LENGTH_SHORT).show() }) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = { playing = true }, modifier = Modifier.size(34.dp)) { Icon(Icons.Filled.PlayArrow, "Play media", tint = Cyan, modifier = Modifier.size(21.dp)) }
            TextButton(onClick = { shareToWhatsApp(file, source, context) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(27.dp)) { Text("WhatsApp", fontSize = 8.sp, color = Cyan) }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(30.dp)) { Icon(Icons.Filled.MoreVert, "More file actions", tint = Quiet, modifier = Modifier.size(18.dp)) }
                DropdownMenu(menu, { menu = false }) {
                    if (onEdit != null && mediaMime(file).startsWith("video/")) DropdownMenuItem(text = { Text("Edit video") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Share…") }, onClick = { menu = false; shareFile(file, context) })
                    DropdownMenuItem(text = { Text("Remove download record") }, onClick = { menu = false; onHideRecord() })
                    DropdownMenuItem(text = { Text("Delete video file", color = Color(0xFFB5234A)) }, onClick = { menu = false; deleteConfirm = true })
                }
            }
        }
    }
    if (playing) Dialog(onDismissRequest = { playing = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            LocalVideoPreview(file, fullscreen = true, autoPlay = true)
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xB8000000)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(file.name, Modifier.weight(1f), color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { playing = false }) { Icon(Icons.Filled.Close, "Close player", tint = Color.White) }
            }
        }
    }
    if (deleteConfirm) AlertDialog(onDismissRequest = { deleteConfirm = false }, title = { Text("Delete media file?") }, text = { Text("This permanently deletes ${file.name}. Removing the download record alone leaves the file in My Videos.") }, confirmButton = { TextButton(onClick = { file.delete(); deleteConfirm = false; onDeleted() }) { Text("Delete", color = Color(0xFFB5234A)) } }, dismissButton = { TextButton(onClick = { deleteConfirm = false }) { Text("Cancel") } }, containerColor = Panel, titleContentColor = Ink, textContentColor = Quiet)
}

@Composable
private fun RemoteThumb(url: String, modifier: Modifier = Modifier) {
    val bitmap by produceState<Bitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            runCatching { URL(url).openConnection().apply { connectTimeout = 7000; readTimeout = 7000 }.getInputStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }
    if (bitmap != null) Image(bitmap!!.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) else Box(modifier.background(Panel2), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Movie, null, tint = Cyan, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun LocalThumb(file: File, modifier: Modifier = Modifier) {
    val bitmap by produceState<Bitmap?>(null, file.absolutePath, file.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { MediaMetadataRetriever().run { setDataSource(file.absolutePath); getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC).also { release() } } }.getOrNull() }
    }
    if (bitmap != null) Image(bitmap!!.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) else Box(modifier.background(Panel2), contentAlignment = Alignment.Center) { Icon(if (file.extension.lowercase() in listOf("mp3", "m4a", "aac", "opus")) Icons.Filled.MusicNote else Icons.Filled.VideoFile, null, tint = Cyan, modifier = Modifier.size(22.dp)) }
}

private fun shareFile(file: File, context: Context) {
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "app.streamnest.files", file)
    val intent = Intent(Intent.ACTION_SEND).apply { type = mediaMime(file); putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share media")) }.onFailure { Toast.makeText(context, "Could not open sharing apps", Toast.LENGTH_SHORT).show() }
}

private fun shareToWhatsApp(file: File, source: String?, context: Context) {
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "app.streamnest.files", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mediaMime(file)
        putExtra(Intent.EXTRA_STREAM, uri)
        if (!source.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, source)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try { intent.setPackage("com.whatsapp"); context.startActivity(intent) }
    catch (_: ActivityNotFoundException) {
        try { intent.setPackage("com.whatsapp.w4b"); context.startActivity(intent) }
        catch (_: ActivityNotFoundException) { Toast.makeText(context, "Install WhatsApp first, or use Share for other apps", Toast.LENGTH_LONG).show() }
    }
}

private fun mediaMime(file: File): String = when (file.extension.lowercase()) { "webm" -> "video/webm"; "mkv" -> "video/x-matroska"; "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; "aac" -> "audio/aac"; "wav" -> "audio/wav"; else -> "video/mp4" }
private fun friendlyError(error: String): String = DownloaderDiagnostics.userMessage(error)

@Composable
private fun ScreenTitle(title: String, subtitle: String) { Column(Modifier.padding(bottom = 3.dp)) { Text(title, fontSize = 23.sp, fontWeight = FontWeight.Bold); Text(subtitle, color = Quiet, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp)) } }

@Composable
private fun QuickAction(icon: String, title: String, hint: String, color: Color, modifier: Modifier, onClick: () -> Unit) { Column(modifier.height(77.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(Panel2, Panel))).clickable(onClick = onClick).padding(11.dp), verticalArrangement = Arrangement.Center) { Text(icon, color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold); Text(title, fontWeight = FontWeight.Bold, fontSize = 11.sp); Text(hint, color = Quiet, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) } }

@Composable
private fun ToolCard(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, enabled: Boolean = true, onClick: () -> Unit) { Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(Brush.horizontalGradient(listOf(Panel, Color(0xFFF1F5FC)))).clickable(enabled = enabled, onClick = onClick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(43.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = .14f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = color) }; Column(Modifier.weight(1f).padding(horizontal = 11.dp)) { Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp); Text(subtitle, color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)) }; Icon(Icons.Filled.ChevronRight, null, tint = color) } }

@Composable
private fun EmptyCard(title: String, detail: String) { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Filled.VideoLibrary, null, tint = Cyan, modifier = Modifier.size(24.dp)); Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)); Text(detail, color = Quiet, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp)) } }

@Composable
private fun SliderSetting(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit, accent: Color, valueText: String) { Row(verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), fontSize = 10.sp); Text(valueText, color = accent, fontSize = 10.sp) }; Slider(value, onValue, valueRange = range, colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Panel2), modifier = Modifier.height(29.dp)) }

private fun Long.toDuration(): String { val h = this / 3600; val m = (this % 3600) / 60; val s = this % 60; return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s) }
private fun Long.toHumanSize(): String { val names = listOf("B", "KiB", "MiB", "GiB", "TiB"); var value = toDouble(); var i = 0; while (value >= 1024.0 && i < names.lastIndex) { value /= 1024; i++ }; return "%.1f %s".format(value, names[i]) }

private fun nextMediaStem(folder: File): String {
    val stamp = java.text.SimpleDateFormat("ddMMyy-HH.mm", java.util.Locale.US).format(Date())
    var index = 1
    while (folder.listFiles().orEmpty().any { it.name.startsWith("$stamp-$index.") || it.name.startsWith("$stamp-$index-") }) index++
    return "$stamp-$index"
}

private fun publishMedia(context: Context, file: File, prefs: android.content.SharedPreferences) {
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val resolver = context.contentResolver
        val audio = mediaMime(file).startsWith("audio/")
        val collection = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mediaMime(file))
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/Downloaded Videos")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("Could not create Gallery file")
        try { resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Could not write Gallery file"); resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
    }
    prefs.getString("download-tree", null)?.let { saved ->
        val tree = Uri.parse(saved)
        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
        val target = android.provider.DocumentsContract.createDocument(context.contentResolver, parent, mediaMime(file), file.name) ?: error("Cannot write chosen folder")
        context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Cannot write chosen folder")
    }
}

@Composable
private fun LocalVideoPreview(file: File, fullscreen: Boolean = false, autoPlay: Boolean = false) {
    key(file.absolutePath, fullscreen) {
        var player by remember { mutableStateOf<VideoView?>(null) }
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    val controls = MediaController(ctx)
                    controls.setAnchorView(this)
                    setMediaController(controls)
                    setVideoURI(Uri.fromFile(file))
                    setOnPreparedListener { if (autoPlay) start() else seekTo(1) }
                    player = this
                }
            },
            modifier = (if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(16.dp))).background(Color.Black)
        )
        DisposableEffect(Unit) { onDispose { player?.stopPlayback() } }
    }
}
