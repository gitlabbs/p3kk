package com.ps3k.p3ls

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.security.auth.x500.X500Principal

/**
 * The TLS identity of the local server. The core's client does not verify certificates, so a key the
 * device makes for itself is enough; it lives in the Android keystore and never leaves the device.
 * Made once, on first use, and reused after that.
 */
object P3lsTls {
    private const val ALIAS = "ps3k_p3ls"

    fun context(): SSLContext {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) generate()
        val kmf = KeyManagerFactory.getInstance("X509").apply { init(ks, null) }
        return SSLContext.getInstance("TLSv1.2").apply { init(kmf.keyManagers, null, SecureRandom()) }
    }

    private fun generate() {
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(2048)
            .setCertificateSubject(X500Principal("CN=127.0.0.1"))
            // TLS 1.2 signs with SHA-2 for ECDHE and decrypts the premaster for plain RSA key exchange.
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
}
