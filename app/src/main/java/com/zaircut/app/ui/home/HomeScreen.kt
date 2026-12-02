package com.zaircut.app.ui.home

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zaircut.app.R
import com.zaircut.app.ZairCutApp
import com.zaircut.app.data.ProjectSummary
import com.zaircut.app.ui.ChipRow
import com.zaircut.app.ui.ToolButton
import com.zaircut.app.ui.ToolRow
import com.zaircut.app.ui.formatTime
import com.zaircut.core.model.Canvas
import com.zaircut.core.timeline.TimelineOps
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

enum class SortMode { RECENT, NAME, DURATION }

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as ZairCutApp).container
    var projects by mutableStateOf<List<ProjectSummary>>(emptyList())
        private set
    var sort by mutableStateOf(SortMode.RECENT)
    var message by mutableStateOf<String?>(null)

    fun refresh() = viewModelScope.launch { projects = c.projects.list() }

    val sorted: List<ProjectSummary>
        get() = when (sort) {
            SortMode.RECENT -> projects.sortedByDescending { it.updatedAt }
            SortMode.NAME -> projects.sortedBy { it.name.lowercase() }
            SortMode.DURATION -> projects.sortedByDescending { it.durationUs }
        }

    fun create(name: String, w: Int, h: Int, then: (String) -> Unit) = viewModelScope.launch {
        then(c.projects.create(name, w, h).id)
    }

    /** "Import and edit": creates a project with the picked media already on the timeline. */
    fun createWithMedia(name: String, uris: List<Uri>, then: (String) -> Unit) = viewModelScope.launch {
        val assets = uris.mapNotNull { u -> c.probe.persistPermission(u); c.probe.probe(u) }
        val first = assets.firstOrNull { it.displayWidth > 0 }
        val (w, h) = if (first != null && first.displayWidth > first.displayHeight) 16 to 9 else 9 to 16
        val p = c.projects.create(name, w, h)
        c.projects.save(TimelineOps.insertIntoMain(p, assets))
        then(p.id)
    }

    fun rename(id: String, name: String) = viewModelScope.launch { c.projects.rename(id, name); refresh() }
    fun duplicate(id: String, suffix: String) = viewModelScope.launch { c.projects.duplicate(id, suffix); refresh() }
    fun delete(id: String) = viewModelScope.launch { c.projects.delete(id); refresh() }

    fun exportPackage(id: String, target: Uri) = viewModelScope.launch {
        try {
            val l = c.projects.load(id)
            c.projects.exportPackage(l.autosave ?: l.saved ?: return@launch, target)
            message = getApplication<Application>().getString(R.string.msg_saved)
        } catch (e: Exception) {
            message = e.message
        }
    }

    fun importPackage(uri: Uri, then: (String) -> Unit) = viewModelScope.launch {
        try {
            then(c.projects.importPackage(uri).id)
        } catch (e: Exception) {
            message = e.message
        }
    }

    fun backup(id: String) = viewModelScope.launch {
        val tree = c.settings.state.value.backupTreeUri ?: run {
            message = getApplication<Application>().getString(R.string.msg_backup_folder_missing)
            return@launch
        }
        try {
            val l = c.projects.load(id)
            c.projects.backupTo(Uri.parse(tree), l.autosave ?: l.saved ?: return@launch)
            message = getApplication<Application>().getString(R.string.msg_backup_done)
        } catch (e: Exception) {
            message = e.message
        }
    }
}

