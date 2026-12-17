package com.hazzatur.dosis.sync.scan

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hazzatur.dosis.R
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "DosisScan"

/**
 * Full-screen QR scanner for the sync connect code. A secure window (FLAG_SECURE: no screenshots, screen recording or
 * recents thumbnail); the viewfinder is EMBEDDED (composited into that window, so FLAG_SECURE covers it on every API
 * level). Back camera, or the front one when there is no back camera. [onCode] gets an accepted `dosis1:` code
 * ([ScannedCode]) once, then the caller closes the dialog; nothing advances by itself. The camera is unbound on every
 * exit (close, back, result, error, disposal) and closes by itself while the app is in the background (lifecycle).
 */
@Composable
fun ScanDialog(onDismiss: () -> Unit, onCode: (String) -> Unit) {
    val title = stringResource(R.string.scan_title)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        Surface(
            color = Color.Black,
            contentColor = Color.White,
            modifier = Modifier.fillMaxSize().semantics { paneTitle = title },
        ) {
            ScannerContent(title, onDismiss, onCode)
        }
    }
}

private class Bound(val camera: Camera)

@Composable
private fun ScannerContent(title: String, onDismiss: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val currentOnCode by rememberUpdatedState(onCode)

    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var started by remember { mutableStateOf(false) }
    var notDosis by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var bound by remember { mutableStateOf<Bound?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    val analyzer = remember {
        QrAnalyzer(
            onFirstFrame = { started = true },
            onNotDosis = { notDosis = true },
            onAccepted = { code ->
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                currentOnCode(code)
            },
        )
    }
    val executor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val selector = remember {
        ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
    }
    val preview = remember {
        Preview.Builder().setResolutionSelector(selector).build().apply {
            setSurfaceProvider { request -> surfaceRequest = request }
        }
    }
    val analysis = remember {
        ImageAnalysis.Builder()
            .setResolutionSelector(selector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { it.setAnalyzer(executor, analyzer) }
    }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    LaunchedEffect(Unit) {
        val p = runCatching { cameraProvider(context) }.getOrNull()
        if (p == null) { failed = true; return@LaunchedEffect }
        provider = p
        val lens = try {
            when {
                p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "camera query failed: ${e::class.simpleName}")
            null
        }
        if (lens == null) { failed = true; return@LaunchedEffect }
        try {
            p.unbind(preview, analysis)
            bound = Bound(p.bindToLifecycle(lifecycleOwner, lens, preview, analysis))
        } catch (e: Exception) {
            Log.w(TAG, "camera bind failed: ${e::class.simpleName}")
            failed = true
        }
    }

    // Unbind on every exit: close, back, an accepted code (the caller removes this dialog), or disposal.
    DisposableEffect(Unit) {
        onDispose {
            analyzer.stop()
            analysis.clearAnalyzer()
            runCatching { bound?.camera?.cameraControl?.enableTorch(false) }
            runCatching { provider?.unbind(preview, analysis) }
            executor.shutdown()
        }
    }

    // Camera errors (in use by another app, disabled by policy or the privacy toggle, fatal): show the message;
    // CameraX retries recoverable ones, and the message goes away once the camera opens.
    val camera = bound?.camera
    DisposableEffect(camera) {
        if (camera == null) return@DisposableEffect onDispose {}
        val stateObserver = Observer<CameraState> { s ->
            if (s.error != null) failed = true else if (s.type == CameraState.Type.OPEN) failed = false
        }
        val torchObserver = Observer<Int> { t -> torchOn = t == androidx.camera.core.TorchState.ON }
        camera.cameraInfo.cameraState.observe(lifecycleOwner, stateObserver)
        camera.cameraInfo.torchState.observe(lifecycleOwner, torchObserver)
        onDispose {
            camera.cameraInfo.cameraState.removeObserver(stateObserver)
            camera.cameraInfo.torchState.removeObserver(torchObserver)
        }
    }
    val hasTorch = camera?.cameraInfo?.hasFlashUnit() == true

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val viewfinder: @Composable (Modifier) -> Unit = { m ->
            Box(m.background(Color.Black), contentAlignment = Alignment.Center) {
                surfaceRequest?.let { req ->
                    CameraXViewfinder(
                        surfaceRequest = req,
                        modifier = Modifier.fillMaxSize(),
                        implementationMode = ImplementationMode.EMBEDDED,
                        contentScale = ContentScale.Crop,
                    )
                }
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth, maxHeight) * 0.7f
                    Box(Modifier.size(side).border(3.dp, Color.White, RoundedCornerShape(16.dp)))
                }
                if (!started && !failed) {
                    Text(stringResource(R.string.scan_starting), color = Color.White)
                }
            }
        }
        val controls: @Composable ColumnScope.() -> Unit = {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.scan_hint), style = MaterialTheme.typography.bodyLarge, color = Color.White)
            val status = when {
                failed -> stringResource(R.string.scan_camera_failed)
                notDosis -> stringResource(R.string.scan_not_dosis)
                else -> null
            }
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFFFFB4AB),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (hasTorch && camera != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = torchOn, role = Role.Switch) { on -> camera.cameraControl.enableTorch(on) },
                ) {
                    Text(stringResource(R.string.scan_torch), color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = torchOn, onCheckedChange = null)
                }
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.scan_close))
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                viewfinder(Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = controls,
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                viewfinder(Modifier.weight(1f).fillMaxWidth())
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = controls,
                )
            }
        }
    }
}

private suspend fun cameraProvider(context: Context): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
        try {
            cont.resume(future.get())
        } catch (e: Exception) {
            Log.w(TAG, "camera provider failed: ${e::class.simpleName}")
            cont.resumeWithException(e)
        }
    }, ContextCompat.getMainExecutor(context))
}
