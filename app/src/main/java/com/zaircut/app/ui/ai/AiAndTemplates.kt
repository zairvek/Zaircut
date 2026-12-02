package com.zaircut.app.ui.ai

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zaircut.app.R
import com.zaircut.app.ZairCutApp
import com.zaircut.app.ai.AiCatalog
import com.zaircut.app.ai.AiMode
import com.zaircut.app.ai.AiModule
import com.zaircut.app.media.AudioDecoder
import com.zaircut.app.media.FrameGrabber
import com.zaircut.app.ui.Badge
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.SectionTitle
import com.zaircut.core.audio.BeatDetector
import com.zaircut.core.audio.Waveform
import com.zaircut.core.model.MediaAsset
import com.zaircut.core.model.MediaType
import com.zaircut.core.model.ProjectCodec
import com.zaircut.core.model.TextContent
import com.zaircut.core.model.TextStyle
import com.zaircut.core.montage.AutoMontage
import com.zaircut.core.timeline.TimelineOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiHubScreen(onBack: () -> Unit, onTemplates: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val es = context.getString(R.string.lang_code) == "es"
    var info by remember { mutableStateOf<AiModule?>(null) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.ai_tools)) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item { Text(stringResource(R.string.ai_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp)) }
            items(AiCatalog.MODULES) { m ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clickable {
                    when (m.id) {
                        "instant", "automontage" -> onTemplates()
                        else -> if (m.mode == AiMode.REMOTE_CONFIGURED) onSettings() else info = m
                    }
                }) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (es) m.titleEs else m.titleEn, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            when (m.mode) {
                                AiMode.LOCAL -> Badge(stringResource(R.string.mode_local), Color(0xFF00C2B8))
                                AiMode.REMOTE_CONFIGURED -> Badge(stringResource(R.string.mode_remote), Color(0xFFFFB300))
                                AiMode.NEEDS_PROVIDER -> Badge(stringResource(R.string.mode_pending), Color(0xFF9E9E9E))
                            }
                        }
                        Text(if (es) m.detailEs else m.detailEn, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    info?.let { m ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text(if (es) m.titleEs else m.titleEn) },
            text = { Text((if (es) m.detailEs else m.detailEn) + "\n\n" + stringResource(if (m.mode == AiMode.LOCAL) R.string.ai_local_where else R.string.ai_pending_body)) },
            confirmButton = { TextButton(onClick = { info = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** Instant Mode / templates: pick media (+ optional music) -> storyboard -> editable project. */
data class TemplateSpec(val id: String, val title: Int, val aspectW: Int, val aspectH: Int, val seconds: Int, val beatsPerShot: Int, val filter: String?, val title2: Int?)

val TEMPLATES = listOf(
    TemplateSpec("reels", R.string.tpl_reels, 9, 16, 15, 2, "vivid", R.string.tpl_title_reels),
    TemplateSpec("shorts", R.string.tpl_shorts, 9, 16, 30, 2, null, null),
    TemplateSpec("stories", R.string.tpl_stories, 9, 16, 15, 4, "warm_sun", null),
    TemplateSpec("gaming", R.string.tpl_gaming, 16, 9, 30, 1, "night", R.string.tpl_title_gaming),
    TemplateSpec("travel", R.string.tpl_travel, 16, 9, 30, 4, "travel", R.string.tpl_title_travel),
    TemplateSpec("slides", R.string.tpl_slides, 16, 9, 40, 8, null, null),
    TemplateSpec("ads", R.string.tpl_ads, 1, 1, 15, 2, "vivid", R.string.tpl_title_ads),
)

class TemplatesViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ZairCutApp).container
    var template by mutableStateOf(TEMPLATES.first())
    var assets by mutableStateOf<List<MediaAsset>>(emptyList())
    var music by mutableStateOf<MediaAsset?>(null)
    var shots by mutableStateOf<List<AutoMontage.Shot>>(emptyList())
    var beats by mutableStateOf<List<Long>>(emptyList())
    var busy by mutableStateOf(false)
    var savedTemplates by mutableStateOf<List<File>>(emptyList())

    private val templatesDir get() = File(getApplication<Application>().filesDir, "templates").apply { mkdirs() }

    fun refreshSaved() {
        savedTemplates = templatesDir.listFiles()?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun setMedia(uris: List<Uri>) = viewModelScope.launch {
        busy = true
        assets = uris.mapNotNull { u -> c.probe.persistPermission(u); c.probe.probe(u) }
        shots = emptyList()
        busy = false
    }

    fun setMusic(uri: Uri) = viewModelScope.launch {
        c.probe.persistPermission(uri)
        music = c.probe.probe(uri, MediaType.AUDIO)
        shots = emptyList()
    }

    /** Local analysis: beats from the music and a motion/loudness score per second for each clip. */
    fun analyze() = viewModelScope.launch {
        busy = true
        val m = music
        beats = if (m != null) withContext(Dispatchers.Default) {
            AudioDecoder.decodeMono(getApplication(), Uri.parse(m.uri), maxSeconds = template.seconds + 5)?.let { BeatDetector.detect(it.samples, it.sampleRate).beatsUs } ?: emptyList()
        } else emptyList()
        val scores = HashMap<String, FloatArray>()
        for (a in assets.filter { it.type == MediaType.VIDEO }) {
            scores[a.id] = withContext(Dispatchers.IO) { motionScores(a) }
        }
        val target = minOf(template.seconds * 1_000_000L, assets.sumOf { if (it.type == MediaType.IMAGE) 3_000_000L else it.durationUs }.coerceAtLeast(3_000_000L))
        shots = AutoMontage.plan(assets, beats, AutoMontage.Options(targetDurationUs = target, beatsPerShot = template.beatsPerShot), scores)
        busy = false
    }

    private fun motionScores(a: MediaAsset): FloatArray {
        val seconds = (a.durationUs / 1_000_000L).toInt().coerceIn(1, 120)
        val out = FloatArray(seconds)
        var prev: IntArray? = null
        val audio = AudioDecoder.decodeMono(getApplication(), Uri.parse(a.uri), targetRate = 8000, maxSeconds = seconds)
        for (s in 0 until seconds) {
            val bmp: Bitmap? = FrameGrabber.grab(getApplication(), Uri.parse(a.uri), s * 1_000_000L + 500_000L, 48)
            val px = bmp?.let { FrameGrabber.pixels(it, 32) }
            var motion = 0f
            if (px != null && prev != null && prev.size == px.size) {
                var d = 0L
                for (i in px.indices) d += abs((px[i] and 0xFF) - (prev[i] and 0xFF)) + abs(((px[i] shr 8) and 0xFF) - ((prev[i] shr 8) and 0xFF))
                motion = (d.toFloat() / px.size / 255f).coerceIn(0f, 1f)
            }
            prev = px
            val loud = audio?.let { Waveform.rms(it.samples, s * it.sampleRate, (s + 1) * it.sampleRate) } ?: 0f
            out[s] = (motion * 0.7f + (loud * 3f).coerceAtMost(1f) * 0.3f)
        }
        return out
    }

    fun move(i: Int, d: Int) {
        val j = i + d
        if (j !in shots.indices) return
        shots = shots.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    fun remove(i: Int) {
        shots = shots.filterIndexed { k, _ -> k != i }
    }

    fun create(name: String, then: (String) -> Unit) = viewModelScope.launch {
        busy = true
        val t = template
        var p = c.projects.create(name, t.aspectW, t.aspectH)
        p = TimelineOps.addAssets(p, assets)
        p = AutoMontage.apply(p, shots, music, beats)
        if (t.filter != null) p = p.copy(tracks = p.tracks.map { tr -> tr.copy(clips = tr.clips.map { cl -> if (cl.isVisual) cl.copy(color = cl.color.copy(filterId = t.filter, filterIntensity = 0.8f)) else cl }) })
        t.title2?.let { res ->
            p = TimelineOps.addText(p, TextContent(getApplication<Application>().getString(res), TextStyle(size = 0.08f, strokeWidth = 2f, shadowRadius = 6f)), 0L, 2_500_000L)
        }
        c.projects.save(p)
        busy = false
        then(p.id)
    }

    /** "Save my own template": stores structure (durations, styles, texts) without media. */
    fun saveOwnTemplate(projectJson: String, name: String) {
        File(templatesDir, name.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json").writeText(projectJson)
        refreshSaved()
    }

    /** Applies a saved template: its visual slots are filled with the picked media in order. */
    fun applySaved(file: File, then: (String) -> Unit) = viewModelScope.launch {
        if (assets.isEmpty()) return@launch
        val tpl = ProjectCodec.decode(file.readText())
        var p = c.projects.create(tpl.name, tpl.canvas.aspectW, tpl.canvas.aspectH)
        p = p.copy(canvas = tpl.canvas, tracks = tpl.tracks, markers = tpl.markers, progressBar = tpl.progressBar, assets = emptyList())
        p = TimelineOps.addAssets(p, assets)
        var i = 0
        p = p.copy(tracks = p.tracks.map { tr ->
            tr.copy(clips = tr.clips.map { cl ->
                if (cl.kind == com.zaircut.core.model.ClipKind.VIDEO || cl.kind == com.zaircut.core.model.ClipKind.IMAGE) {
                    val a = assets[i++ % assets.size]
                    if (a.type == MediaType.IMAGE) cl.copy(kind = com.zaircut.core.model.ClipKind.IMAGE, assetId = a.id, sourceInUs = 0, sourceOutUs = cl.durationUs, speed = 1f, speedCurve = emptyList())
                    else cl.copy(kind = com.zaircut.core.model.ClipKind.VIDEO, assetId = a.id, sourceInUs = 0, sourceOutUs = minOf(a.durationUs, (cl.durationUs * cl.speed).toLong()))
                } else if (cl.kind == com.zaircut.core.model.ClipKind.AUDIO) cl.copy(assetId = null) else cl
            })
        })
        c.projects.save(TimelineOps.normalize(p))
        then(p.id)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val vm: TemplatesViewModel = viewModel()
    val context = LocalContext.current
    remember { vm.refreshSaved(); 0 }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { if (it.isNotEmpty()) vm.setMedia(it) }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::setMusic) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.templates)) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Text(stringResource(R.string.instant_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                SectionTitle(stringResource(R.string.category))
                ChipRow(TEMPLATES, vm.template, { context.getString(it.title) }) { vm.template = it; vm.shots = emptyList() }
                Text(stringResource(R.string.template_info, vm.template.aspectW, vm.template.aspectH, vm.template.seconds), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) { Text(stringResource(R.string.choose_media_n, vm.assets.size)) }
                    OutlinedButton(onClick = { pickMusic.launch(arrayOf("audio/*")) }) { Text(vm.music?.displayName?.take(18) ?: stringResource(R.string.choose_music)) }
                }
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::analyze, enabled = vm.assets.isNotEmpty() && !vm.busy) { Text(stringResource(R.string.generate_storyboard)) }
                    if (vm.busy) CircularProgressIndicator(Modifier.size(28.dp))
                }
                if (vm.shots.isNotEmpty()) SectionTitle(stringResource(R.string.storyboard_n, vm.shots.size))
            }
            itemsIndexed(vm.shots) { i, shot -> ShotRow(vm, i, shot) }
            if (vm.shots.isNotEmpty()) item {
                val name = stringResource(vm.template.title)
                Button(onClick = { vm.create(name, onOpen) }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp), enabled = !vm.busy) { Text(stringResource(R.string.create_editable_project)) }
            }
            if (vm.savedTemplates.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.my_templates)) }
                items(vm.savedTemplates) { f ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.nameWithoutExtension, modifier = Modifier.weight(1f))
                        TextButton(onClick = { vm.applySaved(f, onOpen) }, enabled = vm.assets.isNotEmpty()) { Text(stringResource(R.string.use)) }
                        TextButton(onClick = { f.delete(); vm.refreshSaved() }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun ShotRow(vm: TemplatesViewModel, i: Int, shot: AutoMontage.Shot) {
    val context = LocalContext.current
    val asset = vm.assets.firstOrNull { it.id == shot.assetId }
    val container = (context.applicationContext as ZairCutApp).container
    val bmp by produceState<Bitmap?>(null, shot) { value = asset?.let { container.thumbnails.frame(it, shot.sourceInUs + shot.durationUs / 2) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${i + 1}", modifier = Modifier.width(24.dp))
        bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(6.dp))) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(asset?.displayName ?: "", maxLines = 1, style = MaterialTheme.typography.bodySmall)
            Text(String.format("%.1f s", shot.durationUs / 1e6), style = MaterialTheme.typography.labelSmall)
        }
        IconButton(onClick = { vm.move(i, -1) }) { Icon(Icons.Filled.ArrowUpward, null) }
        IconButton(onClick = { vm.move(i, 1) }) { Icon(Icons.Filled.ArrowDownward, null) }
        IconButton(onClick = { vm.remove(i) }) { Icon(Icons.Filled.Close, null) }
    }
}
