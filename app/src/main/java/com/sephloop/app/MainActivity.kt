package com.sephloop.app
import io.github.jan.supabase.auth.auth

import android.content.Intent
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.sephloop.app.notifications.PushTokenRepository
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import coil.compose.AsyncImage
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sephloop.app.auth.AuthScreen
import com.sephloop.app.auth.PasswordResetScreen
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.discover.CreatorProfileScreen
import com.sephloop.app.discover.DiscoverScreen
import com.sephloop.app.feed.VideoFeedScreen
import com.sephloop.app.inbox.InboxScreen
import com.sephloop.app.live.LiveHubScreen
import com.sephloop.app.profile.ProfileScreen
import com.sephloop.app.settings.SettingsPrivacyScreen
import com.sephloop.app.upload.B2PresignedUploadClient
import com.sephloop.app.upload.SelectedVideo
import com.sephloop.app.upload.SelectedPostMedia
import com.sephloop.app.upload.asPostMedia
import com.sephloop.app.upload.CreatePostEntryScreen
import com.sephloop.app.upload.PostMediaReviewScreen
import com.sephloop.app.upload.VideoUploadRepository
import com.sephloop.app.upload.CameraStudioScreen
import com.sephloop.app.upload.TimelineEditorScreen
import com.sephloop.app.upload.SoundLibraryScreen
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.handleDeeplinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppDestination(val label: String) {
    HOME("Home"), DISCOVER("Discover"), CREATE("Create"), INBOX("Inbox"), PROFILE("Profile")
}

