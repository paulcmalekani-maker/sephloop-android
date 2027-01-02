package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from

class ProfileRepository {
    suspend fun getProfile(userId: String): Profile? {
        return SupabaseClientProvider.client
            .from("profiles")
            .select {
                filter {
                    eq("id", userId)
                }
                limit(1)
            }
            .decodeList<Profile>()
            .firstOrNull()
    }

    suspend fun getProfiles(userIds: List<String>): List<Profile> {
        val ids = userIds.distinct()
        if (ids.isEmpty()) return emptyList()

        return SupabaseClientProvider.client
            .from("profiles")
            .select {
                filter {
                    isIn("id", ids)
                }
                limit(ids.size.toLong())
            }
            .decodeList<Profile>()
    }

    suspend fun searchCreators(query: String, maxResults: Int = 20): List<Profile> {
        val term = query.trim()
        if (term.isBlank()) return emptyList()
        return SupabaseClientProvider.client
            .from("profiles")
            .select {
                filter {
                    ilike("username", "%$term%")
                }
                limit(maxResults.coerceIn(1, 50).toLong())
            }
            .decodeList<Profile>()
    }

    suspend fun updateProfile(
        userId: String,
        displayName: String?,
        bio: String?,
        avatarUrl: String?,
        isPrivate: Boolean,
        username: String
    ) {
        val normalizedUsername = username.trim().removePrefix("@").lowercase()
        require(normalizedUsername.matches(Regex("^[a-z0-9_]{3,30}$"))) {
            "Username must be 3–30 characters and use only letters, numbers or underscores."
        }
        SupabaseClientProvider.client
            .from("profiles")
            .update({
                set("username", normalizedUsername)
                set("display_name", displayName)
                set("bio", bio)
                set("avatar_url", avatarUrl)
                set("is_private", isPrivate)
            }) {
                filter {
                    eq("id", userId)
                }
            }
    }

    suspend fun getSuggestedProfiles(excludingUserId: String, maxResults: Int = 30): List<Profile> {
        return SupabaseClientProvider.client
            .from("profiles")
            .select {
                filter { neq("id", excludingUserId) }
                limit(maxResults.coerceIn(1, 50).toLong())
            }
            .decodeList<Profile>()
    }

}
