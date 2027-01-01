package org.openpagesync.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.concurrent.Executors

/** Longest edge of the frames we OCR live; smaller than for photos to keep one pass fast. */
private const val LIVE_MAX_EDGE = 1600

/** Glue between the scan screen and the system: camera permission, CameraX preview and analysis. */
@Composable
fun ScanToReadRoute(vm: ScanToReadViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var permission by remember {
        mutableStateOf(
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                CameraPermission.GRANTED else CameraPermission.ASK,
        )
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = if (granted) CameraPermission.GRANTED else CameraPermission.DENIED
    }
    val actions = remember {
        ScanToReadActions(
            onBack = onBack,
            onAllowCamera = { askCamera.launch(Manifest.permission.CAMERA) },
            onOpenAppSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
            onRetryData = vm::retryData,
            onViewportChanged = vm::viewportChanged,
        )
    }
    ScanToReadScreen(state, permission, actions) { LiveAnalysisPreview(vm) }
}

@Composable
private fun LiveAnalysisPreview(vm: ScanToReadViewModel) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val throttle = FrameThrottle(1000)
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(executor) { image ->
            var started = false
            try {
                if (throttle.tryStart(System.currentTimeMillis())) {
                    started = true
                    val bmp = image.toUprightBitmap(LIVE_MAX_EDGE)
                    try { vm.processFrame(bmp) } finally { bmp.recycle() }
                }
            } catch (e: Exception) {
                // a bad frame is skipped; the next one gets a fresh try
            } finally {
                if (started) throttle.finish()
                image.close()
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val p = future.get()
            provider = p
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                // no camera available: the screen stays blank
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            analysis.clearAnalyzer()
            provider?.unbindAll()
            executor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** The camera frame as an upright bitmap (rotated by the frame's rotationDegrees), downscaled to [maxEdge]. */
internal fun ImageProxy.toUprightBitmap(maxEdge: Int): Bitmap {
    val raw = toBitmap()
    val (w, h) = ImagePrep.scaledSize(raw.width, raw.height, maxEdge)
    val m = Matrix()
    if (w != raw.width) m.postScale(w.toFloat() / raw.width, h.toFloat() / raw.height)
    m.postRotate(imageInfo.rotationDegrees.toFloat())
    if (m.isIdentity) return raw
    val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    if (out !== raw) raw.recycle()
    return out
}
