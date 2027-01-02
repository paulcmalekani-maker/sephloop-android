package com.sephloop.app
import io.github.jan.supabase.auth.auth

import android.content.Intent
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import com.sephloop.app.notifications.PushTokenRepository
import com.sephloop.app.notifications.UploadNotifications
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material.icons.outlined.PersonAddAlt1
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.PresenceRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.discover.CreatorProfileScreen
import com.sephloop.app.friends.FriendsScreen
import com.sephloop.app.discover.HashtagHubScreen
import com.sephloop.app.feed.VideoFeedScreen
import com.sephloop.app.inbox.InboxScreen
import com.sephloop.app.live.LiveHubScreen
import com.sephloop.app.profile.ProfileScreen
import com.sephloop.app.settings.SettingsPrivacyScreen
import com.sephloop.app.upload.SelectedPostMedia
import com.sephloop.app.upload.asPostMedia
import com.sephloop.app.upload.CreatePostEntryScreen
import com.sephloop.app.upload.PostMediaReviewScreen
import com.sephloop.app.upload.PostUploadWorker
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.Data
import java.util.UUID
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.outlined.Refresh
import com.sephloop.app.upload.CameraStudioScreen
import com.sephloop.app.upload.SoundLibraryScreen
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.handleDeeplinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import androidx.lifecycle.lifecycleScope

private enum class AppDestination(val label: String) {
    HOME("Home"), FRIENDS("Friends"), CREATE("Create"), INBOX("Inbox"), PROFILE("Profile")
}

