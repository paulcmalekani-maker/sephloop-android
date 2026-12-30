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

    suspend fun updateProfile(
        userId: String,
        displayName: String?,
        bio: String?
    ) {
        SupabaseClientProvider.client
            .from("profiles")
            .update({
                set("display_name", displayName)
                set("bio", bio)
            }) {
                filter {
                    eq("id", userId)
                }
            }
    }
}
