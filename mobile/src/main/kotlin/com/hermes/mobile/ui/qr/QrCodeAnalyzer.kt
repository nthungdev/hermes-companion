package com.hermes.mobile.ui.qr

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

class QrCodeAnalyzer(
    private val onQrDetected: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            val raw = decodeQrBytes(
                reader = reader,
                yuvBytes = bytes,
                rowStride = plane.rowStride,
                width = image.width,
                height = image.height,
            )
            if (raw != null) {
                onQrDetected(raw)
            }
        } finally {
            image.close()
        }
    }
}

internal fun decodeQrBytes(
    reader: MultiFormatReader,
    yuvBytes: ByteArray,
    rowStride: Int,
    width: Int,
    height: Int,
): String? {
    if (width <= 0 || height <= 0 || rowStride < width) return null
    val compact = if (rowStride == width) {
        yuvBytes
    } else {
        ByteArray(width * height).also { out ->
            for (row in 0 until height) {
                val srcOffset = row * rowStride
                if (srcOffset + width <= yuvBytes.size) {
                    System.arraycopy(yuvBytes, srcOffset, out, row * width, width)
                }
            }
        }
    }
    val source = PlanarYUVLuminanceSource(compact, width, height, 0, 0, width, height, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    return try {
        reader.decodeWithState(bitmap).text
    } catch (_: NotFoundException) {
        null
    } finally {
        reader.reset()
    }
}
