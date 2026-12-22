package com.example.data

import android.content.SharedPreferences

/** Only a missing web credential permits native sign-in. Never infer a new lifetime on restart. */
internal fun SharedPreferences.validDriveWebToken(): String? {
    val token = getString("access_token", null)?.takeIf { it.isNotBlank() } ?: return null
    if (System.currentTimeMillis() >= getLong("access_token_expires_at", 0L)) {
        throw DriveAuthorizationRequired()
    }
    return token
}
