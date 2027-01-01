package com.sephloop.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.sephloop.app.SephLoopApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * Small persistent cache for content already shown to the user.
 * It deliberately stores only public/profile/feed data, never auth tokens.
 */
object OfflineCache {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs by lazy {
        SephLoopApplication.context.getSharedPreferences("sephloop_offline_cache", Context.MODE_PRIVATE)
    }

    fun saveFeed(mode: FeedMode, videos: List<Video>) {
        runCatching {
            val recentVideos = videos.filter { it.visibility == "public" }.take(20)
            prefs.edit().putString(
                "feed_${mode.key}",
                json.encodeToString(ListSerializer(Video.serializer()), recentVideos)
            ).apply()
        }
    }

    fun readFeed(mode: FeedMode): List<Video> =
        runCatching {
            val value = prefs.getString("feed_${mode.key}", null) ?: return emptyList()
            json.decodeFromString(ListSerializer(Video.serializer()), value)
                .filter { it.visibility == "public" }
        }.getOrDefault(emptyList())

    fun saveProfile(profile: Profile) {
        runCatching { prefs.edit().putString("profile_${profile.id}", json.encodeToString(Profile.serializer(), profile)).apply() }
    }

    fun readProfile(userId: String): Profile? =
        runCatching {
            prefs.getString("profile_${userId}", null)?.let {
                json.decodeFromString(Profile.serializer(), it)
            }
        }.getOrNull()

    fun saveProfileVideos(userId: String, videos: List<Video>) {
        runCatching {
            prefs.edit().putString(
                "profile_videos_${userId}",
                json.encodeToString(
                    ListSerializer(Video.serializer()),
                    videos.filter { it.visibility == "public" }.take(30)
                )
            ).apply()
        }
    }

    fun readProfileVideos(userId: String): List<Video> =
        runCatching {
            val value = prefs.getString("profile_videos_${userId}", null) ?: return emptyList()
            json.decodeFromString(ListSerializer(Video.serializer()), value)
                .filter { it.visibility == "public" }
        }.getOrDefault(emptyList())

    fun saveInteraction(type: String, userId: String, targetId: String, value: Boolean) {
        prefs.edit().putBoolean("interaction_${type}_${userId}_${targetId}", value).apply()
    }

    fun readInteraction(type: String, userId: String, targetId: String): Boolean? {
        val key = "interaction_${type}_${userId}_${targetId}"
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    fun saveComments(videoId: String, comments: List<VideoComment>) {
        runCatching {
            prefs.edit().putString(
                "comments_$videoId",
                json.encodeToString(ListSerializer(VideoComment.serializer()), comments.take(200))
            ).apply()
        }
    }

    fun readComments(videoId: String): List<VideoComment> =
        runCatching {
            prefs.getString("comments_$videoId", null)?.let {
                json.decodeFromString(ListSerializer(VideoComment.serializer()), it)
            }.orEmpty()
        }.getOrDefault(emptyList())

    fun saveNotifications(userId: String, notifications: List<SocialNotification>) {
        runCatching {
            prefs.edit().putString(
                "notifications_$userId",
                json.encodeToString(ListSerializer(SocialNotification.serializer()), notifications.take(100))
            ).apply()
        }
    }

    fun readNotifications(userId: String): List<SocialNotification> =
        runCatching {
            prefs.getString("notifications_$userId", null)?.let {
                json.decodeFromString(ListSerializer(SocialNotification.serializer()), it)
            }.orEmpty()
        }.getOrDefault(emptyList())

    fun saveSearchResults(query: String, profiles: List<Profile>) {
        runCatching {
            prefs.edit().putString(
                "search_results_${query.trim().lowercase()}",
                json.encodeToString(ListSerializer(Profile.serializer()), profiles.take(30))
            ).apply()
        }
    }

    fun readSearchResults(query: String): List<Profile> =
        runCatching {
            prefs.getString("search_results_${query.trim().lowercase()}", null)?.let {
                json.decodeFromString(ListSerializer(Profile.serializer()), it)
            }.orEmpty()
        }.getOrDefault(emptyList())

    fun saveRecentSearches(searches: List<String>) {
        prefs.edit().putString("recent_searches", json.encodeToString(searches.take(12))).apply()
    }

    fun readRecentSearches(): List<String> =
        runCatching {
            prefs.getString("recent_searches", null)?.let {
                json.decodeFromString<List<String>>(it)
            }.orEmpty()
        }.getOrDefault(emptyList())
}

/** Network state is observed by Android and updates automatically on reconnect. */
object NetworkStatus {
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableOnline = MutableStateFlow(true)
    val online: StateFlow<Boolean> = mutableOnline.asStateFlow()

    fun retryPending() {
        if (mutableOnline.value) syncScope.launch { OfflineActionQueue.syncPending() }
    }

    fun start(context: Context) {
        val manager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun update() {
            val network = manager.activeNetwork
            val capabilities = network?.let(manager::getNetworkCapabilities)
            val onlineNow = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            mutableOnline.value = onlineNow
            if (onlineNow) {
                syncScope.launch { OfflineActionQueue.syncPending() }
            }
        }
        update()
        runCatching {
            manager.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = update()
                    override fun onLost(network: Network) = update()
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update()
                }
            )
        }
    }
}
