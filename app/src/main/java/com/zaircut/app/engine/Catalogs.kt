package com.zaircut.app.engine

import com.zaircut.core.model.Animation
import com.zaircut.core.model.BgShape
import com.zaircut.core.model.LoopAnimType
import com.zaircut.core.model.TextAnimType
import com.zaircut.core.model.TextStyle

/** A name in the two UI languages. */
data class Name(val es: String, val en: String) {
    fun get(spanish: Boolean) = if (spanish) es else en
}

// ---------------------------------------------------------------------------------------- fonts

/**
 * Fonts bundled in assets/fonts (SIL Open Font License or Apache 2.0, licenses in
 * assets/licenses/fonts) plus Android system families. [family] is what is stored in TextStyle.
 */
object FontCatalog {
    data class Font(val family: String, val label: String, val category: String, val variable: Boolean = false)

    private fun a(file: String, label: String, cat: String, variable: Boolean = false) = Font("asset:$file", label, cat, variable)

    val ALL: List<Font> = listOf(
        Font("sans-serif", "Sans", "system"),
        Font("sans-serif-condensed", "Condensed", "system"),
        Font("sans-serif-black", "Black", "system"),
        Font("sans-serif-light", "Light", "system"),
        Font("serif", "Serif", "system"),
        Font("monospace", "Mono", "system"),
        Font("cursive", "Cursive", "system"),
        a("BebasNeue-Regular.ttf", "Bebas Neue", "display"),
        a("Anton-Regular.ttf", "Anton", "display"),
        a("Oswald-VF.ttf", "Oswald", "display", true),
        a("ArchivoBlack-Regular.ttf", "Archivo Black", "display"),
        a("Bungee-Regular.ttf", "Bungee", "display"),
        a("Righteous-Regular.ttf", "Righteous", "display"),
        a("Orbitron-VF.ttf", "Orbitron", "display", true),
        a("Montserrat-VF.ttf", "Montserrat", "sans", true),
        a("Poppins-Regular.ttf", "Poppins", "sans"),
        a("Fredoka-VF.ttf", "Fredoka", "sans", true),
        a("PlayfairDisplay-VF.ttf", "Playfair", "serif", true),
        a("AbrilFatface-Regular.ttf", "Abril Fatface", "serif"),
        a("SpecialElite-Regular.ttf", "Special Elite", "serif"),
        a("Pacifico-Regular.ttf", "Pacifico", "script"),
        a("Lobster-Regular.ttf", "Lobster", "script"),
        a("DancingScript-VF.ttf", "Dancing Script", "script", true),
        a("Satisfy-Regular.ttf", "Satisfy", "script"),
        a("Caveat-VF.ttf", "Caveat", "script", true),
        a("PermanentMarker-Regular.ttf", "Permanent Marker", "fun"),
        a("Bangers-Regular.ttf", "Bangers", "fun"),
        a("LuckiestGuy-Regular.ttf", "Luckiest Guy", "fun"),
        a("Shrikhand-Regular.ttf", "Shrikhand", "fun"),
        a("PressStart2P-Regular.ttf", "Press Start 2P", "fun"),
        a("Monoton-Regular.ttf", "Monoton", "fun"),
        a("Creepster-Regular.ttf", "Creepster", "fun"),
    )

    fun byFamily(family: String): Font? = ALL.firstOrNull { it.family == family }
}

// -------------------------------------------------------------------------------------- effects

object EffectCatalog {
    data class Effect(val id: String, val name: Name, val category: Name)

    private val LOOK = Name("Estilo", "Look")
    private val MOTION = Name("Movimiento", "Motion")
    private val RETRO = Name("Retro", "Retro")
    private val LIGHT = Name("Luz", "Light")
    private val DISTORT = Name("Distorsión", "Distort")
    private val SPLIT = Name("Divisiones", "Split")
    private val PARTICLES = Name("Partículas", "Particles")

