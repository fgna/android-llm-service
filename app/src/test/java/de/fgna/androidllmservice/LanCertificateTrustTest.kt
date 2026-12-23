package de.fgna.androidllmservice

import java.io.File
import java.net.InetAddress
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocketFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real TLS handshakes against a self-signed server; a rejected peer must never see the credential. */
class LanCertificateTrustTest {
    @get:Rule val folder = TemporaryFolder()
    private val password = "synthetic".toCharArray()
    private val requests = AtomicInteger()
    private var server: SSLServerSocket? = null

    @After
    fun stop() { server?.close() }

    private fun startServer(subjectAltName: String): String {
        val file = File(folder.root, "server.p12")
        val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair",
            "-alias", "server", "-keyalg", "EC", "-storetype", "PKCS12", "-keystore", file.path,
            "-storepass", String(password), "-dname", "CN=synthetic", "-ext", "san=$subjectAltName", "-validity", "2")
            .redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { log }
        val store = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, password) } }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        val socket = context.serverSocketFactory.createServerSocket(0, 4, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        server = socket
        Thread {
            while (!socket.isClosed) runCatching {
                socket.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    if (reader.readLine() != null) requests.incrementAndGet()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                    // Wait for the client to hang up; closing first can reset the response in flight.
                    client.soTimeout = 5_000
                    while (reader.read() >= 0) Unit
                }
            }
        }.apply { isDaemon = true }.start()
        return MessageDigest.getInstance("SHA-256").digest(store.getCertificate("server").encoded)
            .joinToString("") { "%02x".format(it) }
    }

    private fun get(factory: SSLSocketFactory?): Int =
        (URL("https://127.0.0.1:${server!!.localPort}/").openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection).run {
            if (factory != null) sslSocketFactory = factory
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer synthetic")
            connectTimeout = 5_000
            readTimeout = 5_000
            try { responseCode } finally { disconnect() }
        }

    @Test
    fun acceptsOnlyThePinnedCertificate() {
        val fingerprint = startServer("ip:127.0.0.1")
        assertEquals(200, get(pinnedLanSocketFactory(fingerprint)))
        assertThrows(java.io.IOException::class.java) { get(pinnedLanSocketFactory("ab".repeat(32))) }
        assertThrows(java.io.IOException::class.java) { get(null) }
        assertEquals(1, requests.get())
    }

    @Test
    fun pinningKeepsHostnameVerification() {
        val fingerprint = startServer("dns:other.example")
        assertThrows(Exception::class.java) { get(pinnedLanSocketFactory(fingerprint)) }
        assertEquals(0, requests.get())
    }
}
