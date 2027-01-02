package com.sephloop.app.auth

import io.github.jan.supabase.auth.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sephloop.app.R
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.launch

private val AuthBgTop get() = SephLoopColors.Black
private val AuthBgMiddle get() = SephLoopColors.Black
private val AuthBgBottom get() = SephLoopColors.Black
private val AuthCardTop get() = SephLoopColors.DarkSurface
private val AuthCardMiddle get() = SephLoopColors.DarkSurface
private val AuthCardBottom get() = SephLoopColors.DarkSurface
private val AuthField get() = SephLoopColors.DarkSurface
private val AuthPurple get() = SephLoopColors.SephPurple
private val AuthViolet get() = SephLoopColors.SephPink
private val AuthGlow get() = SephLoopColors.SephPurple
private val AuthMagenta get() = SephLoopColors.SephPink
private val AuthPink get() = SephLoopColors.SephPink
private val AuthSoftPink get() = SephLoopColors.SephPink
private val AuthLavender get() = SephLoopColors.SephPurple
private val AuthEmailHint get() = SephLoopColors.SephPurple
private val AuthWhite get() = SephLoopColors.SephWhite
private val AuthMuted get() = SephLoopColors.SephGrey
private val AuthPasswordHint get() = SephLoopColors.SephGrey
private val AuthDullBorder get() = SephLoopColors.Divider

private val AuthButtonBrush get() = SephLoopColors.SephGradient
private val AuthWordBrush get() = Brush.horizontalGradient(
    listOf(AuthWhite, SephLoopColors.SephPurple, SephLoopColors.SephPink)
)
private val AuthCardBorder get() = SephLoopColors.SephGradient

