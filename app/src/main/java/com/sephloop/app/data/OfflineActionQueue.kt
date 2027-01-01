package com.sephloop.app.data

import android.content.Context
import com.sephloop.app.SephLoopApplication
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID

@Serializable
data class PendingOfflineAction(
    val id: String = UUID.randomUUID().toString(),
    val type: String,
    val userId: String,
    val targetId: String,
    val desired: Boolean? = null,
    val body: String? = null,
    val parentId: String? = null,
    val createdAt: String = Instant.now().toString()
)

/**
 * Stores user actions locally until the connection is available.
 * Like/bookmark actions keep only the latest requested state for each item.
 */
object OfflineActionQueue {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val prefs by lazy {
        SephLoopApplication.context.getSharedPreferences("sephloop_pending_actions", Context.MODE_PRIVATE)
    }

    private fun read(): MutableList<PendingOfflineAction> =
        runCatching {
            prefs.getString("actions", null)?.let {
                json.decodeFromString(ListSerializer(PendingOfflineAction.serializer()), it).toMutableList()
            } ?: mutableListOf()
        }.getOrDefault(mutableListOf())

    private fun write(actions: List<PendingOfflineAction>) {
        prefs.edit().putString(
            "actions",
            json.encodeToString(ListSerializer(PendingOfflineAction.serializer()), actions)
        ).apply()
    }

    @Synchronized
    fun enqueue(action: PendingOfflineAction) {
        val actions = read()
        if (action.type == "like" || action.type == "bookmark" || action.type == "comment_like" || action.type == "follow") {
            actions.removeAll { it.type == action.type && it.userId == action.userId && it.targetId == action.targetId }
        }
        actions.add(action)
        write(actions.takeLast(500))
        NetworkStatus.retryPending()
    }

    suspend fun syncPending() = mutex.withLock {
        val actions = read()
        if (actions.isEmpty()) return@withLock
        val completed = mutableSetOf<String>()
        for (action in actions) {
            try {
                when (action.type) {
                    "like" -> syncRelation("video_likes", "video_id", action)
                    "bookmark" -> syncRelation("bookmarks", "video_id", action)
                "comment_like" -> syncRelation("comment_likes", "comment_id", action)
                "follow" -> syncFollow(action)
                    "comment_like" -> syncRelation("comment_likes", "comment_id", action)
                    "follow" -> syncFollow(action)
                    "comment" -> {
                        val existing = SupabaseClientProvider.client.from("comments").select {
                            filter { eq("id", action.id) }
                            limit(1)
                        }.decodeList<kotlinx.serialization.json.JsonObject>().isNotEmpty()
                        if (!existing) {
                            SupabaseClientProvider.client.from("comments").insert(
                                buildJsonObject {
                                    put("id", action.id)
                                    put("video_id", action.targetId)
                                    put("user_id", action.userId)
                                    put("body", action.body.orEmpty())
                                    if (action.parentId != null) put("parent_id", action.parentId)
                                    put("created_at", action.createdAt)
                                }
                            )
                        }
                        OfflineCache.saveComments(
                            action.targetId,
                            OfflineCache.readComments(action.targetId).map {
                                if (it.id == action.id) it.copy(pendingSync = false) else it
                            }
                        )
                    }
                }
                completed += action.id
            } catch (_: Exception) {
                // Keep the action. The next reconnect or app start can retry it.
            }
        }
        if (completed.isNotEmpty()) write(read().filterNot { it.id in completed })
    }

    suspend fun retry(actionId: String): Boolean = mutex.withLock {
        val action = read().firstOrNull { it.id == actionId } ?: return@withLock false
        try {
            when (action.type) {
                "like" -> syncRelation("video_likes", "video_id", action)
                "bookmark" -> syncRelation("bookmarks", "video_id", action)
                "comment" -> {
                    val existing = SupabaseClientProvider.client.from("comments").select {
                        filter { eq("id", action.id) }
                        limit(1)
                    }.decodeList<kotlinx.serialization.json.JsonObject>().isNotEmpty()
                    if (!existing) {
                        SupabaseClientProvider.client.from("comments").insert(
                            buildJsonObject {
                                put("id", action.id)
                                put("video_id", action.targetId)
                                put("user_id", action.userId)
                                put("body", action.body.orEmpty())
                                if (action.parentId != null) put("parent_id", action.parentId)
                                put("created_at", action.createdAt)
                            }
                        )
                    }
                    OfflineCache.saveComments(
                        action.targetId,
                        OfflineCache.readComments(action.targetId).map {
                            if (it.id == action.id) it.copy(pendingSync = false) else it
                        }
                    )
                }
                else -> return@withLock false
            }
            write(read().filterNot { it.id == actionId })
            true
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun syncFollow(action: PendingOfflineAction) {
        val repository = FollowRepository()
        val status = repository.getStatus(action.userId, action.targetId)
        if (action.desired == true) {
            if (status == FollowStatus.NONE) repository.followOrRequest(action.userId, action.targetId)
        } else {
            when (status) {
                FollowStatus.FOLLOWING -> repository.unfollow(action.userId, action.targetId)
                FollowStatus.REQUESTED -> repository.cancelRequest(action.userId, action.targetId)
                FollowStatus.NONE -> Unit
            }
        }
    }

    private suspend fun syncRelation(table: String, key: String, action: PendingOfflineAction) {
        val client = SupabaseClientProvider.client
        if (action.desired == true) {
            val exists = client.from(table).select {
                filter {
                    eq(key, action.targetId)
                    eq("user_id", action.userId)
                }
                limit(1)
            }.decodeList<kotlinx.serialization.json.JsonObject>().isNotEmpty()
            if (!exists) {
                client.from(table).insert(
                    buildJsonObject {
                        put(key, action.targetId)
                        put("user_id", action.userId)
                    }
                )
            }
        } else {
            client.from(table).delete {
                filter {
                    eq(key, action.targetId)
                    eq("user_id", action.userId)
                }
            }
        }
    }
}
