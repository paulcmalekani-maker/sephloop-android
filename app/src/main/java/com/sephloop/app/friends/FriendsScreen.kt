package com.sephloop.app.friends

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.sephloop.app.data.FollowRepository
import com.sephloop.app.data.FollowStatus
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.SupabaseClientProvider
import com.sephloop.app.ui.SephLoopColors
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FriendsScreen(onCreatorSelected: (Profile) -> Unit, onRequireSignIn: () -> Unit) {
    val scope = rememberCoroutineScope()
    val online by NetworkStatus.online.collectAsState()
    val profiles = remember { mutableStateListOf<Profile>() }
    val dismissed = remember { mutableStateListOf<String>() }
    val statuses = remember { mutableStateMapOf<String, FollowStatus>() }
    val followBack = remember { mutableStateMapOf<String, Boolean>() }
    var userId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val followColor = if (SephLoopColors.isZambezi) Color(0xFFDE2010) else SephLoopColors.SephPurple
    val followingColor = if (SephLoopColors.isZambezi) Color(0xFF198A00) else SephLoopColors.SephPurple

    LaunchedEffect(online) {
        loading = true
        error = null
        try {
            val id = withContext(Dispatchers.IO) { SupabaseClientProvider.client.auth.currentSessionOrNull()?.user?.id }
            userId = id
            if (id == null) { profiles.clear(); return@LaunchedEffect }
            if (!online) { error = "Connect to the internet to find people."; return@LaunchedEffect }
            val list = withContext(Dispatchers.IO) { ProfileRepository().getSuggestedProfiles(id) }
            profiles.clear(); profiles.addAll(list)
            val repo = FollowRepository()
            list.forEach { person ->
                val state = withContext(Dispatchers.IO) { repo.getStatus(id, person.id) }
                statuses[person.id] = state
                followBack[person.id] = state == FollowStatus.NONE &&
                    withContext(Dispatchers.IO) { repo.isFollowing(person.id, id) }
            }
        } catch (e: Exception) {
            error = e.message ?: "Friends could not be loaded."
        } finally { loading = false }
    }

    Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush)) {
        Text("Find friends", Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            color = SephLoopColors.SephWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("View\nyour friends'\nposts", Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            color = SephLoopColors.SephWhite, fontSize = 34.sp, lineHeight = 39.sp, fontWeight = FontWeight.Bold)
        Text("Your friends haven't posted anything yet.", Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
            color = SephLoopColors.SephGrey, fontSize = 14.sp)
        Spacer(Modifier.height(28.dp))
        Text("Suggested accounts", Modifier.padding(horizontal = 16.dp),
            color = SephLoopColors.SephWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        when {
            userId == null && !loading -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Sign in to find and follow friends.", color = SephLoopColors.SephGrey)
                Spacer(Modifier.height(12.dp)); Button(onClick = onRequireSignIn) { Text("Log in") }
            }
            loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = SephLoopColors.SephPurple)
            }
            error != null -> Text(error!!, Modifier.padding(16.dp), color = SephLoopColors.SephGrey)
            profiles.none { it.id !in dismissed } -> Text("No suggested accounts right now.",
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = SephLoopColors.SephGrey)
            else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(profiles.filter { it.id !in dismissed }, key = { it.id }) { person ->
                    val state = statuses[person.id] ?: FollowStatus.NONE
                    val isFollowing = state == FollowStatus.FOLLOWING
                    val label = when {
                        isFollowing -> "Following"
                        state == FollowStatus.REQUESTED -> "Requested"
                        followBack[person.id] == true -> "Follow back"
                        else -> "Follow"
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = person.avatarUrl, contentDescription = "Profile picture",
                            modifier = Modifier.size(48.dp).clip(CircleShape).clickable { onCreatorSelected(person) })
                        Column(Modifier.weight(1f).padding(start = 10.dp).clickable { onCreatorSelected(person) },
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(person.displayName?.takeIf { it.isNotBlank() } ?: person.username,
                                color = SephLoopColors.SephWhite, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("@${person.username}", color = SephLoopColors.SephGrey, fontSize = 12.sp, maxLines = 1)
                        }
                        Button(onClick = {
                            val me = userId ?: return@Button
                            scope.launch {
                                val previous = statuses[person.id] ?: FollowStatus.NONE
                                try {
                                    val next = withContext(Dispatchers.IO) {
                                        when (previous) {
                                            FollowStatus.FOLLOWING -> { FollowRepository().unfollow(me, person.id); FollowStatus.NONE }
                                            FollowStatus.REQUESTED -> { FollowRepository().cancelRequest(me, person.id); FollowStatus.NONE }
                                            FollowStatus.NONE -> FollowRepository().followOrRequest(me, person.id)
                                        }
                                    }
                                    statuses[person.id] = next
                                    followBack[person.id] = next == FollowStatus.NONE &&
                                        withContext(Dispatchers.IO) { FollowRepository().isFollowing(person.id, me) }
                                } catch (e: Exception) { error = e.message ?: "Could not update follow status." }
                            }
                        }, modifier = Modifier.height(36.dp), shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isFollowing) followingColor else followColor, contentColor = Color.White)
                        ) { Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss suggestion", tint = SephLoopColors.SephGrey,
                            modifier = Modifier.padding(start = 8.dp).size(22.dp).clickable { dismissed.add(person.id) })
                    }
                }
            }
        }
    }
}
