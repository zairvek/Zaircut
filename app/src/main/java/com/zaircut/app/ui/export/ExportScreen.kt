package com.zaircut.app.ui.export

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaCodecList
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.zaircut.app.R
import com.zaircut.app.ZairCutApp
import com.zaircut.app.engine.ExportEngine
import com.zaircut.app.engine.ExportService
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.SectionTitle
import com.zaircut.app.ui.SliderRow
import com.zaircut.app.ui.ToggleRow
import com.zaircut.core.export.ExportKind
import com.zaircut.core.export.ExportPlanner
import com.zaircut.core.export.ExportSettings
import com.zaircut.core.export.VideoCodec
import com.zaircut.core.model.Project
import kotlinx.coroutines.launch

class ExportViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ZairCutApp).container
    val engine: ExportEngine = c.exporter
    var project by mutableStateOf<Project?>(null)
        private set
    var settings by mutableStateOf(ExportSettings())
    var message by mutableStateOf<String?>(null)

    fun load(id: String) = viewModelScope.launch {
        val l = c.projects.load(id)
        project = l.autosave ?: l.saved
        val s = c.settings.state.value
        settings = settings.copy(shortSide = s.exportShortSide, fps = project?.canvas?.fps ?: s.exportFps, codec = s.exportCodec)
    }

    val hasHdr: Boolean get() = project?.assets?.any { it.isHdr } == true

    fun dims(side: Int = settings.shortSide): Pair<Int, Int> = project?.canvas?.sizeForShortSide(side) ?: (1080 to 1920)

    /** Checks the device encoders for size/frame-rate support (used to grey out impossible options). */
    fun supported(codec: VideoCodec, side: Int, fps: Int): Boolean {
        val (w, h) = dims(side)
        return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(codec.mime, true) } && runCatching {
                val vc = info.getCapabilitiesForType(codec.mime).videoCapabilities
                vc.areSizeAndRateSupported(w, h, fps.toDouble()) || vc.areSizeAndRateSupported(h, w, fps.toDouble())
            }.getOrDefault(false)
        }
    }

    fun start() {
        val p = project ?: return
        engine.start(p, settings)
        ExportService.start(getApplication())
        c.settings.update { it.copy(exportShortSide = settings.shortSide, exportFps = settings.fps, exportCodec = settings.codec) }
    }

    fun estimate(): Long = project?.let { engine.estimate(it, settings) } ?: 0L
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(projectId: String, onBack: () -> Unit) {
    val vm: ExportViewModel = viewModel()
    LaunchedEffect(projectId) { vm.load(projectId) }
    val state by vm.engine.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.start() }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val done = state as? ExportEngine.State.Done
        if (uri != null && done?.file != null) vm.engine.copyTo(done.file, uri)
    }
    var previewPositionMs by remember { mutableStateOf(0L) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.export)) },
            navigationIcon = { IconButton(onClick = { if (state !is ExportEngine.State.Running) { vm.engine.reset(); onBack() } }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            val p = vm.project ?: return@Column
            when (val st = state) {
                is ExportEngine.State.Running -> {
                    Text(stringResource(R.string.exporting, st.percent), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp))
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(16.dp))
                    st.etaMs?.let { Text(stringResource(R.string.eta, it / 1000), modifier = Modifier.padding(horizontal = 16.dp)) }
                    Text(stringResource(R.string.export_keep_open), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                    OutlinedButton(onClick = { vm.engine.cancel() }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.cancel)) }
                }
                is ExportEngine.State.Done -> {
                    Text(stringResource(R.string.export_done, ExportPlanner.formatBytes(st.sizeBytes)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
                    if (st.mime.startsWith("video") || st.mime.startsWith("audio")) {
                        ResultPlayer(st, onPosition = { previewPositionMs = it })
                    }
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType(st.mime).putExtra(Intent.EXTRA_STREAM, st.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
                        }) { Text(stringResource(R.string.share)) }
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(st.uri, st.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }) { Text(stringResource(R.string.open_other_player)) }
                    }
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { saveAs.launch("ZairCut_${System.currentTimeMillis()}.${st.file?.extension ?: "mp4"}") }) { Text(stringResource(R.string.save_to_folder)) }
                        if (st.mime.startsWith("video") && st.file != null) OutlinedButton(onClick = {
                            scope.launch {
                                runCatching { vm.engine.saveFrame(st.file, previewPositionMs * 1000) }
                                    .onSuccess { vm.message = context.getString(R.string.msg_frame_saved) }
                            }
                        }) { Text(stringResource(R.string.save_frame)) }
                    }
                    Text(stringResource(R.string.saved_in_gallery), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                    vm.message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp)) }
                    OutlinedButton(onClick = { vm.engine.reset() }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.export_again)) }
                }
                is ExportEngine.State.Failed -> {
                    Text(stringResource(R.string.export_failed), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                    Text((st.code?.let { "[$it] " } ?: "") + st.message, modifier = Modifier.padding(horizontal = 16.dp))
                    Text(stringResource(R.string.export_failed_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                    OutlinedButton(onClick = { vm.engine.reset() }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.back_to_settings)) }
                }
                else -> SettingsForm(vm, p) {
                    if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.start()
                }
            }
        }
    }
}

