package app.diala.data

import app.diala.data.local.TokenStore
import app.diala.data.net.HeadersInterceptor
import app.diala.data.net.SessionEvent
import app.diala.data.net.SessionEvents
import app.diala.data.net.TokenAuthenticator
import app.diala.data.net.parseError
import app.diala.data.net.routeFor
import app.diala.data.repo.Outbox
import app.diala.ui.components.Fmt
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FakeTokens : TokenStore {
    override val deviceId = "dev-test"
    override var accessToken: String? = "old"
    override var refreshToken: String? = "r1"
    override fun saveTokens(access: String, refresh: String) { accessToken = access; refreshToken = refresh }
    override fun clearTokens() { accessToken = null; refreshToken = null }
}

class NetTest {
    private lateinit var server: MockWebServer
    private val refreshes = AtomicInteger()

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.endsWith("/auth/refresh") -> {
                    refreshes.incrementAndGet(); Thread.sleep(150)
                    if (request.body.readUtf8().contains("r1")) MockResponse().setBody("""{"access_token":"new","refresh_token":"r2"}""")
                    else MockResponse().setResponseCode(401).setBody("""{"error":{"code":"refresh_token_reused","message":"x"}}""")
                }
                request.getHeader("Authorization") == "Bearer new" -> MockResponse().setBody("{}")
                else -> MockResponse().setResponseCode(401).setBody("""{"error":{"code":"token_expired","message":"expired"}}""")
            }
        }
        server.start()
    }

    @After fun down() = server.shutdown()

    private fun client(store: TokenStore, events: SessionEvents) = OkHttpClient.Builder()
        .addInterceptor(HeadersInterceptor(store, 7))
        .authenticator(TokenAuthenticator(store, events, server.url("/").toString().trimEnd('/'), OkHttpClient()))
        .build()

    @Test fun `concurrent 401s refresh only once and all retry with the new token`() {
        val store = FakeTokens()
        val c = client(store, SessionEvents())
        val pool = Executors.newFixedThreadPool(6)
        val ok = AtomicInteger()
        val done = CountDownLatch(6)
        repeat(6) {
            pool.execute {
                c.newCall(Request.Builder().url(server.url("/api/v1/app/my-day")).build()).execute().use { if (it.isSuccessful) ok.incrementAndGet() }
                done.countDown()
            }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(6, ok.get())
        assertEquals(1, refreshes.get())
        assertEquals("r2", store.refreshToken)
    }

    @Test fun `failed refresh clears tokens and logs out`() {
        val store = FakeTokens().apply { refreshToken = "stolen" }
        val events = SessionEvents()
        val c = client(store, events)
        val r = c.newCall(Request.Builder().url(server.url("/api/v1/app/my-day")).build()).execute()
        assertEquals(401, r.code); r.close()
        assertNull(store.refreshToken)
        assertEquals(SessionEvent.LoggedOut, events.last)
    }

    @Test fun `every request carries device and version headers`() {
        val store = FakeTokens().apply { accessToken = "new" }
        client(store, SessionEvents()).newCall(Request.Builder().url(server.url("/api/v1/app/config")).build()).execute().close()
        val req = server.takeRequest()
        assertEquals("dev-test", req.getHeader("X-Device-Id"))
        assertEquals("7", req.getHeader("X-App-Version"))
        assertEquals("Bearer new", req.getHeader("Authorization"))
    }

    @Test fun `login never sends an old access token`() {
        val store = FakeTokens().apply { accessToken = "new" }
        client(store, SessionEvents()).newCall(Request.Builder().url(server.url("/api/v1/auth/login"))
            .post(okhttp3.RequestBody.create(null, "{}")).build()).execute().close()
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    // ---------------------------------------------------------------- error routing
    @Test fun `error codes route to the right screen`() {
        assertEquals(SessionEvent.PasswordChangeRequired, routeFor(403, "password_change_required"))
        assertEquals(SessionEvent.ConsentRequired, routeFor(403, "consent_required"))
        assertEquals(SessionEvent.SetupRequired, routeFor(403, "setup_required"))
        assertEquals(SessionEvent.SetupRequired, routeFor(409, "work_sim_not_configured"))
        assertEquals(SessionEvent.DeviceNotApproved, routeFor(403, "device_change_pending"))
        assertEquals(SessionEvent.DeviceNotApproved, routeFor(403, "device_mismatch"))
        assertEquals(SessionEvent.DeviceRevoked, routeFor(403, "device_revoked"))
        assertEquals(SessionEvent.UpdateRequired, routeFor(426, "app_update_required"))
        assertEquals(SessionEvent.LoggedOut, routeFor(401, "refresh_token_reused"))
        assertNull(routeFor(402, "plan_required"))
        assertNull(routeFor(422, "validation_error"))
    }

    @Test fun `error envelope is parsed`() {
        val e = parseError(423, """{"error":{"code":"account_locked","message":"Locked for 15 min","details":{"locked_until":"x"}}}""", "30")
        assertEquals("account_locked", e.code); assertEquals("Locked for 15 min", e.message); assertEquals(30, e.retryAfterSeconds)
        assertEquals("http_502", parseError(502, "<html>").code)
    }

    // ---------------------------------------------------------------- queue retry rules
    @Test fun `outbox retries only what the API says to retry`() {
        assertTrue(Outbox.retryable(503, null)); assertTrue(Outbox.retryable(429, null)); assertTrue(Outbox.retryable(401, null))
        assertTrue(Outbox.retryable(409, """{"error":{"code":"idempotency_in_progress"}}"""))
        assertTrue(Outbox.retryable(403, """{"error":{"code":"consent_required"}}"""))
        assertFalse(Outbox.retryable(409, """{"error":{"code":"recording_unmatched"}}"""))
        assertFalse(Outbox.retryable(422, null)); assertFalse(Outbox.retryable(400, null))
        assertFalse(Outbox.retryable(403, """{"error":{"code":"tenant_suspended"}}"""))
    }

    // ---------------------------------------------------------------- Indian formats
    @Test fun `money in lakh and crore`() {
        assertEquals("₹75 L", Fmt.money(7_500_000.0))
        assertEquals("₹1.25 Cr", Fmt.money(12_500_000.0))
        assertEquals("₹45,000", Fmt.money(45_000.0))
        assertEquals("₹60 L–75 L", Fmt.budget(6_000_000.0, 7_500_000.0))
        assertEquals("—", Fmt.money(null))
    }

    @Test fun `talk time`() {
        assertEquals("45s", Fmt.talk(45)); assertEquals("2m", Fmt.talk(150)); assertEquals("1h 5m", Fmt.talk(3900))
    }
}
