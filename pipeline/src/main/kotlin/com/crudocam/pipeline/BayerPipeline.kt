package com.crudocam.pipeline

import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntRect
import com.crudocam.core.LensShadingMapData
import com.crudocam.core.RggbGains
import kotlin.math.floor

enum class CfaChannel(
    val symbol: Char,
    val rggbIndex: Int,
) {
    RED('R', 0),
    GREEN_EVEN('G', 1),
    GREEN_ODD('G', 2),
    BLUE('B', 3),
}

object BayerPattern {
    fun channelAt(cfa: ColorFilterArrangement, x: Int, y: Int): CfaChannel {
        val evenX = x and 1 == 0
        val evenY = y and 1 == 0
        return when (cfa) {
            ColorFilterArrangement.RGGB -> when {
                evenY && evenX -> CfaChannel.RED
                evenY -> CfaChannel.GREEN_EVEN
                evenX -> CfaChannel.GREEN_ODD
                else -> CfaChannel.BLUE
            }

            ColorFilterArrangement.GRBG -> when {
                evenY && evenX -> CfaChannel.GREEN_EVEN
                evenY -> CfaChannel.RED
                evenX -> CfaChannel.BLUE
                else -> CfaChannel.GREEN_ODD
            }

            ColorFilterArrangement.GBRG -> when {
                evenY && evenX -> CfaChannel.GREEN_EVEN
                evenY -> CfaChannel.BLUE
                evenX -> CfaChannel.RED
                else -> CfaChannel.GREEN_ODD
            }

            ColorFilterArrangement.BGGR -> when {
                evenY && evenX -> CfaChannel.BLUE
                evenY -> CfaChannel.GREEN_EVEN
                evenX -> CfaChannel.GREEN_ODD
                else -> CfaChannel.RED
            }

            else -> throw IllegalArgumentException("Unsupported CFA for V1: $cfa")
        }
    }
}

