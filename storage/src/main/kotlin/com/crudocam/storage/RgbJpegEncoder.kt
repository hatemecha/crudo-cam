package com.crudocam.storage

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import com.crudocam.core.PipelineOutput
import com.crudocam.core.StageTiming
import java.io.ByteArrayOutputStream

data class EncodedJpeg(
    val bytes: ByteArray,
    val sha256: String,
    val timing: StageTiming,
)

object RgbJpegEncoder {
    fun encode(output: PipelineOutput, quality: Int = 95): EncodedJpeg {
        require(quality in 1..100)
        require(output.rgb8.size == output.width * output.height * 3)
        val start = System.nanoTime()
        val bitmap = createBitmap(output.width, output.height)
        try {
            val row = IntArray(output.width)
            for (y in 0 until output.height) {
                for (x in 0 until output.width) {
                    val offset = (y * output.width + x) * 3
                    val red = output.rgb8[offset].toInt() and 0xff
                    val green = output.rgb8[offset + 1].toInt() and 0xff
                    val blue = output.rgb8[offset + 2].toInt() and 0xff
                    row[x] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
                }
                bitmap.setPixels(row, 0, output.width, 0, y, output.width, 1)
            }
            val bytes = ByteArrayOutputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)) {
                    "Android JPEG encoder returned false"
                }
                stream.toByteArray()
            }
            return EncodedJpeg(
                bytes = bytes,
                sha256 = sha256(bytes),
                timing = StageTiming(
                    stage = "jpeg_encode",
                    durationMs = (System.nanoTime() - start) / 1_000_000.0,
                ),
            )
        } finally {
            bitmap.recycle()
        }
    }
}
