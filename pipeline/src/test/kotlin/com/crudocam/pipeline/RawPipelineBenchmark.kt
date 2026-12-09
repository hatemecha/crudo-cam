package com.crudocam.pipeline

import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.IntRect
import com.crudocam.core.IntSize
import com.crudocam.core.LensFacing
import com.crudocam.core.LensShadingMapData
import com.crudocam.core.Matrix3Values
import com.crudocam.core.PipelineConfig
import com.crudocam.core.RawByteOrder
import com.crudocam.core.RawMetadata
import com.crudocam.core.RawPlane
import com.crudocam.core.RggbGains
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

data class RawBenchmarkFixture(
    val name: String,
    val width: Int,
    val height: Int,
    val cfa: ColorFilterArrangement,
    val shading: Boolean,
    val maximumMegapixels: Double,
    val deviceRotation: Int,
    val mirror: Boolean,
)

data class RawBenchmarkMeasurement(
    val implementation: String,
    val p50Ms: Double,
    val p90Ms: Double,
    val maximumMs: Double,
    val observedHeapPeakBytes: Long,
    val allocationEstimateBytes: Long,
    val fullFrameBuffersAllocated: Int,
    val rgbSha256: String,
)

data class RawBenchmarkReport(
    val fixture: RawBenchmarkFixture,
    val warmup: Int,
    val iterations: Int,
    val reference: RawBenchmarkMeasurement,
    val optimized: RawBenchmarkMeasurement,
    val differentChannels: Int,
    val maximumChannelError: Int,
    val gammaPowOneMillionMs: Double,
    val gammaThresholdOneMillionMs: Double,
    val gammaThresholdDifferentBytes: Int,
) {
    fun toJson(): String = buildString {
        appendLine("{")
        appendLine("  \"fixture\": \"${fixture.name}\",")
        appendLine("  \"format\": \"RAW_SENSOR\",")
        appendLine("  \"resolution\": \"${fixture.width}x${fixture.height}\",")
        appendLine("  \"cfa\": \"${fixture.cfa}\",")
        appendLine("  \"shading\": ${fixture.shading},")
        appendLine("  \"rotation\": ${fixture.deviceRotation},")
        appendLine("  \"mirror\": ${fixture.mirror},")
        appendLine("  \"warmup\": $warmup,")
        appendLine("  \"iterations\": $iterations,")
        appendLine("  \"reference\": ${reference.toJson()},")
        appendLine("  \"optimized\": ${optimized.toJson()},")
        appendLine("  \"differentChannels\": $differentChannels,")
        appendLine("  \"maximumChannelError\": $maximumChannelError,")
        appendLine("  \"gammaPowOneMillionMs\": ${"%.3f".formatUs(gammaPowOneMillionMs)},")
        appendLine(
            "  \"gammaThresholdOneMillionMs\": " +
                "${"%.3f".formatUs(gammaThresholdOneMillionMs)},",
        )
        appendLine("  \"gammaThresholdDifferentBytes\": $gammaThresholdDifferentBytes,")
        appendLine("  \"availableProcessors\": ${Runtime.getRuntime().availableProcessors()}")
        appendLine("}")
    }

    private fun RawBenchmarkMeasurement.toJson(): String =
        "{\"implementation\":\"$implementation\",\"p50Ms\":${"%.3f".formatUs(p50Ms)}," +
            "\"p90Ms\":${"%.3f".formatUs(p90Ms)},\"maximumMs\":${"%.3f".formatUs(maximumMs)}," +
            "\"observedHeapPeakBytes\":$observedHeapPeakBytes," +
            "\"allocationEstimateBytes\":$allocationEstimateBytes," +
            "\"fullFrameBuffersAllocated\":$fullFrameBuffersAllocated," +
            "\"rgbSha256\":\"$rgbSha256\"}"
}

object RawPipelineBenchmark {
    val fixtures = listOf(
        RawBenchmarkFixture("exact-rggb", 64, 48, ColorFilterArrangement.RGGB, false, 12.0, 0, false),
        RawBenchmarkFixture(
            "exact-gbrg-shading-scale2-mirror-90",
            65,
            49,
            ColorFilterArrangement.GBRG,
            true,
            0.0008,
            90,
            true,
        ),
        RawBenchmarkFixture(
            "raw12mp-rggb",
            4000,
            3000,
            ColorFilterArrangement.RGGB,
            false,
            12.0,
            0,
            false,
        ),
        RawBenchmarkFixture(
            "raw48mp-gbrg",
            8000,
            6000,
            ColorFilterArrangement.GBRG,
            true,
            12.0,
            270,
            true,
        ),
    )

