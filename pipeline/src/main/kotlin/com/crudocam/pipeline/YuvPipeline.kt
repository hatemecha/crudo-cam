package com.crudocam.pipeline

import com.crudocam.core.CameraOrientation
import com.crudocam.core.LensFacing
import com.crudocam.core.PipelineOutput
import com.crudocam.core.StageTiming
import com.crudocam.core.YuvColorMatrix
import com.crudocam.core.YuvFrame
import com.crudocam.core.YuvPlane
import com.crudocam.core.YuvRange
import java.security.MessageDigest

class YuvSampleReader(
    private val frame: YuvFrame,
) {
    val width: Int = frame.crop.width
    val height: Int = frame.crop.height

    init {
        require(frame.crop.left >= 0 && frame.crop.top >= 0)
        require(frame.crop.right <= frame.size.width && frame.crop.bottom <= frame.size.height)
        require(width > 0 && height > 0)
        validatePlane(frame.y, frame.crop.right - 1, frame.crop.bottom - 1, "Y")
        validatePlane(
            frame.u,
            (frame.crop.right - 1) / 2,
            (frame.crop.bottom - 1) / 2,
            "U",
        )
        validatePlane(
            frame.v,
            (frame.crop.right - 1) / 2,
            (frame.crop.bottom - 1) / 2,
            "V",
        )
    }

    fun y(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height)
        return sample(frame.y, frame.crop.left + x, frame.crop.top + y)
    }

    fun u(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height)
        return sample(frame.u, (frame.crop.left + x) / 2, (frame.crop.top + y) / 2)
    }

    fun v(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height)
        return sample(frame.v, (frame.crop.left + x) / 2, (frame.crop.top + y) / 2)
    }

    private fun sample(plane: YuvPlane, x: Int, y: Int): Int =
        plane.bytes[y * plane.rowStride + x * plane.pixelStride].toInt() and 0xff

    private fun validatePlane(plane: YuvPlane, finalX: Int, finalY: Int, name: String) {
        require(plane.rowStride > 0 && plane.pixelStride > 0)
        val finalOffset = finalY * plane.rowStride + finalX * plane.pixelStride
        require(finalOffset in plane.bytes.indices) {
            "$name plane is shorter than its declared YUV layout"
        }
    }
}

class YuvPipeline {
    fun process(
        frame: YuvFrame,
        sensorOrientationDegrees: Int,
        deviceRotationDegrees: Int,
        lensFacing: LensFacing = LensFacing.BACK,
        outputMirrored: Boolean = false,
    ): PipelineOutput {
        val warnings = mutableListOf(
            "YUV_420_888 ya pasó por el ISP del fabricante.",
        )
        require(!frame.provenance.isDirectRaw) {
            "Degraded YUV pipeline cannot process a direct RAW source"
        }
        val reader = YuvSampleReader(frame)
        val effectiveRange = if (frame.range == YuvRange.UNKNOWN) {
            warnings += "El dataspace no declaró rango YUV; se usó rango limitado."
            YuvRange.LIMITED
        } else {
            frame.range
        }
        val rotation = CameraOrientation.relativeRotation(
            sensorOrientationDegrees,
            deviceRotationDegrees,
            lensFacing,
        )
        val conversionStart = System.nanoTime()
        val transformed = convertAndTransform(
            frame = frame,
            width = reader.width,
            height = reader.height,
            range = effectiveRange,
            rotation = rotation,
            mirrorHorizontally = outputMirrored,
        )
        val timings = listOf(
            StageTiming(
                "yuv_to_rgb_and_transform",
                (System.nanoTime() - conversionStart) / 1_000_000.0,
            ),
        )
        return PipelineOutput(
            rgb8 = transformed.bytes,
            width = transformed.width,
            height = transformed.height,
            debugPgm16 = null,
            debugMosaic8 = null,
            warnings = warnings,
            sourceSha256 = frame.sha256,
            rgbSha256 = sha256(transformed.bytes),
            fixedLinearGain = 1.0,
            timings = timings,
            provenance = frame.provenance,
            implementation = "optimized_fused_yuv",
            workerBands = 1,
            gammaStrategy = "fixed_yuv",
            allocationEstimateBytes = transformed.bytes.size.toLong(),
            fullFrameBuffersAllocated = 1,
        )
    }

