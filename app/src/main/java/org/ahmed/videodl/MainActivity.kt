package org.ahmed.videodl

import android.content.ContentValues
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.io.File
import java.io.IOException

private data class DownloadRow(
    val url: String,
    val status: String,
    val progress: Float = 0f,
    val fileUri: Uri? = null,
)

private enum class DownloadKind { VIDEO, MP3, M4A }

class MainActivity : ComponentActivity() {
    private var sharedUrl by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sharedUrl = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        setContent {
            val prefs = getSharedPreferences("settings", MODE_PRIVATE)
            var language by remember { mutableStateOf(prefs.getString("language", "en") ?: "en") }
            val arabic = language == "ar"
            val strings = if (arabic) Strings.Arabic else Strings.English
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF4DA3FF),
                background = Color(0xFF0F1117),
                surface = Color(0xFF1A1D27),
            )) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    DownloaderScreen(
                        strings = strings,
                        arabic = arabic,
                        initialUrl = sharedUrl,
                        onLanguageChange = {
                            language = if (arabic) "en" else "ar"
                            prefs.edit().putString("language", language).apply()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedUrl = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
    }
}

@Composable
private fun DownloaderScreen(
    strings: Strings,
    arabic: Boolean,
    initialUrl: String,
    onLanguageChange: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateStatus by Engine.updateStatus.collectAsState()
    val rows = remember { mutableStateListOf<DownloadRow>() }
    var url by remember { mutableStateOf(initialUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(DownloadKind.VIDEO) }
    var height by remember { mutableStateOf(0) }
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        error = if (granted) null else strings.storagePermissionRequired
    }

    LaunchedEffect(initialUrl) {
        if (initialUrl.isNotBlank()) url = initialUrl
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onLanguageChange) { Text(strings.switchLanguage) }
        }
        Text(strings.intro, style = MaterialTheme.typography.bodyMedium)
        Text(strings.sites, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.urlLabel) },
            placeholder = { Text("https://…") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                textDirection = if (arabic) TextDirection.Ltr else TextDirection.Content
            ),
            minLines = 2,
            maxLines = 4,
        )
        Text(strings.formatLabel, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DownloadKind.entries.forEach { option ->
                FilterChip(
                    selected = kind == option,
                    onClick = { kind = option },
                    label = { Text(strings.formatName(option)) },
                )
            }
        }
        if (kind == DownloadKind.VIDEO) {
            Text(strings.qualityLabel, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1080, 720, 480, 0).forEach { option ->
                    FilterChip(
                        selected = height == option,
                        onClick = { height = option },
                        label = { Text(if (option == 0) strings.bestQuality else "${option}p") },
                    )
                }
            }
        }
        Button(
            onClick = {
                val value = url.trim()
                if (!value.startsWith("http://") && !value.startsWith("https://")) {
                    error = strings.invalidUrl
                } else if (
                    Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.P &&
                    context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else if (App.initializationError != null) {
                    error = "${strings.initFailed}: ${App.initializationError}"
                } else if (!busy) {
                    error = null
                    busy = true
                    rows.add(DownloadRow(value, strings.starting))
                    val index = rows.lastIndex
                    scope.launch {
                        try {
                            val uri = withContext(Dispatchers.IO) {
                                downloadAndSave(context, value, kind, height) { progress ->
                                    scope.launch {
                                        if (index in rows.indices) {
                                            rows[index] = rows[index].copy(
                                                status = "${(progress * 100).toInt()}%",
                                                progress = progress,
                                            )
                                        }
                                    }
                                }
                            }
                            rows[index] = rows[index].copy(status = strings.done, progress = 1f, fileUri = uri)
                        } catch (e: Exception) {
                            rows[index] = rows[index].copy(status = e.message ?: strings.failed)
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            enabled = url.isNotBlank() && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) strings.downloading else strings.download) }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        App.initializationError?.let {
            Text("${strings.initFailed}: $it", color = MaterialTheme.colorScheme.error)
        }

        if (rows.isNotEmpty()) {
            Text(strings.queue, style = MaterialTheme.typography.titleMedium)
            rows.forEach { row ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.url, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        Text(row.status)
                        if (row.status == strings.starting || row.status.endsWith("%")) {
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { row.progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        row.fileUri?.let { uri ->
                            OutlinedButton(onClick = {
                                val open = Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                runCatching { context.startActivity(open) }
                                    .onFailure { error = strings.cannotOpen }
                            }) { Text(strings.open) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            when (updateStatus) {
                Engine.UpdateStatus.CHECKING -> strings.checkingUpdates
                Engine.UpdateStatus.UPDATED -> strings.engineUpdated
                Engine.UpdateStatus.CURRENT -> strings.engineCurrent
                Engine.UpdateStatus.FAILED -> strings.engineUpdateFailed
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                openExternalLink(context, "https://t.me/Empero_tim") {
                    error = strings.cannotOpen
                }
            }) { Text(strings.telegramChannel) }
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                openExternalLink(context, "https://youtube.com/@kino_daies?si=JQLD69wr9q-41TcI") {
                    error = strings.cannotOpen
                }
            }) { Text(strings.youtubeChannel) }
        }
        Text(strings.legalNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun openExternalLink(
    context: android.content.Context,
    url: String,
    onError: () -> Unit,
) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }.onFailure { onError() }
}

private suspend fun downloadAndSave(
    context: android.content.Context,
    url: String,
    kind: DownloadKind,
    height: Int,
    onProgress: (Float) -> Unit,
): Uri = withContext(Dispatchers.IO) {
    Engine.awaitReady()
    val directory = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "downloads/${System.currentTimeMillis()}",
    ).apply { mkdirs() }
    val request = YoutubeDLRequest(url).apply {
        addOption("--no-playlist")
        addOption("--newline")
        addOption("--no-mtime")
        when (kind) {
            DownloadKind.VIDEO -> {
                val format = if (height > 0) {
                    "bv*[height<=$height][ext=mp4]+ba[ext=m4a]/" +
                        "bv*[height<=$height]+ba/b[height<=$height]/b"
                } else {
                    "bv*[ext=mp4]+ba[ext=m4a]/bv*+ba/b"
                }
                addOption("-f", format)
                addOption("--merge-output-format", "mp4")
            }
            DownloadKind.MP3 -> {
                addOption("-f", "ba/b")
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "0")
                addOption("--embed-metadata")
                addOption("--embed-thumbnail")
            }
            DownloadKind.M4A -> {
                addOption("-f", "ba[ext=m4a]/ba/b")
                addOption("-x")
                addOption("--audio-format", "m4a")
                addOption("--embed-metadata")
            }
        }
        addOption("-o", File(directory, "%(title).80s [%(id)s].%(ext)s").absolutePath)
    }
    YoutubeDL.getInstance().execute(request, directory.name) { progress, _, _ ->
        if (progress in 0f..100f) onProgress(progress / 100f)
    }
    val output = directory.walkTopDown()
        .filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") }
        .maxByOrNull { it.lastModified() }
        ?: throw IOException("No output file was created")

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, output.name)
            put(
                MediaStore.MediaColumns.MIME_TYPE,
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(output.extension) ?: "video/mp4",
            )
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/VideoDL")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create the download file")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Unable to write the download file")).use { out ->
                output.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        output.delete()
        uri
    } else {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val destinationFolder = File(downloads, "VideoDL")
        if (!destinationFolder.exists() && !destinationFolder.mkdirs()) {
            throw IOException("Unable to create the download folder")
        }
        val destination = File(destinationFolder, output.name)
        output.inputStream().use { input ->
            FileOutputStream(destination).use { outputStream ->
                input.copyTo(outputStream)
            }
        }
        output.delete()
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destination,
        )
    }
}

