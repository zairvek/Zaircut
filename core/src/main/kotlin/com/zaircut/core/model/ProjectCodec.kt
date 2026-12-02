package com.zaircut.core.model

import com.zaircut.core.json.Json
import com.zaircut.core.json.JsonObj
import com.zaircut.core.speed.SpeedCurve

/**
 * Versioned project file format (JSON). Readers fill defaults for missing keys, so older files keep
 * opening; [migrate] upgrades structure when [PROJECT_FORMAT_VERSION] changes.
 */
object ProjectCodec {

    class UnsupportedVersionException(v: Int) : Exception("Project format $v is newer than this app supports ($PROJECT_FORMAT_VERSION)")

    fun encode(p: Project, pretty: Boolean = true): String = Json.stringify(project(p), if (pretty) 1 else 0)

    fun decode(text: String): Project {
        val o = JsonObj.parse(text)
        val version = o.int("formatVersion", 1)
        if (version > PROJECT_FORMAT_VERSION) throw UnsupportedVersionException(version)
        return migrate(readProject(o), version)
    }

    private fun migrate(p: Project, fromVersion: Int): Project {
        var proj = p
        // Future migrations: if (fromVersion < 2) proj = ...
        if (proj.tracks.none { it.kind == TrackKind.MAIN }) {
            proj = proj.copy(tracks = proj.tracks + Track(kind = TrackKind.MAIN, name = "Principal"))
        }
        return proj.copy(formatVersion = PROJECT_FORMAT_VERSION)
    }

    // ------------------------------------------------------------------ writers

    private fun project(p: Project) = linkedMapOf(
        "formatVersion" to p.formatVersion, "id" to p.id, "name" to p.name, "createdAt" to p.createdAt, "updatedAt" to p.updatedAt,
        "canvas" to canvas(p.canvas), "assets" to p.assets.map(::asset), "tracks" to p.tracks.map(::track),
        "markers" to p.markers.map(::marker), "coverTimeUs" to p.coverTimeUs, "coverAssetId" to p.coverAssetId,
        "progressBar" to progress(p.progressBar), "ducking" to ducking(p.ducking), "watermark" to watermark(p.watermark),
        "rippleSync" to p.rippleSync,
    )

    private fun canvas(c: Canvas) = linkedMapOf(
        "aspectW" to c.aspectW, "aspectH" to c.aspectH, "shortSide" to c.shortSide, "fps" to c.fps,
        "background" to linkedMapOf("mode" to c.background.mode.name, "color" to c.background.color,
            "imageAssetId" to c.background.imageAssetId, "blurSigma" to c.background.blurSigma,
            "color2" to c.background.color2, "angle" to c.background.angle, "pattern" to c.background.pattern),
    )

    private fun asset(a: MediaAsset) = linkedMapOf(
        "id" to a.id, "uri" to a.uri, "type" to a.type.name, "displayName" to a.displayName, "mimeType" to a.mimeType,
        "durationUs" to a.durationUs, "width" to a.width, "height" to a.height, "rotation" to a.rotationDegrees,
        "hasAudio" to a.hasAudio, "hasVideo" to a.hasVideo, "sizeBytes" to a.sizeBytes, "isHdr" to a.isHdr, "frameRate" to a.frameRate,
        "copied" to a.copiedIntoProject, "origin" to a.origin,
    )

    private fun track(t: Track) = linkedMapOf(
        "id" to t.id, "kind" to t.kind.name, "name" to t.name, "muted" to t.muted, "hidden" to t.hidden, "locked" to t.locked,
        "clips" to t.clips.map(::clip),
    )

    private fun transform(t: Transform) = linkedMapOf("x" to t.x, "y" to t.y, "scale" to t.scale, "rotation" to t.rotation, "opacity" to t.opacity)

