package me.lesh.chatter.net

import okio.Buffer
import okio.ByteString.Companion.decodeHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The memory a picture takes is known from its header, written here without any image data. */
class PictureNeedsTest {
    private val pixels = 6_000L * 4_000

    /** [measured]: what Android says when it is asked for the size. */
    private fun needs(measured: Long = pixels, header: Buffer.() -> Unit) = PictureNeeds.of(Buffer().apply(header)) { measured }

    private fun neverMeasured(header: Buffer.() -> Unit) = PictureNeeds.of(Buffer().apply(header)) { error("known from the header") }

    private fun Buffer.jpegStart() = write("ffd8".decodeHex())

    private fun Buffer.segment(marker: Int, content: Buffer.() -> Unit) {
        val bytes = Buffer().apply(content)
        writeByte(0xFF).writeByte(marker).writeShort(bytes.size.toInt() + 2).writeAll(bytes)
    }

    /** [sampling]: one byte per color, across and down. */
    private fun Buffer.jpegSize(marker: Int, sampling: List<Int>, width: Int = 6_000, height: Int = 4_000) = segment(marker) {
        writeByte(8).writeShort(height).writeShort(width).writeByte(sampling.size)
        sampling.forEachIndexed { index, samples -> writeByte(index + 1).writeByte(samples).writeByte(0) }
    }

    private fun Buffer.jpegData(colors: Int) = segment(0xDA) {
        writeByte(colors)
        repeat(colors) { writeByte(it + 1).writeByte(0) }
        writeByte(0).writeByte(63).writeByte(0)
    }

    private fun Buffer.jpeg(marker: Int = 0xC0, sampling: List<Int> = HALF_COLOR, colorsPerPass: Int = 3, width: Int = 6_000, height: Int = 4_000) {
        jpegStart()
        segment(0xE1) { writeUtf8("Exif").write(ByteArray(300)) }
        jpegSize(marker, sampling, width, height)
        jpegData(colorsPerPass)
        write("0011ff0022ffd9".decodeHex())
    }

    @Test
    fun anOrdinaryPhotoOfAnySizeTakesNothing() {
        assertEquals(0, neverMeasured { jpeg() }.decoding)
        assertEquals(0, neverMeasured { jpeg(width = 16_320, height = 12_240) }.decoding)
    }

    @Test
    fun aPhotoStoredInPassesIsUnpackedWhole() {
        assertEquals(pixels * 3, neverMeasured { jpeg(marker = 0xC2) }.decoding)
        assertEquals(pixels * 6, neverMeasured { jpeg(marker = 0xC2, sampling = FULL_COLOR) }.decoding)
        assertEquals(pixels * 2, neverMeasured { jpeg(marker = 0xC2, sampling = listOf(0x11), colorsPerPass = 1) }.decoding)
        assertEquals(pixels * 6, neverMeasured { jpeg(sampling = FULL_COLOR, colorsPerPass = 1) }.decoding)
    }

    @Test
    fun theBrightnessMapBehindAPhotoCountsToo() {
        fun photoWithMap(marker: Int) = neverMeasured {
            jpegStart()
            segment(0xE2) { writeUtf8("MPF").writeByte(0) }
            jpegSize(0xC0, HALF_COLOR, 600, 400)
            jpegData(3)
            write(ByteArray(20_000))
            jpeg(marker, sampling = listOf(0x11), colorsPerPass = 1)
        }
        assertEquals(pixels * 4, photoWithMap(0xC0).decoding)
        assertEquals(pixels * 6, photoWithMap(0xC2).decoding)
    }

    private fun Buffer.png(bits: Int, interlaced: Boolean) {
        write("89504e470d0a1a0a0000000d49484452".decodeHex()).writeInt(6_000).writeInt(4_000)
        writeByte(bits).writeByte(6).writeByte(0).writeByte(0).writeByte(if (interlaced) 1 else 0)
    }

