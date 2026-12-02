# Dependencias, licencias y requisitos

| Componente | Versión | Licencia | Uso |
|---|---|---|---|
| Android Gradle Plugin | 9.0.1 | Apache 2.0 | Compilación (Kotlin integrado) |
| Gradle | 9.1.0 | Apache 2.0 | Wrapper |
| Kotlin / plugin Compose | 2.2.10 | Apache 2.0 | Lenguaje |
| AndroidX Media3 (transformer, effect, exoplayer, ui, common) | 1.11.1 | Apache 2.0 | Composición, vista previa, exportación, efectos GL |
| Jetpack Compose BOM | 2026.05.00 | Apache 2.0 | Interfaz |
| Material Icons Extended | 1.7.8 | Apache 2.0 | Iconos (R8 elimina los no usados) |
| activity-compose 1.10.1, lifecycle 2.9.4, navigation 2.9.4, core-ktx 1.16.0, appcompat 1.7.1, documentfile 1.1.0, exifinterface 1.4.1 | — | Apache 2.0 | Plataforma |
| kotlinx-coroutines (android, guava) | 1.10.2 | Apache 2.0 | Concurrencia |
| JUnit | 4.13.2 | EPL 1.0 | Solo pruebas |

Las versiones de AGP, Gradle, Kotlin, compileSdk 36 y Compose BOM son las mismas con las que se compila Media3 1.11.1 (estable publicada en noviembre de 2026), para evitar incompatibilidades.

## Requisitos

- Android 10 (API 29) o superior, ARM64 recomendado. `targetSdk` 36.
- Probado en: compilación en GitHub Actions (Ubuntu, JDK 17). **No probado aún en un teléfono real.**
- Codificación 4K60/HEVC depende de los codificadores del dispositivo; la pantalla de exportación consulta `MediaCodecList` y marca con ✕ lo que el teléfono no anuncia.

## Recursos propios

Filtros, curvas de velocidad, plantillas, textos de plantilla, estilos de texto, los 32 efectos y 18 transiciones (shaders GLSL), los 51 stickers vectoriales, los fondos degradados y de patrón, y el icono son originales de ZairCut. Los emojis se dibujan con la fuente del sistema. No se incluyen recursos, plantillas ni nombres comerciales de Filmora.

## Fuentes incluidas (`app/src/main/assets/fonts`)

Descargadas del repositorio oficial de Google Fonts. Las licencias completas están en `app/src/main/assets/licenses/fonts/`.

| Licencia | Fuentes |
|---|---|
| SIL Open Font License 1.1 | Abril Fatface, Anton, Archivo Black, Bangers, Bebas Neue, Bungee, Caveat, Creepster, Dancing Script, Fredoka, Lobster, Monoton, Montserrat, Orbitron, Oswald, Pacifico, Playfair Display, Poppins, Press Start 2P, Righteous, Shrikhand |
| Apache 2.0 | Luckiest Guy, Permanent Marker, Satisfy, Special Elite |

Todas incluyen á é í ó ú ñ ü ¿ ¡ (comprobado con fontTools). Ocupan unos 4,4 MB de la APK.

## Costos

- Edición y exportación: 0.
- Compilación en GitHub Actions: incluida en los minutos de tu plan de GitHub para repositorios privados.
- IA en la nube: ver `SERVICIOS_IA.md`.