    val ALL: List<Effect> = listOf(
        Effect("vignette", Name("Viñeta", "Vignette"), LOOK),
        Effect("blur", Name("Desenfoque", "Blur"), LOOK),
        Effect("dream", Name("Ensueño", "Dreamy glow"), LOOK),
        Effect("duotone", Name("Duotono", "Duotone"), LOOK),
        Effect("negative", Name("Negativo", "Negative"), LOOK),
        Effect("comic", Name("Cómic", "Comic"), LOOK),
        Effect("halftone", Name("Semitono", "Halftone"), LOOK),
        Effect("edge_neon", Name("Bordes neón", "Neon edges"), LOOK),
        Effect("pixelate", Name("Píxeles", "Pixels"), LOOK),
        Effect("shake", Name("Temblor", "Camera shake"), MOTION),
        Effect("zoom_pulse", Name("Latido", "Zoom pulse"), MOTION),
        Effect("zoom_blur", Name("Desenfoque radial", "Zoom blur"), MOTION),
        Effect("strobe", Name("Estroboscopio", "Strobe"), MOTION),
        Effect("vhs", Name("VHS", "VHS"), RETRO),
        Effect("old_film", Name("Película antigua", "Old film"), RETRO),
        Effect("grain", Name("Grano", "Film grain"), RETRO),
        Effect("crt", Name("Televisor CRT", "CRT screen"), RETRO),
        Effect("glitch", Name("Glitch", "Glitch"), RETRO),
        Effect("rgb_split", Name("Aberración cromática", "RGB split"), RETRO),
        Effect("light_leak", Name("Fuga de luz", "Light leak"), LIGHT),
        Effect("spotlight", Name("Foco", "Spotlight"), LIGHT),
        Effect("rainbow", Name("Arcoíris", "Rainbow"), LIGHT),
        Effect("wave", Name("Ondas", "Waves"), DISTORT),
        Effect("fisheye", Name("Ojo de pez", "Fisheye"), DISTORT),
        Effect("kaleido", Name("Caleidoscopio", "Kaleidoscope"), DISTORT),
        Effect("mirror", Name("Espejo", "Mirror"), DISTORT),
        Effect("split2", Name("Pantalla x2", "Split x2"), SPLIT),
        Effect("split4", Name("Pantalla x4", "Split x4"), SPLIT),
        Effect("split9", Name("Pantalla x9", "Split x9"), SPLIT),
        Effect("snow", Name("Nieve", "Snow"), PARTICLES),
        Effect("sparkles", Name("Destellos", "Sparkles"), PARTICLES),
        Effect("bokeh", Name("Bokeh", "Bokeh"), PARTICLES),
    )

    val CATEGORIES: List<Name> get() = ALL.map { it.category }.distinct()
    fun byId(id: String) = ALL.firstOrNull { it.id == id }
}

// ---------------------------------------------------------------------------------- transitions

object TransitionCatalog {
    data class Item(val id: String, val name: Name)

    val ALL: List<Item> = listOf(
        Item("fade_black", Name("Fundido a negro", "Dip to black")),
        Item("fade_white", Name("Fundido a blanco", "Dip to white")),
        Item("flash", Name("Flash", "Flash")),
        Item("zoom_in", Name("Zoom", "Zoom in")),
        Item("zoom_out", Name("Alejar", "Zoom out")),
        Item("spin", Name("Giro", "Spin")),
        Item("slide_left", Name("Barrido izq.", "Whip left")),
        Item("slide_right", Name("Barrido der.", "Whip right")),
        Item("slide_up", Name("Barrido arriba", "Whip up")),
        Item("slide_down", Name("Barrido abajo", "Whip down")),
        Item("blur", Name("Desenfoque", "Blur")),
        Item("pixelate", Name("Píxeles", "Pixelate")),
        Item("glitch", Name("Glitch", "Glitch")),
        Item("shake", Name("Sacudida", "Shake")),
        Item("burn", Name("Quemado", "Film burn")),
        Item("iris", Name("Iris", "Iris")),
        Item("blinds", Name("Persiana", "Blinds")),
        Item("noise", Name("Ruido", "Noise dissolve")),
    )

    fun byId(id: String) = ALL.firstOrNull { it.id == id }
}

// ----------------------------------------------------------------------------- animation names

