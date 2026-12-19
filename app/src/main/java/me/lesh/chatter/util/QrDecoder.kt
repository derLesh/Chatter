package me.lesh.chatter.util

import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds a QR code in one camera frame, on the phone, with ZXing. */
object QrDecoder {
    /**
     * [luminance] is the frame's brightness plane, one byte per pixel, rows [rowStride] bytes apart;
     * the camera may pad each row beyond [width]. Null when the frame holds no readable code.
     */
    fun decode(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        // A website in dark mode may draw the code light on dark, so a miss is tried again
        // inverted. MultiFormatReader can do that too, but would keep every other barcode format
        // in the app.
        return read(bitmap) ?: read(bitmap.apply { blackMatrix.flip() })
    }

    private fun read(bitmap: BinaryBitmap): String? = try {
        // A reader keeps state between calls, so each attempt gets its own.
        QRCodeReader().decode(bitmap).text
    } catch (_: ReaderException) {
        null
    }
}
