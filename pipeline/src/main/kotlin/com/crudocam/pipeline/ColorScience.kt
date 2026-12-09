package com.crudocam.pipeline

import com.crudocam.core.CaptureMode
import com.crudocam.core.Matrix3Values
import com.crudocam.core.RawMetadata
import com.crudocam.core.RggbGains
import kotlin.math.abs

object WhiteBalanceResolver {
    fun resolve(gains: RggbGains?, neutralPoint: List<Double>?): RggbGains {
        if (gains != null && gains.isValid()) return gains

        require(neutralPoint != null && neutralPoint.size == 3 && neutralPoint.all { it.isFinite() && it > 0.0 }) {
            "Neither valid color-correction gains nor a neutral color point are available"
        }
        val green = neutralPoint[1]
        return RggbGains(
            red = (green / neutralPoint[0]).toFloat(),
            greenEven = 1f,
            greenOdd = 1f,
            blue = (green / neutralPoint[2]).toFloat(),
        )
    }

    private fun RggbGains.isValid(): Boolean = listOf(red, greenEven, greenOdd, blue)
        .all { it.isFinite() && it > 0f }
}

data class ResolvedColorTransform(
    val matrix: Matrix3,
    val destination: ColorTransformDestination,
    val interpolationWeight: Double,
    val warnings: List<String>,
)

enum class ColorTransformDestination {
    LINEAR_SRGB,
    XYZ_D50,
}

object ColorTransformResolver {
    fun resolve(metadata: RawMetadata): ResolvedColorTransform {
        val warnings = mutableListOf<String>()
        metadata.colorCorrectionTransform?.let { perFrame ->
            runCatching {
                val matrix = perFrame.toMatrix("colorCorrectionTransform")
                validate(matrix, "colorCorrectionTransform")
                matrix
            }.onSuccess { matrix ->
                return ResolvedColorTransform(
                    matrix = matrix,
                    destination = ColorTransformDestination.LINEAR_SRGB,
                    interpolationWeight = 0.0,
                    warnings = emptyList(),
                )
            }.onFailure {
                warnings += "Per-frame color transform was invalid; static DNG matrices were used."
            }
        }

        val calibration1 = metadata.calibrationTransform1.toMatrix("calibrationTransform1")
        val forward1 = metadata.forwardMatrix1.toMatrix("forwardMatrix1")
        validate(calibration1, "calibrationTransform1")
        validate(forward1, "forwardMatrix1")

        val hasCompleteSecondPair = metadata.calibrationTransform2 != null &&
            metadata.forwardMatrix2 != null &&
            metadata.referenceIlluminant2 != null

        val weight = if (hasCompleteSecondPair) {
            interpolationWeight(metadata, calibration1, warnings)
        } else {
            if (metadata.calibrationTransform2 != null || metadata.forwardMatrix2 != null) {
                warnings += "The second color-calibration set is incomplete; illuminant 1 was used."
            }
            0.0
        }

        val calibration = if (hasCompleteSecondPair) {
            val second = metadata.calibrationTransform2.toMatrix("calibrationTransform2")
            validate(second, "calibrationTransform2")
            calibration1.interpolate(second, weight)
        } else {
            calibration1
        }
        val forward = if (hasCompleteSecondPair) {
            val second = metadata.forwardMatrix2.toMatrix("forwardMatrix2")
            validate(second, "forwardMatrix2")
            forward1.interpolate(second, weight)
        } else {
            forward1
        }
        validate(calibration, "interpolated calibration transform")
        validate(forward, "interpolated forward matrix")

        if (metadata.captureMode == CaptureMode.EXPERIMENTAL_RAW &&
            calibration.isIdentity() &&
            forward.isIdentity()
        ) {
            throw IllegalArgumentException("Experimental RAW reported placeholder identity color matrices")
        }
        if (calibration.isIdentity() && forward.isIdentity()) {
            warnings += "Both color matrices are identity; verify OEM calibration metadata."
        }

        return ResolvedColorTransform(
            matrix = forward * calibration.inverse(),
            destination = ColorTransformDestination.XYZ_D50,
            interpolationWeight = weight,
            warnings = warnings + "Per-frame color transform unavailable; static DNG matrices were used.",
        )
    }

    private fun interpolationWeight(
        metadata: RawMetadata,
        calibration1: Matrix3,
        warnings: MutableList<String>,
    ): Double {
        val temperature1 = illuminantTemperature(metadata.referenceIlluminant1)
        val temperature2 = illuminantTemperature(metadata.referenceIlluminant2)
        if (temperature1 == null || temperature2 == null || abs(temperature1 - temperature2) < 1.0) {
            warnings += "Reference illuminant temperatures could not be distinguished; illuminant 1 was used."
            return 0.0
        }

        val neutral = metadata.neutralColorPointRgb
        val color1 = metadata.colorTransform1
        val color2 = metadata.colorTransform2
        if (neutral == null || color1 == null || color2 == null) {
            warnings += "Neutral/color transforms were incomplete; illuminant 1 was used."
            return 0.0
        }

        val colorMatrix1 = color1.toMatrix("colorTransform1")
        val colorMatrix2 = color2.toMatrix("colorTransform2")
        val calibration2 = metadata.calibrationTransform2.toMatrix("calibrationTransform2")
        var estimatedTemperature = 5000.0
        var weight = reciprocalTemperatureWeight(estimatedTemperature, temperature1, temperature2)

        repeat(4) {
            val xyzToCamera = calibration1.interpolate(calibration2, weight) *
                colorMatrix1.interpolate(colorMatrix2, weight)
            val xyz = xyzToCamera.inverse() * neutral.toDoubleArray()
            val sum = xyz.sum()
            if (sum > 0.0 && sum.isFinite()) {
                estimatedTemperature = correlatedColorTemperature(xyz[0] / sum, xyz[1] / sum)
                weight = reciprocalTemperatureWeight(estimatedTemperature, temperature1, temperature2)
            }
        }
        return weight
    }

    private fun reciprocalTemperatureWeight(
        temperature: Double,
        temperature1: Double,
        temperature2: Double,
    ): Double {
        val denominator = 1.0 / temperature2 - 1.0 / temperature1
        return ((1.0 / temperature - 1.0 / temperature1) / denominator).coerceIn(0.0, 1.0)
    }

    private fun correlatedColorTemperature(x: Double, y: Double): Double {
        val n = (x - 0.3320) / (0.1858 - y)
        return (-449.0 * n * n * n + 3525.0 * n * n - 6823.3 * n + 5520.33)
            .coerceIn(2000.0, 12000.0)
    }

    private fun illuminantTemperature(code: Int?): Double? = when (code) {
        1, 4, 9 -> 5500.0
        2 -> 3800.0
        3, 17 -> 2856.0
        10 -> 6500.0
        11 -> 7500.0
        12 -> 5700.0
        13 -> 4600.0
        14 -> 4000.0
        15 -> 3500.0
        18 -> 4874.0
        19 -> 6774.0
        20 -> 5500.0
        21 -> 6500.0
        22 -> 7500.0
        23 -> 5000.0
        24 -> 3200.0
        else -> null
    }

    private fun validate(matrix: Matrix3, name: String) {
        require(abs(matrix.determinant()) > 1e-10) { "$name is singular" }
    }

    private fun Matrix3.isIdentity(): Boolean {
        val identity = doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0,
        )
        return values.indices.all { abs(values[it] - identity[it]) < 1e-9 }
    }

    private fun Matrix3Values?.toMatrix(name: String): Matrix3 {
        requireNotNull(this) { "Missing critical RAW metadata: $name" }
        return Matrix3(values.toDoubleArray())
    }
}
