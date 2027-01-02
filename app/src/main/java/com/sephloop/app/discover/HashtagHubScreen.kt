package com.sephloop.app.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sephloop.app.data.Hashtag
import com.sephloop.app.data.HashtagRepository
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.data.Video
import com.sephloop.app.ui.SephLoopColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HASHTAG_PAGE_SIZE = 20

@Composable
fun HashtagHubScreen(initialTag: String? = null, onBack: () -> Unit) {
    var query by remember { mutableStateOf(initialTag.orEmpty()) }
    var selected by remember { mutableStateOf(initialTag?.removePrefix("#")) }
    var tags by remember { mutableStateOf<List<Hashtag>>(emptyList()) }
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var nextOffset by remember { mutableIntStateOf(HASHTAG_PAGE_SIZE) }
    var hasMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val online by NetworkStatus.online.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(query, online, selected) {
        if (!online) {
            loading = false
            error = "Connect to the internet to explore hashtags."
            return@LaunchedEffect
        }
        loading = true
        loadingMore = false
        error = null
        nextOffset = HASHTAG_PAGE_SIZE
        try {
            val repo = HashtagRepository()
            tags = withContext(Dispatchers.IO) { repo.search(query) }
            val firstPage = if (selected == null) emptyList() else withContext(Dispatchers.IO) {
                repo.videos(selected!!, limit = HASHTAG_PAGE_SIZE, offset = 0)
            }
            videos = firstPage
            hasMore = firstPage.size == HASHTAG_PAGE_SIZE
        } catch (e: Exception) {
            error = e.message ?: "Hashtags could not be loaded."
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().background(SephLoopColors.BackgroundBrush).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back", tint = SephLoopColors.SephWhite) }
            Text(if (selected == null) "Hashtags" else "#$selected", style = MaterialTheme.typography.titleLarge,
                color = SephLoopColors.SephWhite, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(value = query, onValueChange = { query = it; selected = null },
            modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search hashtags") },
            leadingIcon = { Icon(Icons.Outlined.Tag, null) })
        if (selected == null) {
            Text("OFFICIAL SEPHLOOP TAGS", color = SephLoopColors.SephPurple,
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            if (loading && tags.isEmpty()) CircularProgressIndicator()
            LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(tags.filter { it.isOfficial }, key = { it.id }) { tag -> HashtagRow(tag) { selected = tag.tag } }
                item { Text("COMMUNITY HASHTAGS", color = SephLoopColors.SephPink,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp)) }
                items(tags.filterNot { it.isOfficial }, key = { it.id }) { tag -> HashtagRow(tag) { selected = tag.tag } }
            }
        } else {
            Text("Public videos using this hashtag", color = SephLoopColors.SephGrey, modifier = Modifier.padding(vertical = 10.dp))
            if (loading && videos.isEmpty()) CircularProgressIndicator()
            else if (!loading && videos.isEmpty()) Text("No public videos have used this hashtag yet.", color = SephLoopColors.SephGrey)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(videos, key = { it.id }) { video ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SephLoopColors.SephDarkSoft).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (!video.thumbnailUrl.isNullOrBlank()) AsyncImage(video.thumbnailUrl, "Video thumbnail",
                            Modifier.size(width = 76.dp, height = 96.dp).clip(RoundedCornerShape(8.dp)))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(video.caption.orEmpty().ifBlank { "SephLoop video" }, color = SephLoopColors.SephWhite)
                            Text("${video.viewCount} views", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (hasMore) {
                    item {
                        TextButton(
                            enabled = !loadingMore,
                            onClick = {
                                if (!loadingMore && online) {
                                    loadingMore = true
                                    error = null
                                    scope.launch {
                                        try {
                                            val page = withContext(Dispatchers.IO) {
                                                HashtagRepository().videos(selected.orEmpty(), HASHTAG_PAGE_SIZE, nextOffset)
                                            }
                                            val existing = videos.mapTo(HashSet()) { it.id }
                                            val fresh = page.filter { it.id !in existing }
                                            videos = videos + fresh
                                            nextOffset += page.size
                                            hasMore = page.size == HASHTAG_PAGE_SIZE
                                            if (page.isEmpty()) hasMore = false
                                        } catch (e: Exception) {
                                            error = e.message ?: "More videos could not be loaded."
                                        } finally {
                                            loadingMore = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (loadingMore) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Text("Load more videos", color = SephLoopColors.SephPink)
                        }
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
    }
}

@Composable
private fun HashtagRow(tag: Hashtag, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SephLoopColors.SephDarkSoft)
        .clickable(onClick = onClick).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("#${tag.tag}", color = SephLoopColors.SephWhite, fontWeight = FontWeight.SemiBold)
            tag.description?.takeIf { it.isNotBlank() }?.let { Text(it, color = SephLoopColors.SephGrey, style = MaterialTheme.typography.bodySmall) }
        }
        Text("${tag.videoCount} videos", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
    }
}