class NormalizedMosaic(
    private val reader: RawSampleReader,
    private val cfa: ColorFilterArrangement,
    blackLevelsRggb: DoubleArray,
    private val whiteLevel: Double,
    private val gains: RggbGains,
    private val lensShadingMap: LensShadingMapData?,
    private val preCorrectionActiveArray: IntRect? = null,
    private val rawImageSensorRect: IntRect? = null,
) {
    val width: Int = reader.width
    val height: Int = reader.height
    private val blackLevels = blackLevelsRggb.copyOf()
    private val shadingGains = lensShadingMap?.gainsRggb?.toFloatArray()
    private val shadingX: ShadingAxis?
    private val shadingY: ShadingAxis?

    init {
        require(blackLevels.size == 4)
        require(blackLevels.all(Double::isFinite))
        require(whiteLevel.isFinite() && whiteLevel > blackLevels.max())
        require(
            lensShadingMap == null ||
                preCorrectionActiveArray != null && rawImageSensorRect != null,
        ) { "Lens shading requires explicit sensor geometry" }
        val map = lensShadingMap
        val rawRect = rawImageSensorRect
        val activeRect = preCorrectionActiveArray
        if (map != null && rawRect != null && activeRect != null) {
            shadingX = shadingAxis(
                width,
                reader.sourceOffsetX,
                reader.fullWidth,
                rawRect.left,
                rawRect.width,
                activeRect.left,
                activeRect.width,
                map.width,
            )
            shadingY = shadingAxis(
                height,
                reader.sourceOffsetY,
                reader.fullHeight,
                rawRect.top,
                rawRect.height,
                activeRect.top,
                activeRect.height,
                map.height,
            )
        } else {
            shadingX = null
            shadingY = null
        }
    }

    fun channelAt(x: Int, y: Int): CfaChannel = BayerPattern.channelAt(
        cfa,
        reader.sourceOffsetX + x,
        reader.sourceOffsetY + y,
    )

    fun sample(x: Int, y: Int): Double {
        val channel = channelAt(x, y)
        val black = blackLevels[channel.rggbIndex]
        val normalized = ((reader.read(x, y) - black) / (whiteLevel - black)).coerceAtLeast(0.0)
        return normalized * whiteBalanceGain(channel) * shadingGain(channel, x, y)
    }

    private fun whiteBalanceGain(channel: CfaChannel): Double = when (channel) {
        CfaChannel.RED -> gains.red.toDouble()
        CfaChannel.GREEN_EVEN -> gains.greenEven.toDouble()
        CfaChannel.GREEN_ODD -> gains.greenOdd.toDouble()
        CfaChannel.BLUE -> gains.blue.toDouble()
    }

    private fun shadingGain(channel: CfaChannel, x: Int, y: Int): Double {
        val map = lensShadingMap ?: return 1.0
        val xAxis = checkNotNull(shadingX)
        val yAxis = checkNotNull(shadingY)
        val x0 = xAxis.lower[x]
        val x1 = xAxis.upper[x]
        val y0 = yAxis.lower[y]
        val y1 = yAxis.upper[y]
        val tx = xAxis.weight[x]
        val ty = yAxis.weight[y]
        val gains = checkNotNull(shadingGains)
        val channelIndex = channel.rggbIndex
        val topLeft = gains[(y0 * map.width + x0) * 4 + channelIndex].toDouble()
        val topRight = gains[(y0 * map.width + x1) * 4 + channelIndex].toDouble()
        val bottomLeft = gains[(y1 * map.width + x0) * 4 + channelIndex].toDouble()
        val bottomRight = gains[(y1 * map.width + x1) * 4 + channelIndex].toDouble()
        val top = topLeft * (1.0 - tx) + topRight * tx
        val bottom = bottomLeft * (1.0 - tx) + bottomRight * tx
        return top * (1.0 - ty) + bottom * ty
    }

    private fun shadingAxis(
        count: Int,
        sourceOffset: Int,
        fullExtent: Int,
        rawStart: Int,
        rawExtent: Int,
        activeStart: Int,
        activeExtent: Int,
        gridExtent: Int,
    ): ShadingAxis {
        val lower = IntArray(count)
        val upper = IntArray(count)
        val weight = DoubleArray(count)
        for (coordinate in 0 until count) {
            val source = sourceOffset + coordinate
            val sensor = rawStart + normalizedCoordinate(source, fullExtent) *
                (rawExtent - 1).coerceAtLeast(0)
            val active = (sensor - activeStart).coerceIn(0.0, (activeExtent - 1).toDouble())
            val grid = if (activeExtent == 1) {
                0.0
            } else {
                active * (gridExtent - 1) / (activeExtent - 1)
            }
            lower[coordinate] = floor(grid).toInt()
            upper[coordinate] = (lower[coordinate] + 1).coerceAtMost(gridExtent - 1)
            weight[coordinate] = grid - lower[coordinate]
        }
        return ShadingAxis(lower, upper, weight)
    }

    private fun normalizedCoordinate(coordinate: Int, extent: Int): Double =
        if (extent <= 1) 0.0 else coordinate.toDouble() / (extent - 1)

    private data class ShadingAxis(
        val lower: IntArray,
        val upper: IntArray,
        val weight: DoubleArray,
    )
}

class BilinearDemosaicer(
    private val mosaic: NormalizedMosaic,
) {
    fun rgbAt(x: Int, y: Int): DoubleArray = doubleArrayOf(
        interpolate(x, y, RgbComponent.RED),
        interpolate(x, y, RgbComponent.GREEN),
        interpolate(x, y, RgbComponent.BLUE),
    )

    fun rgbAt(x: Int, y: Int, output: DoubleArray) {
        require(output.size >= 3)
        output[0] = interpolate(x, y, RgbComponent.RED)
        output[1] = interpolate(x, y, RgbComponent.GREEN)
        output[2] = interpolate(x, y, RgbComponent.BLUE)
    }

    private fun interpolate(
        centerX: Int,
        centerY: Int,
        component: RgbComponent,
    ): Double {
        if (component.accepts(mosaic.channelAt(centerX, centerY))) {
            return mosaic.sample(centerX, centerY)
        }

        var total = 0.0
        var count = 0
        for (y in (centerY - 1).coerceAtLeast(0)..(centerY + 1).coerceAtMost(mosaic.height - 1)) {
            for (x in (centerX - 1).coerceAtLeast(0)..(centerX + 1).coerceAtMost(mosaic.width - 1)) {
                if (component.accepts(mosaic.channelAt(x, y))) {
                    total += mosaic.sample(x, y)
                    count++
                }
            }
        }
        require(count > 0) { "No neighboring CFA sample was available" }
        return total / count
    }

    private enum class RgbComponent {
        RED,
        GREEN,
        BLUE,
        ;

        fun accepts(channel: CfaChannel): Boolean = when (this) {
            RED -> channel == CfaChannel.RED
            GREEN -> channel == CfaChannel.GREEN_EVEN || channel == CfaChannel.GREEN_ODD
            BLUE -> channel == CfaChannel.BLUE
        }
    }
}