class MainActivity : ComponentActivity() {
    private var presenceHeartbeat: Job? = null
    private var presenceOfflineJob: Job? = null
    private var passwordRecoveryRequested by mutableStateOf(false)
    private var authIntentVersion by mutableStateOf(0)
    private var pendingProfileUsername by mutableStateOf<String?>(null)
    private var pendingLiveStreamId by mutableStateOf<String?>(null)
    private var pendingUploadedVideoId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = SephLoopColors.SephDark.toArgb()
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
        handleAuthIntent(intent)
        val themePreferences = getSharedPreferences("sephloop_settings", android.content.Context.MODE_PRIVATE)
        setContent {
            var selectedTheme by remember {
                val saved = themePreferences.getString("app_theme", SephLoopColors.DARK) ?: SephLoopColors.DARK
                SephLoopColors.setTheme(saved)
                mutableStateOf(saved)
            }
            SideEffect {
                SephLoopColors.setTheme(selectedTheme)
                window.statusBarColor = if (selectedTheme == SephLoopColors.DARK) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = selectedTheme != SephLoopColors.DARK
                window.navigationBarColor = android.graphics.Color.BLACK
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
            }
            MaterialTheme(colorScheme = SephLoopColors.colorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SephLoopApp(
                        passwordRecoveryRequested = passwordRecoveryRequested,
                        authIntentVersion = authIntentVersion,
                        profileUsername = pendingProfileUsername,
                        liveStreamId = pendingLiveStreamId,
                        uploadedVideoId = pendingUploadedVideoId,
                        themeName = selectedTheme,
                        onThemeChanged = { next ->
                            SephLoopColors.setTheme(next)
                            themePreferences.edit().putString("app_theme", next).apply()
                            selectedTheme = next
                        },
                        onUploadedVideoDeepLinkConsumed = { pendingUploadedVideoId = null },
                        onLiveDeepLinkConsumed = { pendingLiveStreamId = null },
                        onPasswordRecoveryComplete = { passwordRecoveryRequested = false }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        presenceOfflineJob?.cancel()
        presenceOfflineJob = null
        presenceHeartbeat?.cancel()
        presenceHeartbeat = lifecycleScope.launch(Dispatchers.IO) {
            val presence = PresenceRepository()
            while (isActive) {
                runCatching { presence.setOnline(true) }
                delay(60_000)
            }
        }
    }

    override fun onStop() {
        presenceHeartbeat?.cancel()
        presenceHeartbeat = null
        presenceOfflineJob?.cancel()
        presenceOfflineJob = lifecycleScope.launch(Dispatchers.IO) {
            runCatching { PresenceRepository().setOnline(false) }
        }
        super.onStop()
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
        if (uri?.scheme == "sephloop" && uri.host == "video") {
            pendingUploadedVideoId = uri.pathSegments.firstOrNull()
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
    uploadedVideoId: String?,
    themeName: String,
    onThemeChanged: (String) -> Unit,
    onUploadedVideoDeepLinkConsumed: () -> Unit,
    onLiveDeepLinkConsumed: () -> Unit,
    onPasswordRecoveryComplete: () -> Unit
) {
    var authenticated by remember { mutableStateOf(false) }

    // The navigation shell must not wait for the network or Supabase startup.
    // Session detection happens in the background while the app remains usable.
    LaunchedEffect(authenticated) {
        runCatching { PresenceRepository().setOnline(authenticated) }
    }

    LaunchedEffect(passwordRecoveryRequested, authIntentVersion) {
        if (passwordRecoveryRequested) return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.IO) {
                SupabaseClientProvider.client.auth.awaitInitialization()
                SupabaseClientProvider.client.auth.currentSessionOrNull() != null
            }
        }.onSuccess { authenticated = it }
    }

    if (passwordRecoveryRequested) {
        PasswordResetScreen(onPasswordUpdated = onPasswordRecoveryComplete)
    } else {
        HomeShell(
            isAuthenticated = authenticated,
            profileUsername = profileUsername,
            liveStreamId = liveStreamId,
            uploadedVideoId = uploadedVideoId,
            themeName = themeName,
            onThemeChanged = onThemeChanged,
            onUploadedVideoDeepLinkConsumed = onUploadedVideoDeepLinkConsumed,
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
            .background(SephLoopColors.SephDark),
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
                            SephLoopColors.SephPurple.copy(alpha = 0.22f),
                            SephLoopColors.SephPurple.copy(alpha = 0.09f),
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
                    .background(SephLoopColors.SephDark),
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
                color = SephLoopColors.SephWhite,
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
                    color = SephLoopColors.SephWhite,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = "In The",
                    color = SephLoopColors.SephGrey,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Text(
                text = "Loop.",
                style = TextStyle(
                    brush = SephLoopColors.SephGradient,
                    fontSize = 64.sp,
                    fontWeight = FontWeight.Bold
                )
            )

            Spacer(Modifier.height(24.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text("Never", color = SephLoopColors.SephPink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(5.dp))
                Text("Out Of The", color = SephLoopColors.SephGrey, fontSize = 16.sp)
                Spacer(Modifier.width(5.dp))
                Text("Loop.", color = SephLoopColors.SephPurple, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
                        .background(SephLoopColors.SephGradient)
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
    uploadedVideoId: String?,
    themeName: String,
    onThemeChanged: (String) -> Unit,
    onUploadedVideoDeepLinkConsumed: () -> Unit,
    onLiveDeepLinkConsumed: () -> Unit,
    onSignedIn: () -> Unit,
    onSignedOut: () -> Unit
) {
    val saveableStateHolder = rememberSaveableStateHolder()
    var destination by remember { mutableStateOf(AppDestination.HOME) }
    var profileVideoViewerOpen by remember { mutableStateOf(false) }
    var inboxUnreadCount by remember { mutableIntStateOf(0) }
    var homeRefreshVersion by remember { mutableStateOf(0) }
    val destinationHistory = remember { mutableStateListOf<AppDestination>() }
    val navigateTo: (AppDestination) -> Unit = { next ->
        if (next != destination) {
            destinationHistory.add(destination)
            destination = next
        }
    }
    val returnToHome: () -> Unit = {
        destinationHistory.clear()
        destination = AppDestination.HOME
    }
    val navigateBack: () -> Unit = {
        if (destinationHistory.isNotEmpty()) {
            destination = destinationHistory.removeAt(destinationHistory.lastIndex)
        } else if (destination != AppDestination.HOME) {
            destination = AppDestination.HOME
        }
    }
    val systemUiView = LocalView.current
    val hostWindow = (systemUiView.context as? android.app.Activity)?.window
    SideEffect {
        val lightPage = themeName != SephLoopColors.DARK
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
    var selectedCreator by remember { mutableStateOf<Profile?>(null) }
    var pendingMessageProfile by remember { mutableStateOf<Profile?>(null) }
    var selectedHashtag by remember { mutableStateOf<String?>(null) }
    var soundLibraryOpen by remember { mutableStateOf(false) }
    var soundInitialId by remember { mutableStateOf<String?>(null) }
    var selectedCaption by remember { mutableStateOf("") }
    var selectedVisibility by remember { mutableStateOf("public") }
    var selectedPostMedia by remember { mutableStateOf<SelectedPostMedia?>(null) }
    var showPostReview by remember { mutableStateOf(false) }
    var showCameraStudio by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var uploadStage by remember { mutableStateOf<String?>(null) }
    var uploadProgress by remember { mutableStateOf(0) }
    var failedUploadWorkId by remember { mutableStateOf<String?>(null) }
    var postedVideoId by remember { mutableStateOf<String?>(null) }
    var showPostedSuccessBanner by remember { mutableStateOf(false) }
    var postedSuccessBannerShownForId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(uploadedVideoId) {
        if (!uploadedVideoId.isNullOrBlank()) {
            postedVideoId = uploadedVideoId
            showPostedSuccessBanner = false
            postedSuccessBannerShownForId = uploadedVideoId
            settingsOpen = false
            liveOpen = false
            soundLibraryOpen = false
            selectedCreator = null
            selectedHashtag = null
            destinationHistory.clear()
            destination = AppDestination.HOME
            homeRefreshVersion++
            onUploadedVideoDeepLinkConsumed()
        }
    }
    var signOutError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        systemUiView.context.getSharedPreferences("sephloop_settings", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("upload_notifications_permission_prompted", true).apply()
    }
    LaunchedEffect(destination) {
        if (destination != AppDestination.HOME && postedVideoId != null) {
            postedVideoId = null
            showPostedSuccessBanner = false
        }
    }
    LaunchedEffect(Unit) {
        val appContext = com.sephloop.app.SephLoopApplication.context
        val notificationPrefs = appContext.getSharedPreferences("sephloop_settings", android.content.Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !notificationPrefs.getBoolean("upload_notifications_permission_prompted", false)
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
                    destinationHistory.clear()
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

    LaunchedEffect(systemUiView.context) {
        val context = systemUiView.context.applicationContext
        val workManager = WorkManager.getInstance(context)
        while (true) {
            val workId = PostUploadWorker.activeWorkId(context)
            if (workId.isNullOrBlank()) {
                if (uploadStage != "failed") {
                    uploadStage = null
                    failedUploadWorkId = null
                }
            } else {
                val info = runCatching {
                    withContext(Dispatchers.IO) {
                        workManager.getWorkInfoById(UUID.fromString(workId)).get()
                    }
                }.getOrNull()
                when (info?.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING -> {
                        uploadStage = info.progress.getString(PostUploadWorker.KEY_STAGE)
                            ?: PostUploadWorker.STAGE_PREPARING
                        uploadProgress = info.progress.getInt(PostUploadWorker.KEY_PROGRESS, 0)
                        failedUploadWorkId = null
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        val completedVideoId = info.outputData.getString(PostUploadWorker.KEY_VIDEO_ID)
                        if (!completedVideoId.isNullOrBlank()) {
                            UploadNotifications.showPublished(context, completedVideoId)
                            postedVideoId = completedVideoId
                            showPostedSuccessBanner = true
                            postedSuccessBannerShownForId = null
                            authOpen = false
                            liveOpen = false
                            settingsOpen = false
                            selectedCreator = null
                            selectedHashtag = null
                            destinationHistory.clear()
                            destination = AppDestination.HOME
                            homeRefreshVersion++
                        }
                        PostUploadWorker.clearActiveWork(context, workId)
                        uploadStage = null
                        failedUploadWorkId = null
                    }
                    WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                        uploadStage = "failed"
                        failedUploadWorkId = workId
                        UploadNotifications.showFailed(context, workId)
                    }
                    else -> Unit
                }
            }
            delay(500)
        }
    }

    BackHandler(
        enabled = authOpen || liveOpen || settingsOpen || soundLibraryOpen || selectedCreator != null || selectedHashtag != null ||
            destination != AppDestination.HOME || destinationHistory.isNotEmpty()
    ) {
        when {
            authOpen -> {
                authOpen = false
                if (!isAuthenticated && destination == AppDestination.CREATE) returnToHome()
            }
            liveOpen -> {
                liveOpen = false
                pendingLiveId = null
                onLiveDeepLinkConsumed()
            }
            settingsOpen -> settingsOpen = false
            soundLibraryOpen -> soundLibraryOpen = false
            selectedCreator != null -> selectedCreator = null
            selectedHashtag != null -> selectedHashtag = null
            destination == AppDestination.CREATE && showPostReview -> showPostReview = false
            destination == AppDestination.CREATE && showCameraStudio -> showCameraStudio = false
            else -> navigateBack()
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
                    returnToHome()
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
            onSignOut = requestSignOut,
            selectedTheme = themeName,
            onThemeChange = onThemeChanged
        )
        return
    }

    if (soundLibraryOpen) {
        SoundLibraryScreen(
            initialSoundId = soundInitialId,
            onBack = { soundLibraryOpen = false },
            onSoundSelected = { sound ->
                soundInitialId = sound.id
                soundLibraryOpen = false
            }
        )
        return
    }

    selectedHashtag?.let { tag ->
        HashtagHubScreen(initialTag = tag, onBack = { selectedHashtag = null })
        return
    }

    selectedCreator?.let { creator ->
        CreatorProfileScreen(
            profile = creator,
            onBack = { selectedCreator = null },
            onRequireSignIn = requestSignIn,
            onMessage = { pendingMessageProfile = creator; selectedCreator = null; navigateTo(AppDestination.INBOX) },
            onCreatorSelected = { selectedCreator = it },
            onOpenHashtag = { tag -> selectedHashtag = tag },
            onUseSound = { soundId ->
                if (!isAuthenticated) requestSignIn()
                else {
                    soundInitialId = soundId
                    soundLibraryOpen = true
                }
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
                    uploadStage = PostUploadWorker.STAGE_PREPARING
                    uploadProgress = 0
                    failedUploadWorkId = null
                    returnToHome()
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
            onBack = { navigateBack() },
            onRecordVideo = { showCameraStudio = true },
            onMediaSelected = { media ->
                selectedPostMedia = media
                selectedCaption = ""
                showPostReview = true
            }
        )
        return
    }

    val networkOnline by NetworkStatus.online.collectAsState()

    Scaffold(
        bottomBar = {
            val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            if (!keyboardOpen && !(destination == AppDestination.PROFILE && profileVideoViewerOpen)) {
            Box(modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(76.dp)) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 6.dp)
                        .height(64.dp)
                        .shadow(18.dp, RoundedCornerShape(34.dp), clip = false),
                    shape = RoundedCornerShape(34.dp),
                    color = when (themeName) {
                        SephLoopColors.WHITE -> Color(0xE0FFFFFF)
                        SephLoopColors.PEARL -> Color(0xB8FFF5FB)
                        SephLoopColors.ZAMBEZI -> Color(0xE6FFFFFF)
                        else -> Color(0xD1121218)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        SephLoopColors.Divider.copy(alpha = if (themeName == SephLoopColors.DARK) 0.24f else 0.62f)
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppDestination.entries.forEach { item ->
                            val selected = destination == item
                            val icon = when (item) {
                                AppDestination.HOME -> Icons.Filled.Home
                                AppDestination.FRIENDS -> Icons.Outlined.PersonAddAlt1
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
                                            navigateTo(AppDestination.CREATE)
                                            requestSignUp()
                                        } else if (item == AppDestination.INBOX && !isAuthenticated) {
                                            navigateTo(AppDestination.INBOX)
                                            requestSignIn()
                                        } else if (item == AppDestination.HOME && destination == AppDestination.HOME) {
                                            homeRefreshVersion++
                                        } else {
                                            navigateTo(item)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (item == AppDestination.CREATE) {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .offset(y = (-5).dp)
                                            .shadow(8.dp, CircleShape, clip = false)
                                            .clip(CircleShape)
                                            .background(SephLoopColors.SephGradient),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = "Create",
                                            tint = SephLoopColors.OnMedia,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Box {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = item.label,
                                                tint = if (selected) SephLoopColors.SephWhite else SephLoopColors.SephGrey,
                                                modifier = Modifier.size(24.dp)
                                            )
                                            if (item == AppDestination.INBOX && inboxUnreadCount > 0) {
                                                Box(
                                                    Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-5).dp)
                                                        .size(16.dp).clip(CircleShape).background(SephLoopColors.SephPink),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        inboxUnreadCount.coerceAtMost(99).toString(),
                                                        color = Color.White,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = item.label,
                                            color = if (selected) SephLoopColors.SephWhite else SephLoopColors.SephGrey,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Box(
                                            Modifier
                                                .padding(top = 2.dp)
                                                .width(16.dp)
                                                .height(2.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(if (selected) SephLoopColors.SephGradient else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().then(
            if (destination == AppDestination.HOME) Modifier else Modifier.padding(padding)
        )) {
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                if (!networkOnline) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = SephLoopColors.SephDarkSoft,
                        contentColor = SephLoopColors.SephWhite
                    ) {
                        Text(
                            "No network connection",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        when (destination) {
            AppDestination.HOME -> androidx.compose.runtime.key(homeRefreshVersion) {
                VideoFeedScreen(
                onCreatorSelected = { selectedCreator = it },
                onOpenHashtag = { tag -> selectedHashtag = tag },
                onRequireSignIn = requestSignIn,
                onUseSound = { soundId ->
                    if (!isAuthenticated) requestSignIn()
                    else {
                        soundInitialId = soundId
                        soundLibraryOpen = true
                    }
                },
                onOpenDiscover = { navigateTo(AppDestination.FRIENDS) },
                onOpenLive = { liveOpen = true },
                postedVideoId = postedVideoId,
                showPostedSuccess = showPostedSuccessBanner,
                postedBannerAlreadyShown = postedSuccessBannerShownForId == postedVideoId,
                onPostedSuccessShown = { postedSuccessBannerShownForId = postedVideoId },
                onPostedSuccessDismissed = { showPostedSuccessBanner = false }
                )
            }
            AppDestination.FRIENDS -> FriendsScreen(onCreatorSelected = { selectedCreator = it }, onRequireSignIn = requestSignIn)
            AppDestination.CREATE -> Unit
            AppDestination.INBOX -> if (isAuthenticated) {
                InboxScreen(
                    onCreatorSelected = { selectedCreator = it },
                    onOpenLive = { streamId ->
                        pendingLiveId = streamId
                        liveOpen = true
                    },
                    onUnreadCountChanged = { inboxUnreadCount = it },
                    initialMessageProfile = pendingMessageProfile,
                    onInitialMessageHandled = { pendingMessageProfile = null }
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
                saveableStateHolder.SaveableStateProvider("profile-main") {
                    ProfileScreen(
                        onSignOut = requestSignOut,
                        onCreatorSelected = { selectedCreator = it },
                        onOpenSettings = { settingsOpen = true },
                        onVideoViewerVisibilityChanged = { profileVideoViewerOpen = it },
                        onOpenInbox = { navigateTo(AppDestination.INBOX) },
                        unreadCount = inboxUnreadCount,
                        onOpenHashtag = { tag -> selectedHashtag = tag },
                        onUseSound = { soundId ->
                            if (!isAuthenticated) requestSignIn()
                            else {
                                soundInitialId = soundId
                                soundLibraryOpen = true
                            }
                        }
                    )
                }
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
        uploadStage?.let { stage ->
            UploadStatusBanner(
                stage = stage,
                progress = uploadProgress,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp)
                    .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 86.dp),
                onRetry = {
                    val failedWorkId = failedUploadWorkId
                    if (stage == "failed" && failedWorkId != null) {
                        val retryId = PostUploadWorker.retry(systemUiView.context, failedWorkId)
                        if (retryId != null) {
                            uploadStage = PostUploadWorker.STAGE_PREPARING
                            uploadProgress = 0
                            failedUploadWorkId = null
                        }
                    }
                }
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

@Composable
private fun UploadStatusBanner(
    stage: String,
    progress: Int,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit
) {
    val failed = stage == "failed"
    val uploading = stage == PostUploadWorker.STAGE_UPLOADING
    val message = when {
        failed -> "Upload failed. Tap to retry"
        uploading -> "Uploading video... ${progress.coerceIn(0, 100)}%"
        else -> "Preparing video..."
    }
    Surface(
        modifier = modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(14.dp))
            .clickable(enabled = failed, onClick = onRetry),
        shape = RoundedCornerShape(14.dp),
        color = SephLoopColors.SephDarkSoft.copy(alpha = 0.92f),
        contentColor = SephLoopColors.SephWhite
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (failed) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, tint = SephLoopColors.SephPink)
                } else {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = SephLoopColors.SephPurple,
                        strokeWidth = 2.dp
                    )
                }
                Text(message, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
            }
            if (!failed) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { if (uploading) progress.coerceIn(0, 100) / 100f else 0.08f },
                    modifier = Modifier.fillMaxWidth(),
                    color = SephLoopColors.SephPurple,
                    trackColor = SephLoopColors.SephGrey.copy(alpha = 0.25f)
                )
            }
        }
    }
}