class MainActivity : ComponentActivity() {
    private var passwordRecoveryRequested by mutableStateOf(false)
    private var authIntentVersion by mutableStateOf(0)
    private var pendingProfileUsername by mutableStateOf<String?>(null)
    private var pendingLiveStreamId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
        handleAuthIntent(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = SephLoopColors.Primary,
                    onPrimary = Color.White,
                    secondary = SephLoopColors.Secondary,
                    background = SephLoopColors.Black,
                    surface = SephLoopColors.SurfaceBlue,
                    onSurface = Color(0xFFF5F5F5),
                    onBackground = Color(0xFFF5F5F5)
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SephLoopApp(
                        passwordRecoveryRequested = passwordRecoveryRequested,
                        authIntentVersion = authIntentVersion,
                        profileUsername = pendingProfileUsername,
                        liveStreamId = pendingLiveStreamId,
                        onLiveDeepLinkConsumed = { pendingLiveStreamId = null },
                        onPasswordRecoveryComplete = { passwordRecoveryRequested = false }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(intent: Intent?) {
        authIntentVersion += 1
        val uri = intent?.data
        if (uri?.scheme == "sephloop" && uri.host == "profile") {
            pendingProfileUsername = uri.pathSegments.firstOrNull()
        }
        if (uri?.scheme == "sephloop" && uri.host == "live") {
            pendingLiveStreamId = uri.pathSegments.firstOrNull()
        }
        passwordRecoveryRequested = uri?.getQueryParameter("type") == "recovery" ||
            uri?.fragment?.contains("type=recovery") == true
        try {
            if (intent != null) {
                SupabaseClientProvider.client.handleDeeplinks(intent, onSessionSuccess = {
                    runOnUiThread { authIntentVersion += 1 }
                })
            }
        } catch (_: Exception) {
            // A missing local Supabase configuration should not prevent the app opening.
        }
    }
}

@Composable
private fun SephLoopApp(
    passwordRecoveryRequested: Boolean,
    authIntentVersion: Int,
    profileUsername: String?,
    liveStreamId: String?,
    onLiveDeepLinkConsumed: () -> Unit,
    onPasswordRecoveryComplete: () -> Unit
) {
    var authenticated by remember { mutableStateOf(false) }
    var checkingSession by remember { mutableStateOf(!passwordRecoveryRequested) }

    LaunchedEffect(passwordRecoveryRequested, authIntentVersion) {
        if (passwordRecoveryRequested) return@LaunchedEffect
        checkingSession = true
        try {
            authenticated = withContext(Dispatchers.IO) {
                SupabaseClientProvider.client.auth.awaitInitialization()
                SupabaseClientProvider.client.auth.currentSessionOrNull() != null
            }
        } catch (_: Exception) {
            authenticated = false
        } finally {
            checkingSession = false
        }
    }

    when {
        passwordRecoveryRequested -> PasswordResetScreen(onPasswordUpdated = onPasswordRecoveryComplete)
        checkingSession -> LoadingScreen()
        else -> HomeShell(
            isAuthenticated = authenticated,
            profileUsername = profileUsername,
            liveStreamId = liveStreamId,
            onLiveDeepLinkConsumed = onLiveDeepLinkConsumed,
            onSignedIn = { authenticated = true },
            onSignedOut = { authenticated = false }
        )
    }
}

@Composable
private fun LoadingScreen() {
    val transition = rememberInfiniteTransition(label = "splash-line")
    val lineProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash-line-progress"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050308)),
        contentAlignment = Alignment.Center
    ) {
        val splashGlowSize = maxWidth * 0.82f
        val splashGlowOffset = maxHeight * 0.17f
        val splashLogoSize = maxWidth * 0.32f

        Box(
            modifier = Modifier
                .size(splashGlowSize)
                .offset(y = -splashGlowOffset)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x397B00FF),
                            Color(0x187B00FF),
                            Color.Transparent
                        ),
                        radius = 900f
                    )
                )
                .align(Alignment.Center)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(splashLogoSize)
                    .clip(CircleShape)
                    .background(Color(0xFF050308)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = com.sephloop.app.R.drawable.ic_launcher_foreground),
                    contentDescription = "SephLoop logo",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = "SephLoop",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(28.dp))
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "Stay",
                    color = Color.White,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = "In The",
                    color = Color(0xFFB8A9C9),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Text(
                text = "Loop.",
                style = TextStyle(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color(0xFF8A00FF), Color(0xFFFF2E88))
                    ),
                    fontSize = 64.sp,
                    fontWeight = FontWeight.Bold
                )
            )

            Spacer(Modifier.height(24.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text("Never", color = Color(0xFFFF2E88), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(5.dp))
                Text("Out Of The", color = Color(0xFFCFCFCF), fontSize = 16.sp)
                Spacer(Modifier.width(5.dp))
                Text("Loop.", color = Color(0xFF9D2BFF), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(42.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .width(116.dp)
                    .height(3.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            ) {
                val travel = (maxWidth - 42.dp) * lineProgress
                Box(
                    modifier = Modifier
                        .offset(x = travel)
                        .width(42.dp)
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFF8A00FF), Color(0xFFFF2E88))
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun HomeShell(
    isAuthenticated: Boolean,
    profileUsername: String?,
    liveStreamId: String?,
    onLiveDeepLinkConsumed: () -> Unit,
    onSignedIn: () -> Unit,
    onSignedOut: () -> Unit
) {
    var destination by remember { mutableStateOf(AppDestination.HOME) }
    val systemUiView = LocalView.current
    val hostWindow = (systemUiView.context as? android.app.Activity)?.window
    SideEffect {
        val lightPage = destination == AppDestination.DISCOVER || destination == AppDestination.PROFILE
        hostWindow?.statusBarColor = if (lightPage) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        hostWindow?.navigationBarColor = android.graphics.Color.BLACK
        hostWindow?.let { window ->
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = lightPage
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
        }
    }
    var authOpen by remember { mutableStateOf(false) }
    var authStartsInSignUp by remember { mutableStateOf(false) }
    val requestSignIn: () -> Unit = {
        authStartsInSignUp = false
        authOpen = true
    }
    val requestSignUp: () -> Unit = {
        authStartsInSignUp = true
        authOpen = true
    }
    var settingsOpen by remember { mutableStateOf(false) }
    var liveOpen by remember { mutableStateOf(false) }
    var pendingLiveId by remember { mutableStateOf(liveStreamId) }
    LaunchedEffect(liveStreamId) {
        if (!liveStreamId.isNullOrBlank()) {
            pendingLiveId = liveStreamId
            liveOpen = true
        }
    }
    var selectedVideo by remember { mutableStateOf<SelectedVideo?>(null) }
    var selectedClips by remember { mutableStateOf<List<SelectedVideo>>(emptyList()) }
    var selectedCreator by remember { mutableStateOf<Profile?>(null) }
    var selectedCaption by remember { mutableStateOf("") }
    var selectedSoundId by remember { mutableStateOf<String?>(null) }
    var selectedSoundTitle by remember { mutableStateOf<String?>(null) }
    var showSoundLibrary by remember { mutableStateOf(false) }
    var selectedVisibility by remember { mutableStateOf("public") }
    var showUploadReview by remember { mutableStateOf(false) }
    var showTimelineEditor by remember { mutableStateOf(false) }
    var selectedPostMedia by remember { mutableStateOf<SelectedPostMedia?>(null) }
    var showPostReview by remember { mutableStateOf(false) }
    var showCameraStudio by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var signOutError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(com.sephloop.app.SephLoopApplication.context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        runCatching { PushTokenRepository.syncIfConfigured() }
    }
    LaunchedEffect(profileUsername) {
        val username = profileUsername?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        runCatching { ProfileRepository().searchCreators(username, 20).firstOrNull { it.username.equals(username, ignoreCase = true) } }
            .getOrNull()?.let { selectedCreator = it }
    }
    val requestSignOut: () -> Unit = {
        if (!signingOut) {
            signingOut = true
            signOutError = null
            scope.launch {
                try {
                    runCatching { PushTokenRepository.unregisterIfConfigured() }
                    SupabaseClientProvider.client.auth.signOut()
                    settingsOpen = false
                    destination = AppDestination.PROFILE
                    selectedCreator = null
                    onSignedOut()
                } catch (exception: Exception) {
                    signOutError = exception.message ?: "Unable to sign out."
                } finally {
                    signingOut = false
                }
            }
        }
    }

    if (authOpen) {
        AuthScreen(
            initialSignUp = authStartsInSignUp,
            onAuthenticated = {
                authOpen = false
                onSignedIn()
            },
            onCancel = {
                authOpen = false
                if (!isAuthenticated && destination == AppDestination.CREATE) {
                    destination = AppDestination.HOME
                }
            }
        )
        return
    }

    if (liveOpen) {
        LiveHubScreen(
            initialStreamId = pendingLiveId,
            onBack = {
                liveOpen = false
                pendingLiveId = null
                onLiveDeepLinkConsumed()
            }
        )
        return
    }

    if (settingsOpen) {
        SettingsPrivacyScreen(
            onBack = { settingsOpen = false },
            onSignOut = requestSignOut
        )
        return
    }

    selectedCreator?.let { creator ->
        CreatorProfileScreen(profile = creator, onBack = { selectedCreator = null }, onRequireSignIn = requestSignIn)
        return
    }

    if (destination == AppDestination.CREATE && showSoundLibrary) {
        SoundLibraryScreen(
            onBack = { showSoundLibrary = false },
            onSoundSelected = { sound ->
                selectedSoundId = sound.id
                selectedSoundTitle = sound.title
                showSoundLibrary = false
            }
        )
        return
    }

    if (destination == AppDestination.CREATE && showPostReview) {
        selectedPostMedia?.let { media ->
            PostMediaReviewScreen(
                media = media,
                caption = selectedCaption,
                visibility = selectedVisibility,
                onCaptionChange = { selectedCaption = it },
                onVisibilityChange = { selectedVisibility = it },
                onBack = { showPostReview = false },
                onCancel = {
                    showPostReview = false
                    selectedPostMedia = null
                    destination = AppDestination.HOME
                },
                onPublished = {
                    showPostReview = false
                    selectedPostMedia = null
                    selectedCaption = ""
                    destination = AppDestination.HOME
                }
            )
        }
        return
    }

    if (destination == AppDestination.CREATE && showCameraStudio) {
        CameraStudioScreen(
            onBack = { showCameraStudio = false },
            onContinue = { videos, caption ->
                val selected = videos.firstOrNull()
                if (selected != null) {
                    selectedPostMedia = selected.asPostMedia()
                    selectedCaption = caption
                    showPostReview = true
                }
                showCameraStudio = false
            },
            onDirectUpload = { media ->
                selectedPostMedia = media
                selectedCaption = ""
                showPostReview = true
                showCameraStudio = false
            }
        )
        return
    }

    if (destination == AppDestination.CREATE) {
        CreatePostEntryScreen(
            onBack = { destination = AppDestination.HOME },
            onRecordVideo = { showCameraStudio = true },
            onMediaSelected = { media ->
                selectedPostMedia = media
                selectedCaption = ""
                showPostReview = true
            }
        )
        return
    }

    Scaffold(
        bottomBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Color.Black,
                shadowElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppDestination.entries.forEach { item ->
                        val selected = destination == item
                        val tint = if (selected) Color.White else Color(0xFF8A8A8A)
                        val icon = when (item) {
                            AppDestination.HOME -> Icons.Filled.Home
                            AppDestination.DISCOVER -> Icons.Filled.Explore
                            AppDestination.CREATE -> Icons.Filled.Add
                            AppDestination.INBOX -> Icons.Filled.Inbox
                            AppDestination.PROFILE -> Icons.Filled.Person
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clickable {
                                    if (item == AppDestination.CREATE && !isAuthenticated) {
                                        destination = AppDestination.CREATE
                                        requestSignUp()
                                    } else if (item == AppDestination.INBOX && !isAuthenticated) {
                                        destination = AppDestination.INBOX
                                        requestSignIn()
                                    } else {
                                        destination = item
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (item == AppDestination.CREATE) {
                                    Box(
                                        modifier = Modifier.size(width = 64.dp, height = 48.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            Modifier.size(width = 64.dp, height = 42.dp)
                                                .offset(x = 6.dp)
                                                .background(SephLoopColors.Secondary, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                        )
                                        Box(
                                            Modifier.size(width = 64.dp, height = 42.dp)
                                                .offset(x = (-6).dp)
                                                .background(SephLoopColors.Primary, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                        )
                                        Box(
                                            Modifier.size(width = 64.dp, height = 42.dp)
                                                .background(Color.White, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = "Create",
                                                tint = Color.Black,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = item.label,
                                        tint = tint,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Text(
                                        text = item.label,
                                        color = tint,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
        when (destination) {
            AppDestination.HOME -> VideoFeedScreen(
                onCreatorSelected = { selectedCreator = it },
                onRequireSignIn = requestSignIn,
                onUseSound = { soundId ->
                    if (!isAuthenticated) {
                        requestSignIn()
                    } else {
                        selectedSoundId = soundId
                        selectedSoundTitle = "Selected creator sound"
                        showSoundLibrary = false
                        showUploadReview = false
                        destination = AppDestination.CREATE
                    }
                },
                onOpenDiscover = { destination = AppDestination.DISCOVER },
                onOpenLive = { liveOpen = true }
            )
            AppDestination.DISCOVER -> DiscoverScreen(onCreatorSelected = { selectedCreator = it }, onOpenLive = { liveOpen = true })
            AppDestination.CREATE -> Unit
            AppDestination.INBOX -> if (isAuthenticated) {
                InboxScreen(
                    onCreatorSelected = { selectedCreator = it },
                    onOpenLive = { streamId ->
                        pendingLiveId = streamId
                        liveOpen = true
                    }
                )
            } else {
                GuestFeatureScreen(
                    title = "Your inbox",
                    description = "Sign in or create an account to message creators and manage your notifications.",
                    onSignIn = requestSignIn,
                    onCreateAccount = requestSignUp
                )
            }
            AppDestination.PROFILE -> if (isAuthenticated) {
                ProfileScreen(
                    onSignOut = requestSignOut,
                    onCreatorSelected = { selectedCreator = it },
                    onOpenSettings = { settingsOpen = true }
                )
            } else {
                GuestProfileScreen(
                    onSignIn = requestSignIn,
                    onCreateAccount = requestSignUp
                )
            }
        }
        signOutError?.let {
            Text(
                it,
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                color = MaterialTheme.colorScheme.error
            )
        }
        }
    }
}


@Composable
private fun GuestProfileScreen(
    onSignIn: () -> Unit,
    onCreateAccount: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black)
            .verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = SephLoopColors.DarkSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    Icons.Outlined.PersonOutline,
                    contentDescription = null,
                    tint = SephLoopColors.Primary,
                    modifier = Modifier.size(54.dp)
                )
                Text("Your SephLoop profile", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Create an account or sign in to follow creators, post videos, save favourites and connect with your community. You can keep watching public videos without an account.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                    Text("Log in")
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = onCreateAccount,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Create account") }
                Text(
                    "You can browse SephLoop as a guest.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun GuestFeatureScreen(
    title: String,
    description: String,
    onSignIn: () -> Unit,
    onCreateAccount: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(10.dp))
        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(22.dp))
        Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) { Text("Log in") }
        androidx.compose.material3.OutlinedButton(
            onClick = onCreateAccount, modifier = Modifier.fillMaxWidth()
        ) { Text("Create account") }
    }
}

@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun UploadReviewScreen(
    video: SelectedVideo?,
    caption: String,
    visibility: String,
    soundId: String?,
    soundTitle: String?,
    onCaptionChange: (String) -> Unit,
    onVisibilityChange: (String) -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onPublished: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var uploading by remember(video?.uri) { mutableStateOf(false) }
    var processing by remember(video?.uri) { mutableStateOf(false) }
    var uploadProgress by remember(video?.uri) { mutableStateOf(0f) }
    var uploadError by remember(video?.uri) { mutableStateOf<String?>(null) }
    var pendingTicket by remember(video?.uri) {
        mutableStateOf<com.sephloop.app.upload.VideoUploadTicket?>(null)
    }
    val player = remember(video?.uri) {
        video?.uri?.let { uri ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(uri))
                playWhenReady = false
                prepare()
            }
        }
    }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(SephLoopColors.Black)
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("PUBLISH", color = SephLoopColors.Primary,
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Review your video", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            color = SephLoopColors.DarkSurface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(video?.displayName ?: "Selected video", style = MaterialTheme.typography.titleMedium)
                Text(video?.let { "${it.mimeType} • ${it.sizeBytes / (1024 * 1024)} MB • ${it.durationMs / 1000}s" } ?: "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (video?.coverUri != null) {
            AsyncImage(
                model = video.coverUri,
                contentDescription = "Selected video cover",
                modifier = Modifier.fillMaxWidth().height(150.dp),
                contentScale = ContentScale.Crop
            )
        }
        if (player != null) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(260.dp),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = true
                        this.player = player
                    }
                },
                update = { it.player = player }
            )
        }
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth(),
            color = SephLoopColors.DarkSurface,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.padding(12.dp)) {
                Text("Sound", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (!soundTitle.isNullOrBlank()) "Using $soundTitle"
                    else "Original video audio will be kept.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        androidx.compose.material3.OutlinedTextField(
            value = caption,
            onValueChange = onCaptionChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Caption") },
            minLines = 3
        )
        Text("Who can view this video?", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("public", "followers", "private").forEach { option ->
                androidx.compose.material3.FilterChip(
                    selected = visibility == option,
                    onClick = { onVisibilityChange(option) },
                    label = { Text(option.replaceFirstChar { it.uppercase() }) }
                )
            }
        }
        Text(
            "Your video is sent to SephLoop. The server prepares it for playback and creates the watermarked download.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        if (uploading || processing) {
            androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxWidth(),
                color = SephLoopColors.DarkSurface,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (processing) "Preparing your video" else "Uploading your video",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("${(uploadProgress * 100).toInt()}%",
                            color = SephLoopColors.Primary, fontWeight = FontWeight.Bold)
                    }
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { uploadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = SephLoopColors.Primary
                    )
                    Text(
                        if (processing) "Your upload is complete. SephLoop is preparing the video."
                        else "Keep SephLoop open while the video is uploading.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        uploadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !uploading && video != null,
            onClick = {
                val selected = video ?: return@Button
                uploading = true
                processing = false
                uploadProgress = 0f
                uploadError = null
                scope.launch {
                    try {
                        val userId = SupabaseClientProvider.client.auth.currentUserOrNull()?.id
                            ?: throw IllegalStateException("Please sign in again before publishing.")
                        ProfileRepository().getProfile(userId)
                            ?: throw IllegalStateException("Your creator profile could not be loaded.")

                        val repository = VideoUploadRepository()
                        val existingTicket = pendingTicket
                        if (existingTicket != null) {
                            val current = repository.getUploadStatus(existingTicket.videoId)
                            when (current.status) {
                                "published" -> {
                                    pendingTicket = null
                                    onPublished()
                                    return@launch
                                }
                                "failed" -> {
                                    repository.deleteVideo(existingTicket.videoId)
                                    pendingTicket = null
                                    throw IllegalStateException(
                                        current.processingError ?: "SephLoop could not prepare this video. Please publish it again."
                                    )
                                }
                                else -> if (current.uploadComplete) {
                                    processing = true
                                    uploadProgress = 1f
                                    repeat(120) {
                                        val status = repository.getUploadStatus(existingTicket.videoId)
                                        when (status.status) {
                                            "published" -> {
                                                pendingTicket = null
                                                onPublished()
                                                return@launch
                                            }
                                            "failed" -> {
                                                repository.deleteVideo(existingTicket.videoId)
                                                pendingTicket = null
                                                throw IllegalStateException(
                                                    status.processingError ?: "SephLoop could not prepare this video. Please publish it again."
                                                )
                                            }
                                        }
                                        kotlinx.coroutines.delay(3000)
                                    }
                                    throw IllegalStateException(
                                        "Your video was uploaded, but it is still being prepared. Tap Check status to try again."
                                    )
                                }
                            }
                        }

                        val coverSize = selected.coverUri?.let { coverUri ->
                            val resolver = context.contentResolver
                            val descriptorSize = runCatching {
                                resolver.openAssetFileDescriptor(coverUri, "r")?.use { it.length } ?: -1L
                            }.getOrDefault(-1L)
                            val queriedSize = resolver.query(
                                coverUri,
                                arrayOf(android.provider.OpenableColumns.SIZE),
                                null,
                                null,
                                null
                            )?.use { cursor ->
                                val sizeColumn = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                                if (cursor.moveToFirst() && sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
                                    cursor.getLong(sizeColumn)
                                } else {
                                    -1L
                                }
                            } ?: -1L
                            val fileSize = if (coverUri.scheme == "file") {
                                coverUri.path?.let { path ->
                                    java.io.File(path).takeIf { it.isFile }?.length()
                                } ?: -1L
                            } else {
                                -1L
                            }
                            val size = descriptorSize.takeIf { it > 0L }
                                ?: queriedSize.takeIf { it > 0L }
                                ?: fileSize
                            if (size !in 1..(5L * 1024 * 1024)) {
                                throw IllegalStateException("The selected cover image must be smaller than 5 MB.")
                            }
                            size
                        }
                        val ticket = if (pendingTicket != null) {
                            repository.refreshUpload(pendingTicket!!.videoId, selected.mimeType)
                                ?: throw IllegalStateException("This upload has already been completed. Check its status again.")
                        } else {
                            repository.createUpload(
                                video = selected,
                                caption = caption,
                                visibility = visibility,
                                soundId = soundId,
                                coverSizeBytes = coverSize
                            )
                        }.also { pendingTicket = it }

                        val totalBytes = selected.sizeBytes + (coverSize ?: 0L)
                        val uploader = B2PresignedUploadClient()
                        uploader.upload(
                            context = context,
                            uri = selected.uri,
                            signedPutUrl = ticket.uploadUrl,
                            contentType = ticket.contentType,
                            expectedSizeBytes = selected.sizeBytes
                        ) { sent, _ ->
                            scope.launch(Dispatchers.Main) {
                                uploadProgress = (sent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            }
                        }
                        if (selected.coverUri != null) {
                            val coverUrl = ticket.coverUploadUrl
                                ?: throw IllegalStateException("The server did not provide a cover upload link.")
                            uploader.upload(
                                context = context,
                                uri = selected.coverUri,
                                signedPutUrl = coverUrl,
                                contentType = "image/jpeg",
                                expectedSizeBytes = coverSize ?: 0L
                            ) { sent, _ ->
                                scope.launch(Dispatchers.Main) {
                                    uploadProgress = ((selected.sizeBytes + sent).toFloat() / totalBytes.toFloat())
                                        .coerceIn(0f, 1f)
                                }
                            }
                        }

                        repository.completeUpload(ticket.videoId)
                        uploadProgress = 1f
                        processing = true
                        repeat(120) {
                            val status = repository.getUploadStatus(ticket.videoId)
                            when (status.status) {
                                "published" -> {
                                    pendingTicket = null
                                    selected.coverUri?.path?.let { java.io.File(it).delete() }
                                    onPublished()
                                    return@launch
                                }
                                "failed" -> throw IllegalStateException(
                                    status.processingError ?: "SephLoop could not prepare this video."
                                )
                            }
                            if (!status.uploadComplete) {
                                throw IllegalStateException("The server has not confirmed the video upload.")
                            }
                            kotlinx.coroutines.delay(3000)
                        }
                        throw IllegalStateException(
                            "Your video was uploaded, but it is still being prepared. Tap Check status to try again."
                        )
                    } catch (exception: kotlinx.coroutines.CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        val message = exception.message ?: "The video upload failed. Please try again."
                        if (message.contains("upload_reservation_expired", ignoreCase = true) ||
                            message.contains("upload_not_resumable", ignoreCase = true) ||
                            message.contains("upload_url_expired", ignoreCase = true)
                        ) {
                            pendingTicket?.let { expired ->
                                runCatching { VideoUploadRepository().deleteVideo(expired.videoId) }
                            }
                            pendingTicket = null
                        }
                        uploadError = message
                    } finally {
                        uploading = false
                        processing = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                when {
                    uploading && processing -> "Preparing…"
                    uploading -> "Uploading…"
                    pendingTicket != null -> "Check status / Retry upload"
                    else -> "Publish video"
                }
            )
        }
        Button(onClick = onBack, enabled = !uploading, modifier = Modifier.fillMaxWidth()) {
            Text("Back to video")
        }
        Button(onClick = onCancel, enabled = !uploading, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel")
        }
    }
}
@Composable
private fun PlaceholderScreen(title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
