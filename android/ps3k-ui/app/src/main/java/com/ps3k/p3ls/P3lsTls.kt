package com.ps3k.p3ls

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * The TLS identity of the local server. The core's client does not verify certificates, so a key made
 * for the occasion is enough. It is a SOFTWARE key with a self-signed certificate built here, made
 * fresh each time the process starts and never stored.
 *
 * Why not the Android keystore: a keystore-backed RSA key made Conscrypt fail every handshake with
 * "RSA routines: internal error" (device log 2026-12-13), so the core's client got "WolfSSL Error".
 * Pure java.security, so it also runs in the JVM tests.
 */
object P3lsTls {
    private val PASSWORD = charArrayOf()

    fun context(): SSLContext {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
        val cert = selfSigned(pair)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("p3ls", pair.private, PASSWORD, arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, PASSWORD) }
        return SSLContext.getInstance("TLSv1.2").apply { init(kmf.keyManagers, null, SecureRandom()) }
    }

    // ---- a minimal DER writer, enough for one X.509 v3-less certificate ----

    private fun der(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = body.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xFF) }
            else -> { out.write(0x83); out.write(n shr 16); out.write((n shr 8) and 0xFF); out.write(n and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }

    private fun seq(vararg parts: ByteArray) = der(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })

    private val SHA256_RSA = seq(der(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)), der(0x05, ByteArray(0)))

    private fun name(cn: String) =
        seq(der(0x31, seq(der(0x06, byteArrayOf(0x55, 0x04, 0x03)), der(0x0C, cn.toByteArray(Charsets.UTF_8)))))

    private fun selfSigned(pair: KeyPair): X509Certificate {
        val serial = BigInteger(64, SecureRandom()).abs().add(BigInteger.ONE).toByteArray()
        val subject = name("127.0.0.1")
        val tbs = seq(
            der(0xA0, der(0x02, byteArrayOf(0x02))),         // version v3
            der(0x02, serial),
            SHA256_RSA,
            subject,                                          // issuer
            seq(der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray())),
            subject,
            pair.public.encoded,                              // SubjectPublicKeyInfo
        )
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(tbs); sign() }
        val cert = seq(tbs, SHA256_RSA, der(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cert)) as X509Certificate
    }
}
