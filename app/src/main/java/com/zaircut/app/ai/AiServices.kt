package com.zaircut.app.ai

import android.content.Context
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.zaircut.app.data.SettingsStore
import com.zaircut.core.json.Json
import com.zaircut.core.json.JsonObj
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** How a module runs. Shown in the UI before anything is uploaded or any credit is spent. */
enum class AiMode { LOCAL, REMOTE_CONFIGURED, NEEDS_PROVIDER }

data class AiModule(
    val id: String,
    val titleEs: String,
    val titleEn: String,
    val mode: AiMode,
    val detailEs: String,
    val detailEn: String,
)

/** Catalog is data, so new providers/templates can be added without touching the UI. */
object AiCatalog {
    val MODULES = listOf(
        AiModule("beats", "Ritmo (AI Beats)", "Beats (AI Beats)", AiMode.LOCAL,
            "Detecta pulsos en el dispositivo, crea marcadores editables y ajusta cortes al ritmo.", "Detects beats on device, creates editable markers and snaps cuts."),
        AiModule("automontage", "Montaje automático", "Auto montage", AiMode.LOCAL,
            "Heurística local: elige fragmentos por movimiento y volumen y los alinea al ritmo. Storyboard revisable.", "Local heuristic: picks segments by motion and loudness, aligned to the beat."),
        AiModule("instant", "Modo instantáneo", "Instant mode", AiMode.LOCAL,
            "Elige medios y música; genera un proyecto editable.", "Pick media and music; get an editable project."),
        AiModule("tts", "Texto a voz (dispositivo)", "Text to speech (device)", AiMode.LOCAL,
            "Usa las voces instaladas en Android. Sin internet y sin costo.", "Uses Android's installed voices. Offline, free."),
        AiModule("voicechanger", "Cambiador de voz", "Voice changer", AiMode.LOCAL,
            "Cambio de tono en el dispositivo (grave, monstruo, aguda, ardilla).", "On-device pitch shifting."),
        AiModule("ducking", "Atenuación automática", "Auto ducking", AiMode.LOCAL,
            "Baja la música cuando hay narración o voz grabada.", "Lowers music under narration."),
        AiModule("highlight", "Resaltado de palabras", "Word highlight", AiMode.LOCAL,
            "Heurística local (números, palabras largas o en mayúsculas). No es un modelo de IA.", "Local heuristic, not an AI model."),
        AiModule("emoji", "Emojis sugeridos", "Suggested emoji", AiMode.LOCAL,
            "Diccionario local español/inglés.", "Local Spanish/English dictionary."),
        AiModule("autocolor", "Color automático y paleta", "Auto color & palette", AiMode.LOCAL,
            "Corrección por estadísticas del fotograma y transferencia de paleta desde una imagen.", "Frame statistics and palette transfer."),
        AiModule("stt", "Subtítulos automáticos (voz a texto)", "Auto captions (speech to text)", AiMode.REMOTE_CONFIGURED,
            "Envía el audio a un servicio compatible con la API de OpenAI que tú configures (Whisper). Pide confirmación antes de subir.",
            "Sends audio to an OpenAI-compatible endpoint you configure. Asks before uploading."),
        AiModule("tts_cloud", "Texto a voz en la nube", "Cloud text to speech", AiMode.REMOTE_CONFIGURED,
            "Voces de un servicio compatible con OpenAI configurado por ti.", "Voices from your configured OpenAI-compatible endpoint."),
        AiModule("voiceclone", "Clonación de voz", "Voice cloning", AiMode.NEEDS_PROVIDER,
            "Requiere un proveedor con clonación y consentimiento de la persona dueña de la voz.", "Requires a provider and the voice owner's consent."),
        AiModule("music", "Música IA", "AI music", AiMode.NEEDS_PROVIDER, "Requiere un proveedor de generación musical.", "Requires a music generation provider."),
        AiModule("sfx", "Efectos de sonido IA", "AI sound effects", AiMode.NEEDS_PROVIDER, "Requiere un proveedor de generación de audio.", "Requires an audio generation provider."),
        AiModule("t2v", "Texto a video", "Text to video", AiMode.NEEDS_PROVIDER, "Requiere acceso autorizado a un modelo de video (p. ej. Veo vía Vertex AI).", "Requires an authorized video model."),
        AiModule("i2v", "Imagen a video", "Image to video", AiMode.NEEDS_PROVIDER, "Requiere un modelo de video. Modos: inspiración, mezcla, transformación, retrato.", "Requires a video model."),
        AiModule("story", "Historia a video", "Story to video", AiMode.NEEDS_PROVIDER, "Requiere modelo de texto + modelo de video.", "Requires text + video models."),
        AiModule("ad", "Video publicitario", "Product ad", AiMode.NEEDS_PROVIDER, "Requiere modelo de video y plantillas de marketing.", "Requires a video model."),
        AiModule("v2v", "Video a video", "Video to video", AiMode.NEEDS_PROVIDER, "Requiere modelo de edición de video.", "Requires a video editing model."),
        AiModule("remover", "Borrador de objetos", "Object remover", AiMode.NEEDS_PROVIDER, "Requiere modelo de inpainting de video.", "Requires a video inpainting model."),
        AiModule("cutout", "Recorte inteligente / retrato", "Smart cutout / portrait", AiMode.NEEDS_PROVIDER, "Pendiente: segmentación por fotograma integrada en el motor.", "Pending: per-frame segmentation in the engine."),
        AiModule("enhancer", "Mejora, escalado e interpolación", "Enhancer, upscale, interpolation", AiMode.NEEDS_PROVIDER, "Requiere modelo de superresolución/interpolación.", "Requires an upscaling model."),
        AiModule("camera", "Cámara IA (reencuadre)", "AI camera (reframe)", AiMode.NEEDS_PROVIDER, "Pendiente: detección de rostro/hablante por fotograma.", "Pending: per-frame face/speaker detection."),
        AiModule("speakers", "Detección de hablantes", "Speaker detection", AiMode.NEEDS_PROVIDER, "Requiere diarización (servicio remoto).", "Requires diarization."),
        AiModule("editspeech", "Editar habla", "Edit speech", AiMode.NEEDS_PROVIDER, "Requiere voz a texto + clonación de voz.", "Requires STT + voice cloning."),
        AiModule("denoise", "Reducción de ruido", "Noise reduction", AiMode.NEEDS_PROVIDER, "Pendiente: DSP local o servicio remoto.", "Pending."),
        AiModule("aishow", "AI Show (plantillas generativas)", "AI Show (generative templates)", AiMode.NEEDS_PROVIDER, "Requiere modelo de imagen/video.", "Requires an image/video model."),
    )
}