object AnimNames {
    fun entry(t: TextAnimType): Name = when (t) {
        TextAnimType.NONE -> Name("Ninguna", "None")
        TextAnimType.FADE -> Name("Fundido", "Fade")
        TextAnimType.SLIDE_UP -> Name("Subir", "Slide up")
        TextAnimType.SLIDE_DOWN -> Name("Bajar", "Slide down")
        TextAnimType.SLIDE_LEFT -> Name("Desde la der.", "From right")
        TextAnimType.SLIDE_RIGHT -> Name("Desde la izq.", "From left")
        TextAnimType.ZOOM -> Name("Zoom", "Zoom")
        TextAnimType.TYPEWRITER -> Name("Máquina de escribir", "Typewriter")
        TextAnimType.POP -> Name("Pop", "Pop")
        TextAnimType.BOUNCE -> Name("Elástico", "Elastic")
        TextAnimType.DROP -> Name("Caída", "Drop")
        TextAnimType.SPIN -> Name("Giro", "Spin")
        TextAnimType.FLIP -> Name("Voltear", "Flip")
        TextAnimType.WIPE -> Name("Revelar", "Wipe")
        TextAnimType.BLUR -> Name("Desenfoque", "Blur")
        TextAnimType.GLITCH -> Name("Glitch", "Glitch")
        TextAnimType.FLICKER -> Name("Parpadeo", "Flicker")
        TextAnimType.ZOOM_OUT -> Name("Alejar", "Zoom out")
        TextAnimType.ROLL -> Name("Rodar", "Roll")
    }

    fun loop(t: LoopAnimType): Name = when (t) {
        LoopAnimType.NONE -> Name("Ninguna", "None")
        LoopAnimType.PULSE -> Name("Pulso", "Pulse")
        LoopAnimType.BOUNCE -> Name("Rebote", "Bounce")
        LoopAnimType.WIGGLE -> Name("Bamboleo", "Wiggle")
        LoopAnimType.SWING -> Name("Péndulo", "Swing")
        LoopAnimType.FLOAT -> Name("Flotar", "Float")
        LoopAnimType.SHAKE -> Name("Temblor", "Shake")
        LoopAnimType.SPIN -> Name("Girar", "Spin")
        LoopAnimType.HEARTBEAT -> Name("Latido", "Heartbeat")
        LoopAnimType.BLINK -> Name("Intermitente", "Blink")
        LoopAnimType.FLICKER -> Name("Neón inestable", "Neon flicker")
        LoopAnimType.GLITCH -> Name("Glitch", "Glitch")
        LoopAnimType.BREATHE -> Name("Respirar", "Breathe")
        LoopAnimType.KEN_BURNS_IN -> Name("Ken Burns +", "Ken Burns in")
        LoopAnimType.KEN_BURNS_OUT -> Name("Ken Burns −", "Ken Burns out")
    }
}

// --------------------------------------------------------------------------------- text presets

object TextPresets {
    data class Preset(val id: String, val name: Name, val apply: (TextStyle) -> TextStyle, val animation: Animation? = null)

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    private fun base(s: TextStyle) = s.copy(
        gradientColor = 0, glowColor = 0, glowRadius = 0f, shadowOffset = 0f, shadowRadius = 0f, strokeWidth = 0f,
        backgroundColor = 0, bgShape = BgShape.ROUNDED, uppercase = false, underline = false, italic = false, bold = true,
        letterSpacing = 0f,
    )

    private fun p(id: String, es: String, en: String, anim: Animation? = null, f: TextStyle.() -> TextStyle) =
        Preset(id, Name(es, en), { s -> base(s).f().copy(presetId = id) }, anim)

