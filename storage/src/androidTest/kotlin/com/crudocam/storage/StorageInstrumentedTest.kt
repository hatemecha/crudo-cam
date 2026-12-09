package com.crudocam.storage

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.crudocam.core.CaptureMode
import com.crudocam.core.ColorFilterArrangement
import com.crudocam.core.PipelineOutput
import com.crudocam.core.RawMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageInstrumentedTest {
    @Test
    fun rgbEncoderProducesDecodableJpegWithStableDimensions() {
        val output = PipelineOutput(
            rgb8 = byteArrayOf(
                255.toByte(), 0, 0,
                0, 255.toByte(), 0,
                0, 0, 255.toByte(),
                255.toByte(), 255.toByte(), 255.toByte(),
            ),
            width = 2,
            height = 2,
            debugPgm16 = null,
            debugMosaic8 = null,
            warnings = emptyList(),
            sourceSha256 = "raw",
            rgbSha256 = "rgb",
            fixedLinearGain = 1.0,
            timings = emptyList(),
        )

        val jpeg = RgbJpegEncoder.encode(output)
        val decoded = BitmapFactory.decodeByteArray(jpeg.bytes, 0, jpeg.bytes.size)

        assertEquals(2, decoded.width)
        assertEquals(2, decoded.height)
        assertTrue(jpeg.sha256.matches(Regex("[0-9a-f]{64}")))
        decoded.recycle()
    }

    @Test
    fun mediaStoreExporterPublishesNormalOrientationAndRawEvidence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val jpeg = RgbJpegEncoder.encode(
            PipelineOutput(
                rgb8 = ByteArray(4 * 4 * 3) { 96 },
                width = 4,
                height = 4,
                debugPgm16 = null,
                debugMosaic8 = null,
                warnings = emptyList(),
                sourceSha256 = "raw",
                rgbSha256 = "rgb",
                fixedLinearGain = 1.0,
                timings = emptyList(),
            ),
        )
        val rawHash = "a".repeat(64)
        val uri = MediaStoreExporter(context).saveJpeg(
            captureId = "instrumentation_${System.currentTimeMillis()}",
            jpeg = jpeg,
            rawSha256 = rawHash,
            metadata = RawMetadata(
                cameraId = "fixture",
                captureMode = CaptureMode.OFFICIAL_RAW,
                sensorTimestampNs = 1,
                frameNumber = 1,
                cfa = ColorFilterArrangement.RGGB,
                blackLevelsRggb = List(4) { 0f },
                whiteLevel = 1023,
                usedDynamicBlackLevel = false,
                usedDynamicWhiteLevel = false,
                sensorOrientationDegrees = 0,
                deviceRotationDegrees = 0,
            ),
        )
        try {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                val exif = ExifInterface(descriptor.fileDescriptor)
                assertEquals(
                    ExifInterface.ORIENTATION_NORMAL,
                    exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_UNDEFINED,
                    ),
                )
                assertTrue(
                    exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)!!.contains(rawHash),
                )
            }
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }
}
