package com.sephloop.app.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DiscoverScreen(onCreatorSelected: (Profile) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val term = query.trim()
        if (term.isBlank()) {
            results = emptyList()
            loading = false
            error = null
        } else {
            kotlinx.coroutines.delay(350)
            loading = true
            error = null
            try {
                results = withContext(Dispatchers.IO) {
                    ProfileRepository().searchCreators(term)
                }
            } catch (exception: Exception) {
                error = exception.message ?: "Creator search is unavailable."
            } finally {
                loading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Discover creators", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search usernames") },
            singleLine = true
        )
        when {
            loading -> CircularProgressIndicator()
            error != null -> Text(error ?: "Search failed.", color = MaterialTheme.colorScheme.error)
            query.isBlank() -> Text(
                "Search for creators by username.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            results.isEmpty() -> Text(
                "No creators found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(results, key = { it.id }) { profile ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    "@${profile.username}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                profile.bio?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(onClick = { onCreatorSelected(profile) }) {
                                Text("View")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreatorProfileScreen(profile: Profile, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back to Discover") }
        Text(
            profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}",
            style = MaterialTheme.typography.headlineMedium
        )
        Text("@${profile.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        profile.bio?.takeIf { it.isNotBlank() }?.let { Text(it) }
        Text(
            "Creator profile",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            "Public video list and follow actions will be connected with the social interaction API.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
