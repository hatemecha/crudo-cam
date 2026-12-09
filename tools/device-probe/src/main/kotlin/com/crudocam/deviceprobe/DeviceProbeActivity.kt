package com.crudocam.deviceprobe

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.crudocam.camera.CameraCapabilityProbe
import com.crudocam.camera.RawCameraController
import com.crudocam.core.CapabilityReport
import com.crudocam.core.CaptureMode
import com.crudocam.core.IntSize
import com.crudocam.core.RuntimeValidation
import com.crudocam.core.SourceProvenance
import com.crudocam.storage.DebugBundleWriter
import com.crudocam.storage.PendingMediaOutput
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceProbeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE6A63B),
                    background = Color(0xFF080A09),
                    surface = Color(0xFF181C1A),
                ),
            ) {
                DeviceProbeScreen()
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Composable
    private fun DeviceProbeScreen() {
        val scope = rememberCoroutineScope()
        val writer = remember { DebugBundleWriter(applicationContext) }
        var report by remember { mutableStateOf<CapabilityReport?>(null) }
        var status by remember { mutableStateOf("Esperando permiso de cámara") }
        var busy by remember { mutableStateOf(false) }
        val scan: () -> Unit = {
            busy = true
            status = "Leyendo CameraCharacteristics…"
            scope.launch {
                runCatching {
                    withContext(Dispatchers.Default) {
                        CameraCapabilityProbe(applicationContext).createReport()
                    }
                }.onSuccess {
                    report = it
                    status = "Reporte generado: ${it.cameras.size} endpoints inspeccionados"
                }.onFailure {
                    status = "Error: ${it.message}"
                }
                busy = false
            }
        }
        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) scan() else status = "Permiso CAMERA denegado"
        }
        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        LaunchedEffect(Unit) {
            if (hasPermission) scan()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF080A09))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 36.dp),
        ) {
            Text(stringResource(R.string.probe_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                "APK independiente. No procesa una foto para producto; inspecciona y exporta evidencia del dispositivo.",
                color = Color.White.copy(alpha = 0.65f),
            )
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!hasPermission && report == null) {
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text(stringResource(R.string.grant_permission))
                    }
                } else {
                    Button(onClick = scan, enabled = !busy) {
                        Text(stringResource(R.string.refresh))
                    }
                }
                Button(
                    onClick = {
                        report?.let { current ->
                            scope.launch {
                                status = "Exportando JSON…"
                                runCatching { writer.exportCapabilityReport(current) }
                                    .onSuccess { status = "JSON exportado: $it" }
                                    .onFailure { status = "No se pudo exportar: ${it.message}" }
                            }
                        }
                    },
                    enabled = report != null && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF37433D)),
                ) {
                    Text(stringResource(R.string.export_json))
                }
            }
            Spacer(Modifier.height(18.dp))
            if (busy) CircularProgressIndicator(strokeWidth = 2.dp)
            Text(status, modifier = Modifier.padding(vertical = 14.dp))

            report?.let { current ->
                val endpoint = current.backEndpoint
                Text(
                    "Trasera: ${current.backEndpoint?.physicalCameraId ?:
                        current.backEndpoint?.logicalCameraId ?: "ninguna"} · " +
                        "Frontal: ${current.frontEndpoint?.physicalCameraId ?:
                            current.frontEndpoint?.logicalCameraId ?: "ninguna"}",
                    color = Color(0xFFE6A63B),
                )
                Spacer(Modifier.height(14.dp))
                current.cameras.forEach { camera ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                    ) {
                        Text(
                            "Camera ${camera.cameraId} · ${camera.lensFacing} · ${camera.hardwareLevel}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "${camera.classification}: ${camera.classificationReason}",
                            color = Color.White.copy(alpha = 0.72f),
                        )
                        Text(
                            "Flash físico=${camera.flashCapability.hardwareAvailable} · " +
                                "AE=${camera.flashCapability.availableAeModes.joinToString()} · " +
                                "single=${camera.flashCapability.singleStrengthDefault}/" +
                                "${camera.flashCapability.singleStrengthMax}",
                            color = Color.White.copy(alpha = 0.55f),
                        )
                        Text(
                            "RAW: ${camera.rawStreams.joinToString { "${it.width}×${it.height}" }.ifEmpty { "—" }}",
                            color = Color.White.copy(alpha = 0.55f),
                        )
                        Text(
                            "CFA ${camera.cfa} · black ${camera.blackLevelsRggb} · white ${camera.whiteLevel}",
                            color = Color.White.copy(alpha = 0.55f),
                        )
                        Text(
                            camera.matrixValidation.joinToString(),
                            color = Color.White.copy(alpha = 0.55f),
                        )
                        Text(
                            camera.matrixDeterminants.entries.joinToString { (name, value) ->
                                "$name=${value ?: "null"}"
                            },
                            color = Color.White.copy(alpha = 0.45f),
                        )
                        Text(
                            "${camera.availableRequestKeys.size} request keys · " +
                                "${camera.availableResultKeys.size} result keys · " +
                                "${camera.availableCharacteristicKeys.size} characteristic keys",
                            color = Color.White.copy(alpha = 0.45f),
                        )
                    }
                }

                if (endpoint != null && endpoint.captureMode != CaptureMode.DEGRADED_YUV) {
                    Spacer(Modifier.height(18.dp))
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val experimental =
                                    endpoint.captureMode == CaptureMode.EXPERIMENTAL_RAW
                                status = if (experimental) {
                                    "Intentando sesión RAW no anunciada (acción explícita)…"
                                } else if (
                                    endpoint.sourceProvenance == SourceProvenance.OFFICIAL_RAW_SENSOR
                                ) {
                                    "Validando sesión, timestamp, 3A y DNG oficial…"
                                } else {
                                    "Validando sesión, timestamp, 3A y unpack RAW packed…"
                                }
                                runCatching {
                                    attemptRawCapture(current, writer)
                                }.onSuccess { attempt ->
                                    report = current.copy(
                                        runtimeValidations = current.runtimeValidations + attempt.validation,
                                    )
                                    status = attempt.status
                                }.onFailure {
                                    val detail =
                                        "${it::class.java.simpleName}: ${it.message ?: "sin detalle"}"
                                    report = current.copy(
                                        runtimeValidations = current.runtimeValidations + RuntimeValidation(
                                            cameraId = endpoint.logicalCameraId,
                                            physicalCameraId = endpoint.physicalCameraId,
                                            operation = if (experimental) {
                                                "EXPERIMENTAL_RAW_SESSION_AND_CAPTURE"
                                            } else {
                                                "OFFICIAL_RAW_SESSION_AND_CAPTURE"
                                            },
                                            outcome = "FAILED",
                                            details = detail,
                                        ),
                                    )
                                    status = "Prueba RAW rechazada: $detail"
                                }
                                busy = false
                            }
                        },
                    ) {
                        Text(
                            if (endpoint.captureMode == CaptureMode.EXPERIMENTAL_RAW) {
                                "Intentar RAW no anunciado"
                            } else if (
                                endpoint.sourceProvenance == SourceProvenance.OFFICIAL_RAW_SENSOR
                            ) {
                                "Validar RAW + DNG"
                            } else {
                                "Validar RAW packed"
                            },
                        )
                    }
                    if (endpoint.captureMode == CaptureMode.EXPERIMENTAL_RAW) {
                        Text(
                            "Esta prueba solo existe en la herramienta dev y no habilita una ruta de producción.",
                            color = Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun attemptRawCapture(
        report: CapabilityReport,
        writer: DebugBundleWriter,
    ): ProbeAttempt {
        val endpoint = requireNotNull(report.backEndpoint)
        require(endpoint.captureMode != CaptureMode.DEGRADED_YUV)
        val controller = RawCameraController(applicationContext, endpoint)
        val selectedCamera = report.cameras.first {
            it.cameraId == endpoint.logicalCameraId
        }
        val drainSize = selectedCamera.yuvStreams.lastOrNull()
            ?: error("A drainable preview stream is required for the probe")
        val drainReader = ImageReader.newInstance(
            drainSize.width,
            drainSize.height,
            ImageFormat.YUV_420_888,
            2,
        )
        drainReader.setOnImageAvailableListener(
            { reader -> reader.acquireLatestImage()?.close() },
            Handler(Looper.getMainLooper()),
        )
        val surface = drainReader.surface
        val captureId = "probe_raw_" +
            SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        var dng: PendingMediaOutput? = null
        return try {
            val opened = controller.open(surface, IntSize(1280, 720))
            if (opened.provenance == SourceProvenance.OFFICIAL_RAW_SENSOR) {
                dng = withContext(Dispatchers.IO) { writer.openDng(captureId) }
            }
            val captured = controller.capture(captureId, 0, dngOutput = dng?.outputStream)
            dng?.let { withContext(Dispatchers.IO) { it.publish() } }
            val routeLabel = if (endpoint.captureMode == CaptureMode.EXPERIMENTAL_RAW) {
                "EXPERIMENTAL_RAW válido"
            } else {
                "OFFICIAL_RAW válido"
            }
            ProbeAttempt(
                status = "$routeLabel: timestamp=${captured.plane.timestampNs}, " +
                    "sha256=${captured.plane.sha256.take(16)}…, " +
                    "provenance=${captured.plane.provenance}, DNG=${dng?.uri ?: "n/a"}",
                validation = RuntimeValidation(
                    cameraId = endpoint.logicalCameraId,
                    physicalCameraId = endpoint.physicalCameraId,
                    operation = if (endpoint.captureMode == CaptureMode.EXPERIMENTAL_RAW) {
                        "EXPERIMENTAL_RAW_SESSION_AND_CAPTURE"
                    } else {
                        "OFFICIAL_RAW_SESSION_AND_CAPTURE"
                    },
                    outcome = "VALID",
                    details = "timestamp=${captured.plane.timestampNs}; rawSha256=${captured.plane.sha256}; " +
                        "provenance=${captured.plane.provenance}; dngUri=${dng?.uri ?: "n/a"}",
                    timings = captured.timings,
                ),
            )
        } catch (failure: Throwable) {
            dng?.let { withContext(Dispatchers.IO) { it.abort() } }
            throw failure
        } finally {
            controller.close()
            drainReader.close()
        }
    }

    private data class ProbeAttempt(
        val status: String,
        val validation: RuntimeValidation,
    )
}