    @Test
    fun onlyAnInterlacedPngIsUnpackedWhole() {
        assertEquals(0, neverMeasured { png(bits = 8, interlaced = false) }.decoding)
        assertEquals(pixels * 4, neverMeasured { png(bits = 8, interlaced = true) }.decoding)
        assertEquals(pixels * 8, neverMeasured { png(bits = 16, interlaced = true) }.decoding)
    }

    private fun Buffer.webp(chunks: Buffer.() -> Unit) {
        writeUtf8("RIFF").writeIntLe(1_000).writeUtf8("WEBP").chunks()
    }

    private fun Buffer.canvas(flags: Int, size: Int = 10) {
        writeUtf8("VP8X").writeIntLe(size).writeByte(flags).write(ByteArray(3))
        for (side in listOf(5_999, 3_999)) writeByte(side and 0xFF).writeByte(side shr 8 and 0xFF).writeByte(side shr 16)
    }

    private fun Buffer.chunk(name: String) = writeUtf8(name).writeIntLe(3).write(ByteArray(4))

    @Test
    fun aWebpIsUnpackedWholeUnlessItIsLossyThroughout() {
        assertEquals(0, neverMeasured { webp { chunk("VP8 ") } }.decoding)
        assertEquals(0, neverMeasured { webp { canvas(0); chunk("ICCP"); chunk("VP8 ") } }.decoding)
        assertEquals(pixels * 5, neverMeasured { webp { canvas(0x10); chunk("ALPH"); chunk("VP8 ") } }.decoding)
        val lossless = neverMeasured { webp { writeUtf8("VP8L").writeIntLe(9).writeByte(0x2F).writeIntLe(5_999 or (3_999 shl 14)) } }
        assertEquals(pixels * 5, lossless.decoding)
    }

    @Test
    fun anAnimatedWebpTakesItsMemoryForEachFrameOnly() {
        val needs = neverMeasured { webp { canvas(0x02) } }
        assertTrue(needs.animated)
        assertEquals(pixels * 5, needs.decoding)
        assertEquals(0, needs.playing)
    }

    @Test
    fun aGifKeepsItsMemoryAndIsMeasuredByAndroid() {
        val needs = needs { writeUtf8("GIF89a").writeShortLe(1).writeShortLe(1).write(ByteArray(20)) }
        assertTrue(needs.animated)
        assertEquals(pixels * 4, needs.decoding)
        assertEquals(pixels * 4, needs.playing)
    }

    @Test
    fun whatIsNotUnderstoodCountsAsTheCostliestKind() {
        val unknown = needs { writeInt(28).writeUtf8("ftypavif").write(ByteArray(40)) }
        assertFalse(unknown.animated)
        assertEquals(pixels * 8, unknown.decoding)
        assertEquals(pixels * 8, needs { jpegStart(); segment(0xDB) { write(ByteArray(64)) } }.decoding)
        assertEquals(pixels * 8, needs { jpegStart(); jpegData(3) }.decoding)
        assertEquals(pixels * 8, needs { webp { canvas(0, size = 4) } }.decoding)
        assertEquals(pixels * 8, needs { webp { canvas(0) } }.decoding)
        assertEquals(pixels * 8, needs { write("89504e470d0a1a0a00".decodeHex()) }.decoding)
        assertEquals(0, needs(measured = 0) { writeUtf8("<html>") }.decoding)
        assertEquals(0, needs(measured = 0) {}.decoding)
    }

    @Test
    fun noSizeInAHeaderOverflows() {
        val needs = neverMeasured {
            write("89504e470d0a1a0a0000000d49484452".decodeHex()).writeInt(-1).writeInt(-1)
            writeByte(16).writeByte(6).writeByte(0).writeByte(0).writeByte(1)
        }
        assertTrue(needs.decoding > 1L shl 40)
    }

    private companion object {
        val HALF_COLOR = listOf(0x22, 0x11, 0x11)
        val FULL_COLOR = listOf(0x11, 0x11, 0x11)
    }
}
