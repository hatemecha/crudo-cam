package com.crudocam.pipeline

import com.crudocam.core.CameraOrientation
import com.crudocam.core.PipelineConfig
import com.crudocam.core.PipelineOutput
import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import com.crudocam.core.StageTiming
import java.security.MessageDigest
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class RawPipelineImplementation {
    REFERENCE,
    OPTIMIZED_SERIAL,
}

class RawPipeline(
    private val implementation: RawPipelineImplementation = RawPipelineImplementation.OPTIMIZED_SERIAL,
) {
    fun process(
        raw: RawPlane,
        metadata: RawMetadata,
        config: PipelineConfig,
    ): PipelineOutput {
        require(raw.timestampNs == metadata.sensorTimestampNs) {
            "RAW timestamp does not match its TotalCaptureResult"
        }
        require(config.outputMaxMegapixels > 0.0)
        require(config.fixedLinearGain > 0.0 && config.fixedLinearGain.isFinite())
        require(config.jpegQuality in 1..100)
        require(raw.provenance == metadata.provenance) {
            "RAW pixels and metadata have different source provenance"
        }

        val timings = mutableListOf<StageTiming>()
        val warnings = mutableListOf<String>()
        val reader = timed("validate_and_unpack", timings) { RawSampleReader(raw) }
        val gains = WhiteBalanceResolver.resolve(
            metadata.colorCorrectionGains,
            metadata.neutralColorPointRgb,
        )
        val mosaic = NormalizedMosaic(
            reader = reader,
            cfa = metadata.cfa,
            blackLevelsRggb = metadata.blackLevelsRggb.map(Float::toDouble).toDoubleArray(),
            whiteLevel = metadata.whiteLevel.toDouble(),
            gains = gains,
            lensShadingMap = metadata.lensShadingMap,
            preCorrectionActiveArray = metadata.preCorrectionActiveArray,
            rawImageSensorRect = metadata.rawImageSensorRect,
        )
        if (metadata.lensShadingMap == null) {
            warnings += "No lens shading map was available; corner shading was not corrected."
        }
        if (!metadata.usedDynamicBlackLevel) {
            warnings += "Static black level fallback was used."
        }
        if (!metadata.usedDynamicWhiteLevel) {
            warnings += "Static white level fallback was used."
        }

        val colorTransform = timed("resolve_color", timings) {
            ColorTransformResolver.resolve(metadata)
        }
        warnings += colorTransform.warnings
        val sensorToLinearSrgb = when (colorTransform.destination) {
            ColorTransformDestination.LINEAR_SRGB -> colorTransform.matrix
            ColorTransformDestination.XYZ_D50 -> XYZ_D50_TO_LINEAR_SRGB * colorTransform.matrix
        }
        val demosaicer = BilinearDemosaicer(mosaic)
        val scale = outputScale(mosaic.width, mosaic.height, config.outputMaxMegapixels)
        val outputWidth = ceil(mosaic.width.toDouble() / scale).toInt()
        val outputHeight = ceil(mosaic.height.toDouble() / scale).toInt()

        val rotation = CameraOrientation.relativeRotation(
            metadata.sensorOrientationDegrees,
            metadata.deviceRotationDegrees,
            metadata.lensFacing,
        )
        val rendered = when (implementation) {
            RawPipelineImplementation.REFERENCE -> {
                val unrotatedRgb = timed("demosaic_color_downsample", timings) {
                    renderRgb8Reference(
                        demosaicer,
                        sensorToLinearSrgb,
                        outputWidth,
                        outputHeight,
                        mosaic.width,
                        mosaic.height,
                        scale,
                        config.fixedLinearGain,
                    )
                }
                timed("rotate_and_mirror", timings) {
                    RgbRotator.transform(
                        unrotatedRgb,
                        outputWidth,
                        outputHeight,
                        rotation,
                        metadata.outputMirrored,
                    )
                }
            }
            RawPipelineImplementation.OPTIMIZED_SERIAL ->
                timed("demosaic_color_downsample_transform", timings) {
                    renderRgb8Fused(
                        demosaicer,
                        sensorToLinearSrgb,
                        outputWidth,
                        outputHeight,
                        mosaic.width,
                        mosaic.height,
                        scale,
                        config.fixedLinearGain,
                        rotation,
                        metadata.outputMirrored,
                    )
                }
        }

        val debugMosaic = if (config.emitDebugArtifacts) {
            NormalizedMosaic(
                reader = reader,
                cfa = metadata.cfa,
                blackLevelsRggb = metadata.blackLevelsRggb.map(Float::toDouble).toDoubleArray(),
                whiteLevel = metadata.whiteLevel.toDouble(),
                gains = RggbGains(1f, 1f, 1f, 1f),
                lensShadingMap = null,
            )
        } else {
            null
        }
        val pgm = debugMosaic?.let { timed("debug_pgm", timings) { PgmEncoder.encode16(it) } }
        val mosaic8 = debugMosaic?.let { artifact ->
            ByteArray(artifact.width * artifact.height) { index ->
                val x = index % artifact.width
                val y = index / artifact.width
                (artifact.sample(x, y).coerceIn(0.0, 1.0) * 255.0).roundToInt().toByte()
            }
        }
        val rgbBufferBytes = outputWidth.toLong() * outputHeight * 3
        val extraTransformBuffers = if (implementation == RawPipelineImplementation.REFERENCE) {
            (if (rotation == 0) 0 else 1) + (if (metadata.outputMirrored) 1 else 0)
        } else {
            0
        }
        val shadingLookupBytes = if (metadata.lensShadingMap == null) {
            0L
        } else {
            (mosaic.width.toLong() + mosaic.height) * (Int.SIZE_BYTES * 2 + Double.SIZE_BYTES)
        }

        return PipelineOutput(
            rgb8 = rendered.bytes,
            width = rendered.width,
            height = rendered.height,
            debugPgm16 = pgm,
            debugMosaic8 = mosaic8,
            warnings = warnings,
            sourceSha256 = raw.sha256,
            rgbSha256 = sha256(rendered.bytes),
            fixedLinearGain = config.fixedLinearGain,
            timings = timings,
            provenance = raw.provenance,
            implementation = implementation.name.lowercase(),
            workerBands = 1,
            gammaStrategy = if (implementation == RawPipelineImplementation.REFERENCE) {
                "pow"
            } else {
                "srgb8_thresholds"
            },
            allocationEstimateBytes =
                rgbBufferBytes * (1 + extraTransformBuffers) + shadingLookupBytes + 24,
            fullFrameBuffersAllocated = 1 + extraTransformBuffers,
            demosaicPixelCount = mosaic.width.toLong() * mosaic.height,
        )
    }

    private fun renderRgb8Reference(
        demosaicer: BilinearDemosaicer,
        transform: Matrix3,
        outputWidth: Int,
        outputHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Int,
        fixedLinearGain: Double,
    ): ByteArray {
        val rgb = ByteArray(outputWidth * outputHeight * 3)
        for (y in 0 until outputHeight) {
            for (x in 0 until outputWidth) {
                val linear = areaAveragedLinearPixel(
                    demosaicer,
                    transform,
                    x,
                    y,
                    sourceWidth,
                    sourceHeight,
                    scale,
                )
                val destination = (y * outputWidth + x) * 3
                for (channel in 0..2) {
                    rgb[destination + channel] = (
                        SrgbTransfer.encode(linear[channel] * fixedLinearGain)
                            .coerceIn(0.0, 1.0) * 255.0
                        ).roundToInt().toByte()
                }
            }
        }
        return rgb
    }

    private fun renderRgb8Fused(
        demosaicer: BilinearDemosaicer,
        transform: Matrix3,
        outputWidth: Int,
        outputHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Int,
        fixedLinearGain: Double,
        rotation: Int,
        mirrorHorizontally: Boolean,
    ): RotatedRgb {
        val finalWidth = if (rotation == 90 || rotation == 270) outputHeight else outputWidth
        val finalHeight = if (rotation == 90 || rotation == 270) outputWidth else outputHeight
        val rgb = ByteArray(outputWidth * outputHeight * 3)
        val sample = DoubleArray(3)
        val matrix = transform.values
        val m0 = matrix[0]
        val m1 = matrix[1]
        val m2 = matrix[2]
        val m3 = matrix[3]
        val m4 = matrix[4]
        val m5 = matrix[5]
        val m6 = matrix[6]
        val m7 = matrix[7]
        val m8 = matrix[8]
        for (outputY in 0 until outputHeight) {
            val startY = outputY * scale
            val endY = (startY + scale).coerceAtMost(sourceHeight)
            for (outputX in 0 until outputWidth) {
                val startX = outputX * scale
                val endX = (startX + scale).coerceAtMost(sourceWidth)
                var redSum = 0.0
                var greenSum = 0.0
                var blueSum = 0.0
                var count = 0
                for (sourceY in startY until endY) {
                    for (sourceX in startX until endX) {
                        demosaicer.rgbAt(sourceX, sourceY, sample)
                        val sensorRed = sample[0]
                        val sensorGreen = sample[1]
                        val sensorBlue = sample[2]
                        redSum += m0 * sensorRed + m1 * sensorGreen + m2 * sensorBlue
                        greenSum += m3 * sensorRed + m4 * sensorGreen + m5 * sensorBlue
                        blueSum += m6 * sensorRed + m7 * sensorGreen + m8 * sensorBlue
                        count++
                    }
                }
                var targetX: Int
                val targetY: Int
                when (rotation) {
                    0 -> {
                        targetX = outputX
                        targetY = outputY
                    }
                    90 -> {
                        targetX = outputHeight - 1 - outputY
                        targetY = outputX
                    }
                    180 -> {
                        targetX = outputWidth - 1 - outputX
                        targetY = outputHeight - 1 - outputY
                    }
                    else -> {
                        targetX = outputY
                        targetY = outputWidth - 1 - outputX
                    }
                }
                if (mirrorHorizontally) targetX = finalWidth - 1 - targetX
                val destination = (targetY * finalWidth + targetX) * 3
                rgb[destination] = encodeChannel(redSum / count * fixedLinearGain)
                rgb[destination + 1] = encodeChannel(greenSum / count * fixedLinearGain)
                rgb[destination + 2] = encodeChannel(blueSum / count * fixedLinearGain)
            }
        }
        return RotatedRgb(rgb, finalWidth, finalHeight)
    }

    private fun encodeChannel(linear: Double): Byte = Srgb8Transfer.encode(linear)

    private fun areaAveragedLinearPixel(
        demosaicer: BilinearDemosaicer,
        transform: Matrix3,
        outputX: Int,
        outputY: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Int,
    ): DoubleArray {
        val startX = outputX * scale
        val startY = outputY * scale
        val endX = (startX + scale).coerceAtMost(sourceWidth)
        val endY = (startY + scale).coerceAtMost(sourceHeight)
        val sum = DoubleArray(3)
        var count = 0
        for (sourceY in startY until endY) {
            for (sourceX in startX until endX) {
                val pixel = transform * demosaicer.rgbAt(sourceX, sourceY)
                for (channel in 0..2) sum[channel] += pixel[channel]
                count++
            }
        }
        require(count > 0)
        return DoubleArray(3) { sum[it] / count }
    }

    private fun outputScale(width: Int, height: Int, maximumMegapixels: Double): Int {
        val maximumPixels = maximumMegapixels * 1_000_000.0
        var scale = 1
        while (ceil(width.toDouble() / scale) * ceil(height.toDouble() / scale) > maximumPixels) {
            scale++
        }
        return scale
    }

    private inline fun <T> timed(
        name: String,
        timings: MutableList<StageTiming>,
        block: () -> T,
    ): T {
        val start = System.nanoTime()
        return block().also {
            timings += StageTiming(name, (System.nanoTime() - start) / 1_000_000.0)
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    companion object {
        private val XYZ_D50_TO_LINEAR_SRGB = Matrix3(
            doubleArrayOf(
                3.1341359569958707, -1.6173863321612538, -0.4906619460083532,
                -0.978795502912089, 1.916254567259524, 0.0334427311613195,
                0.07195537988411677, -0.2289768264158322, 1.405386058324125,
            ),
        )
    }
}

data class RotatedRgb(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
)

object RgbRotator {
    fun transform(
        source: ByteArray,
        width: Int,
        height: Int,
        degrees: Int,
        mirrorHorizontally: Boolean,
    ): RotatedRgb {
        val rotated = rotate(source, width, height, degrees)
        if (!mirrorHorizontally) return rotated
        val output = ByteArray(rotated.bytes.size)
        for (y in 0 until rotated.height) {
            for (x in 0 until rotated.width) {
                val sourceOffset = (y * rotated.width + x) * 3
                val targetOffset = (y * rotated.width + rotated.width - 1 - x) * 3
                rotated.bytes.copyInto(output, targetOffset, sourceOffset, sourceOffset + 3)
            }
        }
        return RotatedRgb(output, rotated.width, rotated.height)
    }

    fun rotate(source: ByteArray, width: Int, height: Int, degrees: Int): RotatedRgb {
        require(source.size == width * height * 3)
        require(degrees in setOf(0, 90, 180, 270))
        if (degrees == 0) return RotatedRgb(source, width, height)

        val outputWidth = if (degrees == 90 || degrees == 270) height else width
        val outputHeight = if (degrees == 90 || degrees == 270) width else height
        val output = ByteArray(source.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val (targetX, targetY) = when (degrees) {
                    90 -> height - 1 - y to x
                    180 -> width - 1 - x to height - 1 - y
                    else -> y to width - 1 - x
                }
                val sourceOffset = (y * width + x) * 3
                val targetOffset = (targetY * outputWidth + targetX) * 3
                output[targetOffset] = source[sourceOffset]
                output[targetOffset + 1] = source[sourceOffset + 1]
                output[targetOffset + 2] = source[sourceOffset + 2]
            }
        }
        return RotatedRgb(output, outputWidth, outputHeight)
    }
}
