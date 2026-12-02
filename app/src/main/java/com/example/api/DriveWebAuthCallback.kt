package com.example.api

import com.example.BuildConfig

/**
 * App-owned OAuth callback for the temporary Drive WebView login.
 *
 * The WebView flow used to redirect to a hardcoded Firebase Auth host, which tied this app to an
 * external project. The callback now uses this app's own reverse-DNS scheme, so the redirect
 * target belongs to the app itself.
 *
 * The exact [uri] must be registered as an authorized redirect URI for the OAuth client in the
 * Google Cloud Console; otherwise Google answers the authorization request with
 * `redirect_uri_mismatch` and the web login cannot complete.
 *
 * Verified against the authorization endpoint (02.12.2026): Google rejects custom schemes for
 * `WEB` client types outright ("Custom scheme URIs are not allowed for 'WEB' client type."), so a
 * client of type Desktop/installed app is required. The URI cannot be made to work by registering
 * it on a web client.
 */
object DriveWebAuthCallback {
    /** Reverse-DNS callback of this app, e.g. `com.aistudio.steuerassistent.vnhqkp:/oauth2redirect`. */
    val uri: String = BuildConfig.APPLICATION_ID + ":/oauth2redirect"

    /** True when [url] is the redirect the authorization server returns to the app. */
    fun isCallback(url: String): Boolean = url.startsWith(uri, ignoreCase = true)

    /**
     * Parses the implicit-flow token response from the callback fragment.
     * Returns null when [url] is not the app callback or carries no access token.
     */
    fun tokenResponse(url: String): TokenResponse? {
        if (!isCallback(url)) return null
        val fragment = url.substringAfter('#', "")
        if (fragment.isEmpty()) return null
        val params = fragment.split('&').mapNotNull { entry ->
            val separator = entry.indexOf('=')
            if (separator <= 0) null else entry.substring(0, separator) to entry.substring(separator + 1)
        }.toMap()
        val accessToken = params["access_token"]?.takeIf { it.isNotEmpty() } ?: return null
        return TokenResponse(accessToken, params["expires_in"]?.toLongOrNull())
    }

    data class TokenResponse(val accessToken: String, val expiresInSeconds: Long?)
}