    private fun clip(c: Clip): Map<String, Any?> = linkedMapOf(
        "id" to c.id, "kind" to c.kind.name, "assetId" to c.assetId, "startUs" to c.startUs, "sourceInUs" to c.sourceInUs,
        "sourceOutUs" to c.sourceOutUs, "speed" to c.speed,
        "speedCurve" to c.speedCurve.map { listOf(it.t, it.speed) }, "speedCurveName" to c.speedCurveName, "keepPitch" to c.keepPitch,
        "reversed" to c.reversed, "volume" to c.volume, "muted" to c.muted, "fadeInUs" to c.fadeInUs, "fadeOutUs" to c.fadeOutUs,
        "voicePreset" to c.voicePreset, "transform" to transform(c.transform),
        "keyframes" to c.keyframes.map { linkedMapOf("timeUs" to it.timeUs, "easing" to it.easing.name, "transform" to transform(it.transform)) },
        "animation" to linkedMapOf("in" to c.animation.inType.name, "inUs" to c.animation.inDurationUs, "out" to c.animation.outType.name,
            "outUs" to c.animation.outDurationUs, "loop" to c.animation.loop.name),
        "crop" to listOf(c.crop.left, c.crop.top, c.crop.right, c.crop.bottom), "flipH" to c.flipH, "flipV" to c.flipV,
        "color" to color(c.color), "mask" to mask(c.mask),
        "chroma" to linkedMapOf("enabled" to c.chroma.enabled, "color" to c.chroma.color, "similarity" to c.chroma.similarity, "smoothness" to c.chroma.smoothness),
        "mosaic" to linkedMapOf("enabled" to c.mosaic.enabled, "mode" to c.mosaic.mode.name, "cx" to c.mosaic.cx, "cy" to c.mosaic.cy,
            "w" to c.mosaic.width, "h" to c.mosaic.height, "strength" to c.mosaic.strength),
        "blend" to c.blend.name, "text" to c.text?.let(::text), "sticker" to c.sticker, "label" to c.label,
        "effects" to c.effects.map { linkedMapOf("type" to it.type, "intensity" to it.intensity, "speed" to it.speed) },
        "transitionIn" to c.transitionIn?.let { linkedMapOf("type" to it.type, "durationUs" to it.durationUs) },
        "stickerColor" to c.stickerColor,
    )

    private fun color(a: ColorAdjust) = linkedMapOf(
        "enabled" to a.enabled, "exposure" to a.exposure, "brightness" to a.brightness, "contrast" to a.contrast, "saturation" to a.saturation,
        "vibrance" to a.vibrance, "temperature" to a.temperature, "tint" to a.tint, "highlights" to a.highlights, "shadows" to a.shadows,
        "hue" to a.hue, "filterId" to a.filterId, "filterIntensity" to a.filterIntensity, "lutAssetId" to a.lutAssetId, "lutIntensity" to a.lutIntensity,
    )

    private fun mask(m: Mask) = linkedMapOf(
        "shape" to m.shape.name, "cx" to m.cx, "cy" to m.cy, "w" to m.width, "h" to m.height, "rotation" to m.rotation,
        "feather" to m.feather, "invert" to m.invert,
    )

    private fun text(t: TextContent) = linkedMapOf(
        "text" to t.text, "secondary" to t.secondaryText, "speaker" to t.speakerId, "isSubtitle" to t.isSubtitle,
        "dynamic" to t.dynamicMode.name, "highlightColor" to t.highlightColor,
        "words" to t.words.map { linkedMapOf("t" to it.text, "s" to it.startUs, "e" to it.endUs, "h" to it.highlighted) },
        "style" to t.style.let { s ->
            linkedMapOf("font" to s.fontFamily, "fontAssetId" to s.fontAssetId, "size" to s.size, "color" to s.color, "bold" to s.bold,
                "italic" to s.italic, "strokeColor" to s.strokeColor, "strokeWidth" to s.strokeWidth, "bg" to s.backgroundColor,
                "shadowColor" to s.shadowColor, "shadowRadius" to s.shadowRadius, "letterSpacing" to s.letterSpacing,
                "lineSpacing" to s.lineSpacing, "align" to s.align.name, "maxWidth" to s.maxWidth,
                "gradient" to s.gradientColor, "glowColor" to s.glowColor, "glowRadius" to s.glowRadius, "bgShape" to s.bgShape.name,
                "shadowOffset" to s.shadowOffset, "uppercase" to s.uppercase, "underline" to s.underline, "preset" to s.presetId)
        },
    )

    private fun marker(m: Marker) = linkedMapOf("id" to m.id, "timeUs" to m.timeUs, "label" to m.label, "color" to m.color, "kind" to m.kind.name)

    private fun progress(b: ProgressBar) = linkedMapOf(
        "enabled" to b.enabled, "style" to b.style.name, "position" to b.position.name, "thickness" to b.thickness,
        "fg" to b.foreground, "bg" to b.background, "labels" to b.showLabels, "labelColor" to b.labelColor,
    )

    private fun ducking(d: Ducking) = linkedMapOf("enabled" to d.enabled, "gain" to d.duckGain, "attackUs" to d.attackUs, "releaseUs" to d.releaseUs)

    private fun watermark(w: Watermark) = linkedMapOf(
        "enabled" to w.enabled, "text" to w.text, "imageAssetId" to w.imageAssetId, "x" to w.x, "y" to w.y, "opacity" to w.opacity,
    )

    // ------------------------------------------------------------------ readers

