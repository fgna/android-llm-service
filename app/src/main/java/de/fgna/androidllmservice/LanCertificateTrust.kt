package de.fgna.androidllmservice

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

internal fun normalizeCertificateFingerprint(value: String): String {
    val normalized = value.trim().replace(":", "").lowercase(java.util.Locale.ROOT)
    require(normalized.matches(Regex("[0-9a-f]{64}"))) { "Expected SHA-256 certificate fingerprint." }
    return normalized
}

internal fun pinnedLanSocketFactory(fingerprint: String): SSLSocketFactory {
    val expected = normalizeCertificateFingerprint(fingerprint).chunked(2)
        .map { it.toInt(16).toByte() }.toByteArray()
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificates are not supported.")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("Missing server certificate.")
            leaf.checkValidity()
            val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            if (!MessageDigest.isEqual(expected, actual)) throw CertificateException("Server certificate fingerprint mismatch.")
        }
    }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
}
