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
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.Phone
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    onAuthenticated: () -> Unit,
    modifier: Modifier = Modifier,
    initialSignUp: Boolean = false,
    onCancel: (() -> Unit)? = null
) {
    var isSignUp by remember { mutableStateOf(initialSignUp) }
    var usePhone by remember { mutableStateOf(false) }
    var awaitingEmailConfirmation by remember { mutableStateOf(false) }
    var awaitingPhoneCode by remember { mutableStateOf(false) }
    var confirmationEmail by remember { mutableStateOf("") }
    var confirmationPhone by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("+260") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun normalizedPhone(): String {
        val raw = phone.trim().replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
        return when {
            raw.startsWith("+2600") -> "+260" + raw.drop(5)
            raw.startsWith("+") -> raw
            raw.startsWith("0") -> "+260" + raw.drop(1)
            raw.startsWith("260") -> "+$raw"
            else -> "+260$raw"
        }
    }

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
                when {
                    awaitingEmailConfirmation -> "Verify your email"
                    awaitingPhoneCode -> "Verify your phone number"
                    isSignUp -> "Create your account"
                    else -> "Welcome back"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(18.dp))

            when {
                awaitingEmailConfirmation -> {
                    Text(
                        "We sent a confirmation link to $confirmationEmail. Open that email and confirm your address before signing in.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            error = null
                            message = null
                            scope.launch {
                                try {
                                    SupabaseClientProvider.client.auth.resendEmail(
                                        OtpType.Email.SIGNUP, confirmationEmail
                                    )
                                    message = "A new confirmation email was requested. Check Inbox, Spam and Promotions."
                                } catch (exception: Exception) {
                                    error = exception.message ?: "Unable to resend the confirmation email."
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Resend confirmation email") }
                    TextButton(
                        onClick = {
                            awaitingEmailConfirmation = false
                            password = ""
                            error = null
                            message = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("I have confirmed — sign in") }
                }
                awaitingPhoneCode -> {
                    Text(
                        "Enter the 6-digit code sent to $confirmationPhone. Phone verification must be enabled in your Supabase project with an SMS provider.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = otpCode,
                        onValueChange = { otpCode = it.filter(Char::isDigit).take(6); error = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("6-digit verification code") },
                        singleLine = true,
                        enabled = !busy
                    )
                    TextButton(
                        onClick = {
                            busy = true
                            error = null
                            message = null
                            scope.launch {
                                try {
                                    SupabaseClientProvider.client.auth.resendPhone(
                                        OtpType.Phone.SMS, confirmationPhone
                                    )
                                    message = "A new verification code was sent."
                                } catch (exception: Exception) {
                                    error = exception.message ?: "Unable to resend the SMS code."
                                } finally { busy = false }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Resend SMS code") }
                    TextButton(
                        onClick = {
                            awaitingPhoneCode = false
                            otpCode = ""
                            password = ""
                            error = null
                            message = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Back to sign in") }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (usePhone) "Phone number" else "Email address", fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            usePhone = !usePhone
                            error = null
                            message = null
                        }, enabled = !busy) {
                            Text(if (usePhone) "Use email instead" else "Use phone instead")
                        }
                    }
                    OutlinedTextField(
                        value = if (usePhone) phone else email,
                        onValueChange = {
                            if (usePhone) phone = it else email = it
                            error = null
                            message = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (usePhone) "Phone number (e.g. +260 97 123 4567)" else "Email address") },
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
                }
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
            if (!awaitingEmailConfirmation && !awaitingPhoneCode) {
                Button(
                    onClick = {
                        val cleanEmail = email.trim()
                        val cleanPhone = normalizedPhone()
                        val enteredPassword = password
                        when {
                            usePhone && !cleanPhone.matches(Regex("^\\+[1-9][0-9]{7,14}$")) ->
                                error = "Enter a valid phone number with its country code."
                            !usePhone && (cleanEmail.isBlank() || !cleanEmail.contains("@")) ->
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
                                        if (usePhone) {
                                            if (isSignUp) {
                                                auth.signUpWith(Phone, redirectUrl = "sephloop://auth?type=signup") {
                                                    phone = cleanPhone
                                                    password = enteredPassword
                                                }
                                                if (auth.currentSessionOrNull() != null) {
                                                    onAuthenticated()
                                                } else {
                                                    confirmationPhone = cleanPhone
                                                    awaitingPhoneCode = true
                                                    otpCode = ""
                                                    password = ""
                                                    confirmPassword = ""
                                                    message = "Your account was created. Verify the phone number to finish."
                                                }
                                            } else {
                                                auth.signInWith(Phone) {
                                                    phone = cleanPhone
                                                    password = enteredPassword
                                                }
                                                onAuthenticated()
                                            }
                                        } else if (isSignUp) {
                                            auth.signUpWith(Email, redirectUrl = "sephloop://auth?type=signup") {
                                                this.email = cleanEmail
                                                this.password = enteredPassword
                                            }
                                            if (auth.currentSessionOrNull() != null) {
                                                onAuthenticated()
                                            } else {
                                                confirmationEmail = cleanEmail
                                                email = cleanEmail
                                                awaitingEmailConfirmation = true
                                                isSignUp = false
                                                confirmPassword = ""
                                                password = ""
                                                message = "Your account is ready. Complete email verification before signing in."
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
                                            detail.contains("email_not_confirmed") || detail.contains("email not confirmed") -> {
                                                confirmationEmail = cleanEmail
                                                awaitingEmailConfirmation = true
                                                isSignUp = false
                                                "Your email is not confirmed yet. Verify it before signing in."
                                            }
                                            detail.contains("invalid_credentials") || detail.contains("invalid login credentials") ->
                                                "Email/phone number or password is incorrect."
                                            detail.contains("phone provider") || detail.contains("sms") && detail.contains("disabled") ->
                                                "Phone sign-in is not enabled in Supabase yet. Enable Phone under Authentication → Sign In / Providers and configure an SMS provider."
                                            detail.contains("already registered") || detail.contains("user already exists") ->
                                                "An account already exists with these details. Sign in instead."
                                            else -> exception.message?.takeIf { it.isNotBlank() }
                                                ?: "Authentication failed. Check your connection and try again."
                                        }
                                    } finally { busy = false }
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
            } else if (awaitingPhoneCode) {
                Button(
                    onClick = {
                        if (otpCode.length != 6) {
                            error = "Enter the 6-digit code sent to your phone."
                        } else {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    SupabaseClientProvider.client.auth.verifyPhoneOtp(
                                        type = OtpType.Phone.SMS,
                                        phoneNumber = confirmationPhone,
                                        token = otpCode
                                    )
                                    onAuthenticated()
                                } catch (exception: Exception) {
                                    error = exception.message ?: "That verification code is invalid or has expired."
                                } finally { busy = false }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                ) {
                    if (busy) CircularProgressIndicator(
                        modifier = Modifier.height(18.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    ) else Text("Verify phone number")
                }
            }

            if (!isSignUp && !usePhone && !awaitingEmailConfirmation && !awaitingPhoneCode) {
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
                                } finally { busy = false }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Forgot password?") }
            }

            if (!awaitingEmailConfirmation && !awaitingPhoneCode) {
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
