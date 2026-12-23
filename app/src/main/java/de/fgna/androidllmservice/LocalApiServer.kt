package de.fgna.androidllmservice

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking

internal interface LocalApiBackend {
    fun models(): List<RegisteredModel>
    fun activeModel(): RegisteredModel?
    /** [onToken] is null when the client waits for the complete answer. */
    suspend fun generate(modelId: String, prompt: String, onToken: ((String) -> Unit)?): GenerationResult
}

/** OpenAI-compatible listener over the runtime and request queue that Binder clients share. */
internal class LocalApiServer(
    private val config: LocalApiConfig,
    private val backend: LocalApiBackend,
    private val requestTimeoutMillis: Int = 10_000,
) : AutoCloseable {
    init {
        require(config.enabled && config.isValid) { "Local API is disabled or misconfigured." }
    }

    private val socket = ServerSocket()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connections = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(MAX_CONNECTIONS, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(MAX_CONNECTIONS))
        .apply { allowCoreThreadTimeOut(true) }

    val port: Int get() = socket.localPort

    fun start() {
        socket.reuseAddress = true
        try {
            socket.bind(InetSocketAddress(InetAddress.getByName(config.normalizedBindAddress), config.port), MAX_CONNECTIONS)
        } catch (failure: IOException) {
            close()
            throw failure
        }
        Thread({ acceptLoop() }, "local-api-accept").apply { isDaemon = true }.start()
    }

    private fun acceptLoop() {
        while (!socket.isClosed) {
            val client = try { socket.accept() } catch (_: IOException) { if (socket.isClosed) return else continue }
            connections += client
            try {
                workers.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                release(client)
            }
        }
    }

    private fun release(client: Socket) {
        connections -= client
        runCatching { client.close() }
    }

    private fun serve(client: Socket) {
        try {
            val output = client.getOutputStream().buffered()
            try {
                handle(client, output)
            } catch (failure: LocalApiException) {
                respond(output, failure.status, LocalApiProtocol.error(failure.code, failure.message.orEmpty()))
            }
        } catch (_: IOException) {
            // Client disconnected or timed out.
        } catch (_: CancellationException) {
            // Server stopped.
        } finally {
            release(client)
        }
    }

    private fun handle(client: Socket, output: OutputStream) {
        val input = DeadlineInputStream(client, requestTimeoutMillis).buffered()
        val request = LocalApiProtocol.readHead(input)
        // Checked before the body is read, so unauthenticated callers cost nothing.
        if (!LocalApiAccessPolicy.isAuthorized(config, request.headers["authorization"])) {
            throw LocalApiException(401, "unauthorized", "Missing or invalid bearer token")
        }
        when (request.path) {
            "/v1/models" -> {
                requireMethod(request, "GET")
                respond(output, 200, LocalApiProtocol.models(backend.models()))
            }
            "/v1/chat/completions" -> {
                requireMethod(request, "POST")
                val chat = LocalApiProtocol.parseChat(LocalApiProtocol.readBody(input, request.contentLength))
                complete(client, output, chat, LocalApiProtocol.resolveModel(chat.model, backend.models(), backend.activeModel()))
            }
            else -> throw LocalApiException(404, "not_found", "Not found")
        }
    }

    private fun requireMethod(request: LocalApiHttpRequest, method: String) {
        if (request.method != method) throw LocalApiException(405, "method_not_allowed", "Use $method")
    }

    private fun complete(client: Socket, output: OutputStream, chat: LocalChatRequest, model: RegisteredModel) {
        val id = "chatcmpl-" + UUID.randomUUID()
        val created = System.currentTimeMillis() / 1000
        val tokens = Channel<String>(Channel.UNLIMITED)
        val generation = scope.async {
            try {
                backend.generate(model.id, chat.prompt, if (chat.stream) { token -> tokens.trySend(token) } else null)
            } finally {
                tokens.close()
            }
        }
        // Nothing more is expected from the client, so the end of its stream means that it left.
        client.soTimeout = 0
        scope.launch {
            try {
                val input = client.getInputStream()
                do { val next = input.read() } while (next >= 0)
            } catch (_: IOException) {
                // Closed after the answer, or the connection broke.
            }
            generation.cancel()
        }
        try {
            runBlocking {
                if (!chat.stream) {
                    val result = try { generation.await() } catch (failure: Exception) { throw generationError(failure) }
                    respond(output, 200, LocalApiProtocol.completion(id, created, model.id, result.text))
                    return@runBlocking
                }
                output.write(head(200, "text/event-stream").toByteArray(Charsets.ISO_8859_1))
                output.flush()
                for (token in tokens) event(output, LocalApiProtocol.chunk(id, created, model.id, token))
                try {
                    generation.await()
                    event(output, LocalApiProtocol.chunk(id, created, model.id, null))
                } catch (failure: Exception) {
                    // The status line is already sent, so report the failure in-band.
                    val error = generationError(failure)
                    event(output, LocalApiProtocol.error(error.code, error.message.orEmpty()))
                }
                event(output, "[DONE]")
            }
        } finally {
            generation.cancel()
        }
    }

    private fun generationError(failure: Exception): LocalApiException {
        if (failure is CancellationException) throw failure
        val error = failure.toProviderError()
        return LocalApiException(500, error.code, "Generation failed")
    }

    private fun event(output: OutputStream, data: String) {
        output.write("data: $data\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun respond(output: OutputStream, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        output.write(head(status, "application/json", bytes.size).toByteArray(Charsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }

    // No CORS headers on purpose: web pages must not be able to read responses.
    private fun head(status: Int, contentType: String, length: Int? = null): String = buildString {
        append("HTTP/1.1 $status ${REASONS[status] ?: "Error"}\r\n")
        append("Content-Type: $contentType; charset=utf-8\r\n")
        if (length != null) append("Content-Length: $length\r\n")
        append("Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n")
    }

    override fun close() {
        runCatching { socket.close() }
        scope.cancel()
        connections.forEach { runCatching { it.close() } }
        workers.shutdownNow()
    }

    private companion object {
        const val MAX_CONNECTIONS = 8
        val REASONS = mapOf(200 to "OK", 400 to "Bad Request", 401 to "Unauthorized", 404 to "Not Found",
            405 to "Method Not Allowed", 413 to "Content Too Large", 431 to "Request Header Fields Too Large",
            500 to "Internal Server Error")
    }
}

/** Limits the time for a whole request. A timeout per read would let a client hold a worker for hours. */
private class DeadlineInputStream(private val socket: Socket, limitMillis: Int) : InputStream() {
    private val source = socket.getInputStream()
    private val deadline = System.nanoTime() + limitMillis * 1_000_000L

    override fun read(): Int = limited { source.read() }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = limited { source.read(buffer, offset, length) }

    private inline fun limited(read: () -> Int): Int {
        val remaining = (deadline - System.nanoTime()) / 1_000_000
        if (remaining <= 0) throw SocketTimeoutException("Request took too long")
        socket.soTimeout = remaining.toInt()
        return read()
    }
}