    private fun readProject(o: JsonObj): Project = Project(
        formatVersion = o.int("formatVersion", 1), id = o.str("id", newId()), name = o.str("name", "Proyecto"),
        createdAt = o.long("createdAt"), updatedAt = o.long("updatedAt"),
        canvas = o.obj("canvas")?.let(::readCanvas) ?: Canvas(),
        assets = o.objs("assets").map(::readAsset), tracks = o.objs("tracks").map(::readTrack),
        markers = o.objs("markers").map { Marker(it.str("id", newId()), it.long("timeUs"), it.str("label"), it.int("color", 0xFFFFC107.toInt()), it.enum("kind", MarkerKind.USER)) },
        coverTimeUs = o.long("coverTimeUs"), coverAssetId = o.strOrNull("coverAssetId"),
        progressBar = o.obj("progressBar")?.let {
            ProgressBar(it.bool("enabled"), it.enum("style", ProgressStyle.BAR), it.enum("position", ProgressPosition.BOTTOM), it.float("thickness", 0.012f),
                it.int("fg", 0xFFFF3D6E.toInt()), it.int("bg", 0x66FFFFFF), it.bool("labels", true), it.int("labelColor", -1))
        } ?: ProgressBar(),
        ducking = o.obj("ducking")?.let { Ducking(it.bool("enabled"), it.float("gain", 0.25f), it.long("attackUs", 250_000), it.long("releaseUs", 500_000)) } ?: Ducking(),
        watermark = o.obj("watermark")?.let { Watermark(it.bool("enabled"), it.str("text", "ZairCut"), it.strOrNull("imageAssetId"), it.float("x", 0.8f), it.float("y", -0.85f), it.float("opacity", 0.6f)) } ?: Watermark(),
        rippleSync = o.bool("rippleSync", true),
    )

    private fun readCanvas(o: JsonObj) = Canvas(
        aspectW = o.int("aspectW", 9), aspectH = o.int("aspectH", 16), shortSide = o.int("shortSide", 1080), fps = o.int("fps", 30),
        background = o.obj("background")?.let {
            Background(it.enum("mode", BackgroundMode.COLOR), it.int("color", 0xFF000000.toInt()), it.strOrNull("imageAssetId"), it.float("blurSigma", 30f),
                it.int("color2", 0xFF333333.toInt()), it.float("angle", 90f), it.strOrNull("pattern"))
        } ?: Background(),
    )

    private fun readAsset(o: JsonObj): MediaAsset {
        val type = o.enum("type", MediaType.VIDEO)
        return MediaAsset(
            id = o.str("id", newId()), uri = o.str("uri"), type = type, displayName = o.str("displayName"), mimeType = o.strOrNull("mimeType"),
            durationUs = o.long("durationUs"), width = o.int("width"), height = o.int("height"), rotationDegrees = o.int("rotation"),
            hasAudio = o.bool("hasAudio"), hasVideo = o.bool("hasVideo", type != MediaType.AUDIO), sizeBytes = o.long("sizeBytes"),
            isHdr = o.bool("isHdr"), frameRate = o.float("frameRate"), copiedIntoProject = o.bool("copied"), origin = o.strOrNull("origin"),
        )
    }

    private fun readTrack(o: JsonObj) = Track(
        id = o.str("id", newId()), kind = o.enum("kind", TrackKind.OVERLAY), name = o.str("name"), clips = o.objs("clips").map(::readClip),
        muted = o.bool("muted"), hidden = o.bool("hidden"), locked = o.bool("locked"),
    )

    private fun readTransform(o: JsonObj?) = if (o == null) Transform() else
        Transform(o.float("x"), o.float("y"), o.float("scale", 1f), o.float("rotation"), o.float("opacity", 1f))

