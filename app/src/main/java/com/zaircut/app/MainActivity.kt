package com.zaircut.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.zaircut.app.ui.ZairCutTheme
import com.zaircut.app.ui.ai.AiHubScreen
import com.zaircut.app.ui.ai.TemplatesScreen
import com.zaircut.app.ui.editor.EditorScreen
import com.zaircut.app.ui.export.ExportScreen
import com.zaircut.app.ui.home.HomeScreen
import com.zaircut.app.ui.settings.ResourcesScreen
import com.zaircut.app.ui.settings.SettingsScreen
import com.zaircut.core.timeline.TimelineOps
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val pendingOpen = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleShare(intent)
        val container = (application as ZairCutApp).container
        setContent {
            val settings by container.settings.state.collectAsState()
            ZairCutTheme(settings.theme, settings.largeText) {
                val nav = rememberNavController()
                val open by pendingOpen
                LaunchedEffect(open) {
                    open?.let {
                        nav.navigate("editor/$it")
                        pendingOpen.value = null
                    }
                }
                AppNav(nav)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Media shared from the gallery or another app opens directly as a new project. */
    private fun handleShare(intent: Intent?) {
        intent ?: return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_SEND_MULTIPLE -> (
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                ) ?: emptyList()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        val c = (application as ZairCutApp).container
        lifecycleScope.launch {
            val assets = uris.mapNotNull { c.probe.probe(it) }
            if (assets.isEmpty()) return@launch
            val first = assets.first()
            val (w, h) = if (first.displayWidth > first.displayHeight) 16 to 9 else 9 to 16
            val p = c.projects.create(getString(R.string.new_project_name), w, h)
            c.projects.save(TimelineOps.insertIntoMain(p, assets))
            pendingOpen.value = p.id
        }
    }
}

@Composable
private fun AppNav(nav: NavHostController) {
    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onOpen = { nav.navigate("editor/$it") },
                onSettings = { nav.navigate("settings") },
                onAi = { nav.navigate("ai") },
                onTemplates = { nav.navigate("templates") },
                onResources = { nav.navigate("resources") },
            )
        }
        composable("editor/{id}") { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            EditorScreen(id, onBack = { nav.popBackStack() }, onExport = { nav.navigate("export/$it") })
        }
        composable("export/{id}") { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            ExportScreen(id, onBack = { nav.popBackStack() })
        }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
        composable("resources") { ResourcesScreen(onBack = { nav.popBackStack() }) }
        composable("ai") { AiHubScreen(onBack = { nav.popBackStack() }, onTemplates = { nav.navigate("templates") }, onSettings = { nav.navigate("settings") }) }
        composable("templates") {
            TemplatesScreen(onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("editor/$id") { popUpTo("home") } })
        }
    }
}
