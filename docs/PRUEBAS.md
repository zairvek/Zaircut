# Pruebas y evidencias

## Qué está comprobado

| Prueba | Dónde | Resultado |
|---|---|---|
| 53 pruebas unitarias del núcleo (incluye formato 0.2, transiciones, 33 animaciones, Ken Burns) | JVM local y GitHub Actions | Pasan |
| Compilación de la APK release con R8 y firma de prueba | GitHub Actions | Compila; la APK, `SHA256SUMS.txt` y `signature.txt` se publican en Releases (`build-N`). |
| Firma de la APK | `apksigner verify --print-certs` en CI | `signature.txt` en el release. |

## Prueba de extremo a extremo en emulador (Android 14, API 34, x86_64)

`app/src/androidTest/.../EndToEndTest.kt` corre en cada `push` en el job `emulator-e2e` de GitHub Actions. Construye proyectos con las operaciones reales del núcleo, los previsualiza con `CompositionPlayer` y los exporta con `Transformer` (códec por software `c2.android.avc.encoder` del emulador). Las salidas se publican en el release `e2e-N` del repositorio.

Resultado de la ejecución e2e-10 (versión 0.2): **las 11 pruebas pasan.**

| Prueba | Resultado |
|---|---|
| Video fuente: 3 imágenes + tono, 640×360 | 3,000 s, 90 fotogramas, audio presente; color del fotograma central verificado |
| Capa única: velocidad 2x tras dividir | 2,267 s (esperado 2,25 s) |
| Capa única: keyframes (escala y rotación) + contraste + filtro | OK |
| Capa única: título + barra de progreso | OK |
| Capa única: pista de audio adicional | OK |
| Multicapa: PiP; PiP + máscara; PiP + velocidad; PiP + texto; PiP + audio | OK |
| Multicapa: fondo desenfocado; fondo de color | OK |
| Proyecto completo 9:16 (dividir, 2x, keyframes, filtro, fundido de audio, PiP con máscara circular, título, 2 subtítulos SRT, 2.ª pista de audio, barra de progreso) | 720×1280, 2,267 s (esperado 2,25 s), 68 fotogramas, audio; píxel del PiP amarillo (#F7DF00). Fotograma en `02_frame_1s.png` |
| Solo audio (M4A) | 2,995 s, sin pista de video |
| Vista previa `CompositionPlayer` multicapa | Llega a READY sin error |
| `ExportEngine` (ruta real de la app): MP4 480×480 y GIF 240×240, guardados en la galería por MediaStore | OK |
| **0.2** · Compilación de shaders con un contexto GL ES real: 32 efectos, 18 transiciones, animación, croma, máscara, mosaico | 51 de 51 compilan |
| **0.2** · Exportación 9:16 con los 32 efectos (4 por clip), 7 transiciones, Pop + Ken Burns, fundido y revelado en clips, PiP con efecto y giro, 8 estilos de texto con 8 animaciones, 12 stickers vectoriales, fondo degradado | 4,800 s exactos, 144 fotogramas, audio; hoja de contacto `07_variety_sheet.png` |
| **0.2** · Las otras 11 transiciones en una pista principal de 12 fotos (capa única) | 6,000 s exactos; fotogramas antes de cada corte en `08_transitions_sheet.png` |
| **0.2** · Catálogo: 30 estilos de texto, 51 stickers y 25 fuentes incluidas | Todo se dibuja y carga; `09_presets_stickers.png` |
| **0.2** · Vista previa en vivo: `CompositionPlayer` sobre un `ImageReader`; mover un título a la derecha y ocultarlo (como durante el arrastre) | El fotograma se vuelve a dibujar en su sitio sin reconstruir la composición (`11_live_before.png`, `11_live_after.png`) |
| **0.2** · Audio del video principal en la exportación | Tono de 220 Hz del video y 440 Hz de la música presentes en el MP4 (análisis con ffmpeg) |

Errores encontrados y corregidos gracias a estas pruebas:

- 0.2: ExoPlayer ignora un salto a la posición actual, así que el refresco de la vista previa no dibujaba nada nuevo. Ahora alterna 1 ms.
- 0.2: con una superposición y una pista principal que empieza con una foto, Media3 1.11 podía fallar al exportar (`NullPointerException` en `SequenceAssetLoader.onOutputFormat`; pasó una vez y falló otra). Es una carrera interna al pedir una pista de audio forzada. Ahora las pistas visuales son solo de video y su sonido va en secuencias de audio separadas.
- 0.1: con un fundido de audio, el `GainProcessor` de Media3 exige que el proveedor indique dónde termina la región de ganancia 1,0. El proveedor devolvía "sin dato" y la exportación abortaba (`ERROR_CODE_FAILED_RUNTIME_CHECK`). Ahora `GainEnvelope.unityUntilUs` calcula ese límite (con prueba unitaria).

Nota: los videos verticales se guardan como 1280×720 con rotación 90° en los metadatos (comportamiento por defecto de Transformer); los reproductores los muestran en vertical.

## Qué falta comprobar en el teléfono

La interfaz (gestos, paneles, línea de tiempo), la cámara, la grabación de voz, la exportación 4K/60 con códecs por hardware, HDR y el rendimiento no se han probado en un teléfono real. Este es el plan; anota en cada fila "S24 Ultra" y el resultado.

### Recorrido principal (el pedido en el encargo)

1. Crear proyecto 9:16. Importar 3 videos y 2 fotos desde la galería.
2. Añadir 1 video como superposición (PiP) y 1 imagen como segunda superposición → 3 capas visuales.
3. Añadir música (pista de audio 1) y grabar 10 s de voz en off (pista 2). Activar "Bajar música durante la voz".
4. Añadir un título con animación y 3 subtítulos (importar un SRT). Probar estilo Karaoke.
5. Máscara circular en el PiP; croma en un clip verde.
6. Keyframes: zoom de 1x a 1,5x en el primer clip; movimiento del PiP.
7. Velocidad 2x en un clip y curva "Héroe" en otro.
8. Guardar. Cerrar la app desde Recientes. Reabrir: el proyecto debe estar igual.
9. Forzar cierre durante una edición (sin guardar) y reabrir: debe ofrecer recuperar.
10. Exportar 1080p30 H.264 y 4K60 H.265. Reproducir en Galería y en VLC/MX Player.
11. Comparar con la vista previa: posiciones, máscaras, color, texto, velocidad, sincronía de audio y duración.

### Edición directa en la vista previa (0.2)

1. Añadir un texto. Tocarlo: aparece el marco con 4 botones. Arrastrarlo: sigue al dedo sin saltos; cerca del centro aparece la guía rosa y vibra.
2. Girar con el asa ⟳: se ajusta a 0/45/90°. Escalar con dos dedos.
3. Arrastrar la barra lateral del texto: cambia el ancho y el salto de línea.
4. Doble toque en el texto: abre la edición. Botón ✕ borra; botón ⧉ duplica. Deshacer recupera cada paso.
5. Tocar el video principal y moverlo; tocar un PiP encima y moverlo (debe elegir el de arriba).
6. Con fotogramas clave en un clip, mover en dos tiempos distintos: se crean/modifican los fotogramas clave del cabezal.
7. Repetir con la vista previa a 1080p y un video 4K HEVC del S24: el arrastre debe ser fluido (la copia sigue al dedo; el video se actualiza al soltar).

### Casos límite

| Caso | Esperado |
|---|---|
| Denegar micrófono | Mensaje; no se graba; la app sigue |
| Denegar notificaciones | La exportación sigue sin notificación |
| Poco almacenamiento | Aviso antes de exportar; no empieza |
| Cambiar de app durante la exportación | Continúa con notificación de progreso |
| Cancelar exportación al 40 % | Se borra el temporal; proyecto intacto |
| Borrar un original de la galería | Al abrir: aviso y re-enlace |
| Sin internet + subtítulos automáticos | Error claro; nada se rompe |
| Servicio IA con clave inválida | Error HTTP visible sin mostrar la clave |
| Rotar el teléfono / tablet | Diseño de dos columnas en horizontal |
| Video HDR10+ del S24 | Exportación SDR con tono correcto |
| Varios FPS de origen (24/30/60) y orientaciones | Duración y sincronía correctas |

## Riesgos conocidos a vigilar en el teléfono

- Marcas de tiempo de efectos por elemento: el código asume tiempo de secuencia. Las transiciones de la prueba 08 aparecen justo antes de cada corte, lo que confirma esa base de tiempo en exportación.
- Efectos pesados (desenfoques, bokeh, comic) apilados en 4K pueden bajar la fluidez de la vista previa; usar 720p.
- Curvas de velocidad: se asume que `SpeedProvider` recibe tiempo relativo al inicio del recorte.
- Rendimiento en multicapa 4K: varias decodificaciones simultáneas; usar vista previa a 720p.
- `CompositionPlayer` es `@ExperimentalApi` en Media3 1.11.