private data class ToolEntry(val title: Int, val help: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector, val action: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    onAi: () -> Unit,
    onTemplates: () -> Unit,
    onResources: () -> Unit,
) {
    val vm: HomeViewModel = viewModel()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.refresh() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snackbar.showSnackbar(it); vm.message = null } }
    var showNew by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<ProjectSummary?>(null) }
    var packageTarget by remember { mutableStateOf<String?>(null) }
    val defaultName = stringResource(R.string.new_project_name)

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.createWithMedia(defaultName, uris, onOpen)
    }
    val importPkg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.importPackage(u, onOpen) } }
    val exportPkg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u ->
        val id = packageTarget
        if (u != null && id != null) vm.exportPackage(id, u)
    }

    val tools = listOf(
        ToolEntry(R.string.new_project, R.string.help_new_project, Icons.Filled.AddBox) { showNew = true },
        ToolEntry(R.string.import_and_edit, R.string.help_import, Icons.Filled.PhotoLibrary) { pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        ToolEntry(R.string.templates, R.string.help_templates, Icons.Filled.AutoAwesomeMosaic, onTemplates),
        ToolEntry(R.string.ai_tools, R.string.help_ai, Icons.Filled.AutoAwesome, onAi),
        ToolEntry(R.string.open_package, R.string.help_package, Icons.Filled.Unarchive) { importPkg.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
        ToolEntry(R.string.resources, R.string.help_resources, Icons.Filled.Inventory2, onResources),
        ToolEntry(R.string.settings, R.string.help_settings, Icons.Filled.Settings, onSettings),
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("ZairCut", fontWeight = FontWeight.Black) },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Button(onClick = { showNew = true }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(64.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.new_project), style = MaterialTheme.typography.titleMedium)
                }
                ToolRow { tools.drop(1).forEach { t -> ToolButton(t.icon, stringResource(t.title), onClick = t.action) } }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, placeholder = { Text(stringResource(R.string.search_tools)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (query.isNotBlank()) {
                val q = query.trim().lowercase()
                val matches = tools.filter { context.getString(it.title).lowercase().contains(q) || context.getString(it.help).lowercase().contains(q) }
                items(matches) { t ->
                    Row(Modifier.fillMaxWidth().clickable(onClick = t.action).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(t.icon, null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(stringResource(t.title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(t.help), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                item { Text(stringResource(R.string.search_editor_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.recent_projects), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                }
                ChipRow(SortMode.entries, vm.sort, { context.getString(when (it) { SortMode.RECENT -> R.string.sort_recent; SortMode.NAME -> R.string.sort_name; SortMode.DURATION -> R.string.sort_duration }) }) { vm.sort = it }
            }
            if (vm.projects.isEmpty()) {
                item { Text(stringResource(R.string.no_projects), modifier = Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
            }
            items(vm.sorted, key = { it.id }) { p ->
                ProjectCard(p, onOpen = { onOpen(p.id) }, onRename = { renameTarget = p }, onDuplicate = { vm.duplicate(p.id, context.getString(R.string.copy_suffix)) },
                    onDelete = { deleteTarget = p }, onPackage = { packageTarget = p.id; exportPkg.launch(p.name + ".zaircut") }, onBackup = { vm.backup(p.id) })
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    if (showNew) NewProjectDialog(defaultName, onDismiss = { showNew = false }) { name, w, h ->
        showNew = false
        vm.create(name, w, h, onOpen)
    }
    renameTarget?.let { t ->
        var name by remember(t.id) { mutableStateOf(t.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(t.id, name); renameTarget = null }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.delete_project_q)) },
            text = { Text(stringResource(R.string.delete_project_body, t.name)) },
            confirmButton = { TextButton(onClick = { vm.delete(t.id); deleteTarget = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ProjectCard(p: ProjectSummary, onOpen: () -> Unit, onRename: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit, onPackage: () -> Unit, onBackup: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val thumb = remember(p.thumb?.lastModified()) { p.thumb?.let { BitmapFactory.decodeFile(it.absolutePath) } }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable(onClick = onOpen)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 96.dp, height = 72.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                if (thumb != null) Image(thumb.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Filled.Movie, null)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.updatedAt)), style = MaterialTheme.typography.bodySmall)
                Text(formatTime(p.durationUs) + " · " + p.aspect, style = MaterialTheme.typography.bodySmall)
                if (p.hasRecovery) Text(stringResource(R.string.has_recovery), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.export_package)) }, onClick = { menu = false; onPackage() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.backup_cloud)) }, onClick = { menu = false; onBackup() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun NewProjectDialog(defaultName: String, onDismiss: () -> Unit, onCreate: (String, Int, Int) -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    var aspect by remember { mutableStateOf(9 to 16) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_project)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) })
                Text(stringResource(R.string.aspect_ratio))
                ChipRow(Canvas.PRESETS, aspect, { "${it.first}:${it.second}" }) { aspect = it }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.ifBlank { defaultName }, aspect.first, aspect.second) }) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
