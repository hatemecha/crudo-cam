package com.crudocam.app

import com.crudocam.core.CameraEndpoint
import com.crudocam.core.CaptureMode
import com.crudocam.core.LensFacing
import com.crudocam.core.UserFlashMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureJobTrackerTest {
    @Test
    fun `accepted taps create ordered queued jobs`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)

        assertTrue(tracker.enqueue(request("first")))
        assertTrue(tracker.enqueue(request("second")))

        assertEquals(listOf("first", "second"), tracker.snapshot().map { it.captureId })
        assertEquals(2, tracker.activeCount)
    }

    @Test
    fun `full queue rejects explicitly without losing existing work`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 2)
        tracker.enqueue(request("first"))
        tracker.enqueue(request("second"))

        assertFalse(tracker.enqueue(request("third")))
        assertEquals(listOf("first", "second"), tracker.snapshot().map { it.captureId })
    }

    @Test
    fun `acquisition and processing can coexist`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)
        tracker.enqueue(request("first"))
        tracker.enqueue(request("second"))

        tracker.transition("first", CaptureJobStatus.ACQUIRING)
        tracker.transition("first", CaptureJobStatus.PROCESSING)
        tracker.transition("second", CaptureJobStatus.ACQUIRING)

        assertEquals(1, tracker.processingCount)
        assertEquals(1, tracker.acquiringCount)
        assertEquals(2, tracker.activeCount)
    }

    @Test
    fun `failure is isolated and does not cancel later jobs`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)
        tracker.enqueue(request("first"))
        tracker.enqueue(request("second"))

        tracker.fail("first", "JPEG error")

        assertEquals(CaptureJobStatus.FAILED, tracker.snapshot()[0].status)
        assertEquals(CaptureJobStatus.QUEUED, tracker.snapshot()[1].status)
        assertEquals(1, tracker.activeCount)
    }

    @Test
    fun `cancelled job is terminal and never remains in active count`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)
        tracker.enqueue(request("cancelled"))
        tracker.transition("cancelled", CaptureJobStatus.ACQUIRING)

        tracker.cancel("cancelled", "Activity stopped")

        assertEquals(CaptureJobStatus.CANCELLED, tracker.snapshot().single().status)
        assertEquals(0, tracker.activeCount)
        assertFalse(tracker.blocksCameraSwitch)
    }

    @Test
    fun `camera switch is blocked only while queued or acquiring`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)
        tracker.enqueue(request("one"))
        assertTrue(tracker.blocksCameraSwitch)

        tracker.transition("one", CaptureJobStatus.ACQUIRING)
        tracker.transition("one", CaptureJobStatus.PROCESSING)
        assertFalse(tracker.blocksCameraSwitch)
        tracker.transition("one", CaptureJobStatus.SAVING)
        assertFalse(tracker.blocksCameraSwitch)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid state transition is rejected`() {
        val tracker = CaptureJobTracker(maxActiveJobs = 8)
        tracker.enqueue(request("one"))

        tracker.transition("one", CaptureJobStatus.SAVING)
    }

    @Test
    fun `capture ids remain unique within the same millisecond`() {
        val first = CaptureIdGenerator.next(1_000L)
        val second = CaptureIdGenerator.next(1_000L)

        assertTrue(first < second)
        assertFalse(first == second)
    }

    private fun request(id: String) = CaptureRequestItem(
        captureId = id,
        requestedAtEpochMs = 1L,
        deviceRotationDegrees = 0,
        previewReferencePath = null,
        endpoint = CameraEndpoint(
            logicalCameraId = "0",
            lensFacing = LensFacing.BACK,
            captureMode = CaptureMode.DEGRADED_YUV,
            equivalentFocalLengthMm = 26.0,
            sensorAreaMm2 = 20.0,
            reason = "fixture",
        ),
        lensFacing = LensFacing.BACK,
        flashMode = UserFlashMode.OFF,
        outputMirrored = false,
        outputMaxMegapixels = 12.0,
        jpegQuality = 95,
        queueSequence = 0,
    )
}