@Composable
private fun SettingsForm(vm: ExportViewModel, p: Project, onStart: () -> Unit) {
    val s = vm.settings
    val context = LocalContext.current
    SectionTitle(stringResource(R.string.export_type))
    ChipRow(listOf(ExportKind.VIDEO, ExportKind.AUDIO_ONLY, ExportKind.GIF), s.kind, {
        context.getString(when (it) { ExportKind.VIDEO -> R.string.kind_video; ExportKind.AUDIO_ONLY -> R.string.kind_audio; else -> R.string.kind_gif })
    }) { vm.settings = s.copy(kind = it) }
    if (s.kind == ExportKind.VIDEO) {
        SectionTitle(stringResource(R.string.resolution))
        ChipRow(ExportPlanner.RESOLUTIONS, s.shortSide, { r ->
            val ok = vm.supported(s.codec, r, s.fps)
            (if (r == 2160) "4K" else "${r}p") + if (ok) "" else " ✕"
        }) { vm.settings = s.copy(shortSide = it) }
        SectionTitle(stringResource(R.string.frame_rate))
        ChipRow(ExportPlanner.FRAME_RATES, s.fps, { "$it fps" }) { vm.settings = s.copy(fps = it) }
        SectionTitle(stringResource(R.string.codec))
        ChipRow(VideoCodec.entries, s.codec, { it.label + if (vm.supported(it, s.shortSide, s.fps)) "" else " ✕" }) { vm.settings = s.copy(codec = it) }
        val (w, h) = vm.dims()
        val auto = ExportPlanner.recommendedBitrate(w, h, s.fps, s.codec)
        ToggleRow(stringResource(R.string.auto_bitrate), s.videoBitrate == null) { vm.settings = s.copy(videoBitrate = if (it) null else auto) }
        val vb = s.videoBitrate
        if (vb != null) {
            SliderRow(stringResource(R.string.bitrate), vb / 1e6f, 1f..120f, { String.format("%.0f Mbps", it) }) { vm.settings = s.copy(videoBitrate = (it * 1e6).toInt()) }
        }
        ToggleRow(stringResource(R.string.stable_mode), s.stableMode) { vm.settings = s.copy(stableMode = it) }
        if (vm.hasHdr) ToggleRow(stringResource(R.string.hdr_to_sdr), s.hdrToSdr) { vm.settings = s.copy(hdrToSdr = it) }
        ToggleRow(stringResource(R.string.watermark_option), s.watermark) { vm.settings = s.copy(watermark = it) }
        if (!vm.supported(s.codec, s.shortSide, s.fps)) {
            Text(stringResource(R.string.unsupported_combo), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Text("${w}×${h}", modifier = Modifier.padding(horizontal = 16.dp))
    }
    if (s.kind == ExportKind.GIF) {
        ChipRow(listOf(240, 320, 360, 480), s.gifShortSide, { "${it}p" }) { vm.settings = s.copy(gifShortSide = it) }
        ChipRow(listOf(8, 10, 12, 15), s.gifFps, { "$it fps" }) { vm.settings = s.copy(gifFps = it) }
    }
    val est = vm.estimate()
    val free = vm.engine.freeBytes()
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.estimate, ExportPlanner.formatBytes(est), ExportPlanner.formatDuration(p.durationUs)), modifier = Modifier.padding(horizontal = 16.dp))
    Text(stringResource(R.string.free_space, ExportPlanner.formatBytes(free)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    if (!ExportPlanner.hasEnoughSpace(free, est * 2)) Text(stringResource(R.string.low_space), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
    Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp), enabled = p.durationUs > 0) { Text(stringResource(R.string.start_export)) }
}

@Composable
private fun ResultPlayer(st: ExportEngine.State.Done, onPosition: (Long) -> Unit) {
    val context = LocalContext.current
    val player = remember(st.uri) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(st.uri)); prepare() } }
    DisposableEffect(player) { onDispose { onPosition(player.currentPosition); player.release() } }
    LaunchedEffect(player) {
        while (true) {
            onPosition(player.currentPosition)
            kotlinx.coroutines.delay(250)
        }
    }
    val ratio = if (st.height > 0) st.width.toFloat() / st.height else 9f / 16f
    AndroidView(factory = { PlayerView(it).apply { this.player = player } },
        modifier = Modifier.fillMaxWidth().padding(16.dp).aspectRatio(ratio.coerceIn(0.4f, 2.5f)))
}
