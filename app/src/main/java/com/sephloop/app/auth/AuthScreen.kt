package com.sephloop.app.auth

import io.github.jan.supabase.auth.auth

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    onAuthenticated: () -> Unit,
    modifier: Modifier = Modifier,
    initialSignUp: Boolean = false,
    onCancel: (() -> Unit)? = null
) {
    var isSignUp by remember { mutableStateOf(initialSignUp) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start
        ) {
            Text("SephLoop", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(
                "Short videos. Real moments. Your community.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 28.dp)
            )
            Text(
                if (isSignUp) "Create your account" else "Welcome back",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(18.dp))

            Text("Email address", fontWeight = FontWeight.Medium)
            OutlinedTextField(
                value = email,
                onValueChange = { email = it; error = null; message = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Email address") },
                singleLine = true,
                enabled = !busy
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = null; message = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                enabled = !busy
            )
            if (isSignUp) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Confirm password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !busy
                )
            }

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
            }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    val cleanEmail = email.trim()
                    val enteredPassword = password
                    when {
                        cleanEmail.isBlank() || !cleanEmail.contains("@") ->
                            error = "Enter a valid email address."
                        password.length < 8 ->
                            error = "Your password must contain at least 8 characters."
                        isSignUp && password != confirmPassword ->
                            error = "The passwords do not match."
                        else -> {
                            busy = true
                            error = null
                            message = null
                            scope.launch {
                                try {
                                    val auth = SupabaseClientProvider.client.auth
                                    if (isSignUp) {
                                        auth.signUpWith(Email) {
                                            this.email = cleanEmail
                                            this.password = enteredPassword
                                        }
                                        if (auth.currentSessionOrNull() != null) {
                                            onAuthenticated()
                                        } else {
                                            message = "Your account was created, but Supabase is still requiring email confirmation. Disable Confirm email in Supabase Authentication settings to allow immediate sign-in."
                                            isSignUp = false
                                            confirmPassword = ""
                                            password = ""
                                        }
                                    } else {
                                        auth.signInWith(Email) {
                                            this.email = cleanEmail
                                            this.password = enteredPassword
                                        }
                                        onAuthenticated()
                                    }
                                } catch (exception: Exception) {
                                    val detail = exception.message.orEmpty().lowercase()
                                    error = when {
                                        detail.contains("email_not_confirmed") || detail.contains("email not confirmed") ->
                                            "Email confirmation is still enabled in Supabase. Disable Confirm email in Authentication settings, then try again."
                                        detail.contains("invalid_credentials") || detail.contains("invalid login credentials") ->
                                            "Email or password is incorrect."
                                        detail.contains("already registered") || detail.contains("user already exists") ->
                                            "An account already exists with this email. Sign in instead."
                                        else -> exception.message?.takeIf { it.isNotBlank() }
                                            ?: "Authentication failed. Check your connection and try again."
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            ) {
                if (busy) CircularProgressIndicator(
                    modifier = Modifier.height(18.dp), strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                ) else Text(if (isSignUp) "Create account" else "Sign in")
            }

            if (!isSignUp) {
                TextButton(
                    onClick = {
                        val cleanEmail = email.trim()
                        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
                            error = "Enter your email address first."
                        } else {
                            busy = true
                            error = null
                            message = null
                            scope.launch {
                                try {
                                    SupabaseClientProvider.client.auth.resetPasswordForEmail(
                                        email = cleanEmail, redirectUrl = "sephloop://auth?type=recovery"
                                    )
                                    message = "If an account exists for this email, a password reset link has been sent."
                                } catch (exception: Exception) {
                                    error = exception.message ?: "Unable to send a password reset email."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Forgot password?") }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isSignUp) "Already have an account?" else "New to SephLoop?",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = {
                        isSignUp = !isSignUp
                        error = null
                        message = null
                    },
                    enabled = !busy
                ) { Text(if (isSignUp) "Sign in" else "Create account") }
            }

            if (onCancel != null) {
                TextButton(
                    onClick = onCancel,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) { Text("Continue browsing as guest") }
            }
        }
    }
}
