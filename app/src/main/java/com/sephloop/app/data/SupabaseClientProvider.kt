package com.sephloop.app.data

import com.sephloop.app.BuildConfig
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage

/**
 * Single application-wide Supabase client.
 *
 * Only the public anon/publishable key is read from BuildConfig.
 * Service-role and Backblaze credentials must remain on trusted servers.
 */
object SupabaseClientProvider {
    val client by lazy {
        require(BuildConfig.SUPABASE_URL.isNotBlank()) {
            "SUPABASE_URL is missing. Add it to local.properties."
        }
        require(BuildConfig.SUPABASE_ANON_KEY.isNotBlank()) {
            "SUPABASE_ANON_KEY is missing. Add it to local.properties."
        }

        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_ANON_KEY
        ) {
            install(Auth) {
                scheme = "sephloop"
                host = "auth"
                flowType = FlowType.PKCE

                // Restore the saved user session when the app starts.
                autoLoadFromStorage = true

                // Refresh expiring access tokens without asking the user to log in again.
                alwaysAutoRefresh = true
            }
            install(Functions)
            install(Postgrest)
            install(Realtime)
            install(Storage)
        }
    }
}
