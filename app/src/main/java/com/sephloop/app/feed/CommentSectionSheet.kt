package com.sephloop.app.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.sephloop.app.data.Profile
import com.sephloop.app.data.ProfileRepository
import com.sephloop.app.data.Video
import com.sephloop.app.data.VideoComment
import com.sephloop.app.data.VideoInteractionRepository
import com.sephloop.app.data.OfflineActionQueue
import com.sephloop.app.data.OfflineCache
import com.sephloop.app.data.NetworkStatus
import com.sephloop.app.ui.SephLoopColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CommentReportReason(val value: String, val label: String)

private val commentReportReasons = listOf(
    CommentReportReason("spam", "Spam"),
    CommentReportReason("harassment", "Harassment or bullying"),
    CommentReportReason("hate", "Hate speech"),
    CommentReportReason("violence", "Violence or threats"),
    CommentReportReason("sexual_content", "Sexual content"),
    CommentReportReason("misinformation", "False information"),
    CommentReportReason("other", "Something else")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentSectionSheet(
    video: Video,
    commentCount: Long,
    currentUserId: String?,
    currentProfile: Profile?,
    onDismiss: () -> Unit,
    onRequireSignIn: () -> Unit,
    onCountChanged: (Int) -> Unit
) {
    val repository = remember { VideoInteractionRepository() }
    val scope = rememberCoroutineScope()
    val networkOnline by NetworkStatus.online.collectAsState()
    var comments by remember(video.id) { mutableStateOf<List<VideoComment>>(emptyList()) }
    var authors by remember(video.id) { mutableStateOf<Map<String, Profile>>(emptyMap()) }
    var likedCommentIds by remember(video.id) { mutableStateOf<Set<String>>(emptySet()) }
    var sortBy by remember(video.id) { mutableStateOf("top") }
    var commentsLoading by remember(video.id) { mutableStateOf(true) }
    var reloadKey by remember(video.id) { mutableStateOf(0) }
    var loadError by remember(video.id) { mutableStateOf<String?>(null) }
    var actionBusy by remember(video.id) { mutableStateOf(false) }
    var commentText by remember(video.id) { mutableStateOf("") }
    var replyToComment by remember(video.id) { mutableStateOf<VideoComment?>(null) }
    var editingComment by remember(video.id) { mutableStateOf<VideoComment?>(null) }
    var commentError by remember(video.id) { mutableStateOf<String?>(null) }
    var commentNotice by remember(video.id) { mutableStateOf<String?>(null) }
    var commentToDelete by remember(video.id) { mutableStateOf<VideoComment?>(null) }
    var commentToReport by remember(video.id) { mutableStateOf<VideoComment?>(null) }
    var reportReason by remember(video.id) { mutableStateOf("spam") }

    LaunchedEffect(video.id, currentUserId, sortBy, reloadKey, networkOnline) {
        commentsLoading = true
        loadError = null
        try {
            val result = withContext(Dispatchers.IO) {
                val loaded = repository.getComments(video.id, sortBy = sortBy)
                val liked = currentUserId?.let {
                    repository.getLikedCommentIds(loaded.map { comment -> comment.id }, it)
                } ?: emptySet()
                Pair(loaded, liked)
            }
            comments = result.first
            likedCommentIds = result.second
        } catch (exception: Exception) {
            loadError = "Comments are unavailable right now. Try again."
        } finally {
            commentsLoading = false
        }
    }

    LaunchedEffect(comments) {
        val missingIds = comments.map { it.userId }.distinct().filterNot { authors.containsKey(it) }
        if (missingIds.isNotEmpty()) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    ProfileRepository().getProfiles(missingIds).associateBy { it.id }
                }.getOrDefault(emptyMap())
            }
            authors = authors + loaded
        }
    }

    val rootComments = comments
        .filter { it.parentId == null }
        .sortedWith(
            compareByDescending<VideoComment> { it.isPinned }
                .thenByDescending { if (sortBy == "top") it.likeCount else 0L }
                .thenByDescending { it.createdAt }
        )
    val repliesByParent = comments
        .filter { it.parentId != null }
        .groupBy { it.parentId }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SephLoopColors.DarkSurface,
        contentColor = SephLoopColors.SephWhite,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = SephLoopColors.Border,
                width = 36.dp,
                height = 4.dp
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .fillMaxHeight(0.9f)
                .heightIn(min = 430.dp, max = 720.dp)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(Modifier.width(44.dp))
                Text(
                    "Comments ($commentCount)",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SephLoopColors.SephWhite,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close comments", tint = SephLoopColors.SephWhite)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { sortBy = "top" }, enabled = sortBy != "top") {
                    Text("Top", color = if (sortBy == "top") SephLoopColors.PrimarySoft else SephLoopColors.LightMuted)
                }
                TextButton(onClick = { sortBy = "newest" }, enabled = sortBy != "newest") {
                    Text("Newest", color = if (sortBy == "newest") SephLoopColors.PrimarySoft else SephLoopColors.LightMuted)
                }
            }

            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                if (commentsLoading && comments.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = SephLoopColors.Primary)
                    }
                }

                if (!commentsLoading && comments.isEmpty() && loadError == null) {
                    Text(
                        "Be the first to comment.",
                        color = SephLoopColors.SephGrey,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }

                if (!commentsLoading && loadError != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(loadError ?: "Unable to load comments.", color = SephLoopColors.SephGrey)
                        TextButton(onClick = { reloadKey++ }) {
                            Text("Try again", color = SephLoopColors.PrimarySoft)
                        }
                    }
                }

                rootComments.forEach { comment ->
                    CommentRow(
                        comment = comment,
                        author = authors[comment.userId],
                        liked = likedCommentIds.contains(comment.id),
                        isOwnComment = currentUserId == comment.userId,
                        canRemove = currentUserId == comment.userId || currentUserId == video.userId,
                        canPin = currentUserId == video.userId && !comment.isDeleted,
                        onReply = {
                            if (currentUserId == null) onRequireSignIn()
                            else {
                                editingComment = null
                                replyToComment = comment
                                commentText = ""
                                commentError = null
                                commentNotice = null
                            }
                        },
                        onRetry = {
                            scope.launch { if (OfflineActionQueue.retry(comment.id)) reloadKey++ }
                        },
                        onLike = {
                            val userId = currentUserId
                            if (userId == null) onRequireSignIn()
                            else if (!actionBusy && !comment.isDeleted) {
                                actionBusy = true
                                commentError = null
                                scope.launch {
                                    try {
                                        val nowLiked = withContext(Dispatchers.IO) {
                                            repository.toggleCommentLike(comment.id, userId)
                                        }
                                        likedCommentIds = if (nowLiked) likedCommentIds + comment.id
                                            else likedCommentIds - comment.id
                                        comments = comments.map {
                                            if (it.id == comment.id) it.copy(
                                                likeCount = (it.likeCount + if (nowLiked) 1 else -1).coerceAtLeast(0)
                                            ) else it
                                        }
                                    } catch (exception: Exception) {
                                        commentError = exception.message ?: "Unable to update comment like."
                                    } finally {
                                        actionBusy = false
                                    }
                                }
                            }
                        },
                        onEdit = {
                            editingComment = comment
                            replyToComment = null
                            commentText = comment.body
                            commentError = null
                            commentNotice = null
                        },
                        onDelete = { commentToDelete = comment },
                        onPin = {
                            if (!actionBusy) {
                                actionBusy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            repository.setCommentPinned(comment.id, !comment.isPinned)
                                        }
                                        comments = comments.map {
                                            it.copy(isPinned = it.id == comment.id && !comment.isPinned)
                                        }
                                        commentNotice = if (comment.isPinned) "Comment unpinned." else "Comment pinned."
                                    } catch (exception: Exception) {
                                        commentError = exception.message ?: "Unable to update pinned comment."
                                    } finally {
                                        actionBusy = false
                                    }
                                }
                            }
                        },
                        onReport = {
                            if (currentUserId == null) onRequireSignIn()
                            else {
                                reportReason = "spam"
                                commentToReport = comment
                            }
                        }
                    )

                    collectCommentReplies(comment.id, repliesByParent, sortBy).forEach { reply ->
                            CommentRow(
                                comment = reply,
                                author = authors[reply.userId],
                                liked = likedCommentIds.contains(reply.id),
                                isOwnComment = currentUserId == reply.userId,
                                canRemove = currentUserId == reply.userId || currentUserId == video.userId,
                                canPin = currentUserId == video.userId && !reply.isDeleted,
                                isReply = true,
                                onReply = {
                                    if (currentUserId == null) onRequireSignIn()
                                    else {
                                        editingComment = null
                                        replyToComment = reply
                                        commentText = ""
                                        commentError = null
                                        commentNotice = null
                                    }
                                },
                                onRetry = {
                                    scope.launch { if (OfflineActionQueue.retry(reply.id)) reloadKey++ }
                                },
                                onLike = {
                                    val userId = currentUserId
                                    if (userId == null) onRequireSignIn()
                                    else if (!actionBusy && !reply.isDeleted) {
                                        actionBusy = true
                                        commentError = null
                                        scope.launch {
                                            try {
                                                val nowLiked = withContext(Dispatchers.IO) {
                                                    repository.toggleCommentLike(reply.id, userId)
                                                }
                                                likedCommentIds = if (nowLiked) likedCommentIds + reply.id
                                                    else likedCommentIds - reply.id
                                                comments = comments.map {
                                                    if (it.id == reply.id) it.copy(
                                                        likeCount = (it.likeCount + if (nowLiked) 1 else -1).coerceAtLeast(0)
                                                    ) else it
                                                }
                                            } catch (exception: Exception) {
                                                commentError = exception.message ?: "Unable to update comment like."
                                            } finally {
                                                actionBusy = false
                                            }
                                        }
                                    }
                                },
                                onEdit = {
                                    editingComment = reply
                                    replyToComment = null
                                    commentText = reply.body
                                    commentError = null
                                    commentNotice = null
                                },
                                onDelete = { commentToDelete = reply },
                                onPin = {
                                    if (!actionBusy) {
                                        actionBusy = true
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    repository.setCommentPinned(reply.id, !reply.isPinned)
                                                }
                                                comments = comments.map {
                                                    it.copy(isPinned = it.id == reply.id && !reply.isPinned)
                                                }
                                                commentNotice = if (reply.isPinned) "Comment unpinned." else "Comment pinned."
                                            } catch (exception: Exception) {
                                                commentError = exception.message ?: "Unable to update pinned comment."
                                            } finally {
                                                actionBusy = false
                                            }
                                        }
                                    }
                                },
                                onReport = {
                                    if (currentUserId == null) onRequireSignIn()
                                    else {
                                        reportReason = "spam"
                                        commentToReport = reply
                                    }
                                }
                            )
                        }
                }

                commentError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                commentNotice?.let {
                    Text(it, color = SephLoopColors.PrimarySoft, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (replyToComment != null || editingComment != null) {
                val target = editingComment ?: replyToComment
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (editingComment != null) "Editing your comment"
                        else "Replying to @" + (target?.let { authors[it.userId]?.username } ?: "creator"),
                        color = SephLoopColors.PrimarySoft,
                        style = MaterialTheme.typography.labelSmall
                    )
                    TextButton(onClick = {
                        replyToComment = null
                        editingComment = null
                        commentText = ""
                    }) {
                        Text("Cancel", color = SephLoopColors.SephGrey)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(28.dp)).background(SephLoopColors.ElevatedSurface)
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(SephLoopColors.ElevatedSurface),
                    contentAlignment = Alignment.Center
                ) {
                    if (!currentProfile?.avatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = currentProfile?.avatarUrl,
                            contentDescription = "Your profile photo",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text(
                            (currentProfile?.username?.firstOrNull() ?: 'U').uppercase(),
                            color = SephLoopColors.SephWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedTextField(
                    value = commentText,
                    onValueChange = {
                        commentText = it
                        commentError = null
                        commentNotice = null
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = SephLoopColors.SephWhite,
                        unfocusedTextColor = SephLoopColors.SephWhite,
                        cursorColor = SephLoopColors.PrimarySoft,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedPlaceholderColor = SephLoopColors.LightMuted,
                        unfocusedPlaceholderColor = SephLoopColors.LightMuted
                    ),
                    placeholder = {
                        Text(
                            when {
                                currentUserId == null -> "Sign in to comment"
                                editingComment != null -> "Edit your comment…"
                                replyToComment != null -> "Write a reply…"
                                else -> "Add a comment…"
                            },
                            color = SephLoopColors.LightMuted
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            enabled = !commentsLoading && !actionBusy && currentUserId != null && commentText.isNotBlank(),
                            onClick = {
                                val userId = currentUserId ?: return@IconButton
                                val cleanText = commentText.trim()
                                val editTarget = editingComment
                                val replyTarget = replyToComment
                                actionBusy = true
                                commentError = null
                                commentNotice = null
                                scope.launch {
                                    try {
                                        val savedPending = withContext(Dispatchers.IO) {
                                            if (editTarget != null) {
                                                repository.editComment(editTarget.id, userId, cleanText)
                                                false
                                            } else {
                                                val parentId = replyTarget?.id
                                                repository.addComment(video.id, userId, cleanText, parentId)
                                                OfflineCache.readComments(video.id).any {
                                                    it.body == cleanText && it.pendingSync
                                                }
                                            }
                                        }
                                        if (editTarget != null) {
                                            comments = comments.map {
                                                if (it.id == editTarget.id) it.copy(body = cleanText) else it
                                            }
                                        } else {
                                            onCountChanged(1)
                                        }
                                        commentText = ""
                                        replyToComment = null
                                        editingComment = null
                                        commentNotice = when {
                                            editTarget != null -> "Comment updated."
                                            savedPending -> "Comment saved. It will send when you are back online."
                                            else -> "Comment posted."
                                        }
                                        reloadKey++
                                    } catch (exception: Exception) {
                                        commentError = exception.message?.takeIf { it.isNotBlank() }
                                            ?: "Unable to post your comment. Please try again."
                                    } finally {
                                        actionBusy = false
                                    }
                                }
                            }
                        ) {
                            if (actionBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = SephLoopColors.Primary
                                )
                            } else {
                                Text(
                                    if (editingComment != null) "Save" else "Post",
                                    color = if (commentText.isNotBlank() && currentUserId != null) SephLoopColors.PrimarySoft else SephLoopColors.LightMuted,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    },
                    enabled = currentUserId != null,
                    minLines = 1,
                    maxLines = 3
                )
            }
        }
    }

    commentToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { commentToDelete = null },
            containerColor = SephLoopColors.DarkSurface,
            title = {
                Text(
                    if (target.userId == currentUserId) "Delete comment?" else "Remove comment?",
                    color = SephLoopColors.SephWhite
                )
            },
            text = {
                Text(
                    if (target.userId == currentUserId) "Your comment will be removed from the conversation."
                    else "This comment will be removed from your video.",
                    color = SephLoopColors.SephGrey
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !actionBusy,
                    onClick = {
                        val userId = currentUserId ?: return@TextButton
                        actionBusy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.deleteComment(target.id, video.id) }
                                comments = comments.map {
                                    if (it.id == target.id) it.copy(isDeleted = true, isPinned = false) else it
                                }
                                likedCommentIds = likedCommentIds - target.id
                                onCountChanged(-1)
                                commentNotice = "Comment deleted."
                                commentToDelete = null
                            } catch (exception: Exception) {
                                commentError = exception.message ?: "Unable to delete this comment."
                            } finally {
                                actionBusy = false
                            }
                        }
                    }
                ) {
                    Text(
                        if (target.userId == currentUserId) "Delete" else "Remove",
                        color = SephLoopColors.Secondary
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { commentToDelete = null }) {
                    Text("Cancel", color = SephLoopColors.SephGrey)
                }
            }
        )
    }

    commentToReport?.let { target ->
        AlertDialog(
            onDismissRequest = { commentToReport = null },
            containerColor = SephLoopColors.DarkSurface,
            title = { Text("Report comment", color = SephLoopColors.SephWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Why are you reporting this comment?", color = SephLoopColors.SephGrey)
                    commentReportReasons.forEach { reason ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { reportReason = reason.value },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = reportReason == reason.value,
                                onClick = { reportReason = reason.value }
                            )
                            Text(reason.label, color = SephLoopColors.SephWhite)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !actionBusy,
                    onClick = {
                        val userId = currentUserId ?: return@TextButton
                        actionBusy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    repository.reportComment(target.id, userId, reportReason)
                                }
                                commentNotice = "Report submitted. Thank you for helping keep SephLoop safe."
                                commentToReport = null
                            } catch (exception: Exception) {
                                commentError = if (exception.message.orEmpty().contains("duplicate", true) ||
                                    exception.message.orEmpty().contains("unique", true)
                                ) "You have already reported this comment."
                                else exception.message ?: "Unable to submit this report."
                                commentToReport = null
                            } finally {
                                actionBusy = false
                            }
                        }
                    }
                ) { Text("Submit report", color = SephLoopColors.PrimarySoft) }
            },
            dismissButton = {
                TextButton(onClick = { commentToReport = null }) {
                    Text("Cancel", color = SephLoopColors.SephGrey)
                }
            }
        )
    }
}

