@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.zaircut.app.engine

import android.content.Context
import android.net.Uri
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.SingleColorLut
import com.zaircut.core.color.ColorPipeline
import com.zaircut.core.color.CubeLut
import com.zaircut.core.model.ChromaKey
import com.zaircut.core.model.ColorAdjust
import com.zaircut.core.model.Mask
import com.zaircut.core.model.MaskShape
import com.zaircut.core.model.Mosaic
import com.zaircut.core.model.MosaicMode
import java.util.concurrent.ConcurrentHashMap

/**
 * Generic fragment-shader effect for Media3's GL pipeline. Used for chroma key, shape masks and
 * mosaic. Uniforms may depend on the frame time, so the same effect works in preview and export.
 */
class ShaderEffect(
    private val fragmentShader: String,
    private val uniforms: (presentationTimeUs: Long) -> Map<String, FloatArray>,
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    private inner class Program(useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity= */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX_SHADER, fragmentShader)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var width = 1
        private var height = 1

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            val identity = GlUtil.create4x4IdentityMatrix()
            program.setFloatsUniform("uTransformationMatrix", identity)
            program.setFloatsUniform("uTexTransformationMatrix", identity)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            width = inputWidth
            height = inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
                program.setFloatsUniformIfPresent("uResolution", floatArrayOf(width.toFloat(), height.toFloat()))
                for ((name, value) in uniforms(presentationTimeUs)) program.setFloatsUniformIfPresent(name, value)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    companion object {
        const val VERTEX_SHADER = """#version 100
attribute vec4 aFramePosition;
uniform mat4 uTransformationMatrix;
uniform mat4 uTexTransformationMatrix;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = uTransformationMatrix * aFramePosition;
  vec4 texturePosition = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
  vTexSamplingCoord = (uTexTransformationMatrix * texturePosition).xy;
}"""

        private const val HEADER = """#version 100
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uResolution;
varying vec2 vTexSamplingCoord;
"""

        val CHROMA = HEADER + """
uniform vec3 uKey;
uniform float uSimilarity;
uniform float uSmoothness;
vec2 chroma(vec3 c) {
  return vec2(c.r * -0.169 + c.g * -0.331 + c.b * 0.5, c.r * 0.5 + c.g * -0.419 + c.b * -0.081);
}
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float d = distance(chroma(c.rgb), chroma(uKey)) - uSimilarity * 0.5;
  float a = clamp(d / max(uSmoothness, 0.0001), 0.0, 1.0);
  float spill = clamp(d / 0.08, 0.0, 1.0);
  float l = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));
  gl_FragColor = vec4(mix(vec3(l), c.rgb, spill), c.a * a * a);
}"""

        // Shape mask. Positions use a top-left origin; distances are aspect-corrected.
        val MASK = HEADER + """
uniform float uShape;
uniform vec2 uCenter;
uniform vec2 uSize;
uniform float uRotation;
uniform float uFeather;
uniform float uInvert;
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float aspect = uResolution.x / max(uResolution.y, 1.0);
  vec2 p = vec2(vTexSamplingCoord.x, 1.0 - vTexSamplingCoord.y);
  vec2 d = p - uCenter;
  d.x *= aspect;
  float s = sin(-uRotation);
  float co = cos(-uRotation);
  d = vec2(d.x * co - d.y * s, d.x * s + d.y * co);
  float f = max(uFeather, 0.001);
  float m = 1.0;
  if (uShape < 1.5) {
    m = smoothstep(-f, f, d.y);
  } else if (uShape < 2.5) {
    m = 1.0 - smoothstep(uSize.y * 0.5 - f, uSize.y * 0.5 + f, abs(d.y));
  } else if (uShape < 3.5) {
    vec2 q = d / vec2(max(uSize.x * aspect * 0.5, 0.001), max(uSize.y * 0.5, 0.001));
    float len = length(q);
    float fe = f / max(min(uSize.x * aspect, uSize.y) * 0.5, 0.001);
    m = 1.0 - smoothstep(1.0 - fe, 1.0 + fe, len);
  } else {
    vec2 q = abs(d) - vec2(uSize.x * aspect * 0.5, uSize.y * 0.5);
    float dist = max(q.x, q.y);
    m = 1.0 - smoothstep(-f, f, dist);
  }
  if (uInvert > 0.5) m = 1.0 - m;
  gl_FragColor = vec4(c.rgb, c.a * m);
}"""

        val MOSAIC = HEADER + """
uniform vec4 uRect;
uniform float uStrength;
uniform float uMode;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec2 p = vec2(uv.x, 1.0 - uv.y);
  vec4 c = texture2D(uTexSampler, uv);
  bool inside = abs(p.x - uRect.x) <= uRect.z * 0.5 && abs(p.y - uRect.y) <= uRect.w * 0.5;
  if (inside) {
    if (uMode < 0.5) {
      float block = mix(6.0, 64.0, uStrength);
      vec2 q = (floor(uv * uResolution / block) + 0.5) * block / uResolution;
      c = texture2D(uTexSampler, q);
    } else {
      vec2 px = mix(2.0, 14.0, uStrength) / uResolution;
      vec4 acc = vec4(0.0);
      for (int i = -2; i <= 2; i++) {
        for (int j = -2; j <= 2; j++) {
          acc += texture2D(uTexSampler, uv + vec2(float(i), float(j)) * px);
        }
      }
      c = acc / 25.0;
    }
  }
  gl_FragColor = c;
}"""

        fun chromaUniforms(k: ChromaKey): Map<String, FloatArray> = mapOf(
            "uKey" to floatArrayOf(((k.color shr 16) and 0xFF) / 255f, ((k.color shr 8) and 0xFF) / 255f, (k.color and 0xFF) / 255f),
            "uSimilarity" to floatArrayOf(k.similarity), "uSmoothness" to floatArrayOf(k.smoothness),
        )

        fun maskUniforms(m: Mask): Map<String, FloatArray> {
            val shape = when (m.shape) {
                MaskShape.NONE, MaskShape.LINEAR -> 1f
                MaskShape.MIRROR -> 2f
                MaskShape.CIRCLE -> 3f
                MaskShape.RECTANGLE -> 4f
            }
            return mapOf(
                "uShape" to floatArrayOf(shape), "uCenter" to floatArrayOf(m.cx, m.cy), "uSize" to floatArrayOf(m.width, m.height),
                "uRotation" to floatArrayOf(Math.toRadians(m.rotation.toDouble()).toFloat()), "uFeather" to floatArrayOf(m.feather),
                "uInvert" to floatArrayOf(if (m.invert) 1f else 0f),
            )
        }

        fun mosaicUniforms(m: Mosaic): Map<String, FloatArray> = mapOf(
            "uRect" to floatArrayOf(m.cx, m.cy, m.width, m.height), "uStrength" to floatArrayOf(m.strength),
            "uMode" to floatArrayOf(if (m.mode == MosaicMode.BLUR) 1f else 0f),
        )

        /** Settings are read through the supplier on every frame (live preview editing). */
        fun chroma(k: () -> ChromaKey): ShaderEffect = ShaderEffect(CHROMA) { chromaUniforms(k()) }
        fun mask(m: () -> Mask): ShaderEffect = ShaderEffect(MASK) { maskUniforms(m()) }
        fun mosaic(m: () -> Mosaic): ShaderEffect = ShaderEffect(MOSAIC) { mosaicUniforms(m()) }

        fun chroma(k: ChromaKey): ShaderEffect = chroma { k }
        fun mask(m: Mask): ShaderEffect = mask { m }
        fun mosaic(m: Mosaic): ShaderEffect = mosaic { m }
    }
}

/**
 * Bakes clip color settings into 3D LUTs and caches them by settings, so identical settings share
 * one LUT and re-opening a project produces the same colors.
 */
class LutCache(private val context: Context) {
    private val cubes = ConcurrentHashMap<String, CubeLut>()
    private val baked = ConcurrentHashMap<String, Array<Array<IntArray>>>()

    fun lutEffect(adjust: ColorAdjust, lutUri: String?): SingleColorLut {
        val key = adjust.toString() + "|" + lutUri
        val cube = baked.getOrPut(key) {
            val external = lutUri?.let { loadCube(it) }
            ColorPipeline.bake(ColorPipeline.function(adjust, external), 33)
        }
        return SingleColorLut.createFromCube(cube)
    }

    fun loadCube(uri: String): CubeLut? = cubes[uri] ?: try {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?.let { CubeLut.parse(it) }?.also { cubes[uri] = it }
    } catch (e: Exception) {
        null
    }

    fun clear() {
        baked.clear()
        cubes.clear()
    }
}
