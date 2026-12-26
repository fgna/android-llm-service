package de.fgna.androidllmservice

import android.app.Application
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LlmBinderServiceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val previous = Thread.getDefaultUncaughtExceptionHandler()
    private val events = LinkedBlockingQueue<String>()

    @Before
    fun record() = Thread.setDefaultUncaughtExceptionHandler { _, failure -> uncaught += failure }

    @After
    fun noCrash() {
        Thread.setDefaultUncaughtExceptionHandler(previous)
        assertEquals(emptyList<Throwable>(), uncaught)
    }

    private fun event() = events.poll(10, TimeUnit.SECONDS)

    private fun callback(fail: Boolean = false) = object : ILlmCallback.Stub() {
        override fun onSuccess(text: String, init: Long, generation: Long, cold: Boolean) { events += "ok $text" }
        override fun onError(code: String, message: String) {
            events += code
            if (fail) throw IllegalStateException("client bug")
        }
    }

    private fun service(): ILlmService {
        File(app.noBackupFilesDir, "models").mkdirs()
        File(app.noBackupFilesDir, "models/x.litertlm").writeText("not a model")
        return ILlmService.Stub.asInterface(Robolectric.buildService(LlmBinderService::class.java).create().get().onBind(null))
    }

    @Test
    fun clientExceptionDoesNotReachTheService() {
        service().generate("hi", callback(fail = true))
        assertEquals("GENERATION_FAILURE", event())
        Thread.sleep(200)
    }

    @Test
    fun imageWithoutStorageIsReported() {
        val service = service()
        val image = File(app.filesDir, "image.jpg").apply { writeText("image") }
        val cache = app.cacheDir
        cache.deleteRecursively()
        cache.writeText("not a directory")
        try {
            val descriptor = ParcelFileDescriptor.open(image, ParcelFileDescriptor.MODE_READ_ONLY)
            service.generateWithImage("hi", descriptor, callback())
            assertEquals("GENERATION_FAILURE", event())
            repeat(100) { if (descriptor.fileDescriptor.valid()) Thread.sleep(10) }
            assertFalse(descriptor.fileDescriptor.valid())
        } finally {
            cache.delete()
        }
    }

    @Test
    fun agentCallsReachOnlyTheChosenAgent() {
        val catalog = NetworkServers(app)
        val writer = catalog.addAgent("Writer") // Without a server it cannot answer, and nobody else may.
        val service = service()
        fun ask(profile: String) = service.generateWithCapabilities("r-$profile", profile, "hi", "[]", object : ILlmResultCallback.Stub() {
            override fun onSuccess(text: String, init: Long, generation: Long, cold: Boolean, provider: String, model: String) { events += "ok" }
            override fun onError(code: String, message: String) { events += code }
        })
        ask(writer.id)
        assertEquals("PROVIDER_NOT_READY", event())
        ask("lan") // A server is not an agent.
        assertEquals("INVALID_REQUEST", event())
        assertTrue(runCatching { service.getAgentCapabilitiesForProfile("missing") }.isFailure)
        catalog.removeAgent(writer.id)
        ask(writer.id)
        assertEquals("INVALID_REQUEST", event())
    }

    @Test
    fun requestOptionsAreCheckedAndUnknownOnesIgnored() {
        assertEquals(listOf(null, null, true, false), listOf(null, "{\"new\":1}", "{\"thinking\":true}", "{\"thinking\":false}")
            .map { requestOptions(it).thinking })
        val callback = object : ILlmStreamCallback.Stub() {
            override fun onToken(delta: String) = Unit
            override fun onSuccess(text: String, init: Long, generation: Long, cold: Boolean, provider: String, model: String) { events += "ok" }
            override fun onError(code: String, message: String) { events += code }
        }
        val service = service()
        for (options in listOf("no json", "{\"thinking\":\"yes\"}")) {
            service.generateStreamingWithOptions("r", "on-device", null, "hi", options, callback)
            assertEquals("INVALID_REQUEST", event())
        }
        val profile = org.json.JSONArray(service.providerProfilesJson).getJSONObject(0)
        assertFalse(profile.has("thinking"))
    }

    @Test
    fun picturesAreClosedWhateverHappensToTheRequest() {
        val lan = NetworkServers(app).endpoint(ProviderIds.LAN) // Not set up, so nothing is sent anywhere.
        assertFalse(lan.profile().supportsImage)
        val callback = object : ILlmStreamCallback.Stub() {
            override fun onToken(delta: String) = Unit
            override fun onSuccess(text: String, init: Long, generation: Long, cold: Boolean, provider: String, model: String) { events += "ok" }
            override fun onError(code: String, message: String) { events += code }
        }
        val service = service()
        val file = File(app.filesDir, "image.jpg").apply { writeText("image") }
        fun ask(profile: String, options: String?, model: String? = null): String {
            val image = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            service.generateStreamingWithImage("r", profile, model, "hi", image, options, callback)
            val result = event()
            repeat(100) { if (image.fileDescriptor.valid()) Thread.sleep(10) }
            assertFalse(image.fileDescriptor.valid())
            return result
        }
        assertEquals("INVALID_REQUEST", ask("on-device", "no json"))
        assertEquals("INVALID_REQUEST", ask("lan", null, model = "m"))
        assertEquals("GENERATION_FAILURE", ask("on-device", "{}")) // The test model is no model.
        assertEquals("UNKNOWN_PROVIDER", ask("missing", null))
        service.generateStreamingWithImage("r", "on-device", null, "hi", null, null, callback)
        assertEquals("INVALID_REQUEST", event())
        assertEquals(0, app.cacheDir.listFiles().orEmpty().count { it.name.startsWith("binder-image-") })
    }

    private class Provider : InferenceProvider {
        val answer = CompletableDeferred<GenerationResult>()
        override val id = ProviderIds.ON_DEVICE
        override fun profile() = ProviderProfile(id, id, "m", ready = true)
        override suspend fun generate(prompt: String) = answer.await()
    }

    private val provider = Provider()
    private val requests = BinderRequests({ if (it == provider.id) provider else error("unknown") }, { false })
    private val released = AtomicInteger()

    private fun start(id: String, uid: Int = 1, profile: String = provider.id) {
        val callback = callback()
        requests.start(BinderRequests.Request(uid, id, profile, "hi", RequestCallbacks(
            { callback.onSuccess(it.text, 0, 0, false) }, callback::onError, callback.asBinder()),
            release = { released.incrementAndGet() }) { generate(it) })
    }

    private fun assertReleased(count: Int) {
        repeat(200) { if (released.get() < count) Thread.sleep(10) }
        assertEquals(count, released.get())
        assertNull(events.poll(100, TimeUnit.MILLISECONDS)) // Exactly one terminal callback each.
    }

    @Test
    fun everyRequestEndsWithOneCallbackAndIsReleased() {
        start("a")
        start("a")
        assertEquals("REQUEST_ALREADY_ACTIVE", event())
        assertFalse(requests.cancel(2, "a")) // Another app's request.
        assertTrue(requests.cancel(1, "a"))
        assertEquals("REQUEST_CANCELLED", event())
        start(" ")
        assertEquals("INVALID_REQUEST", event())
        start("b", profile = "x")
        assertEquals("UNKNOWN_PROVIDER", event())
        start("c")
        provider.answer.complete(GenerationResult("done", 0, 0, false, provider.id, "m"))
        assertEquals("ok done", event())
        assertReleased(5)
    }

    @Test
    fun oneAppCannotOccupyTheService() {
        repeat(BinderRequests.MAX_PER_APP) { start("a$it") }
        start("extra")
        assertEquals("TOO_MANY_REQUESTS", event())
        start("other", uid = 2)
        assertTrue(requests.cancel(1, "a0"))
        assertEquals("REQUEST_CANCELLED", event())
        repeat(200) { if (released.get() < 2) Thread.sleep(10) }
        start("next")
        provider.answer.complete(GenerationResult("done", 0, 0, false, provider.id, "m"))
        repeat(BinderRequests.MAX_PER_APP + 1) { assertEquals("ok done", event()) }
        assertReleased(BinderRequests.MAX_PER_APP + 3)
    }

    /** A synchronous call would let a client block the service's threads. */
    @Test
    fun callbacksDoNotWaitForTheClient() {
        val calls = mutableListOf<Int>()
        val remote = object : android.os.Binder() {
            override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                calls += flags and IBinder.FLAG_ONEWAY
                return true
            }
        }
        ILlmCallback.Stub.asInterface(remote).run { onSuccess("", 0, 0, false); onError("", "") }
        ILlmResultCallback.Stub.asInterface(remote).run { onSuccess("", 0, 0, false, "", ""); onError("", "") }
        ILlmStreamCallback.Stub.asInterface(remote).run { onToken(""); onSuccess("", 0, 0, false, "", ""); onError("", "") }
        assertEquals(List(7) { IBinder.FLAG_ONEWAY }, calls)
    }

    @Test
    fun closingEndsRunningAndLaterRequests() {
        start("a")
        requests.close()
        assertEquals("REQUEST_CANCELLED", event())
        start("b")
        assertEquals("REQUEST_CANCELLED", event())
        assertReleased(2)
    }

    @Test
    fun deadClientStopsItsRequest() {
        var death: IBinder.DeathRecipient? = null
        val binder = object : android.os.Binder() {
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) { death = recipient }
        }
        requests.start(BinderRequests.Request(1, "a", provider.id, "hi",
            RequestCallbacks({ events += "ok" }, { code, _ -> events += code }, binder),
            release = { released.incrementAndGet() }) { generate(it) })
        death!!.binderDied()
        assertReleased(1)
        assertFalse(requests.cancel(1, "a"))
    }
}