private data class Strings(
    val title: String,
    val intro: String,
    val urlLabel: String,
    val invalidUrl: String,
    val initFailed: String,
    val starting: String,
    val done: String,
    val failed: String,
    val download: String,
    val downloading: String,
    val queue: String,
    val open: String,
    val cannotOpen: String,
    val storagePermissionRequired: String,
    val checkingUpdates: String,
    val engineUpdated: String,
    val engineCurrent: String,
    val engineUpdateFailed: String,
    val telegramChannel: String,
    val youtubeChannel: String,
    val legalNote: String,
    val switchLanguage: String,
    val sites: String,
    val formatLabel: String,
    val qualityLabel: String,
    val bestQuality: String,
    val formatName: (DownloadKind) -> String,
) {
    companion object {
        val English = Strings(
            title = "Video Downloader",
            intro = "Paste a video link to download it to your device.",
            urlLabel = "Video URL",
            invalidUrl = "Enter a valid http or https link.",
            initFailed = "The download engine could not start",
            starting = "Preparing download…",
            done = "Saved to Downloads/VideoDL",
            failed = "Download failed",
            download = "Download",
            downloading = "Downloading…",
            queue = "Downloads",
            open = "Open file",
            cannotOpen = "No app could open this file.",
            storagePermissionRequired = "Storage permission is required to save downloads.",
            checkingUpdates = "Checking for yt-dlp updates…",
            engineUpdated = "yt-dlp updated to the latest stable version.",
            engineCurrent = "yt-dlp is up to date.",
            engineUpdateFailed = "Could not update yt-dlp; using the included version.",
            telegramChannel = "Telegram channel",
            youtubeChannel = "YouTube channel",
            legalNote = "Only download content you are authorized to save and use.",
            switchLanguage = "العربية",
            sites = "Designed for YouTube, TikTok, Facebook, and Douyin. Other yt-dlp-supported sites may also work.",
            formatLabel = "Download format",
            qualityLabel = "Maximum video quality",
            bestQuality = "Best",
            formatName = { option ->
                when (option) {
                    DownloadKind.VIDEO -> "Video"
                    DownloadKind.MP3 -> "MP3 audio"
                    DownloadKind.M4A -> "M4A audio"
                }
            },
        )
        val Arabic = Strings(
            title = "منزّل الفيديو",
            intro = "الصق رابط الفيديو لتنزيله على جهازك.",
            urlLabel = "رابط الفيديو",
            invalidUrl = "أدخل رابطاً صحيحاً يبدأ بـ http أو https.",
            initFailed = "تعذّر تشغيل محرك التنزيل",
            starting = "جارٍ تجهيز التنزيل…",
            done = "حُفظ في Downloads/VideoDL",
            failed = "فشل التنزيل",
            download = "تنزيل",
            downloading = "جارٍ التنزيل…",
            queue = "التنزيلات",
            open = "فتح الملف",
            cannotOpen = "لا يوجد تطبيق لفتح هذا الملف.",
            storagePermissionRequired = "يلزم السماح للتطبيق بالوصول إلى التخزين لحفظ التنزيلات.",
            checkingUpdates = "جارٍ التحقق من تحديثات yt-dlp…",
            engineUpdated = "تم تحديث yt-dlp إلى أحدث إصدار مستقر.",
            engineCurrent = "محرك yt-dlp محدّث.",
            engineUpdateFailed = "تعذّر تحديث yt-dlp؛ سيُستخدم الإصدار المضمّن.",
            telegramChannel = "قناة تيليجرام",
            youtubeChannel = "قناة يوتيوب",
            legalNote = "نزّل فقط المحتوى المصرّح لك بحفظه واستخدامه.",
            switchLanguage = "English",
            sites = "مصمم ليوتيوب وتيك توك وفيسبوك ودوين. وقد تعمل مواقع أخرى يدعمها yt-dlp.",
            formatLabel = "صيغة التنزيل",
            qualityLabel = "أقصى جودة للفيديو",
            bestQuality = "الأفضل",
            formatName = { option ->
                when (option) {
                    DownloadKind.VIDEO -> "فيديو"
                    DownloadKind.MP3 -> "صوت MP3"
                    DownloadKind.M4A -> "صوت M4A"
                }
            },
        )
    }
}