    fun run(fixtureName: String, warmup: Int, iterations: Int): RawBenchmarkReport {
        require(warmup >= 0)
        require(iterations > 0)
        val fixture = fixtures.firstOrNull { it.name == fixtureName }
            ?: error("Unknown fixture $fixtureName; choose ${fixtures.joinToString { it.name }}")
        val (raw, metadata, config) = generate(fixture)
        val referencePipeline = RawPipeline(RawPipelineImplementation.REFERENCE)
        val optimizedPipeline = RawPipeline(RawPipelineImplementation.OPTIMIZED_SERIAL)
        repeat(warmup) {
            referencePipeline.process(raw, metadata, config)
            optimizedPipeline.process(raw, metadata, config)
        }
        val reference = measure("reference", iterations) {
            referencePipeline.process(raw, metadata, config)
        }
        val optimized = measure("optimized_serial", iterations) {
            optimizedPipeline.process(raw, metadata, config)
        }
        val referencePixels = referencePipeline.process(raw, metadata, config).rgb8
        val optimizedPixels = optimizedPipeline.process(raw, metadata, config).rgb8
        var different = 0
        var maximumError = 0
        for (index in referencePixels.indices) {
            val error = kotlin.math.abs(
                (referencePixels[index].toInt() and 0xff) -
                    (optimizedPixels[index].toInt() and 0xff),
            )
            if (error != 0) different++
            if (error > maximumError) maximumError = error
        }
        return RawBenchmarkReport(
            fixture,
            warmup,
            iterations,
            reference,
            optimized,
            different,
            maximumError,
            measureGammaPow(),
            measureGammaThreshold(),
            gammaThresholdDifference(),
        )
    }

    private fun measure(
        name: String,
        iterations: Int,
        block: () -> com.crudocam.core.PipelineOutput,
    ): RawBenchmarkMeasurement {
        val runtime = Runtime.getRuntime()
        var observedPeak = usedHeap(runtime)
        val durations = ArrayList<Double>(iterations)
        var sha = ""
        var allocationEstimate = 0L
        var fullFrameBuffers = 0
        repeat(iterations) {
            val start = System.nanoTime()
            val output = block()
            durations += (System.nanoTime() - start) / 1_000_000.0
            sha = output.rgbSha256
            allocationEstimate = output.allocationEstimateBytes
            fullFrameBuffers = output.fullFrameBuffersAllocated
            observedPeak = maxOf(observedPeak, usedHeap(runtime))
        }
        val sorted = durations.sorted()
        return RawBenchmarkMeasurement(
            implementation = name,
            p50Ms = percentile(sorted, 0.50),
            p90Ms = percentile(sorted, 0.90),
            maximumMs = sorted.last(),
            observedHeapPeakBytes = observedPeak,
            allocationEstimateBytes = allocationEstimate,
            fullFrameBuffersAllocated = fullFrameBuffers,
            rgbSha256 = sha,
        )
    }

