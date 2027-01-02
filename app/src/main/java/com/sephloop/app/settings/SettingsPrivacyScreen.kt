package com.sephloop.app.settings
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.auth

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.launch

private val Bg get() = SephLoopColors.Black
private val Panel get() = SephLoopColors.DarkSurface
private val Ink get() = SephLoopColors.SephWhite
private val Muted get() = SephLoopColors.SephGrey
private val Accent get() = SephLoopColors.Primary

private enum class SettingsPage(val title: String) {
    HOME("Settings and privacy"), ACCOUNT("Account"), PRIVACY("Privacy"),
    NOTIFICATIONS("Notifications"), CONTENT("Content preferences"), PLAYBACK("Playback"),
    DISPLAY("Display"), WELLBEING("Digital Wellbeing"), SECURITY("Security and permissions"),
    DATA("Cache and cellular data"), SUPPORT("Support")
}

@Composable
fun SettingsPrivacyScreen(
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    selectedTheme: String = SephLoopColors.DARK,
    onThemeChange: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sephloop_settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(SettingsPage.HOME) }
    var showThemeChoices by remember { mutableStateOf(false) }
    var privateAccount by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var savingPrivacy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }

    fun readBool(key: String, default: Boolean = false) = prefs.getBoolean(key, default)
    fun writeBool(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    LaunchedEffect(Unit) {
        privateAccount = runCatching {
            val id = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
            if (id != null) ProfileRepository().getProfile(id)?.isPrivate ?: false else false
        }.getOrDefault(false)
        loaded = true
    }

    Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush).statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().background(Bg).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (page == SettingsPage.HOME) onBack() else page = SettingsPage.HOME }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Ink)
            }
            Column(Modifier.weight(1f)) {
                Text(page.title, color = Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (page == SettingsPage.HOME) Text("Manage your account and experience", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        }
        HorizontalDivider(color = SephLoopColors.SephGrey.copy(alpha = 0.3f))
        when (page) {
            SettingsPage.HOME -> Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsSection("ACCOUNT") {
                    SettingsRow(Icons.Outlined.PersonOutline, "Account", "Account information and account controls") { page = SettingsPage.ACCOUNT }
                    SettingsRow(Icons.Outlined.Lock, "Privacy", "Control who can see and interact with you") { page = SettingsPage.PRIVACY }
                    SettingsRow(Icons.Outlined.Security, "Security and permissions", "Login, devices and app access") { page = SettingsPage.SECURITY }
                }
                SettingsSection("CONTENT & DISPLAY") {
                    SettingsRow(Icons.Outlined.NotificationsNone, "Notifications", "Choose what SephLoop can notify you about") { page = SettingsPage.NOTIFICATIONS }
                    SettingsRow(Icons.Outlined.Tune, "Content preferences", "Shape the videos and topics you see") { page = SettingsPage.CONTENT }
                    SettingsRow(Icons.Outlined.PlayCircleOutline, "Playback", "Autoplay and video quality preferences") { page = SettingsPage.PLAYBACK }
                    SettingsRow(Icons.Outlined.DarkMode, "Display", "Theme and motion preferences") { page = SettingsPage.DISPLAY }
                }
                SettingsSection("WELLBEING & DATA") {
                    SettingsRow(Icons.Outlined.Timer, "Digital Wellbeing", "Manage your time in SephLoop") { page = SettingsPage.WELLBEING }
                    SettingsRow(Icons.Outlined.DataUsage, "Cache and cellular data", "Data Saver and locally cached files") { page = SettingsPage.DATA }
                }
                SettingsSection("SUPPORT") {
                    SettingsRow(Icons.Outlined.HelpOutline, "Support", "Help, feedback and app information") { page = SettingsPage.SUPPORT }
                }
                Text("SEPHLOOP • Settings and privacy", color = Muted, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            SettingsPage.ACCOUNT -> SettingsDetail {
                SettingsInfo("Your account", "Manage the account currently signed in to SephLoop.")
                SettingsValueRow("Account ID", SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id?.take(8)?.plus("…") ?: "Not available")
                SettingsRow(Icons.Outlined.LockReset, "Password and sign-in", "Use the sign-in recovery flow if you need to reset your password") {
                    feedback = "Sign out and use Forgot password on the sign-in screen to reset your password."
                }
                SettingsActionRow("Log out", "Sign out of this SephLoop account", destructive = true) { confirmLogout = true }
            }
            SettingsPage.PRIVACY -> SettingsDetail {
                SettingsInfo("Your audience", "These controls affect your profile and social interactions.")
                if (loaded) SettingsSwitch("Private account", "Only approved followers can access private-account content.", privateAccount, enabled = !savingPrivacy) { value ->
                    scope.launch {
                        savingPrivacy = true; error = null
                        runCatching {
                            val id = SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id
                                ?: throw IllegalStateException("Your session has expired.")
                            SupabaseClientProvider.client.from("profiles").update({ set("is_private", value) }) {
                                filter { eq("id", id) }
                            }
                            privateAccount = value
                        }.onFailure { error = it.message ?: "Could not update privacy." }
                        savingPrivacy = false
                    }
                }
                SettingsSwitch("Allow video downloads", "Remember your download preference. Enforcement depends on video access rules.", readBool("downloads", true)) { writeBool("downloads", it); feedback = "Preference saved on this device." }
                SettingsSwitch("Allow profile suggestions", "Allow your profile to be suggested to other people.", readBool("suggestions", true)) { writeBool("suggestions", it); feedback = "Preference saved on this device." }
                SettingsInfo("Interaction controls", "Comment, message, mention and block-list controls will appear here as their server-side controls are available. Local switches are not presented as server-enforced privacy.")
            }
            SettingsPage.NOTIFICATIONS -> SettingsDetail {
                SettingsInfo("Choose your notifications", "These preferences are saved on this device. Push delivery requires notification services to be enabled.")
                listOf("Likes", "Comments and replies", "New followers", "Direct messages", "Mentions", "Product updates").forEach { label ->
                    val key = "notify_" + label.lowercase().replace(" ", "_").replace("&", "and")
                    SettingsSwitch(label, null, readBool(key, true)) { writeBool(key, it); feedback = "Notification preference saved." }
                }
            }
            SettingsPage.CONTENT -> SettingsDetail {
                SettingsInfo("Content preferences", "Control how content is presented in your feed.")
                SettingsSwitch("Reduced sensitive content", "Hide content marked as sensitive when supported by the feed.", readBool("sensitive", false)) { writeBool("sensitive", it); feedback = "Preference saved. Feed filtering will apply when content labels are supported." }
                SettingsSwitch("Autoplay videos", "Play feed videos automatically.", readBool("autoplay", true)) { writeBool("autoplay", it); feedback = "Preference saved." }
                SettingsSwitch("Show captions by default", "Prefer captions when videos provide them.", readBool("captions", true)) { writeBool("captions", it); feedback = "Preference saved." }
            }
            SettingsPage.PLAYBACK -> SettingsDetail {
                SettingsInfo("Video playback", "Your playback preferences are stored locally.")
                SettingsSwitch("Autoplay on Wi-Fi", "Allow videos to start automatically on Wi-Fi.", readBool("autoplay_wifi", true)) { writeBool("autoplay_wifi", it) }
                SettingsSwitch("Autoplay on mobile data", "Allow automatic playback while using mobile data.", readBool("autoplay_mobile", true)) { writeBool("autoplay_mobile", it) }
                SettingsSwitch("Data Saver", "Prefer lower data use for video playback where supported.", readBool("data_saver", false)) { writeBool("data_saver", it) }
            }
            SettingsPage.DISPLAY -> SettingsDetail {
                SettingsInfo("Display preferences", "Choose how SephLoop looks. Your choice is saved on this phone and applies immediately.")
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { showThemeChoices = !showThemeChoices },
                    shape = RoundedCornerShape(14.dp),
                    color = Panel
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("App theme", color = Ink, fontWeight = FontWeight.SemiBold)
                            Text(selectedTheme, color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Outlined.ChevronRight, contentDescription = "Choose theme", tint = Muted)
                    }
                }
                if (showThemeChoices) listOf(
                    Triple(SephLoopColors.DARK, "Black surfaces with purple and pink accents", listOf(Color(0xFF000000), Color(0xFF16161C), Color(0xFF8B2EFF), Color(0xFFFF2E88))),
                    Triple(SephLoopColors.WHITE, "Clean white surfaces with purple and pink accents", listOf(Color(0xFFFFFFFF), Color(0xFFF5F5F7), Color(0xFF8B2EFF), Color(0xFFFF2E88))),
                    Triple(SephLoopColors.PEARL, "Soft pearl colours with a holographic tint", listOf(Color(0xFFFFE3F1), Color(0xFFE7E0FF), Color(0xFFDFF2FF), Color(0xFFE2FFF4))),
                    Triple(SephLoopColors.ZAMBEZI, "Zambian green, red, black and orange accents", listOf(Color(0xFF198A00), Color(0xFFDE2010), Color(0xFF111111), Color(0xFFEF7D00)))
                ).forEach { (name, description, swatches) ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            onThemeChange(name)
                            showThemeChoices = false
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = Panel,
                        border = androidx.compose.foundation.BorderStroke(
                            if (selectedTheme == name) 2.dp else 1.dp,
                            if (selectedTheme == name) Accent else SephLoopColors.Divider
                        )
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(name, color = Ink, fontWeight = FontWeight.SemiBold)
                                Text(description, color = Muted, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    swatches.forEach { swatch ->
                                        Box(Modifier.size(18.dp).background(swatch, CircleShape))
                                    }
                                }
                            }
                            if (selectedTheme == name) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = "Selected theme", tint = Accent)
                            }
                        }
                    }
                }
                SettingsSwitch("Reduce animations", "Reduce optional interface motion.", readBool("reduce_motion", false)) { writeBool("reduce_motion", it) }
            }
            SettingsPage.WELLBEING -> SettingsDetail {
                SettingsInfo("Take control of your time", "Set a daily reminder threshold. SephLoop will show a reminder when you open this section after the limit; background usage tracking is not yet enabled.")
                var limit by remember { mutableIntStateOf(prefs.getInt("daily_limit_minutes", 60)) }
                Text("Daily reminder: $limit minutes", color = Ink)
                Slider(value = limit.toFloat(), onValueChange = { limit = it.toInt() }, valueRange = 15f..240f, steps = 14)
                Button(onClick = { prefs.edit().putInt("daily_limit_minutes", limit).apply(); feedback = "Daily reminder preference saved." }) { Text("Save reminder") }
                SettingsSwitch("Break reminder", "Remind me to take breaks when I open the app.", readBool("break_reminder", false)) { writeBool("break_reminder", it) }
            }
            SettingsPage.SECURITY -> SettingsDetail {
                SettingsInfo("Security and permissions", "Review your sign-in session and Android app permissions.")
                SettingsValueRow("Session", if (SupabaseClientProvider.client.auth.currentSessionOrNull() != null) "Signed in" else "Not signed in")
                SettingsRow(Icons.Outlined.Phonelink, "Android app permissions", "Manage camera, microphone and media access in Android settings") {
                    runCatching {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = android.net.Uri.parse("package:" + context.packageName)
                        }
                        context.startActivity(intent)
                    }.onFailure { error = it.message }
                }
                SettingsInfo("Additional security controls", "Two-step verification and trusted-device management are not enabled in this app yet.")
            }
            SettingsPage.DATA -> SettingsDetail {
                SettingsInfo("Storage and data", "Clear locally cached app files. This does not delete your account, uploaded videos or cloud content.")
                SettingsActionRow("Clear app cache", "Remove temporary files stored by Android", false) { confirmClear = true }
                SettingsSwitch("Data Saver", "Prefer reduced video data usage where supported.", readBool("data_saver", false)) { writeBool("data_saver", it); feedback = "Preference saved." }
            }
            SettingsPage.SUPPORT -> SettingsDetail {
                SettingsInfo("We're here to help", "Use these options to get support and understand the app.")
                SettingsValueRow("App", "SephLoop")
                SettingsValueRow("Version", "0.1.0")
                SettingsRow(Icons.Outlined.Email, "Send feedback", "Open your email app to contact the developer") {
                    runCatching {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SENDTO).apply {
                            data = android.net.Uri.parse("mailto:")
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "SephLoop feedback")
                        }
                        context.startActivity(intent)
                    }.onFailure { error = it.message }
                }
                SettingsInfo("Help and community guidelines", "Help centre, reporting tools and community-guideline pages will be connected when their published destinations are configured.")
            }
        }
        error?.let { Text(it, color = SephLoopColors.SephPink, modifier = Modifier.padding(12.dp)) }
        feedback?.let { Text(it, color = Accent, modifier = Modifier.padding(12.dp)) }
    }

    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Clear app cache?") },
        text = { Text("This removes temporary files. Your account and uploaded content are not affected.") },
        confirmButton = { TextButton(onClick = {
            runCatching { context.cacheDir.deleteRecursively() }.onSuccess { feedback = "App cache cleared." }
                .onFailure { error = it.message }
            confirmClear = false
        }) { Text("Clear cache") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    if (confirmLogout) AlertDialog(onDismissRequest = { confirmLogout = false },
        title = { Text("Log out of SephLoop?") }, text = { Text("You can sign in again at any time.") },
        confirmButton = { TextButton(onClick = { confirmLogout = false; onSignOut() }) { Text("Log out") } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancel") } })
}

@Composable
private fun ColumnScope.SettingsDetail(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}
@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp, bottom = 5.dp))
        Surface(color = Panel, shape = RoundedCornerShape(14.dp)) {
            Column(content = content)
        }
    }
}
@Composable
private fun SettingsRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(SephLoopColors.SephDarkSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = Ink, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = Muted)
    }
}
@Composable
private fun SettingsSwitch(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Ink, fontWeight = FontWeight.Medium)
            subtitle?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
@Composable
private fun SettingsInfo(title: String, body: String) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, color = Ink, fontWeight = FontWeight.SemiBold)
        Text(body, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
@Composable
private fun SettingsValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted); Text(value, color = Ink)
    }
}
@Composable
private fun SettingsActionRow(title: String, subtitle: String, destructive: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(title, color = if (destructive) SephLoopColors.SephPink else Ink, fontWeight = FontWeight.Medium)
        Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
