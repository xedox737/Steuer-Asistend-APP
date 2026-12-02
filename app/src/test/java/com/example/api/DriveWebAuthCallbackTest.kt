package com.example.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveWebAuthCallbackTest {
    @Test
    fun callbackIsTheFixedLoopbackRedirect() {
        assertEquals("http://localhost:53682/oauth2redirect", DriveWebAuthCallback.uri)
        assertTrue(DriveWebAuthCallback.isCallback(DriveWebAuthCallback.uri + "#access_token=synthetic"))
    }

    @Test
    fun rejectsForeignRedirects() {
        assertFalse(DriveWebAuthCallback.isCallback("https://gen-lang-client-0729558537.firebaseapp.com/__/auth/handler#access_token=synthetic"))
        assertFalse(DriveWebAuthCallback.isCallback("http://localhost:9999/oauth2redirect#access_token=synthetic"))
        assertFalse(DriveWebAuthCallback.isCallback("https://localhost:53682/oauth2redirect#access_token=synthetic"))
        assertNull(DriveWebAuthCallback.tokenResponse("https://example.invalid/#access_token=synthetic"))
    }

    @Test
    fun parsesImplicitFlowTokenResponse() {
        val response = DriveWebAuthCallback.tokenResponse(
            DriveWebAuthCallback.uri + "#access_token=synthetic-token&expires_in=3599&token_type=Bearer"
        )

        assertEquals("synthetic-token", response?.accessToken)
        assertEquals(3599L, response?.expiresInSeconds ?: -1L)
    }

    @Test
    fun returnsNullWithoutAccessToken() {
        assertNull(DriveWebAuthCallback.tokenResponse(DriveWebAuthCallback.uri))
        assertNull(DriveWebAuthCallback.tokenResponse(DriveWebAuthCallback.uri + "#error=access_denied"))
    }
}
