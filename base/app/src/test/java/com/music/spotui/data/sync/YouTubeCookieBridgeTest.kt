/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class YouTubeCookieBridgeTest {

    @Test
    fun mergeCookieHeadersCombinesYtmAndYtWithoutDuplicatesOrBlankOverwrite() {
        val ytm = "YSC=abc123; PREF=f1=500; SAPISID=; __Secure-1PSID=token=with=eq"
        val yt = "SAPISID=real_sapisid; __Secure-3PAPISID=sec3p_val; VISITOR_INFO1_LIVE=vis1; YSC=other"

        val merged = YouTubeCookieBridge.mergeCookieHeaders(ytm, yt)!!
        val snapshot = YouTubeCookieBridge.snapshotFromHeader(merged)

        assertTrue(merged.contains("YSC=abc123"))
        assertFalse(merged.contains("YSC=other"))
        assertTrue(merged.contains("PREF=f1=500"))
        assertTrue(merged.contains("__Secure-1PSID=token=with=eq"))
        assertTrue(merged.contains("VISITOR_INFO1_LIVE=vis1"))
        assertTrue(snapshot.hasSapisid)
        assertTrue(snapshot.hasSecure3pApisid)
        assertEquals("real_sapisid", snapshot.sapisid)
    }

    @Test
    fun snapshotAcceptsEitherSapisidOrSecure3pApisid() {
        val sapisidOnly = YouTubeCookieBridge.snapshotFromHeader("SAPISID=only_primary; SID=s1")
        assertTrue(sapisidOnly.hasAuthCookie)
        assertTrue(sapisidOnly.hasSapisid)
        assertFalse(sapisidOnly.hasSecure3pApisid)
        assertEquals("only_primary", sapisidOnly.sapisid)

        val secureOnly = YouTubeCookieBridge.snapshotFromHeader("__Secure-3PAPISID=only_secure; SID=s1")
        assertTrue(secureOnly.hasAuthCookie)
        assertFalse(secureOnly.hasSapisid)
        assertTrue(secureOnly.hasSecure3pApisid)
        assertEquals("only_secure", secureOnly.sapisid)

        val anonymous = YouTubeCookieBridge.snapshotFromHeader("YSC=abc; VISITOR_INFO1_LIVE=xyz")
        assertFalse(anonymous.hasAuthCookie)
        assertTrue(anonymous.hasCookie)
        assertNull(anonymous.sapisid)
    }

    @Test
    fun authHeadersUseMatchingOriginAndSapisidHashForInnerTubeEndpoints() {
        val session = YouTubeCookieBridge.snapshotFromHeader("SAPISID=secret_value; SID=sid_value")
        val now = 1_767_000_000L

        val ytmHeaders = YouTubeCookieBridge.authHeadersForUrl(
            url = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
            session = session,
            nowSeconds = now,
        )
        assertEquals("https://music.youtube.com", ytmHeaders["Origin"])
        assertEquals("https://music.youtube.com", ytmHeaders["X-Origin"])
        assertEquals("https://music.youtube.com/", ytmHeaders["Referer"])
        assertEquals("0", ytmHeaders["X-Goog-AuthUser"])
        assertEquals(expectedHash(now, "secret_value", "https://music.youtube.com"), ytmHeaders["Authorization"])
        assertEquals("SAPISID=secret_value; SID=sid_value", ytmHeaders["Cookie"])

        val ytHeaders = YouTubeCookieBridge.authHeadersForUrl(
            url = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            session = session,
            nowSeconds = now,
        )
        assertEquals("https://www.youtube.com", ytHeaders["Origin"])
        assertEquals("https://www.youtube.com", ytHeaders["X-Origin"])
        assertEquals("https://www.youtube.com/", ytHeaders["Referer"])
        assertEquals(expectedHash(now, "secret_value", "https://www.youtube.com"), ytHeaders["Authorization"])

        val googleApisHeaders = YouTubeCookieBridge.authHeadersForUrl(
            url = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            session = session,
            nowSeconds = now,
        )
        assertEquals("https://www.youtube.com", googleApisHeaders["Origin"])
        assertEquals("https://www.youtube.com", googleApisHeaders["X-Origin"])
        assertEquals(expectedHash(now, "secret_value", "https://www.youtube.com"), googleApisHeaders["Authorization"])
    }

    @Test
    fun authHeadersNeverLeakToNonYouTubeHosts() {
        val session = YouTubeCookieBridge.snapshotFromHeader("SAPISID=super_secret; SID=sid_secret")
        assertTrue(YouTubeCookieBridge.authHeadersForUrl("https://api.spotify.com/v1/me", session).isEmpty())
        assertTrue(YouTubeCookieBridge.authHeadersForUrl("https://accounts.spotify.com/api/token", session).isEmpty())
        assertTrue(YouTubeCookieBridge.authHeadersForUrl("https://rr1---sn-abc.googlevideo.com/videoplayback", session).isEmpty())
        assertTrue(YouTubeCookieBridge.authHeadersForUrl("https://de1.api.radio-browser.info/json/stations", session).isEmpty())
        assertTrue(YouTubeCookieBridge.authHeadersForUrl("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false", session).isEmpty())
    }

    @Test
    fun detectsLoginRequiredPayloadsAndMessages() {
        val payload = """
            {
              "playabilityStatus": {
                "status": "LOGIN_REQUIRED",
                "reason": "Sign in to confirm that you're not a bot"
              }
            }
        """.trimIndent()
        assertTrue(YouTubeCookieBridge.isLoginRequiredPayload(payload))
        assertTrue(YouTubeCookieBridge.isLoginRequiredMessage("Sign in to confirm you're not a bot"))
        assertTrue(YouTubeCookieBridge.isLoginRequiredMessage("LOGIN_REQUIRED: auth expired"))
        assertFalse(YouTubeCookieBridge.isLoginRequiredPayload("""{"playabilityStatus":{"status":"OK"}}"""))
        assertFalse(YouTubeCookieBridge.isLoginRequiredMessage("Network timeout"))
    }

    @Test
    fun safeDiagnosticsOmitsRawCookieSecretsAndHashes() {
        val rawSecret = "SUPER_SECRET_SAPISID_TOKEN_12345"
        val session = YouTubeCookieBridge.snapshotFromHeader("SAPISID=$rawSecret; SID=OTHER_SECRET_999")
        val diag = YouTubeCookieBridge.safeDiagnostics(
            url = "https://www.youtube.com/youtubei/v1/player",
            session = session,
            multiProfile = true,
        )
        assertTrue(diag.contains("host=www.youtube.com"))
        assertTrue(diag.contains("origin=https://www.youtube.com"))
        assertTrue(diag.contains("hasSAPISID=true"))
        assertTrue(diag.contains("hasSecure3pSAPISID=false"))
        assertTrue(diag.contains("multiProfile=true"))
        assertFalse(diag.contains(rawSecret))
        assertFalse(diag.contains("OTHER_SECRET_999"))
        assertFalse(diag.contains("SAPISIDHASH"))
    }

    @Test
    fun sessionUrlsExcludeSpotifyDomains() {
        assertTrue(YouTubeCookieBridge.SESSION_URLS.none { it.contains("spotify", ignoreCase = true) })
        assertTrue(YouTubeCookieBridge.SESSION_URLS.contains(YouTubeCookieBridge.YTM_ORIGIN))
        assertTrue(YouTubeCookieBridge.SESSION_URLS.contains(YouTubeCookieBridge.YT_ORIGIN))
    }

    private fun expectedHash(nowSeconds: Long, sapisid: String, origin: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$nowSeconds $sapisid $origin".toByteArray(Charsets.UTF_8))
        return "SAPISIDHASH ${nowSeconds}_" + digest.joinToString("") { "%02x".format(it) }
    }
}
