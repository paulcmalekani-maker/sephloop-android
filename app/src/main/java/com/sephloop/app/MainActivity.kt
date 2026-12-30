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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sephloop.app.auth.AuthScreen
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.feed.VideoFeedScreen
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

    LaunchedEffect(Unit) {
        try {
            authenticated = withContext(Dispatchers.IO) {
                SupabaseClientProvider.client.auth.currentSessionOrNull() != null
            }
        } catch (_: Exception) {
            authenticated = false
        } finally {
            checkingSession = false
        }
    }

    when {
        checkingSession -> LoadingScreen()
        authenticated -> VideoFeedScreen(onSignOut = { authenticated = false })
        else -> AuthScreen(onAuthenticated = { authenticated = true })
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

