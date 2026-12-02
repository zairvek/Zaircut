# Pruebas y evidencias

## Qué está comprobado

| Prueba | Dónde | Resultado |
|---|---|---|
| 44 pruebas unitarias del núcleo (línea de tiempo, deshacer, velocidad, keyframes, JSON, SRT/VTT, ritmo, envolventes, color/LUT, GIF, montaje, exportación) | JVM local y GitHub Actions (`:core:test`) | Pasan. Informe en el artefacto `reports` de cada ejecución. |
| Compilación de la APK release con R8 y firma de prueba | GitHub Actions | Ver la última ejecución en la pestaña Actions; la APK y `SHA256SUMS.txt` se publican en Releases. |
| Firma de la APK | `apksigner verify --print-certs` en CI | `signature.txt` en el release. |

## Qué falta comprobar (emulador o teléfono)

Ninguna función de la app se ha probado todavía en un dispositivo. Este es el plan; anota en cada fila "emulador" o "S24 Ultra" y el resultado.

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

- Marcas de tiempo de efectos por elemento: el código asume tiempo de secuencia (verificado en el código de Media3). Si los keyframes de un clip que no empieza en 0 se ven desplazados, revisar `CompositionFactory.transformEffect`.
- Curvas de velocidad: se asume que `SpeedProvider` recibe tiempo relativo al inicio del recorte.
- Rendimiento en multicapa 4K: varias decodificaciones simultáneas; usar vista previa a 720p.
- `CompositionPlayer` es `@ExperimentalApi` en Media3 1.11.
