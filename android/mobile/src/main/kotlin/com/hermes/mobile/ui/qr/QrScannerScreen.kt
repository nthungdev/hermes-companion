package com.hermes.mobile.ui.qr

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hermes.mobile.config.ParsedQrConfig
import com.hermes.mobile.config.QrConfigureParseResult
import com.hermes.mobile.config.QrConfigureParser
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerScreen(
    errorMessage: String?,
    onImportRawLink: (String) -> Boolean,
    onBack: () -> Unit,
    requestPermissionOnLaunch: Boolean = true,
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var manualLink by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep the validated raw URI in saveable state so fold or rotation preserves host confirmation.
    var pendingConfirmRaw by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingConfirmConfig = remember(pendingConfirmRaw) {
        pendingConfirmRaw?.let { raw ->
            (QrConfigureParser.parse(raw) as? QrConfigureParseResult.Valid)?.config
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPermission = granted
        permissionRequested = true
    }

    LaunchedEffect(Unit) {
        if (requestPermissionOnLaunch && !hasCameraPermission && !permissionRequested) {
            permissionRequested = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }

    fun stageForReview(raw: String): Boolean {
        return when (val result = QrConfigureParser.parse(raw)) {
            is QrConfigureParseResult.Invalid -> {
                localError = result.reason
                false
            }
            is QrConfigureParseResult.Valid -> {
                localError = null
                pendingConfirmRaw = raw.trim()
                true
            }
        }
    }

    val spacing = HermesTheme.spacing
    val displayedError = localError ?: errorMessage

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize().testTag("qr-scanner-screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                modifier = Modifier.readableWidth(),
                title = { Text("Scan setup QR") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .readableWidth()
                    .padding(horizontal = spacing.lg, vertical = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                if (pendingConfirmConfig != null && pendingConfirmRaw != null) {
                    QrConfirmationCard(
                        config = pendingConfirmConfig,
                        errorMessage = errorMessage,
                        onConfirm = {
                            val raw = pendingConfirmRaw ?: return@QrConfirmationCard
                            if (onImportRawLink(raw)) {
                                pendingConfirmRaw = null
                                localError = null
                            }
                        },
                        onCancel = {
                            pendingConfirmRaw = null
                            localError = null
                        },
                    )
                } else {
                    if (hasCameraPermission && cameraError == null) {
                        Text(
                            text = "Point the camera at a hermes-watch://configure QR code. You will review the target host before saving.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                        ) {
                            CameraQrPreview(
                                onQrCode = { raw -> stageForReview(raw) },
                                onCameraError = { reason -> cameraError = reason },
                            )
                        }
                    } else {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(spacing.lg),
                                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                                horizontalAlignment = Alignment.Start,
                            ) {
                                Icon(Icons.Filled.CameraAlt, contentDescription = null)
                                Text(
                                    text = if (!hasCameraPermission) {
                                        "Camera permission is not granted"
                                    } else {
                                        "Camera preview unavailable"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Text(
                                    text = cameraError
                                        ?: "Grant camera permission to scan a QR code, or paste a hermes-watch://configure link below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!hasCameraPermission) {
                                    OutlinedButton(
                                        onClick = { launcher.launch(Manifest.permission.CAMERA) },
                                        modifier = Modifier.heightIn(min = spacing.touchTarget),
                                    ) {
                                        Text("Allow camera")
                                    }
                                }
                            }
                        }
                    }

                    displayedError?.let { err ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("qr-error-banner")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(spacing.md),
                            )
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(spacing.md),
                            verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        ) {
                            Text(
                                "Import setup link",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                text = "Paste a hermes-watch://configure?url=...&token=... link. You will confirm the host before saving or connecting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = manualLink,
                                onValueChange = {
                                    manualLink = it
                                    localError = null
                                },
                                label = { Text("Configure link") },
                                placeholder = { Text("hermes-watch://configure?url=https://...") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("qr-manual-link-input"),
                            )
                            Button(
                                onClick = { stageForReview(manualLink) },
                                enabled = manualLink.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = spacing.touchTarget)
                                    .testTag("qr-review-link"),
                            ) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                                Spacer(Modifier.padding(horizontal = 4.dp))
                                Text("Review gateway")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrConfirmationCard(
    config: ParsedQrConfig,
    errorMessage: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val roles = HermesTheme.roles
    val spacing = HermesTheme.spacing
    val isPlainHttp = config.url.startsWith("http://", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qr-confirmation-card"),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            Text(
                text = "SETUP · REVIEW HOST",
                style = roles.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Review the gateway",
                style = roles.typography.title,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "Check the target host before saving or connecting.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Text(
                    text = "TARGET HOST",
                    style = roles.typography.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = config.host,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("qr-confirm-host"),
                )
                Text(
                    text = config.url,
                    style = roles.typography.code,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isPlainHttp) {
                    HermesStatusLabel(status = HermesStatusKind.NeedsInput, text = "Local HTTP")
                    Text(
                        text = "Unencrypted connection intended for LAN or Tailscale only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (config.token != null) "Gateway token · Hidden" else "No token included",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                config.model?.let { model ->
                    Text(
                        text = "Model override: $model",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                config.ticketEndpoint?.let { endpoint ->
                    Text(
                        text = "Ticket endpoint: $endpoint",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        errorMessage?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(spacing.md),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = spacing.touchTarget)
                    .testTag("qr-confirm-save"),
            ) {
                Text("Use this gateway")
            }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = spacing.touchTarget)
                    .testTag("qr-confirm-cancel"),
            ) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun CameraQrPreview(
    onQrCode: (String) -> Boolean,
    onCameraError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val handled = remember { AtomicBoolean(false) }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener(
            {
                try {
                    val camProvider = future.get()
                    provider = camProvider
                    val preview = Preview.Builder().build().apply {
                        surfaceProvider = previewView.surfaceProvider
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .apply {
                            setAnalyzer(
                                executor,
                                QrCodeAnalyzer { raw ->
                                    if (handled.compareAndSet(false, true)) {
                                        ContextCompat.getMainExecutor(context).execute {
                                            if (!onQrCode(raw)) {
                                                handled.set(false)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    camProvider.unbindAll()
                    camProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                } catch (e: Exception) {
                    onCameraError(e.message ?: "Camera unavailable on this device")
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            provider?.unbindAll()
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier.fillMaxSize(),
    )
}
