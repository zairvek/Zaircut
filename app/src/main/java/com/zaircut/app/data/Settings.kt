package com.zaircut.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.zaircut.core.export.VideoCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val language: String = "", // "" = system, "es", "en"
    val exportShortSide: Int = 1080,
    val exportFps: Int = 30,
    val exportCodec: VideoCodec = VideoCodec.H264,
    val copyMediaOnImport: Boolean = false,
    val rippleSync: Boolean = true,
    val aiEndpoint: String = "",
    /** whisper-1 is retired by OpenAI on 2027-02-26; set the replacement model your service offers. */
    val aiSttModel: String = "whisper-1",
    val aiTtsModel: String = "gpt-4o-mini-tts",
    val aiHasKey: Boolean = false,
    val backupTreeUri: String? = null,
    val largeText: Boolean = false,
)

/** Plain preferences + an encrypted slot for a personal API key (never logged, never in the APK). */
class SettingsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secure = SecureStore(context)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettings> = _state

    private fun read() = AppSettings(
        theme = runCatching { ThemeMode.valueOf(prefs.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM),
        language = prefs.getString("language", "") ?: "",
        exportShortSide = prefs.getInt("exportShortSide", 1080),
        exportFps = prefs.getInt("exportFps", 30),
        exportCodec = runCatching { VideoCodec.valueOf(prefs.getString("exportCodec", "H264")!!) }.getOrDefault(VideoCodec.H264),
        copyMediaOnImport = prefs.getBoolean("copyMedia", false),
        rippleSync = prefs.getBoolean("rippleSync", true),
        aiEndpoint = prefs.getString("aiEndpoint", "") ?: "",
        aiSttModel = prefs.getString("aiSttModel", "whisper-1") ?: "whisper-1",
        aiTtsModel = prefs.getString("aiTtsModel", "gpt-4o-mini-tts") ?: "gpt-4o-mini-tts",
        aiHasKey = secure.get("aiKey") != null,
        backupTreeUri = prefs.getString("backupTree", null),
        largeText = prefs.getBoolean("largeText", false),
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val n = f(_state.value)
        prefs.edit()
            .putString("theme", n.theme.name).putString("language", n.language)
            .putInt("exportShortSide", n.exportShortSide).putInt("exportFps", n.exportFps).putString("exportCodec", n.exportCodec.name)
            .putBoolean("copyMedia", n.copyMediaOnImport).putBoolean("rippleSync", n.rippleSync)
            .putString("aiEndpoint", n.aiEndpoint.trim()).putString("aiSttModel", n.aiSttModel.trim()).putString("aiTtsModel", n.aiTtsModel.trim()).putString("backupTree", n.backupTreeUri).putBoolean("largeText", n.largeText)
            .apply()
        if (n.language != _state.value.language) applyLanguage(n.language)
        _state.value = n.copy(aiHasKey = secure.get("aiKey") != null)
    }

    fun setApiKey(key: String?) {
        if (key.isNullOrBlank()) secure.remove("aiKey") else secure.put("aiKey", key.trim())
        _state.value = _state.value.copy(aiHasKey = !key.isNullOrBlank())
    }

    /** Only the AI client reads the key, right before a request the user confirmed. */
    internal fun apiKey(): String? = secure.get("aiKey")

    companion object {
        fun applyLanguage(tag: String) {
            AppCompatDelegate.setApplicationLocales(if (tag.isBlank()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
        }
    }
}

/** AES-256-GCM with a non-exportable Android Keystore key. */
class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("secure", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }

    fun put(name: String, value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? {
        val raw = prefs.getString(name, null) ?: return null
        return try {
            val (iv, data) = raw.split(":").let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    fun remove(name: String) = prefs.edit().remove(name).apply()

    private companion object {
        const val ALIAS = "zaircut_secure_v1"
    }
}