    private fun generate(
        fixture: RawBenchmarkFixture,
    ): Triple<RawPlane, RawMetadata, PipelineConfig> {
        val bytes = ByteArray(fixture.width * fixture.height * 2)
        repeat(fixture.width * fixture.height) { pixel ->
            val value = ((pixel.toLong() * 1103515245L + 12345L) ushr 8).toInt() and 0x3fff
            bytes[pixel * 2] = value.toByte()
            bytes[pixel * 2 + 1] = (value ushr 8).toByte()
        }
        val timestamp = 42L
        val size = IntSize(fixture.width, fixture.height)
        val rect = IntRect(0, 0, fixture.width, fixture.height)
        val shadingMap = if (fixture.shading) {
            LensShadingMapData(
                2,
                2,
                listOf(
                    1.08f, 1.04f, 1.04f, 1.10f,
                    1.02f, 1.01f, 1.01f, 1.03f,
                    1.04f, 1.02f, 1.02f, 1.05f,
                    1.10f, 1.05f, 1.05f, 1.12f,
                ),
            )
        } else null
        return Triple(
            RawPlane(
                bytes,
                size,
                rect,
                fixture.width * 2,
                2,
                RawByteOrder.LITTLE_ENDIAN,
                timestamp,
                "generated-${fixture.name}",
            ),
            RawMetadata(
                cameraId = "benchmark",
                captureMode = CaptureMode.OFFICIAL_RAW,
                sensorTimestampNs = timestamp,
                frameNumber = 1,
                cfa = fixture.cfa,
                blackLevelsRggb = listOf(64f, 65f, 66f, 67f),
                whiteLevel = 16_383,
                usedDynamicBlackLevel = true,
                usedDynamicWhiteLevel = true,
                colorCorrectionGains = RggbGains(1f, 1f, 1f, 1f),
                colorCorrectionTransform = Matrix3Values(
                    listOf(1.01, -0.01, 0.0, 0.0, 0.99, 0.01, -0.01, 0.0, 1.01),
                ),
                lensShadingMap = shadingMap,
                pixelArraySize = size.takeIf { shadingMap != null },
                preCorrectionActiveArray = rect.takeIf { shadingMap != null },
                rawImageSensorRect = rect.takeIf { shadingMap != null },
                sensorOrientationDegrees = 90,
                deviceRotationDegrees = fixture.deviceRotation,
                lensFacing = LensFacing.FRONT.takeIf { fixture.mirror } ?: LensFacing.BACK,
                previewMirrored = fixture.mirror,
                outputMirrored = fixture.mirror,
            ),
            PipelineConfig(outputMaxMegapixels = fixture.maximumMegapixels),
        )
    }

    private fun usedHeap(runtime: Runtime): Long = runtime.totalMemory() - runtime.freeMemory()

    private fun measureGammaPow(): Double {
        var checksum = 0.0
        repeat(2) {
            for (index in 0 until 1_000_000) {
                checksum += SrgbTransfer.encode((index and 65_535) / 65_535.0)
            }
        }
        val start = System.nanoTime()
        for (index in 0 until 1_000_000) {
            checksum += SrgbTransfer.encode((index and 65_535) / 65_535.0)
        }
        check(checksum > 0.0)
        return (System.nanoTime() - start) / 1_000_000.0
    }

    private fun measureGammaThreshold(): Double {
        var checksum = 0L
        repeat(2) {
            for (index in 0 until 1_000_000) {
                checksum += Srgb8Transfer.encode((index and 65_535) / 65_535.0).toInt() and 0xff
            }
        }
        val start = System.nanoTime()
        for (index in 0 until 1_000_000) {
            checksum += Srgb8Transfer.encode((index and 65_535) / 65_535.0).toInt() and 0xff
        }
        check(checksum > 0)
        return (System.nanoTime() - start) / 1_000_000.0
    }

    private fun gammaThresholdDifference(): Int {
        var different = 0
        for (index in 0 until 1_000_000) {
            val linear = (index and 65_535) / 65_535.0
            val reference = (
                SrgbTransfer.encode(linear).coerceIn(0.0, 1.0) * 255.0
                ).roundToInt()
            val threshold = Srgb8Transfer.encode(linear).toInt() and 0xff
            if (reference != threshold) different++
        }
        return different
    }

    private fun percentile(sorted: List<Double>, percentile: Double): Double =
        sorted[(ceil(sorted.size * percentile).toInt() - 1).coerceIn(sorted.indices)]
}

fun main(arguments: Array<String>) {
    val options = arguments.associate { argument ->
        val (key, value) = argument.removePrefix("--").split("=", limit = 2)
        key to value
    }
    val report = RawPipelineBenchmark.run(
        fixtureName = options["fixture"] ?: "exact-rggb",
        warmup = options["warmup"]?.toInt() ?: 1,
        iterations = options["iterations"]?.toInt() ?: 5,
    )
    val json = report.toJson()
    val output = options["output"]?.let(::File)
    if (output != null) {
        output.parentFile?.mkdirs()
        output.writeText(json)
    }
    println(json)
}

private fun String.formatUs(value: Double): String =
    String.format(java.util.Locale.US, this, value)
