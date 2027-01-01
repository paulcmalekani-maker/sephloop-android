package com.sephloop.app.data
import io.github.jan.supabase.functions.functions

import io.github.jan.supabase.functions.Functions
import io.ktor.client.call.body
import kotlinx.serialization.json.JsonObject

/**
 * Authenticated client gateway for the public app Edge Functions.
 *
 * Do not add the private video-processing worker secret or call its endpoint
 * from this Android client.
 */
class EdgeFunctionGateway(
    private val functions: Functions = SupabaseClientProvider.client.functions
) {
    suspend fun invoke(
        functionName: String,
        payload: JsonObject
    ): JsonObject {
        require(functionName in APP_FUNCTIONS) {
            "This Edge Function is not exposed to the Android app."
        }

        val response = functions.invoke(
            function = functionName,
            body = payload
        )
        return response.body()
    }

    private companion object {
        val APP_FUNCTIONS = setOf(
            "video-upload",
            "video-upload-v2",
            "video-feed",
            "sound-library",
            "direct-messages",
            "live-streams",
            "live-social",
            "live-replays"
        )
    }
}
