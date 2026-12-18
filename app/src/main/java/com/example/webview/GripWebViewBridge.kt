package com.example.webview

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.example.data.GripFirestoreRepository
import com.example.gripai.GripAiGateway
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val TAG = "GripWebViewBridge"

/**
 * Native Android JavascriptInterface bridging the exact GRIP-MAX WebView frontend
 * to GRIP AI Gateway (Firebase AI Logic + Phase A self-hosted router), Firestore sync,
 * Credential Manager Auth, and native tactile haptics.
 */
class GripWebViewBridge(
    private val context: Context,
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val repository: GripFirestoreRepository,
    private val gateway: GripAiGateway,
    private val onWorkspaceSnapshot: (JSONObject) -> Unit = {},
    private val onRequestSignIn: (onResult: (String) -> Unit) -> Unit,
    private val onRequestSignOut: (onDone: () -> Unit) -> Unit
) {

    @JavascriptInterface
    fun getCurrentUserJson(): String {
        val user = Firebase.auth.currentUser ?: return ""
        return JSONObject().apply {
            put("uid", user.uid)
            put("email", user.email ?: "")
            put("emailVerified", user.isEmailVerified)
            put("displayName", user.displayName ?: "Grip User")
            put("photoURL", user.photoUrl?.toString() ?: "")
        }.toString()
    }

    @JavascriptInterface
    fun invoke(requestId: String, method: String, payloadJson: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val payload = if (payloadJson.isBlank()) JSONObject() else JSONObject(payloadJson)
                when (method) {
                    "api_request" -> {
                        val path = payload.optString("path")
                        val httpMethod = payload.optString("method", "GET")
                        val body = payload.optString("body", "")
                        val res = gateway.handleRequest(path, httpMethod, body)
                        resolveToJs(requestId, ok = true, status = res.status, body = res.bodyJson)
                    }

                    "firestore_sync_prefs" -> {
                        val res = repository.syncUserPreferences(payload)
                        if (res.isSuccess) {
                            resolveToJs(requestId, ok = true, status = 200, body = "{\"ok\":true}")
                        } else {
                            resolveToJs(
                                requestId,
                                ok = false,
                                status = 500,
                                body = res.exceptionOrNull()?.message ?: "Preference sync failed"
                            )
                        }
                    }

                    "firestore_load_state" -> {
                        val res = repository.loadHydratedCloudStateJson()
                        if (res.isSuccess) {
                            val jsonStr = res.getOrDefault("null")
                            if (jsonStr != "null" && jsonStr.startsWith("{")) {
                                try {
                                    JSONObject(jsonStr).optJSONObject("workspace")?.let(onWorkspaceSnapshot)
                                } catch (_: Exception) {
                                }
                            }
                            resolveToJs(requestId, ok = true, status = 200, body = jsonStr)
                        } else {
                            resolveToJs(requestId, ok = true, status = 200, body = "null")
                        }
                    }

                    "firestore_save_workspace" -> {
                        onWorkspaceSnapshot(payload)
                        val res = repository.saveWorkspaceSnapshot(payload)
                        if (res.isSuccess) {
                            resolveToJs(requestId, ok = true, status = 200, body = "{\"ok\":true}")
                        } else {
                            resolveToJs(
                                requestId,
                                ok = false,
                                status = 500,
                                body = res.exceptionOrNull()?.message ?: "Workspace sync failed"
                            )
                        }
                    }

                    "auth_sign_in" -> {
                        scope.launch(Dispatchers.Main) {
                            onRequestSignIn { userJson ->
                                resolveToJs(requestId, ok = true, status = 200, body = userJson)
                            }
                        }
                    }

                    "auth_sign_out" -> {
                        scope.launch(Dispatchers.Main) {
                            onRequestSignOut {
                                resolveToJs(requestId, ok = true, status = 200, body = "{\"ok\":true}")
                            }
                        }
                    }

                    "haptic_feedback" -> {
                        triggerHaptic(payload.optLong("durationMs", 25L).coerceIn(10L, 120L))
                        resolveToJs(requestId, ok = true, status = 200, body = "{\"ok\":true}")
                    }

                    else -> {
                        resolveToJs(requestId, ok = false, status = 400, body = "Unsupported bridge method: $method")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Bridge error for $method", e)
                resolveToJs(requestId, ok = false, status = 500, body = e.localizedMessage ?: "Bridge error")
            }
        }
    }

    private fun triggerHaptic(durationMs: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(durationMs)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Haptic feedback unavailable: ${e.message}")
        }
    }

    private fun resolveToJs(requestId: String, ok: Boolean, status: Int, body: String) {
        val quotedId = JSONObject.quote(requestId)
        val quotedBody = JSONObject.quote(body)
        val js = "window.__gripResolveNative && window.__gripResolveNative($quotedId, $ok, $status, $quotedBody);"
        webView.post {
            webView.evaluateJavascript(js, null)
        }
    }
}
