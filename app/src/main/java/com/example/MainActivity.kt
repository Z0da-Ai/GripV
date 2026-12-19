package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.attemptAutoSignIn
import com.example.data.GripFirestoreRepository
import com.example.firebase.configureAppCheck
import com.example.gripai.BehavioralPatternMemoryStore
import com.example.gripai.GripProactiveBackgroundWorker
import com.example.gripai.LocalModelTokenStore
import com.example.gripai.OnDeviceModelManager
import com.example.ui.GripAppViewModel
import com.example.ui.GripWebViewScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        // Sync quiet background proactive review schedule with saved user preference
        val patternMemory = BehavioralPatternMemoryStore(applicationContext)
        GripProactiveBackgroundWorker.syncSchedule(applicationContext, patternMemory.isBackgroundReviewEnabled())

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            MyApplicationTheme(darkTheme = true) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    GripAppRoot()
                }
            }
        }
    }
}

@Composable
private fun GripAppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    val viewModel: GripAppViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val appCtx = context.applicationContext
                GripAppViewModel(
                    repository = GripFirestoreRepository(appCtx),
                    tokenStore = LocalModelTokenStore(appCtx),
                    patternMemory = BehavioralPatternMemoryStore(appCtx),
                    onDeviceModelManager = OnDeviceModelManager.getInstance(appCtx),
                    onBackgroundScheduleChanged = { enabled ->
                        GripProactiveBackgroundWorker.syncSchedule(appCtx, enabled)
                    }
                )
            }
        }
    )

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
            viewModel.onAuthStateChanged(auth.currentUser?.uid)
        }
        Firebase.auth.addAuthStateListener(listener)
        viewModel.onAuthStateChanged(Firebase.auth.currentUser?.uid)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    // Silently restore previous Google Sign-In session without blocking the exact GRIP-MAX Web UI
    LaunchedEffect(Unit) {
        if (Firebase.auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {
                    val u = Firebase.auth.currentUser
                    currentUser = u
                    viewModel.onAuthStateChanged(u?.uid)
                },
                onUnauthenticated = { /* User can use GRIP-MAX locally and sign in anytime from the Web UI */ },
                scope = scope
            )
        }
    }

    // Launch directly into the exact original GRIP-MAX Web App UI from the very first frame
    GripWebViewScreen(
        viewModel = viewModel,
        isSignedIn = currentUser != null,
        onAuthChanged = {
            val u = Firebase.auth.currentUser
            currentUser = u
            viewModel.onAuthStateChanged(u?.uid)
        }
    )
}
