package com.zaircut.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zaircut.app.BuildConfig
import com.zaircut.app.R
import com.zaircut.app.ZairCutApp
import com.zaircut.app.data.ThemeMode
import com.zaircut.app.engine.TimelineOverlay
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.SectionTitle
import com.zaircut.app.ui.ToggleRow
import com.zaircut.core.color.Filters
import com.zaircut.core.export.ExportPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as ZairCutApp).container
    val s by container.settings.state.collectAsState()
    var endpoint by remember { mutableStateOf(s.aiEndpoint) }
    var key by remember { mutableStateOf("") }
    var sttModel by remember { mutableStateOf(s.aiSttModel) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            container.settings.update { it.copy(backupTreeUri = uri.toString()) }
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.settings)) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.language))
            ChipRow(listOf("", "es", "en"), s.language, { when (it) { "es" -> "Español"; "en" -> "English"; else -> context.getString(R.string.system) } }) { l ->
                container.settings.update { it.copy(language = l) }
            }
            SectionTitle(stringResource(R.string.theme))
            ChipRow(ThemeMode.entries, s.theme, { context.getString(when (it) { ThemeMode.SYSTEM -> R.string.system; ThemeMode.LIGHT -> R.string.light; ThemeMode.DARK -> R.string.dark }) }) { t ->
                container.settings.update { it.copy(theme = t) }
            }
            ToggleRow(stringResource(R.string.large_text), s.largeText) { v -> container.settings.update { it.copy(largeText = v) } }
            SectionTitle(stringResource(R.string.editing))
            ToggleRow(stringResource(R.string.copy_media), s.copyMediaOnImport) { v -> container.settings.update { it.copy(copyMediaOnImport = v) } }
            ToggleRow(stringResource(R.string.ripple_sync), s.rippleSync) { v -> container.settings.update { it.copy(rippleSync = v) } }

            SectionTitle(stringResource(R.string.cloud_backup))
            Text(s.backupTreeUri?.let { Uri.parse(it).lastPathSegment } ?: stringResource(R.string.not_configured), modifier = Modifier.padding(horizontal = 16.dp))
            OutlinedButton(onClick = { pickTree.launch(null) }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.choose_backup_folder)) }
            Text(stringResource(R.string.cloud_backup_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))

            SectionTitle(stringResource(R.string.ai_services))
            OutlinedTextField(endpoint, { endpoint = it }, label = { Text(stringResource(R.string.ai_endpoint)) }, singleLine = true,
                placeholder = { Text("https://tu-servidor.example/v1") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            OutlinedTextField(sttModel, { sttModel = it }, label = { Text(stringResource(R.string.ai_stt_model)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            OutlinedTextField(key, { key = it }, label = { Text(stringResource(if (s.aiHasKey) R.string.ai_key_saved else R.string.ai_key)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(16.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    container.settings.update { it.copy(aiEndpoint = endpoint, aiSttModel = sttModel) }
                    if (key.isNotBlank()) container.settings.setApiKey(key)
                    key = ""
                }) { Text(stringResource(R.string.save)) }
                OutlinedButton(onClick = { container.settings.setApiKey(null) }) { Text(stringResource(R.string.remove_key)) }
            }
            Text(stringResource(R.string.ai_privacy_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            Text("ZairCut ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(16.dp))
        }
    }
}

/** Resource library (own assets and licenses) + storage management. Clearing caches never deletes projects. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourcesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as ZairCutApp).container
    val scope = rememberCoroutineScope()
    var projectsBytes by remember { mutableLongStateOf(0L) }
    var thumbsBytes by remember { mutableLongStateOf(0L) }
    var exportsBytes by remember { mutableLongStateOf(0L) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(refresh) {
        withContext(Dispatchers.IO) {
            projectsBytes = container.projects.projectsBytes()
            thumbsBytes = container.thumbnails.cacheBytes()
            exportsBytes = (context.getExternalFilesDir(null)?.let { File(it, "exports") })?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
            cacheBytes = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.resources)) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.storage))
            Text(stringResource(R.string.storage_projects, ExportPlanner.formatBytes(projectsBytes)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Text(stringResource(R.string.storage_cache, ExportPlanner.formatBytes(cacheBytes)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Text(stringResource(R.string.storage_thumbs, ExportPlanner.formatBytes(thumbsBytes)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Text(stringResource(R.string.storage_exports, ExportPlanner.formatBytes(exportsBytes)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch(Dispatchers.IO) {
                        container.thumbnails.clear()
                        container.luts.clear()
                        com.zaircut.app.engine.OverlayRenderer.clearCaches()
                        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                        refresh++
                    }
                }) { Text(stringResource(R.string.clear_cache)) }
                OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { container.exporter.clearExports(); refresh++ } }) { Text(stringResource(R.string.clear_exports)) }
            }
            Text(stringResource(R.string.clear_cache_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))

            SectionTitle(stringResource(R.string.library))
            Text(stringResource(R.string.library_filters, Filters.ALL.size, Filters.CATEGORIES.joinToString()), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(stringResource(R.string.library_curves), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(stringResource(R.string.library_stickers), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(stringResource(R.string.library_fonts), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(stringResource(R.string.library_music), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            SectionTitle(stringResource(R.string.licenses))
            Text(stringResource(R.string.licenses_body), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        }
    }
}