    private fun readClip(o: JsonObj): Clip {
        val crop = o.floats("crop").let { if (it.size == 4) CropRect(it[0], it[1], it[2], it[3]) else CropRect() }
        val curve = (o.map["speedCurve"] as? List<*>)?.mapNotNull { p ->
            (p as? List<*>)?.let { if (it.size >= 2) SpeedCurve.Point((it[0] as Number).toFloat(), (it[1] as Number).toFloat()) else null }
        } ?: emptyList()
        return Clip(
            id = o.str("id", newId()), kind = o.enum("kind", ClipKind.VIDEO), assetId = o.strOrNull("assetId"), startUs = o.long("startUs"),
            sourceInUs = o.long("sourceInUs"), sourceOutUs = o.long("sourceOutUs", 1_000_000L), speed = o.float("speed", 1f),
            speedCurve = curve, speedCurveName = o.strOrNull("speedCurveName"), keepPitch = o.bool("keepPitch", true), reversed = o.bool("reversed"),
            volume = o.float("volume", 1f), muted = o.bool("muted"), fadeInUs = o.long("fadeInUs"), fadeOutUs = o.long("fadeOutUs"),
            voicePreset = o.strOrNull("voicePreset"), transform = readTransform(o.obj("transform")),
            keyframes = o.objs("keyframes").map { Keyframe(it.long("timeUs"), readTransform(it.obj("transform")), it.enum("easing", Easing.LINEAR)) },
            animation = o.obj("animation")?.let {
                Animation(it.enum("in", TextAnimType.NONE), it.long("inUs", 400_000), it.enum("out", TextAnimType.NONE), it.long("outUs", 400_000), it.enum("loop", LoopAnimType.NONE))
            } ?: Animation(),
            crop = crop, flipH = o.bool("flipH"), flipV = o.bool("flipV"),
            color = o.obj("color")?.let(::readColor) ?: ColorAdjust(),
            mask = o.obj("mask")?.let {
                Mask(it.enum("shape", MaskShape.NONE), it.float("cx", 0.5f), it.float("cy", 0.5f), it.float("w", 0.5f), it.float("h", 0.5f),
                    it.float("rotation"), it.float("feather", 0.05f), it.bool("invert"))
            } ?: Mask(),
            chroma = o.obj("chroma")?.let { ChromaKey(it.bool("enabled"), it.int("color", 0xFF00FF00.toInt()), it.float("similarity", 0.35f), it.float("smoothness", 0.08f)) } ?: ChromaKey(),
            mosaic = o.obj("mosaic")?.let {
                Mosaic(it.bool("enabled"), it.enum("mode", MosaicMode.PIXELATE), it.float("cx", 0.5f), it.float("cy", 0.5f), it.float("w", 0.3f), it.float("h", 0.2f), it.float("strength", 0.5f))
            } ?: Mosaic(),
            blend = o.enum("blend", BlendMode.NORMAL), text = o.obj("text")?.let(::readText), sticker = o.strOrNull("sticker"), label = o.strOrNull("label"),
            effects = o.objs("effects").mapNotNull { e ->
                e.strOrNull("type")?.let { ClipEffect(it, e.float("intensity", 0.6f), e.float("speed", 1f)) }
            },
            transitionIn = o.obj("transitionIn")?.let { t -> t.strOrNull("type")?.let { Transition(it, t.long("durationUs", 600_000L)) } },
            stickerColor = o.int("stickerColor", 0),
        )
    }

    private fun readColor(o: JsonObj) = ColorAdjust(
        enabled = o.bool("enabled", true), exposure = o.float("exposure"), brightness = o.float("brightness"), contrast = o.float("contrast"),
        saturation = o.float("saturation"), vibrance = o.float("vibrance"), temperature = o.float("temperature"), tint = o.float("tint"),
        highlights = o.float("highlights"), shadows = o.float("shadows"), hue = o.float("hue"), filterId = o.strOrNull("filterId"),
        filterIntensity = o.float("filterIntensity", 1f), lutAssetId = o.strOrNull("lutAssetId"), lutIntensity = o.float("lutIntensity", 1f),
    )

    private fun readText(o: JsonObj): TextContent {
        val s = o.obj("style")
        val style = if (s == null) TextStyle() else TextStyle(
            fontFamily = s.str("font", "sans-serif"), fontAssetId = s.strOrNull("fontAssetId"), size = s.float("size", 0.05f),
            color = s.int("color", -1), bold = s.bool("bold", true), italic = s.bool("italic"), strokeColor = s.int("strokeColor", 0xFF000000.toInt()),
            strokeWidth = s.float("strokeWidth"), backgroundColor = s.int("bg", 0), shadowColor = s.int("shadowColor", 0x99000000.toInt()),
            shadowRadius = s.float("shadowRadius"), letterSpacing = s.float("letterSpacing"), lineSpacing = s.float("lineSpacing", 1f),
            align = s.enum("align", TextAlign.CENTER), maxWidth = s.float("maxWidth", 0.9f),
            gradientColor = s.int("gradient", 0), glowColor = s.int("glowColor", 0), glowRadius = s.float("glowRadius"),
            bgShape = s.enum("bgShape", BgShape.ROUNDED), shadowOffset = s.float("shadowOffset"), uppercase = s.bool("uppercase"),
            underline = s.bool("underline"), presetId = s.strOrNull("preset"),
        )
        return TextContent(
            text = o.str("text"), style = style,
            words = o.objs("words").map { CaptionWord(it.str("t"), it.long("s"), it.long("e"), it.bool("h")) },
            dynamicMode = o.enum("dynamic", DynamicCaptionMode.NONE), highlightColor = o.int("highlightColor", 0xFFFFD400.toInt()),
            secondaryText = o.strOrNull("secondary"), speakerId = o.strOrNull("speaker"), isSubtitle = o.bool("isSubtitle"),
        )
    }
}
