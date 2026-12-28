package com.nuvio.tv.data.repository

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.di.NetworkModule
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.remote.api.TraktApi
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

/** Sends real Retrofit requests through the app's Trakt client; only the network answer is canned. */
class TraktOAuthRequestTest {
    private class Sent(val request: Request, val body: Map<*, *>)

    private val sent = mutableListOf<Sent>()
    private var tokenPollStatus = 200
    private val currentProfileId = MutableStateFlow(1)
    private val stores = mutableMapOf<Int, TestPreferencesStore>()

    private val moshi = NetworkModule.provideMoshi()
    private val client = NetworkModule.provideTraktOkHttpClient(OkHttpClient()).newBuilder()
        .addInterceptor { chain ->
            val request = chain.request()
            val json = request.body?.let { body -> Buffer().also(body::writeTo).readUtf8() } ?: "{}"
            sent += Sent(request, moshi.adapter(Map::class.java).serializeNulls().fromJson(json)!!)
            val path = request.url.encodedPath
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (path == DEVICE_TOKEN) tokenPollStatus else 200)
                .message("canned")
                .body(answer(path).toResponseBody())
                .build()
        }
        .build()
    private val api = NetworkModule.provideTraktRetrofit(client, moshi).create(TraktApi::class.java)

    private val factory = mockk<ProfileDataStoreFactory> {
        every { get(any(), any()) } answers { stores.getOrPut(firstArg()) { TestPreferencesStore() } }
    }
    private val profileManager = mockk<ProfileManager> { every { activeProfileId } returns currentProfileId }

    private fun authStore() = TraktAuthDataStore(factory, profileManager)

    /** A new service and store object over the same saved preferences, as after a process restart. */
    private fun service(secret: String? = null): TraktAuthService = spyk(
        TraktAuthService(mockk(relaxed = true), api, authStore(), mockk(relaxed = true))
    ) {
        every { hasRequiredCredentials() } returns true
        // Keep the real blank-to-null path when this build already has the wanted configuration.
        if (secret != BuildConfig.TRAKT_CLIENT_SECRET.ifBlank { null }) every { clientSecret } returns secret
    }

    @Test
    fun `without a secret no OAuth request mentions client_secret`() = runTest {
        signInRefreshAndRevoke(service())

        assertEquals(OAUTH_PATHS, oauthRequests().map { it.request.url.encodedPath })
        oauthRequests().forEach {
            assertFalse(it.request.url.encodedPath, "client_secret" in it.body.keys)
            assertFalse(it.request.url.encodedPath, null in it.body.values)
        }
    }

    @Test
    fun `with a secret requests are unchanged and PKCE stays off`() = runTest {
        signInRefreshAndRevoke(service(secret = "test-secret"))

        assertEquals(OAUTH_PATHS, oauthRequests().map { it.request.url.encodedPath })
        assertEquals(
            listOf(null, "test-secret", "test-secret", "test-secret"),
            oauthRequests().map { it.body["client_secret"] }
        )
        assertEquals(setOf("client_id"), oauthRequests().first().body.keys)
        assertEquals(setOf("code", "client_id", "client_secret"), oauthRequests()[1].body.keys)
    }

    @Test
    fun `OAuth goes to the auth host and other calls stay on the API host`() = runTest {
        signInRefreshAndRevoke(service())

        oauthRequests().forEach { assertEquals("https://auth.trakt.tv", it.request.origin()) }
        val settings = sent.single { it.request.url.encodedPath == "/users/settings" }
        assertEquals(BuildConfig.TRAKT_API_URL.ifBlank { "https://api.trakt.tv/" }, settings.request.origin() + "/")
        sent.forEach {
            assertEquals(BuildConfig.TRAKT_CLIENT_ID, it.request.header("trakt-api-key"))
            assertEquals("2", it.request.header("trakt-api-version"))
            assertTrue(it.request.header("User-Agent").orEmpty().startsWith("Nuvio"))
        }
        assertTrue(oauthRequests().all { it.request.header("Authorization") == null })
    }

    @Test
    fun `polling sends the verifier that hashes to the earlier challenge`() = runTest {
        val service = service()
        service.startDeviceAuth().getOrThrow()
        service.pollDeviceToken()

        assertEquals("S256", sent.first { it.isDeviceCode() }.body["code_challenge_method"])
        assertPollMatchesDeviceCodeRequest(poll = 0, deviceCodeRequest = 0)
        assertTrue(polls().single().body["code_verifier"].toString().matches(Regex("[A-Za-z0-9_-]{43,128}")))
    }

    @Test
    fun `sign-in survives a process restart between the code and the poll`() = runTest {
        service().startDeviceAuth().getOrThrow()

        val restarted = service()
        assertEquals("device-1", restarted.startDeviceAuth().getOrThrow().deviceCode)
        restarted.pollDeviceToken()

        assertEquals(1, sent.count { it.isDeviceCode() })
        assertPollMatchesDeviceCodeRequest(poll = 0, deviceCodeRequest = 0)
    }

    @Test
    fun `a new sign-in attempt does not poll with the old verifier`() = runTest {
        tokenPollStatus = 400
        val service = service()
        service.startDeviceAuth().getOrThrow()
        assertEquals(TraktTokenPollResult.Pending, service.pollDeviceToken())
        authStore().clearDeviceFlow()
        assertEquals(null, authStore().getCurrentState().codeVerifier)

        service.startDeviceAuth().getOrThrow()
        service.pollDeviceToken()

        assertPollMatchesDeviceCodeRequest(poll = 0, deviceCodeRequest = 0)
        assertPollMatchesDeviceCodeRequest(poll = 1, deviceCodeRequest = 1)
        assertNotEquals(polls()[0].body["code_verifier"], polls()[1].body["code_verifier"])
    }

    @Test
    fun `each profile polls with its own verifier`() = runTest {
        val service = service()
        service.startDeviceAuth().getOrThrow()
        currentProfileId.value = 2
        service.startDeviceAuth().getOrThrow()
        currentProfileId.value = 1
        service.pollDeviceToken()

        assertPollMatchesDeviceCodeRequest(poll = 0, deviceCodeRequest = 0)
    }

    private suspend fun signInRefreshAndRevoke(service: TraktAuthService) {
        service.startDeviceAuth().getOrThrow()
        assertEquals(TraktTokenPollResult.Approved("tester"), service.pollDeviceToken())
        assertTrue(service.refreshTokenIfNeeded(force = true))
        service.revokeAndLogout()
    }

    private fun assertPollMatchesDeviceCodeRequest(poll: Int, deviceCodeRequest: Int) {
        val pollBody = polls()[poll].body
        val verifier = pollBody["code_verifier"].toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        assertEquals("device-${deviceCodeRequest + 1}", pollBody["code"])
        assertEquals(
            Base64.getUrlEncoder().withoutPadding().encodeToString(digest),
            sent.filter { it.isDeviceCode() }[deviceCodeRequest].body["code_challenge"]
        )
    }

    private fun answer(path: String): String = when (path) {
        DEVICE_CODE -> """{"device_code":"device-${sent.count { it.isDeviceCode() }}","user_code":"ABCD1234",
            "verification_url":"https://trakt.tv/activate","expires_in":600,"interval":5}"""
        DEVICE_TOKEN, "/oauth/token" -> """{"access_token":"access","token_type":"bearer","expires_in":604800,
            "refresh_token":"refresh","scope":"public","created_at":${System.currentTimeMillis() / 1000}}"""
        "/users/settings" -> """{"user":{"username":"tester"}}"""
        else -> "{}"
    }

    private fun oauthRequests() = sent.filter { it.request.url.encodedPath.startsWith("/oauth/") }
    private fun polls() = sent.filter { it.request.url.encodedPath == DEVICE_TOKEN }
    private fun Sent.isDeviceCode() = request.url.encodedPath == DEVICE_CODE
    private fun Request.origin() = "${url.scheme}://${url.host}"

    private companion object {
        const val DEVICE_CODE = "/oauth/device/code"
        const val DEVICE_TOKEN = "/oauth/device/token"
        val OAUTH_PATHS = listOf(DEVICE_CODE, DEVICE_TOKEN, "/oauth/token", "/oauth/revoke")
    }
}
