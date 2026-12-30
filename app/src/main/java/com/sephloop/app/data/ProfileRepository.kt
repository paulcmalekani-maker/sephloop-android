package com.sephloop.app.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.filter.FilterOperator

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
}