    val ALL: List<Preset> = listOf(
        p("classic", "Clásico", "Classic") { copy(color = WHITE, strokeColor = BLACK, strokeWidth = 1.8f, shadowRadius = 3f) },
        p("subtitle", "Subtítulo", "Subtitle") { copy(color = WHITE, shadowRadius = 4f, bold = false) },
        p("box_black", "Caja negra", "Black box") { copy(color = WHITE, backgroundColor = 0xE6000000.toInt()) },
        p("box_yellow", "Caja amarilla", "Yellow box") { copy(color = BLACK, backgroundColor = 0xFFFFD400.toInt(), bgShape = BgShape.SQUARE) },
        p("lines_white", "Líneas", "Line boxes") { copy(color = BLACK, backgroundColor = WHITE, bgShape = BgShape.LINES) },
        p("lines_pink", "Líneas rosa", "Pink lines") { copy(color = WHITE, backgroundColor = 0xFFFF3D7F.toInt(), bgShape = BgShape.LINES) },
        p("tag", "Etiqueta", "Tag") { copy(color = WHITE, backgroundColor = 0xFFE53935.toInt(), bgShape = BgShape.PILL, uppercase = true, letterSpacing = 0.05f) },
        p("neon_pink", "Neón rosa", "Pink neon") { copy(color = 0xFFFFE6F4.toInt(), glowColor = 0xFFFF2BD6.toInt(), glowRadius = 0.35f, fontFamily = "asset:Monoton-Regular.ttf") },
        p("neon_cyan", "Neón cian", "Cyan neon") { copy(color = 0xFFE0FFFF.toInt(), glowColor = 0xFF00E5FF.toInt(), glowRadius = 0.35f, fontFamily = "asset:Righteous-Regular.ttf") },
        p("neon_green", "Neón verde", "Green neon") { copy(color = 0xFFE8FFE0.toInt(), glowColor = 0xFF39FF14.toInt(), glowRadius = 0.35f, fontFamily = "asset:Orbitron-VF.ttf") },
        p("fire", "Fuego", "Fire") { copy(color = 0xFFFFF176.toInt(), gradientColor = 0xFFFF3D00.toInt(), strokeColor = 0xFF3E0A00.toInt(), strokeWidth = 1.2f, fontFamily = "asset:Anton-Regular.ttf", uppercase = true) },
        p("ice", "Hielo", "Ice") { copy(color = WHITE, gradientColor = 0xFF4FC3F7.toInt(), strokeColor = 0xFF0D47A1.toInt(), strokeWidth = 1f, fontFamily = "asset:BebasNeue-Regular.ttf") },
        p("sunset", "Atardecer", "Sunset") { copy(color = 0xFFFFB74D.toInt(), gradientColor = 0xFFE91E63.toInt(), shadowRadius = 3f, fontFamily = "asset:Pacifico-Regular.ttf", bold = false) },
        p("gold", "Oro", "Gold") { copy(color = 0xFFFFF3B0.toInt(), gradientColor = 0xFFC8901E.toInt(), strokeColor = 0xFF4A3000.toInt(), strokeWidth = 1.2f, fontFamily = "asset:AbrilFatface-Regular.ttf") },
        p("comic", "Cómic", "Comic") { copy(color = 0xFFFFEB3B.toInt(), strokeColor = BLACK, strokeWidth = 3f, shadowOffset = 0.08f, shadowColor = BLACK, fontFamily = "asset:Bangers-Regular.ttf", letterSpacing = 0.04f) },
        p("poster", "Póster", "Poster") { copy(color = WHITE, fontFamily = "asset:Anton-Regular.ttf", uppercase = true, letterSpacing = 0.02f, shadowRadius = 2f) },
        p("hard_shadow", "Sombra dura", "Hard shadow") { copy(color = WHITE, shadowOffset = 0.07f, shadowColor = 0xFFFF3D7F.toInt(), fontFamily = "asset:ArchivoBlack-Regular.ttf") },
        p("retro80", "Retro 80", "Retro 80s") { copy(color = 0xFFFF6EC7.toInt(), gradientColor = 0xFF7B2FF7.toInt(), strokeColor = 0xFF00E5FF.toInt(), strokeWidth = 1.5f, fontFamily = "asset:Monoton-Regular.ttf") },
        p("pixel", "Píxel", "Pixel") { copy(color = 0xFF76FF03.toInt(), shadowOffset = 0.1f, shadowColor = BLACK, fontFamily = "asset:PressStart2P-Regular.ttf", bold = false) },
        p("typewriter", "Máquina", "Typewriter", Animation(inType = TextAnimType.TYPEWRITER, inDurationUs = 1_200_000)) {
            copy(color = 0xFF2B2B2B.toInt(), backgroundColor = 0xFFF5ECD7.toInt(), bgShape = BgShape.SQUARE, fontFamily = "asset:SpecialElite-Regular.ttf", bold = false)
        },
        p("elegant", "Elegante", "Elegant") { copy(color = WHITE, italic = true, fontFamily = "asset:PlayfairDisplay-VF.ttf", shadowRadius = 2f, bold = false, letterSpacing = 0.03f) },
        p("handwritten", "Manuscrito", "Handwritten") { copy(color = WHITE, fontFamily = "asset:Caveat-VF.ttf", shadowRadius = 2f) },
        p("marker", "Rotulador", "Marker") { copy(color = WHITE, fontFamily = "asset:PermanentMarker-Regular.ttf", shadowOffset = 0.04f, shadowColor = 0x99000000.toInt(), bold = false) },
        p("bubbly", "Burbuja", "Bubbly") { copy(color = 0xFFFFFFFF.toInt(), strokeColor = 0xFF7C4DFF.toInt(), strokeWidth = 3f, fontFamily = "asset:LuckiestGuy-Regular.ttf", bold = false) },
        p("news", "Noticiero", "Newsroom") { copy(color = WHITE, backgroundColor = 0xFFC62828.toInt(), bgShape = BgShape.SQUARE, fontFamily = "asset:Oswald-VF.ttf", uppercase = true) },
        p("minimal", "Minimal", "Minimal") { copy(color = WHITE, fontFamily = "sans-serif-light", bold = false, letterSpacing = 0.12f, uppercase = true) },
        p("horror", "Terror", "Horror") { copy(color = 0xFFB71C1C.toInt(), glowColor = 0xFF000000.toInt(), glowRadius = 0.25f, fontFamily = "asset:Creepster-Regular.ttf", bold = false) },
        p("candy", "Caramelo", "Candy") { copy(color = 0xFFFF80AB.toInt(), gradientColor = 0xFF80D8FF.toInt(), strokeColor = WHITE, strokeWidth = 2.5f, fontFamily = "asset:Fredoka-VF.ttf") },
        p("underline", "Subrayado", "Underlined") { copy(color = WHITE, underline = true, fontFamily = "asset:Poppins-Regular.ttf", shadowRadius = 2f) },
        p("sticker_text", "Pegatina", "Sticker") { copy(color = 0xFF212121.toInt(), backgroundColor = WHITE, bgShape = BgShape.PILL, fontFamily = "asset:Shrikhand-Regular.ttf", shadowOffset = 0.05f, shadowColor = 0x66000000, bold = false) },
    )

