# Arquitectura de ZairCut

## Capas

```
app (Android, Kotlin, Compose)
 ├─ ui/          Pantallas y ViewModels (estado con Compose, corrutinas)
 ├─ engine/      CompositionFactory, shaders, TimelineOverlay, ExportEngine, ExportService
 ├─ data/        ProjectRepository (disco), SettingsStore + SecureStore (Keystore)
 ├─ media/       MediaProbe, Thumbnails, FrameGrabber, AudioDecoder
 └─ ai/          Catálogo de módulos, TTS local, grabadora, cliente remoto compatible OpenAI
core (Kotlin/JVM puro, sin Android)
 ├─ model/       Project, Track, Clip, MediaAsset… + ProjectCodec (JSON versionado)
 ├─ timeline/    TimelineOps (operaciones puras) + History (deshacer/rehacer)
 ├─ anim/        Keyframes, easing, animaciones de entrada/salida/continuas
 ├─ speed/       Curvas de velocidad (integración exacta y segmentos)
 ├─ color/       Pipeline de color → LUT 3D, lector/escritor .cube, transferencia de paleta, filtros
 ├─ audio/       Ritmo (flujo espectral + autocorrelación), formas de onda, envolventes, VAD
 ├─ subtitle/    SRT/VTT
 ├─ export/      Bitrate, tamaño, tiempo restante, espacio
 ├─ gif/         Codificador GIF89a
 └─ montage/     Montaje por ritmo (Instant Mode) y heurísticas de subtítulos
```

`core` no depende de Android, así que la lógica de edición se prueba en cualquier JVM.

## Edición no destructiva

El proyecto es un árbol de objetos inmutables. Cada edición crea un proyecto nuevo con `TimelineOps`; `History` guarda instantáneas (comparten la mayor parte de la memoria) y agrupa los gestos continuos en un solo paso de deshacer. Los archivos originales nunca se escriben. Los archivos generados (voz en off, fotogramas congelados, LUT de paleta, fuentes) se guardan dentro de la carpeta del proyecto.

## Línea de tiempo

- Pista **MAIN** magnética: clips contiguos desde 0.
- Pistas **OVERLAY** (PiP), **TEXT** (títulos, subtítulos, stickers) y **AUDIO** con posición libre y sin solapes dentro de una pista; si no cabe, se crea una capa nueva.
- El orden de la lista de pistas es el orden visual (arriba = encima).
- **Sincronía**: si un clip principal cambia de duración, los elementos de otras pistas y los marcadores posteriores se desplazan lo mismo (configurable).

## Motor de render (Media3 1.11.1)

`CompositionFactory` convierte el proyecto en una `Composition`. La misma composición alimenta la vista previa (`CompositionPlayer`) y la exportación (`Transformer`); por eso lo que se ve es lo que se exporta.

1. **Capa única** (caso habitual): una secuencia de video con la pista principal más secuencias de audio. Cada elemento lleva recorte → LUT de color → croma/mosaico/máscara → `Presentation` al tamaño del lienzo → `MatrixTransformation` con los keyframes.
2. **Multicapa** (PiP, fondo de color/imagen/desenfocado, opacidad, máscaras o croma en la pista principal): secuencias ordenadas de arriba abajo. La primera es una imagen transparente que fija la duración y los fotogramas por segundo de salida (el compositor de Media3 toma el tiempo de la primera entrada y la dibuja encima). Cada capa se rellena con huecos hasta el final; `VideoCompositorSettings` pone alfa 0 en los huecos y aplica la opacidad por fotograma. El fondo desenfocado se calcula a ¼ de resolución.
3. **Textos, subtítulos, stickers, barra de progreso y marca de agua**: `TimelineOverlay`, un `BitmapOverlay` a tamaño de lienzo que solo se redibuja cuando cambia lo visible.
4. **Audio**: `GainProcessor` con la envolvente (volumen, fundidos, ducking), `ChannelMixingAudioProcessor` para ganancia > 100 %, `SonicAudioProcessor` para el cambio de voz, `SpeedParameters` con conservación de tono.
5. **Curvas de velocidad**: el núcleo integra 1/velocidad para obtener la duración exacta; el motor usa 32 segmentos de velocidad constante cuya suma coincide con esa duración.