/** On-device TTS with the voices installed in Android (Google/Samsung engines). */
class LocalTts(context: Context) {
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready = status == TextToSpeech.SUCCESS }

    fun voices(): List<Voice> = try {
        tts.voices?.filter { !it.isNetworkConnectionRequired && (it.locale.language == "es" || it.locale.language == "en") }
            ?.sortedWith(compareBy({ it.locale.language }, { it.name })) ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    val isReady: Boolean get() = ready

    fun preview(text: String, voice: Voice?, rate: Float, pitch: Float) {
        voice?.let { tts.voice = it } ?: tts.setLanguage(Locale.getDefault())
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    fun stop() = tts.stop()

    suspend fun synthesize(text: String, voice: Voice?, rate: Float, pitch: Float, out: File): File = suspendCancellableCoroutine { cont ->
        voice?.let { tts.voice = it }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        val id = "tts_" + System.nanoTime()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == id && cont.isActive) cont.resume(out)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == id && cont.isActive) cont.resumeWithException(IllegalStateException("TTS error"))
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == id && cont.isActive) cont.resumeWithException(IllegalStateException("TTS error $errorCode"))
            }
        })
        val r = tts.synthesizeToFile(text, Bundle(), out, id)
        if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resumeWithException(IllegalStateException("TTS no disponible"))
        cont.invokeOnCancellation { tts.stop() }
    }

    fun shutdown() = tts.shutdown()
}