/**
 * Authentication actions and Supabase calls are intentionally unchanged.
 * This composable only replaces the presentation of the existing auth flow.
 */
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
    var passwordVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeField by remember { mutableStateOf("email") }
    val emailFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(AuthBgMiddle)) {
        val shortScreen = maxHeight < 720.dp
        val topGap = if (shortScreen) 8.dp else 16.dp
        val headerGap = if (shortScreen) 10.dp else 16.dp
        val cardTopGap = if (shortScreen) 16.dp else 20.dp
        val gapReduction = if (shortScreen) 2.dp else 0.dp
        // Fixed background lighting; the form scrolls independently above it.
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(SephLoopColors.BackgroundBrush)
            if (SephLoopColors.isDark) {
                            drawCircle(
                                Brush.radialGradient(listOf(Color(0x99FF2E9E), Color(0x668B2CFF), Color.Transparent)),
                                radius = size.width * 0.72f,
                                center = androidx.compose.ui.geometry.Offset(size.width * 1.02f, size.height * 0.02f)
                            )
                            drawCircle(
                                Brush.radialGradient(listOf(Color(0x667B2CFF), Color(0x33D633FF), Color.Transparent)),
                                radius = size.width * 0.60f,
                                center = androidx.compose.ui.geometry.Offset(-size.width * 0.06f, size.height * 0.42f)
                            )
                            drawCircle(
                                Brush.radialGradient(listOf(Color(0x66FF2E9E), Color(0x668B2CFF), Color.Transparent)),
                                radius = size.width * 0.72f,
                                center = androidx.compose.ui.geometry.Offset(size.width * 0.43f, size.height * 1.02f)
                            )
                            val dots = listOf(
                                0.78f to 0.10f, 0.91f to 0.17f, 0.69f to 0.24f,
                                0.08f to 0.28f, 0.13f to 0.52f, 0.23f to 0.12f
                            )
                            dots.forEach { (x, y) ->
                                drawCircle(Color(0x80F3E8FF), radius = 1.dp.toPx(),
                                    center = androidx.compose.ui.geometry.Offset(size.width * x, size.height * y))
                            }
            }
        })

        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(topGap))

            // Use the existing project logo resource without editing or tinting it.
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "SephLoop",
                modifier = Modifier.height(44.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = "SephLoop",
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(
                    brush = AuthWordBrush,
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 40.sp,
                    lineHeight = 44.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp,
                    textAlign = TextAlign.Center
                )
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "Short videos. From Zambia. To the world.",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                color = AuthMuted,
                fontFamily = FontFamily.SansSerif,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.2.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.height(headerGap))

            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            ) {
                // Soft outer card glow.
                Box(
                    Modifier.matchParentSize().padding(2.dp)
                        .blur(36.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color(0x66A855F7))
                )
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .background(Brush.verticalGradient(listOf(
                            AuthCardTop.copy(alpha = 0.96f),
                            AuthCardMiddle.copy(alpha = 0.98f),
                            AuthCardBottom
                        )))
                        .drawBehind {
                            drawRoundRect(
                                brush = AuthCardBorder,
                                style = Stroke(width = 1.5.dp.toPx()),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(32.dp.toPx())
                            )
                        }
                        .padding(start = 20.dp, end = 20.dp, top = cardTopGap, bottom = 18.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Text(
                        if (isSignUp) "Create account" else "Welcome back",
                        color = AuthWhite,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 28.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    )
                    Spacer(Modifier.height(16.dp - gapReduction))

                    Text(
                        "Email address",
                        color = AuthWhite,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.SansSerif
                    )
                    Spacer(Modifier.height(6.dp))
                    AuthInputField(
                        value = email,
                        onValueChange = { email = it; error = null; message = null },
                        hint = "Email address",
                        icon = Icons.Outlined.Email,
                        iconTint = AuthLavender,
                        placeholderColor = AuthEmailHint,
                        focused = activeField == "email",
                        enabled = !busy,
                        focusRequester = emailFocus,
                        onFocus = { activeField = "email" },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() })
                    )
                    Spacer(Modifier.height(12.dp - gapReduction))
                    AuthInputField(
                        value = password,
                        onValueChange = { password = it; error = null; message = null },
                        hint = "Password",
                        icon = Icons.Outlined.Lock,
                        iconTint = Color(0xFFB8A9CC),
                        placeholderColor = AuthPasswordHint,
                        focused = activeField == "password",
                        enabled = !busy,
                        focusRequester = passwordFocus,
                        onFocus = { activeField = "password" },
                        password = true,
                        passwordVisible = passwordVisible,
                        onTogglePassword = { passwordVisible = !passwordVisible },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
                    )

                    if (isSignUp) {
                        Spacer(Modifier.height(14.dp - gapReduction))
                        AuthInputField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it; error = null },
                            hint = "Confirm password",
                            icon = Icons.Outlined.Lock,
                            iconTint = Color(0xFFB8A9CC),
                            placeholderColor = AuthPasswordHint,
                            focused = activeField == "confirm",
                            enabled = !busy,
                            onFocus = { activeField = "confirm" },
                            password = true,
                            passwordVisible = false
                        )
                    }

                    error?.let {
                        Text(it, color = AuthSoftPink, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 12.dp))
                    }
                    message?.let {
                        Text(it, color = AuthMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 12.dp))
                    }

                    Spacer(Modifier.height(16.dp - gapReduction))
                    AuthPrimaryButton(
                        text = if (isSignUp) "Create account" else "Sign in",
                        busy = busy,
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
                        }
                    )

                    if (!isSignUp) {
                        Spacer(Modifier.height(14.dp - gapReduction))
                        Box(
                            Modifier.fillMaxWidth().height(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Forgot password?",
                                modifier = Modifier.clickable(enabled = !busy) {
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
                                                    email = cleanEmail,
                                                    redirectUrl = "sephloop://auth?type=recovery"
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
                                color = AuthSoftPink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(Modifier.height(14.dp - gapReduction))
                        AuthDivider()
                        Spacer(Modifier.height(14.dp - gapReduction))
                    } else {
                        Spacer(Modifier.height(20.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().height(20.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (isSignUp) "Already have an account?" else "New to SephLoop?",
                            color = Color(0xFFD6CCE6),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (isSignUp) "Sign in" else "Create account",
                            modifier = Modifier.clickable(enabled = !busy) {
                                isSignUp = !isSignUp
                                error = null
                                message = null
                            },
                            color = AuthPink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    if (onCancel != null && !isSignUp) {
                        Spacer(Modifier.height(14.dp - gapReduction))
                        AuthGuestButton(onClick = onCancel)
                    }
                }
            }
            
        }
    }
}

@Composable
private fun AuthInputField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    icon: ImageVector,
    iconTint: Color,
    placeholderColor: Color,
    focused: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester? = null,
    onFocus: () -> Unit,
    password: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePassword: (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    Box(
        Modifier.fillMaxWidth().height(54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AuthField.copy(alpha = 0.96f))
            .drawBehind {
                drawRoundRect(
                    color = if (focused) AuthGlow else AuthDullBorder.copy(alpha = 0.70f),
                    style = Stroke(width = 1.5.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx())
                )
            }
    ) {
        if (focused) {
            Box(
                Modifier.matchParentSize().padding(1.dp)
                    .blur(14.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AuthGlow.copy(alpha = 0.20f))
            )
        }
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 18.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(hint, color = placeholderColor, fontSize = 17.sp,
                        fontWeight = FontWeight.Normal, maxLines = 1)
                }
                val fieldModifier = Modifier.fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onFocus() }
                val finalModifier = if (focusRequester != null) fieldModifier.focusRequester(focusRequester) else fieldModifier
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = finalModifier,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = AuthWhite,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.SansSerif
                    ),
                    cursorBrush = SolidColor(AuthPink),
                    visualTransformation = if (password && !passwordVisible)
                        PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions
                )
            }
            if (password && onTogglePassword != null) {
                Box(
                    Modifier.size(48.dp).clickable(enabled = enabled, onClick = onTogglePassword),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                        tint = Color(0xFFC4B5D9),
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else if (password) {
                Spacer(Modifier.width(48.dp))
            }
        }
    }
}

@Composable
private fun AuthPrimaryButton(
    text: String,
    busy: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        Modifier.fillMaxWidth().height(54.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(AuthButtonBrush)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !busy,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Color.White,
                strokeWidth = 2.dp
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = Color.White, fontSize = 19.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
                Spacer(Modifier.width(10.dp))
                androidx.compose.material3.Icon(
                    Icons.Outlined.ArrowForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

@Composable
private fun AuthDivider() {
    Row(
        Modifier.fillMaxWidth().height(1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(
            Brush.horizontalGradient(listOf(Color.Transparent, AuthPurple.copy(alpha = 0.35f)))))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Color(0xCCD946EF)))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).height(1.dp).background(
            Brush.horizontalGradient(listOf(AuthPurple.copy(alpha = 0.35f), Color.Transparent))))
    }
}

@Composable
private fun AuthGuestButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier.widthIn(max = 310.dp)
                .height(46.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(if (pressed) Color(0xFF241040) else Color(0xFF1A0B2E).copy(alpha = 0.96f))
                .drawBehind {
                    drawRoundRect(
                        color = if (pressed) AuthGlow else Color(0xFF6D4A9E).copy(alpha = 0.65f),
                        style = Stroke(width = 1.5.dp.toPx()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(26.dp.toPx())
                    )
                }
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Icon(
                Icons.Outlined.PersonOutline,
                contentDescription = null,
                tint = AuthSoftPink,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                "Continue browsing as guest",
                style = TextStyle(
                    brush = Brush.horizontalGradient(listOf(AuthSoftPink, Color(0xFFE879F9))),
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                maxLines = 1
            )
        }
    }
}
