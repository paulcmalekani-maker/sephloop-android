package com.sephloop.app.data

import kotlinx.serialization.Serializable

@Serializable
data class Profile(
    val id: String,
    val username: String,
    val displayName: String? = null,
    val bio: String? = null,
    val avatarUrl: String? = null,
    val countryCode: String = "ZM",
    val preferredLanguage: String = "en",
    val isPrivate: Boolean = false
)