/** Voice-over recorder (AAC in MP4). */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    var file: File? = null
        private set
    private var startedAt = 0L

    fun start(out: File) {
        stop()
        @Suppress("DEPRECATION")
        val r = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioSamplingRate(48_000)
        r.setAudioEncodingBitRate(160_000)
        r.setAudioChannels(1)
        r.setOutputFile(out.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        file = out
        startedAt = System.currentTimeMillis()
    }

    fun amplitude(): Int = try { recorder?.maxAmplitude ?: 0 } catch (_: Exception) { 0 }

    val elapsedMs: Long get() = if (recorder != null) System.currentTimeMillis() - startedAt else 0L

    /** Returns the recorded file, or null if nothing usable was captured. */
    fun stop(): File? {
        val r = recorder ?: return null
        recorder = null
        return try {
            r.stop()
            file
        } catch (e: RuntimeException) {
            file?.delete()
            null
        } finally {
            r.release()
        }
    }
}

/**
 * Client for an OpenAI-compatible HTTP API configured by the user (their own key, or their own
 * proxy that holds shared credentials). No provider secret is embedded in the APK.
 */
class RemoteAi(private val settings: SettingsStore) {

    data class Word(val text: String, val startUs: Long, val endUs: Long)
    data class Transcript(val text: String, val segments: List<Triple<Long, Long, String>>, val words: List<Word>)

    val isConfigured: Boolean get() = settings.state.value.aiEndpoint.isNotBlank()
    val host: String get() = runCatching { URL(settings.state.value.aiEndpoint).host }.getOrDefault("")

    suspend fun transcribe(audio: File, language: String?): Transcript = withContext(Dispatchers.IO) {
        val boundary = "----zaircut" + System.nanoTime()
        val conn = open("audio/transcriptions")
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        DataOutputStream(conn.outputStream).use { out ->
            fun field(name: String, value: String) {
                out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes("\r\n")
            }
            field("model", settings.state.value.aiSttModel.ifBlank { "whisper-1" })
            field("response_format", "verbose_json")
            field("timestamp_granularities[]", "word")
            field("timestamp_granularities[]", "segment")
            if (!language.isNullOrBlank()) field("language", language)
            out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${audio.name}\"\r\nContent-Type: audio/mp4\r\n\r\n")
            audio.inputStream().use { it.copyTo(out) }
            out.writeBytes("\r\n--$boundary--\r\n")
        }
        val body = read(conn)
        val o = JsonObj.parse(body)
        val words = o.objs("words").map { Word(it.str("word"), (it.float("start") * 1_000_000).toLong(), (it.float("end") * 1_000_000).toLong()) }
        val segs = o.objs("segments").map { Triple((it.float("start") * 1_000_000).toLong(), (it.float("end") * 1_000_000).toLong(), it.str("text").trim()) }
        Transcript(o.str("text"), segs, words)
    }

    suspend fun speech(text: String, voice: String, out: File, model: String = settings.state.value.aiTtsModel): File = withContext(Dispatchers.IO) {
        val conn = open("audio/speech")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(Json.stringify(mapOf("model" to model, "voice" to voice, "input" to text, "response_format" to "mp3")).toByteArray()) }
        if (conn.responseCode !in 200..299) throw IllegalStateException(errorText(conn))
        conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
        out
    }

    private fun open(path: String): HttpURLConnection {
        val base = settings.state.value.aiEndpoint.trimEnd('/')
        require(base.startsWith("https://")) { "El servicio debe usar HTTPS" }
        val conn = URL("$base/$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 180_000
        settings.apiKey()?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        return conn
    }

    private fun read(conn: HttpURLConnection): String {
        if (conn.responseCode !in 200..299) throw IllegalStateException(errorText(conn))
        return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun errorText(conn: HttpURLConnection): String {
        val msg = try { conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } } catch (_: Exception) { null }
        // Never include request headers (they contain the key) in errors.
        return "HTTP ${conn.responseCode}: " + (msg?.take(300) ?: conn.responseMessage)
    }
}
