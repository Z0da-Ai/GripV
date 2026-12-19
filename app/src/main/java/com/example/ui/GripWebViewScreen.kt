package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebViewAssetLoader
import com.example.R
import com.example.auth.onGoogleSignInClicked
import com.example.auth.signOutGoogle
import com.example.webview.GripWebViewBridge
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import org.json.JSONObject

private const val TAG = "GripWebViewScreen"
private const val APP_ASSETS_ORIGIN = "https://appassets.androidplatform.net"
private const val ENTRY_URL = "$APP_ASSETS_ORIGIN/assets/www/index.html"

private fun currentFirebaseUserJson(): String {
    val user = Firebase.auth.currentUser ?: return ""
    return JSONObject().apply {
        put("uid", user.uid)
        put("email", user.email ?: "")
        put("emailVerified", user.isEmailVerified)
        put("displayName", user.displayName ?: "Grip User")
        put("photoURL", user.photoUrl?.toString() ?: "")
    }.toString()
}

private fun resolveExplicitMimeType(path: String): String? = when {
    path.endsWith(".js", ignoreCase = true) || path.endsWith(".mjs", ignoreCase = true) -> "application/javascript"
    path.endsWith(".css", ignoreCase = true) -> "text/css"
    path.endsWith(".html", ignoreCase = true) -> "text/html"
    path.endsWith(".svg", ignoreCase = true) -> "image/svg+xml"
    path.endsWith(".json", ignoreCase = true) || path.endsWith(".webmanifest", ignoreCase = true) -> "application/json"
    path.endsWith(".png", ignoreCase = true) -> "image/png"
    path.endsWith(".webp", ignoreCase = true) -> "image/webp"
    path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
    path.endsWith(".woff2", ignoreCase = true) -> "font/woff2"
    else -> null
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GripWebViewScreen(
    viewModel: GripAppViewModel,
    isSignedIn: Boolean,
    onAuthChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val profileState by viewModel.intelligenceProfileState.collectAsStateWithLifecycle()
    val interventionsState by viewModel.interventionsState.collectAsStateWithLifecycle()
    val proactiveSignals by viewModel.proactiveSignals.collectAsStateWithLifecycle()
    val pendingProposals by viewModel.pendingProposals.collectAsStateWithLifecycle()
    val scorecard by viewModel.scorecardState.collectAsStateWithLifecycle()
    val longTermSummary by viewModel.longTermSummary.collectAsStateWithLifecycle()
    val backgroundReviewEnabled by viewModel.backgroundReviewEnabled.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val onDeviceModelState by viewModel.onDeviceModelState.collectAsStateWithLifecycle()

    var isPageLoaded by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var showAiSheet by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Runtime audio permission request queue for WebView voice features
    var pendingWebPermission by remember { mutableStateOf<PermissionRequest?>(null) }
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingWebPermission
        pendingWebPermission = null
        if (req != null) {
            if (granted) req.grant(req.resources) else req.deny()
        }
    }

    // Runtime POST_NOTIFICATIONS request (Android 13+) before starting the model download foreground service
    val downloadNotificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.downloadOnDeviceModel()
    }

    // Zero-permission SAF file picker for Academic Chunker & Memory Vault uploads
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        cb?.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
    }

    // Zero-permission SAF picker for importing a local .litertlm open-weight model file
    val onDeviceModelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importOnDeviceModel(uri)
        }
    }

    // Push Firebase auth changes cleanly into the exact GRIP-MAX Web UI
    LaunchedEffect(isPageLoaded, isSignedIn) {
        if (isPageLoaded) {
            val userJsonQuoted = JSONObject.quote(currentFirebaseUserJson())
            webViewRef?.evaluateJavascript(
                "window.__gripNotifyAuthChanged && window.__gripNotifyAuthChanged($userJsonQuoted);",
                null
            )
        }
    }

    BackHandler(enabled = canGoBack || showAiSheet) {
        if (showAiSheet) {
            showAiSheet = false
        } else if (webViewRef?.canGoBack() == true) {
            webViewRef?.goBack()
        }
    }

    val assetLoader = remember(context) {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingWebPermission?.deny()
            pendingFileCallback?.onReceiveValue(null)
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface("GripAndroidBridge")
                destroy()
            }
            webViewRef = null
        }
    }

    val webViewBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()

    // Exact system-bar & keyboard insets around the WebView so GRIP-MAX's fixed headers and bottom nav align pixel-perfectly
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("grip_webview"),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(webViewBackgroundArgb)
                    overScrollMode = WebView.OVER_SCROLL_NEVER

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        allowFileAccess = false
                        allowContentAccess = true
                        setSupportZoom(false)
                        builtInZoomControls = false
                        displayZoomControls = false
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }

                    val bridge = GripWebViewBridge(
                        context = ctx,
                        webView = this,
                        scope = scope,
                        repository = viewModel.repository,
                        gateway = viewModel.gateway,
                        onWorkspaceSnapshot = { ws -> viewModel.onWorkspaceSnapshot(ws) },
                        onRequestSignIn = { onResult ->
                            onGoogleSignInClicked(
                                context = ctx,
                                credentialManager = credentialManager,
                                onAuthSuccess = {
                                    onAuthChanged()
                                    onResult(currentFirebaseUserJson())
                                },
                                onAuthError = { onResult("") },
                                scope = scope,
                                onAuthCancelled = { onResult("") }
                            )
                        },
                        onRequestSignOut = { onDone ->
                            signOutGoogle(credentialManager, scope) {
                                onAuthChanged()
                                onDone()
                            }
                        }
                    )
                    addJavascriptInterface(bridge, "GripAndroidBridge")

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            val uri = request.url
                            if (uri.host == "appassets.androidplatform.net") {
                                val path = uri.path ?: "/"
                                val remapped = if (path.startsWith("/assets/www/")) {
                                    uri
                                } else {
                                    Uri.parse("$APP_ASSETS_ORIGIN/assets/www$path")
                                }
                                val response = assetLoader.shouldInterceptRequest(remapped)
                                if (response != null) {
                                    resolveExplicitMimeType(remapped.path.orEmpty())?.let { explicitMime ->
                                        response.mimeType = explicitMime
                                    }
                                }
                                return response
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest
                        ): Boolean {
                            val url = request.url
                            if (url.host == "appassets.androidplatform.net") {
                                return false
                            }
                            if (url.scheme == "https" || url.scheme == "http") {
                                try {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, url))
                                } catch (e: Exception) {
                                    Log.w(TAG, "No browser available for external URL: $url", e)
                                }
                                return true
                            }
                            return true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            canGoBack = view.canGoBack()
                            isPageLoaded = true
                            val userJsonQuoted = JSONObject.quote(currentFirebaseUserJson())
                            view.evaluateJavascript(
                                "window.__gripNotifyAuthChanged && window.__gripNotifyAuthChanged($userJsonQuoted);",
                                null
                            )
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                            if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                Log.e(TAG, "WebView JS Error: ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})")
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }

                        override fun onPermissionRequest(request: PermissionRequest) {
                            val needsAudio = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                            if (needsAudio) {
                                val hasAudio = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasAudio) {
                                    request.grant(request.resources)
                                } else {
                                    pendingWebPermission?.deny()
                                    pendingWebPermission = request
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                request.deny()
                            }
                        }

                        override fun onShowFileChooser(
                            webView: WebView,
                            filePathCallback: ValueCallback<Array<Uri>>,
                            fileChooserParams: FileChooserParams
                        ): Boolean {
                            pendingFileCallback?.onReceiveValue(null)
                            pendingFileCallback = filePathCallback
                            val acceptTypes = fileChooserParams.acceptTypes
                                ?.filter { it.isNotBlank() }
                                ?.toTypedArray()
                                ?.takeIf { it.isNotEmpty() }
                                ?: arrayOf("*/*")
                            documentPickerLauncher.launch(acceptTypes)
                            return true
                        }
                    }

                    webViewRef = this
                    loadUrl(ENTRY_URL)
                }
            }
        )

        // Unobtrusive side-edge handle for GRIP AI settings that never covers GRIP-MAX's header or bottom bar
        val hasAttentionItem = pendingProposals.isNotEmpty() ||
            proactiveSignals.isNotEmpty() ||
            !longTermSummary.lastBackgroundCheckSummaryAr.isNullOrBlank()
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
            tonalElevation = 4.dp,
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
                )
        ) {
            Box {
                IconButton(
                    onClick = { showAiSheet = true },
                    modifier = Modifier.testTag("grip_ai_panel_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Psychology,
                        contentDescription = stringResource(R.string.ai_panel_open_desc),
                        tint = if (hasAttentionItem) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (hasAttentionItem) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 8.dp)
                            .size(8.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    )
                }
            }
        }

        // Smooth obsidian boot overlay until the original GRIP-MAX web UI finishes first paint
        AnimatedVisibility(
            visible = !isPageLoaded,
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp
                    )
                    Text(
                        text = stringResource(R.string.webview_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showAiSheet) {
        val activeEngineLabel = "المحرك النشط: ${viewModel.modelRegistry.lastActiveEngine} • ${viewModel.modelRegistry.lastActiveModelId}"
        GripAiIntelligenceSheet(
            isSignedIn = isSignedIn,
            profileState = profileState,
            interventionsState = interventionsState,
            pendingProposals = pendingProposals,
            proactiveSignals = proactiveSignals,
            scorecard = scorecard,
            longTermSummary = longTermSummary,
            backgroundReviewEnabled = backgroundReviewEnabled,
            activeEngineLabel = activeEngineLabel,
            initialBearerToken = remember(showAiSheet) { viewModel.getSelfHostedBearerToken() },
            statusBanner = statusBanner,
            onDeviceModelState = onDeviceModelState,
            onSelectOnDeviceModel = { id -> viewModel.selectOnDeviceModel(id) },
            onSelectOnDeviceBackend = { backend -> viewModel.setOnDeviceBackend(backend) },
            onDownloadOnDeviceModel = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    downloadNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.downloadOnDeviceModel()
                }
            },
            onCancelOnDeviceDownload = { viewModel.cancelOnDeviceDownload() },
            onImportOnDeviceModel = { onDeviceModelPickerLauncher.launch(arrayOf("*/*")) },
            onLoadOnDeviceModel = { viewModel.loadOnDeviceModel() },
            onDeleteOnDeviceModel = { viewModel.deleteOnDeviceModel() },
            onDismiss = {
                viewModel.clearStatusBanner()
                showAiSheet = false
            },
            onApproveProposal = { proposal ->
                viewModel.approveProposal(proposal) {
                    webViewRef?.reload()
                }
            },
            onDeclineProposal = { proposal -> viewModel.declineProposal(proposal) },
            onDismissProactiveSignal = { id -> viewModel.dismissProactiveSignal(id) },
            onDismissBackgroundNote = { viewModel.dismissBackgroundNote() },
            onToggleBackgroundReview = { enabled -> viewModel.setBackgroundReviewEnabled(enabled) },
            onSaveProfile = { updated, token -> viewModel.updateIntelligenceProfile(updated, token) },
            onTestSelfHosted = { endpoint, model, token ->
                viewModel.testSelfHostedConnection(endpoint, model, token)
            },
            onWithdrawResearch = { current -> viewModel.withdrawResearchConsent(current) },
            onEvaluateIntervention = { record, effective -> viewModel.evaluateIntervention(record, effective) },
            onSignIn = {
                onGoogleSignInClicked(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = {
                        onAuthChanged()
                    },
                    onAuthError = { /* handled via CredentialManager toast/status */ },
                    scope = scope,
                    onAuthCancelled = {}
                )
            },
            onSignOut = {
                showAiSheet = false
                signOutGoogle(credentialManager, scope) {
                    onAuthChanged()
                }
            }
        )
    }
}