    fun byId(id: String?) = ALL.firstOrNull { it.id == id }
}

// ---------------------------------------------------------------------------------- backgrounds

object BackgroundPresets {
    data class Gradient(val c1: Int, val c2: Int, val angle: Float)

    val GRADIENTS: List<Gradient> = listOf(
        Gradient(0xFFFF512F.toInt(), 0xFFDD2476.toInt(), 135f),
        Gradient(0xFF2193B0.toInt(), 0xFF6DD5ED.toInt(), 90f),
        Gradient(0xFF7F00FF.toInt(), 0xFFE100FF.toInt(), 45f),
        Gradient(0xFF11998E.toInt(), 0xFF38EF7D.toInt(), 90f),
        Gradient(0xFFFC4A1A.toInt(), 0xFFF7B733.toInt(), 0f),
        Gradient(0xFF0F2027.toInt(), 0xFF2C5364.toInt(), 90f),
        Gradient(0xFFFFAFBD.toInt(), 0xFFFFC3A0.toInt(), 135f),
        Gradient(0xFF232526.toInt(), 0xFF414345.toInt(), 90f),
        Gradient(0xFF00C6FF.toInt(), 0xFF0072FF.toInt(), 45f),
        Gradient(0xFFF953C6.toInt(), 0xFFB91D73.toInt(), 90f),
        Gradient(0xFFFDFC47.toInt(), 0xFF24FE41.toInt(), 135f),
        Gradient(0xFF141E30.toInt(), 0xFF243B55.toInt(), 0f),
    )

    val PATTERNS: List<Pair<String, Name>> = listOf(
        "dots" to Name("Puntos", "Dots"),
        "stripes" to Name("Rayas", "Stripes"),
        "grid" to Name("Cuadrícula", "Grid"),
        "checker" to Name("Damero", "Checker"),
        "zigzag" to Name("Zigzag", "Zigzag"),
        "confetti" to Name("Confeti", "Confetti"),
    )
}
