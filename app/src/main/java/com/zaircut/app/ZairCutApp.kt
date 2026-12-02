package com.zaircut.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.zaircut.app.ai.RemoteAi
import com.zaircut.app.data.ProjectRepository
import com.zaircut.app.data.SettingsStore
import com.zaircut.app.engine.CompositionFactory
import com.zaircut.app.engine.ExportEngine
import com.zaircut.app.engine.LutCache
import com.zaircut.app.media.MediaProbe
import com.zaircut.app.media.Thumbnails

/** Process-wide services (simple manual dependency injection). */
class AppContainer(app: Application) {
    val settings = SettingsStore(app)
    val projects = ProjectRepository(app)
    val probe = MediaProbe(app)
    val thumbnails = Thumbnails(app)
    val luts = LutCache(app)
    val compositions = CompositionFactory(app, luts)
    val exporter = ExportEngine(app, compositions)
    val remoteAi = RemoteAi(settings)
}

class ZairCutApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(EXPORT_CHANNEL, getString(R.string.notif_channel_export), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val EXPORT_CHANNEL = "export"
    }
}
