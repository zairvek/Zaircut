# Servicios de IA: qué es local, qué usa internet y cuánto cuesta

Regla de la app: nada se envía a internet sin una confirmación explícita, y ninguna clave de proveedor va dentro de la APK.

## Funciona en el teléfono, sin internet ni costo

| Función | Cómo funciona |
|---|---|
| Ritmo (AI Beats) | Flujo espectral (FFT 1024) + autocorrelación con corrección de octava; marcadores editables y ajuste de cortes. |
| Montaje automático / Instant Mode | Puntuación por segundo de movimiento (diferencia de fotogramas a 32 px) y volumen; cortes alineados a los pulsos; storyboard revisable. Es una heurística, no un modelo generativo. |
| Texto a voz | `TextToSpeech` de Android con las voces instaladas (Google o Samsung). |
| Cambio de voz | Cambio de tono con Sonic (4 preajustes). |
| Atenuación de música bajo la voz | Envolvente con ataque y liberación sobre pistas de voz en off o TTS. |
| Normalización | Ganancia de pico por clip. |
| Color automático y paleta | Estadísticas del fotograma; transferencia Reinhard horneada en un LUT `.cube`. |
| Resaltado de palabras y emojis | Heurística y diccionario es/en. La interfaz los presenta como locales, no como IA. |

## Servicio configurable (compatible con la API de OpenAI)

En **Ajustes › Servicios de IA** se escribe la URL base (`https://.../v1`) y, opcionalmente, una clave personal. Para claves compartidas se recomienda un servidor intermedio propio que añada la credencial; la app solo conoce la URL del servidor.

| Función | Endpoint | Modelo por defecto | Costo de referencia |
|---|---|---|---|
| Subtítulos automáticos | `POST /audio/transcriptions` (multipart, `verbose_json`, marcas por palabra) | `whisper-1` (configurable) | OpenAI: whisper-1 0,006 USD/min; gpt-transcribe 0,0045 USD/min (precios publicados, verificar antes de usar). OpenAI anunció la retirada de whisper-1 el 26/02/2027: cambia el modelo en Ajustes. |
| Texto a voz en la nube | `POST /audio/speech` | `gpt-4o-mini-tts` | Según tarifa vigente del proveedor. |

Qué se sube: solo el audio del primer clip con sonido (no el video). El contenido remoto se gestiona y borra en la cuenta del proveedor; la app no guarda copias remotas.

## Pendiente: necesita proveedor con acceso autorizado

No se simulan. Para integrarlas hace falta una cuenta con el proveedor, aceptar sus condiciones y presupuesto.

| Módulo | Proveedor posible | Costo de referencia (verificar) |
|---|---|---|
| Texto a video, imagen a video, historia a video, video publicitario | Google Veo 3.1 (Gemini API / Vertex AI) | Veo 3.1 Lite ≈0,05–0,08 USD/s; Veo 3.1 Fast ≈0,10–0,30 USD/s; Veo 3.1 ≈0,40 USD/s (1080p) y 0,60 USD/s (4K). |
| Música IA | ElevenLabs Music | ≈0,30 USD/min por API |
| Efectos de sonido IA | ElevenLabs Sound Effects | ≈0,12 USD por generación |
| Clonación de voz | ElevenLabs (Instant Voice Cloning desde el plan Starter) | desde 6 USD/mes; requiere consentimiento de la persona dueña de la voz |
| Recorte inteligente / retrato | ML Kit Selfie Segmentation (local, gratis) integrado por fotograma | 0; trabajo pendiente en el motor |
| Retoque facial, cámara IA, seguimiento | Detector facial/rastreador por fotograma | 0 local; trabajo pendiente |
| Borrador de objetos, video a video, mejora/escalado | Modelos de inpainting, edición o superresolución | variable |
| Detección de hablantes, editar habla | Servicio con diarización + clonación | variable |

Filmora móvil integra Veo dentro de su propio servicio. ZairCut no presupone acceso a servicios internos de Filmora.

## Fuentes de precios

- OpenAI API pricing: https://developers.openai.com/api/docs/pricing
- Retirada de whisper-1 (resumen): https://www.cekura.ai/blogs/whisper-api-pricing
- Veo 3.1 (tabla por segundo): https://the-decoder.com/?p=33867 y https://developers.googleblog.com/id/veo-3-and-veo-3-fast-new-pricing-new-configurations-and-better-resolution
- ElevenLabs API pricing: https://elevenlabs.io/pricing/api y https://developer.puter.com/tutorials/elevenlabs-api-pricing/