    private fun convertAndTransform(
        frame: YuvFrame,
        width: Int,
        height: Int,
        range: YuvRange,
        rotation: Int,
        mirrorHorizontally: Boolean,
    ): RotatedRgb {
        val outputWidth = if (rotation == 90 || rotation == 270) height else width
        val outputHeight = if (rotation == 90 || rotation == 270) width else height
        val output = ByteArray(width * height * 3)
        val coefficients = fixedCoefficients(frame.colorMatrix, range)
        val crop = frame.crop
        val yPlane = frame.y
        val uPlane = frame.u
        val vPlane = frame.v

        for (sourceY in 0 until height) {
            val absoluteY = crop.top + sourceY
            val yRow = absoluteY * yPlane.rowStride
            val uRow = (absoluteY shr 1) * uPlane.rowStride
            val vRow = (absoluteY shr 1) * vPlane.rowStride
            for (sourceX in 0 until width) {
                val absoluteX = crop.left + sourceX
                val ySample = yPlane.bytes[
                    yRow + absoluteX * yPlane.pixelStride
                ].toInt() and 0xff
                val chromaX = absoluteX shr 1
                val uSample = uPlane.bytes[
                    uRow + chromaX * uPlane.pixelStride
                ].toInt() and 0xff
                val vSample = vPlane.bytes[
                    vRow + chromaX * vPlane.pixelStride
                ].toInt() and 0xff

                val luma = (ySample - coefficients.lumaOffset) * coefficients.lumaScale
                val cb = uSample - 128
                val cr = vSample - 128
                val red = fixedChannel(luma + coefficients.redCr * cr)
                val green = fixedChannel(
                    luma - coefficients.greenCb * cb - coefficients.greenCr * cr,
                )
                val blue = fixedChannel(luma + coefficients.blueCb * cb)

                var targetX: Int
                val targetY: Int
                when (rotation) {
                    0 -> {
                        targetX = sourceX
                        targetY = sourceY
                    }
                    90 -> {
                        targetX = height - 1 - sourceY
                        targetY = sourceX
                    }
                    180 -> {
                        targetX = width - 1 - sourceX
                        targetY = height - 1 - sourceY
                    }
                    else -> {
                        targetX = sourceY
                        targetY = width - 1 - sourceX
                    }
                }
                if (mirrorHorizontally) targetX = outputWidth - 1 - targetX
                val target = (targetY * outputWidth + targetX) * 3
                output[target] = red.toByte()
                output[target + 1] = green.toByte()
                output[target + 2] = blue.toByte()
            }
        }
        return RotatedRgb(output, outputWidth, outputHeight)
    }

    private fun fixedChannel(value: Int): Int = ((value + 512) shr 10).coerceIn(0, 255)

    private fun fixedCoefficients(
        matrix: YuvColorMatrix,
        range: YuvRange,
    ): FixedYuvCoefficients = if (range == YuvRange.FULL) {
        when (matrix) {
            YuvColorMatrix.BT601 -> FixedYuvCoefficients(0, 1024, 1436, 352, 731, 1815)
            YuvColorMatrix.BT709 -> FixedYuvCoefficients(0, 1024, 1613, 192, 480, 1900)
            YuvColorMatrix.BT2020 -> FixedYuvCoefficients(0, 1024, 1510, 168, 585, 1927)
        }
    } else {
        when (matrix) {
            YuvColorMatrix.BT601 -> FixedYuvCoefficients(16, 1192, 1634, 401, 833, 2066)
            YuvColorMatrix.BT709 -> FixedYuvCoefficients(16, 1192, 1836, 219, 546, 2164)
            YuvColorMatrix.BT2020 -> FixedYuvCoefficients(16, 1192, 1719, 187, 666, 2194)
        }
    }

    private data class FixedYuvCoefficients(
        val lumaOffset: Int,
        val lumaScale: Int,
        val redCr: Int,
        val greenCb: Int,
        val greenCr: Int,
        val blueCb: Int,
    )

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
