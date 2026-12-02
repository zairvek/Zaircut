package com.zaircut.core.gif

import java.io.OutputStream

/**
 * Animated GIF89a encoder (no dependencies). Uses a fixed 6x7x6 color cube (252 colors) with ordered
 * dithering, which is fast enough to run on the phone while exporting frames from a video.
 */
class GifEncoder(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    /** Delay between frames in 1/100 s. */
    private val delayCs: Int,
    /** 0 = loop forever. */
    private val loopCount: Int = 0,
) {
    private var started = false
    private var finished = false

    private val palette: IntArray = IntArray(256).also { p ->
        var i = 0
        for (r in 0 until 6) for (g in 0 until 7) for (b in 0 until 6) {
            p[i++] = ((r * 255 / 5) shl 16) or ((g * 255 / 6) shl 8) or (b * 255 / 5)
        }
    }

    private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    fun addFrame(argb: IntArray) {
        require(!finished) { "Encoder already finished" }
        require(argb.size == width * height) { "Frame size mismatch" }
        if (!started) writeHeader()
        // Graphic control extension.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, (delayCs and 0xFF).toByte(), ((delayCs shr 8) and 0xFF).toByte(), 0, 0))
        // Image descriptor (no local color table).
        out.write(0x2C)
        writeShort(0); writeShort(0); writeShort(width); writeShort(height)
        out.write(0)
        val indices = ByteArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val c = argb[i]
            val d = (bayer[(y and 3) * 4 + (x and 3)] - 7.5f) / 16f
            val r = quant(((c shr 16) and 0xFF) / 255f, 5, d)
            val g = quant(((c shr 8) and 0xFF) / 255f, 6, d)
            val b = quant((c and 0xFF) / 255f, 5, d)
            indices[i] = (r * 42 + g * 6 + b).toByte()
        }
        lzw(indices)
    }

    private fun quant(v: Float, levels: Int, dither: Float): Int =
        Math.round((v * levels + dither * 0.9f)).coerceIn(0, levels)

    fun finish() {
        if (finished) return
        if (!started) writeHeader()
        out.write(0x3B)
        out.flush()
        finished = true
    }

    private fun writeHeader() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width); writeShort(height)
        out.write(0xF7) // global color table, 8 bits, 256 entries
        out.write(0)
        out.write(0)
        for (c in palette) {
            out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
        }
        // Netscape looping extension.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(3, 1, (loopCount and 0xFF).toByte(), ((loopCount shr 8) and 0xFF).toByte(), 0))
        started = true
    }

    private fun writeShort(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private fun lzw(data: ByteArray) {
        val minCodeSize = 8
        out.write(minCodeSize)
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        val block = ByteArray(255)
        var blockLen = 0
        var bitBuf = 0
        var bitCount = 0
        var codeSize = minCodeSize + 1
        var next = eoi + 1
        val dict = HashMap<Int, Int>(4096)

        fun flushBlock() {
            if (blockLen > 0) {
                out.write(blockLen)
                out.write(block, 0, blockLen)
                blockLen = 0
            }
        }

        fun emit(code: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                block[blockLen++] = (bitBuf and 0xFF).toByte()
                if (blockLen == 255) flushBlock()
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        emit(clear)
        if (data.isEmpty()) {
            emit(eoi)
        } else {
            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val k = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or k
                val existing = dict[key]
                if (existing != null) {
                    prefix = existing
                } else {
                    emit(prefix)
                    if (next < 4096) {
                        dict[key] = next++
                        if (next > (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        emit(clear)
                        dict.clear()
                        codeSize = minCodeSize + 1
                        next = eoi + 1
                    }
                    prefix = k
                }
            }
            emit(prefix)
            emit(eoi)
        }
        if (bitCount > 0) {
            block[blockLen++] = (bitBuf and 0xFF).toByte()
            if (blockLen == 255) flushBlock()
        }
        flushBlock()
        out.write(0) // block terminator
    }
}
