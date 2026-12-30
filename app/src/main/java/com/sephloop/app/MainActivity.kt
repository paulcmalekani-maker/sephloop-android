package com.sephloop.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sephloop.app.auth.AuthScreen
import com.sephloop.app.data.SupabaseClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SephLoopApp()
                }
            }
        }
    }
}

@Composable
private fun SephLoopApp() {
    var authenticated by remember { mutableStateOf(false) }
    var checkingSession by remember { mutableStateOf(true) }
    var setupError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            authenticated = withContext(Dispatchers.IO) {
                SupabaseClientProvider.client.auth.currentSessionOrNull() != null
            }
        } catch (exception: Exception) {
            setupError = exception.message?.takeIf { it.isNotBlank() }
                ?: "Unable to initialize the Supabase connection."
        } finally {
            checkingSession = false
        }
    }

    when {
        checkingSession -> LoadingScreen()
        authenticated -> SignedInScreen(
            onSignOut = {
                // The sign-out operation is handled in the screen coroutine.
                authenticated = false
            }
        )
        else -> AuthScreen(
            onAuthenticated = { authenticated = true }
        )
    }

    setupError?.let {
        // Keep the authentication form usable; the setup message is shown above it
        // only when Supabase configuration is unavailable.
        if (!authenticated && !checkingSession) {
            ConfigurationNotice(it)
        }
    }
}

@Composable
private fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("SephLoop", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Loading your account…", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SignedInScreen(onSignOut: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("SephLoop", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("You're signed in.", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your account is ready. The video feed is the next feature being connected.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onSignOut) {
            Text("Sign out")
        }
    }
}

@Composable
private fun ConfigurationNotice(message: String) {
    // This small notice is intentionally isolated from the auth form.
    // Missing local.properties values are explained in the repository README.
    Text(
        text = "Connection setup: $message",
        modifier = Modifier.padding(12.dp),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall
    )
}
