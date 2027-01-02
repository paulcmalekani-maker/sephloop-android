package com.sephloop.app.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

class PresenceRepository {
    private val client get() = SupabaseClientProvider.client

    suspend fun setOnline(online: Boolean) {
        val userId = client.auth.currentSessionOrNull()?.user?.id ?: return
        client.from("user_presence").upsert(JsonArray(listOf(buildJsonObject {
            put("user_id", userId)
            put("is_online", online)
            put("last_seen_at", Instant.now().toString())
        }))) {
            onConflict = "user_id"
        }
    }

    suspend fun onlineUserIds(userIds: Collection<String>): Set<String> {
        val ids = userIds.distinct().filter { it.isNotBlank() }
        if (ids.isEmpty()) return emptySet()
        val cutoff = Instant.now().minusSeconds(120).toString()
        return client.from("user_presence").select {
            filter {
                isIn("user_id", ids)
                eq("is_online", true)
                gte("last_seen_at", cutoff)
            }
        }.decodeList<kotlinx.serialization.json.JsonObject>()
            .mapNotNull { it["user_id"]?.toString()?.trim('"') }
            .toSet()
    }
}
