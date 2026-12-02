# ZairCut

Editor de video para Android escrito en Kotlin, con motor AndroidX Media3. Importa medios, edita en una línea de tiempo multipista, guarda proyectos y exporta MP4, M4A o GIF con todos los cambios aplicados. Funciona sin cuenta y sin internet; las funciones de IA que necesitan un servicio externo lo indican antes de enviar nada.

**Estado: versión 0.2 de pruebas.** Compila en GitHub Actions y su motor pasa una prueba de extremo a extremo en emulador (Android 14); falta probarla en un teléfono real. No es equivalente completo a Filmora. La lista exacta de lo hecho, lo parcial y lo pendiente está en [`docs/matriz_cobertura.csv`](docs/matriz_cobertura.csv).

## Instalar en el teléfono (Samsung Galaxy S24 Ultra u otro ARM64 con Android 10+)

1. En GitHub, abre este repositorio › **Releases** y descarga el último `ZairCut-0.2.N-release-testsigned.apk` (N es el número de compilación).
2. Ábrelo desde Descargas. Android pedirá permitir "Instalar apps desconocidas" para el navegador o Mis Archivos; acéptalo solo para esta instalación.
3. Las actualizaciones se instalan encima sin perder proyectos porque todas las compilaciones usan la misma clave de prueba.

Tipo de APK: **release, minificada con R8, firmada con la clave de PRUEBA** que está en `keystore/zaircut-test.jks` (contraseña `zaircut-test`). Sirve para instalar y probar. Para publicarla, crea tu propia clave (ver "Firma propia").

## Uso rápido

- **Nuevo proyecto**: elige formato (9:16, 16:9, 1:1, 4:5…).
- **Medios**: galería, archivos, cámara del sistema o superposición (PiP).
- **Línea de tiempo**: desliza para moverte (el cabezal queda al centro); pellizca con dos dedos para hacer zoom; toca un clip para seleccionarlo; arrastra sus asas para recortar; mantén pulsado y arrastra para moverlo.
- **Barra inferior**: cambia según lo que selecciones (video, audio, texto, sticker).
- **Vista previa**: toca un texto, sticker, capa o el video para seleccionarlo. Arrástralo con un dedo; con dos dedos escala y gira; el asa ⟳ de la esquina hace lo mismo con un dedo; la barra lateral de un texto cambia su ancho; las esquinas tienen borrar, duplicar y editar. Se ajusta al centro y a 0/45/90° con una vibración. Doble toque en un texto para editarlo. Si el clip tiene fotogramas clave, el gesto crea o modifica el del cabezal. El botón ◆ añade un fotograma clave.
- **Efectos y transiciones**: con un clip seleccionado, "Efectos" (32, apilables, con intensidad y velocidad) y "Animación" (entrada, salida y continua, incluido Ken Burns). Las transiciones (18) se ponen tocando el botón entre dos clips de la pista principal.
- **Texto**: "Estilos" (30 estilos rápidos y ajustes: degradado, brillo, sombra dura, cajas por línea, mayúsculas, subrayado) y "Fuentes" (25 incluidas + las del sistema + importar).
- **Stickers**: 51 propios en 7 categorías (muchos animados; color y texto editables), emojis por categorías o una imagen PNG.
- **Fondo**: color, imagen, desenfocado, 12 degradados o 6 patrones.
- **Guardar**: automático; el botón de disco guarda al momento. Si la app se cierra de golpe, al reabrir se ofrece recuperar.
- **Exportar**: resolución hasta 4K, 24–60 fps, H.264/H.265, bitrate automático o manual, solo audio o GIF. Se guarda en Galería › ZairCut.

## Compilar

Requisitos: JDK 17, Android SDK con plataforma 36. Gradle 9.1 se descarga con el wrapper.

```bash
./gradlew :core:test            # pruebas del núcleo (JVM)
./gradlew :app:assembleRelease  # APK firmada con la clave de prueba
```

Sin computadora: cada `push` a `main` ejecuta `.github/workflows/android.yml`, que corre las pruebas, compila la APK y la publica como pre-release.

### Firma propia

Crea una clave (`keytool -genkeypair -keystore release.jks ...`) y añade `keystore/release.properties` (ignorado por git):

```
storeFile=keystore/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

o define las variables `ZAIRCUT_KEYSTORE`, `ZAIRCUT_STORE_PASSWORD`, `ZAIRCUT_KEY_ALIAS`, `ZAIRCUT_KEY_PASSWORD`. Cambiar de clave obliga a desinstalar la versión de prueba (se pierden los proyectos internos; exporta paquetes `.zaircut` antes).

## Estructura

| Ruta | Contenido |
|---|---|
| `core/` | Kotlin puro: modelo de proyecto versionado, operaciones de línea de tiempo, deshacer, keyframes, curvas de velocidad, color/LUT, ritmo, subtítulos, GIF, montaje. 45 pruebas. |
| `app/src/main/java/com/zaircut/app/engine` | Proyecto → `Composition` de Media3, shaders (croma, máscaras, mosaico), capa de textos, exportación. |
| `app/.../data` | Proyectos en disco (autoguardado, recuperación, paquetes, respaldo), ajustes y clave cifrada. |
| `app/.../ui` | Pantallas Compose: inicio, editor, línea de tiempo, paneles, exportación, IA, plantillas, ajustes, recursos. |
| `docs/` | Arquitectura, servicios de IA, pruebas, dependencias y matriz de cobertura. |

Más detalle en [`docs/ARQUITECTURA.md`](docs/ARQUITECTURA.md), [`docs/SERVICIOS_IA.md`](docs/SERVICIOS_IA.md), [`docs/PRUEBAS.md`](docs/PRUEBAS.md) y [`docs/DEPENDENCIAS.md`](docs/DEPENDENCIAS.md).