Supuestos verificados en el código fuente de Media3 1.11.1: los efectos de cada elemento reciben marcas de tiempo de la secuencia (por eso cada secuencia se construye con huecos desde 0); el compositor dibuja la primera entrada encima; los huecos de video son fotogramas negros a 30 fps. Deben comprobarse en el teléfono (ver `PRUEBAS.md`).

## Edición directa en la vista previa (0.2)

- `ui/editor/CanvasEditLayer.kt` dibuja el marco del elemento seleccionado y procesa los gestos: tocar para seleccionar (textos y stickers primero, luego capas, luego el clip principal), arrastrar, dos dedos para escalar y girar, asa inferior derecha para escalar y girar con un dedo, asa lateral para el ancho del texto, botones de borrar, duplicar y editar. Ajusta al centro del lienzo y a múltiplos de 45° con vibración.
- Mientras el dedo está apoyado, el elemento se oculta en el video y se dibuja una copia en la capa de Compose con el mismo `OverlayRenderer` de la exportación (para videos e imágenes, con un fotograma extraído). Así sigue al dedo a la tasa de refresco de la pantalla. Al soltar se guarda un solo paso de deshacer.
- `engine/LiveState.kt`: la vista previa lee transformaciones, fotogramas clave, animaciones, textos, stickers, máscaras, croma, mosaico e intensidades de efectos en cada fotograma. Si la estructura de la composición no cambió (`CompositionFactory.structureKey`), basta con volver a dibujar el fotograma actual en lugar de reconstruir la composición. ExoPlayer ignora un salto a la posición actual, por eso el refresco alterna 1 ms.

## Efectos, transiciones y animaciones (0.2)

- `engine/FxShaders.kt`: 32 efectos y 18 transiciones en GLSL ES 1.00. Los efectos reciben el tiempo desde el inicio del clip y la intensidad; las transiciones, el progreso a través del corte.
- Transiciones sin solapamiento: la mitad de la duración se aplica al final del clip anterior y la otra mitad al inicio del siguiente (`TimelineOps.transitionWindows`), así la duración total no cambia. El fundido cruzado real necesita solapar dos clips y está pendiente.
- Animaciones de clip (`Keyframes.animState`): posición, escala, giro y volteo en la `MatrixTransformation`; opacidad, desenfoque, glitch y revelado en un shader propio. Textos y stickers usan el mismo estado en el `OverlayRenderer`.
- Audio: las pistas visuales son secuencias solo de video; el sonido de sus clips va en secuencias solo de audio. Evita una carrera de Media3 1.11 cuando una secuencia que no es la primera empieza con una foto y declara audio.

## Persistencia

`projects/<id>/project.json` (+ `.bak`), `autosave.json`, `thumb.jpg` y `media/`. Escritura atómica (archivo temporal + `fsync` + renombrar). `formatVersion` permite migraciones; un archivo de una versión más nueva se rechaza en vez de dañarse. Paquete `.zaircut` = ZIP con `project.json` y los medios (URIs reescritas a `pkg:`), con protección contra rutas `..`.

## Exportación

`ExportEngine` comprueba espacio (estimación ×2 + margen), construye una composición nueva, usa `DefaultEncoderFactory` con bitrate y alternativa automática, consulta el progreso cada 300 ms, calcula el tiempo restante y copia el resultado a `MediaStore` (Movies/Music/Pictures › ZairCut). `ExportService` mantiene el proceso en primer plano con notificación de progreso. Cancelar o fallar solo borra el archivo temporal. El GIF se obtiene renderizando un MP4 pequeño y codificándolo con el codificador propio.

## Seguridad y privacidad

Sin secretos en la APK. La URL del servicio de IA y la clave personal opcional las pone el usuario; la clave se cifra con AES-GCM y una llave no exportable del Android Keystore y no aparece en errores. Cada subida pide confirmación. Permisos de micrófono y notificaciones se piden al usarse; la cámara se usa a través de la app de cámara del sistema.