@Composable
private fun CommentRow(
    comment: VideoComment,
    author: Profile?,
    liked: Boolean,
    isOwnComment: Boolean,
    canRemove: Boolean,
    canPin: Boolean,
    isReply: Boolean = false,
    onReply: () -> Unit,
    onRetry: () -> Unit,
    onLike: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    onReport: () -> Unit
) {
    var menuExpanded by remember(comment.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = if (isReply) 38.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier.size(if (isReply) 30.dp else 38.dp)
                .clip(CircleShape).background(SephLoopColors.ElevatedSurface),
            contentAlignment = Alignment.Center
        ) {
            if (!author?.avatarUrl.isNullOrBlank()) {
                AsyncImage(model = author?.avatarUrl, contentDescription = "Comment author",
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text((author?.username?.firstOrNull() ?: comment.userId.firstOrNull() ?: '?').uppercase(),
                    color = SephLoopColors.SephWhite, fontWeight = FontWeight.Bold)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(author?.username?.let { "@$it" } ?: author?.displayName?.takeIf { it.isNotBlank() } ?: comment.userId.take(8),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    color = SephLoopColors.SephGrey, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(7.dp))
                Text(comment.createdAt.toCommentAge(), style = MaterialTheme.typography.labelSmall, color = SephLoopColors.LightMuted)
                if (comment.pendingSync) {
                    Spacer(Modifier.width(7.dp))
                    Text("Pending", style = MaterialTheme.typography.labelSmall, color = SephLoopColors.PrimarySoft)
                    TextButton(onClick = onRetry, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text("Retry", style = MaterialTheme.typography.labelSmall, color = SephLoopColors.PrimarySoft)
                    }
                }
                if (comment.isPinned && !comment.isDeleted) {
                    Spacer(Modifier.width(7.dp))
                    Text("Pinned", color = SephLoopColors.PrimarySoft, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
            Text(if (comment.isDeleted) "This comment was deleted" else comment.body,
                style = if (isReply) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = if (comment.isDeleted) SephLoopColors.LightMuted else SephLoopColors.SephWhite)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!comment.isDeleted) {
                    TextButton(onClick = onReply, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                        Text("Reply", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                    }
                    if (isOwnComment) {
                        TextButton(onClick = onEdit, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                            Text("Edit", color = SephLoopColors.SephGrey, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Comment options",
                                tint = SephLoopColors.SephGrey, modifier = Modifier.size(17.dp))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            if (canPin) DropdownMenuItem(text = { Text(if (comment.isPinned) "Unpin comment" else "Pin comment") },
                                onClick = { menuExpanded = false; onPin() })
                            if (canRemove) DropdownMenuItem(text = { Text(if (isOwnComment) "Delete comment" else "Remove comment") },
                                onClick = { menuExpanded = false; onDelete() })
                            if (!isOwnComment) DropdownMenuItem(text = { Text("Report comment") },
                                onClick = { menuExpanded = false; onReport() })
                        }
                    }
                }
            }
        }
        if (!comment.isDeleted) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                IconButton(onClick = onLike, modifier = Modifier.size(30.dp)) {
                    Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (liked) "Unlike comment" else "Like comment",
                        tint = if (liked) SephLoopColors.Secondary else SephLoopColors.SephGrey,
                        modifier = Modifier.size(19.dp))
                }
                if (comment.likeCount > 0) Text(comment.likeCount.toString(), color = SephLoopColors.SephGrey,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
private fun collectCommentReplies(
    parentId: String,
    repliesByParent: Map<String?, List<VideoComment>>,
    sortBy: String
): List<VideoComment> {
    val result = mutableListOf<VideoComment>()
    val visited = mutableSetOf<String>()

    fun visit(currentParentId: String) {
        val children = repliesByParent[currentParentId].orEmpty().sortedWith(
            compareByDescending<VideoComment> { if (sortBy == "top") it.likeCount else 0L }
                .thenByDescending { it.createdAt }
        )
        children.forEach { child ->
            if (visited.add(child.id)) {
                result += child
                visit(child.id)
            }
        }
    }

    visit(parentId)
    return result
}

private fun String.toCommentAge(): String {
    return runCatching {
        val created = java.time.Instant.parse(this)
        val seconds = java.time.Duration.between(created, java.time.Instant.now()).seconds.coerceAtLeast(0)
        when {
            seconds < 60 -> "now"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86400 -> "${seconds / 3600}h"
            seconds < 604800 -> "${seconds / 86400}d"
            else -> java.time.format.DateTimeFormatter.ofPattern("MMM d")
                .withZone(java.time.ZoneId.systemDefault()).format(created)
        }
    }.getOrDefault("")
}
