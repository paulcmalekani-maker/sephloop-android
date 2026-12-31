package com.sephloop.app.auth
import io.github.jan.supabase.auth.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.SupabaseClientProvider
import kotlinx.coroutines.launch

@Composable
fun PasswordResetScreen(onPasswordUpdated: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var complete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Choose a new password", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("New password") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            enabled = !busy && !complete
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = confirmation,
            onValueChange = { confirmation = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Confirm new password") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            enabled = !busy && !complete
        )
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
        }
        if (complete) {
            Text("Your password has been updated.", color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                when {
                    password.length < 8 -> error = "Use at least 8 characters."
                    password != confirmation -> error = "The passwords do not match."
                    else -> {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                SupabaseClientProvider.client.auth.updateUser {
                                    this.password = password
                                }
                                complete = true
                            } catch (exception: Exception) {
                                error = exception.message ?: "Unable to update your password."
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            },
            enabled = !busy && !complete,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) CircularProgressIndicator(
                modifier = Modifier.height(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            ) else Text("Update password")
        }
        if (complete) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = onPasswordUpdated, modifier = Modifier.fillMaxWidth()) {
                Text("Continue to SephLoop")
            }
        }
    }
}
