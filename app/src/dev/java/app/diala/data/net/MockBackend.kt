package app.diala.data.net

import android.content.Context
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * dev flavour: an in-app backend on localhost that answers every endpoint with responses
 * recorded from the real Diala backend (assets/mock). Lets every screen run without a server.
 * Keeps just enough state (consent, setup) for the first-run flow to move forward.
 */
object MockBackend {
    @Volatile private var url: String? = null
    private val consent = AtomicBoolean(false)
    private val setup = AtomicBoolean(false)
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun start(ctx: Context): String {
        url?.let { return it }
        synchronized(this) {
            url?.let { return it }
            // Remember first-run progress across app restarts, like the real server does.
            consent.set(prefs(ctx).getBoolean("consent", false))
            setup.set(prefs(ctx).getBoolean("setup", false))
            val server = MockWebServer()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = answer(ctx, request)
            }
            // Bind to loopback off the main thread; build the URL by hand (server.url() does a DNS lookup).
            val t = Thread { server.start(java.net.InetAddress.getByName("127.0.0.1"), 0) }
            t.start(); t.join()
            return "http://127.0.0.1:${server.port}".also { url = it }
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("mock_backend", Context.MODE_PRIVATE)

    fun key(method: String, path: String): String {
        val p = path.substringBefore("?").removePrefix("/api/v1").replace(uuid, "{id}")
        return ("$method $p").replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_')
    }

    private fun answer(ctx: Context, r: RecordedRequest): MockResponse {
        val method = r.method ?: "GET"
        val path = r.path ?: "/"
        if (method == "PUT") return MockResponse().setResponseCode(200) // pre-signed upload
        if (path.contains("/mock-s3/")) return MockResponse().setResponseCode(200).setBody("mock audio")
        val k = key(method, path)
        when (k) {
            "POST_app_consent" -> { consent.set(true); prefs(ctx).edit().putBoolean("consent", true).apply() }
            "POST_app_setup_check" -> { setup.set(true); prefs(ctx).edit().putBoolean("setup", true).apply() }
        }
        if (k == "POST_app_calls_sync") return syncReply(r)
        val name = listOf("${k}__200", "${k}__201").firstOrNull { exists(ctx, it) }
            ?: return MockResponse().setResponseCode(404)
                .setBody("""{"error":{"code":"not_found","message":"No mock for $k","details":null}}""")
        var body = ctx.assets.open("mock/$name.json").bufferedReader().readText()
        if (k == "GET_app_config" || k == "GET_app_consent") {
            val obj = DialaJson.parseToJsonElement(body).jsonObject.toMutableMap()
            if (k == "GET_app_config") {
                obj["setup_passed"] = JsonPrimitive(setup.get())
                obj["consent"] = JsonObject(mapOf("version" to JsonPrimitive("v1"), "accepted" to JsonPrimitive(consent.get())))
            } else obj["accepted"] = JsonPrimitive(consent.get())
            body = JsonObject(obj).toString()
        }
        val base = url ?: ""
        body = body.replace("https://mock-s3.local", "$base/mock-s3")
        return MockResponse().setResponseCode(if (name.endsWith("201")) 201 else 200)
            .setHeader("Content-Type", "application/json").setBody(body)
    }

    /** Echo the phone's calls back with stable server ids, like the real /app/calls/sync. */
    private fun syncReply(r: RecordedRequest): MockResponse {
        val calls = runCatching {
            DialaJson.parseToJsonElement(r.body.readUtf8()).jsonObject["calls"]!!.jsonArray
        }.getOrDefault(JsonArray(emptyList()))
        val out = calls.map { c ->
            val dev = c.jsonObject["device_call_id"]!!.jsonPrimitive.content
            JsonObject(mapOf(
                "device_call_id" to JsonPrimitive(dev),
                "call_id" to JsonPrimitive(java.util.UUID.nameUUIDFromBytes(dev.toByteArray()).toString()),
                "lead_id" to JsonNull,
                "recording_expected" to JsonPrimitive(true),
                "duplicate" to JsonPrimitive(false),
            ))
        }
        val body = JsonObject(mapOf("accepted" to JsonPrimitive(out.size), "duplicates" to JsonPrimitive(0),
            "updated" to JsonPrimitive(0), "rejected" to JsonArray(emptyList()), "calls" to JsonArray(out),
            "server_time" to JsonPrimitive(java.time.OffsetDateTime.now().toString())))
        return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body.toString())
    }

    private fun exists(ctx: Context, name: String) = runCatching { ctx.assets.open("mock/$name.json").close(); true }.getOrDefault(false)
}
