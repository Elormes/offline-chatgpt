package com.trinadhthatakula.wadb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

internal class AdbIdentity(private val alias: String, val entry: KeyStore.PrivateKeyEntry) {
    fun tls(trust: X509TrustManager): SSLContext = SSLContext.getInstance("TLSv1.3").apply {
        init(arrayOf(IdentityKeyManager(alias, entry)), arrayOf(trust), null)
    }

    private class IdentityKeyManager(
        private val identityAlias: String,
        private val entry: KeyStore.PrivateKeyEntry,
    ) : X509KeyManager {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (keyType == "RSA") arrayOf(identityAlias) else null

        override fun chooseClientAlias(
            keyTypes: Array<out String>?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = if (keyTypes?.contains("RSA") == true) identityAlias else null

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == identityAlias) {
                entry.certificateChain.map { it as X509Certificate }.toTypedArray()
            } else {
                null
            }

        override fun getPrivateKey(alias: String?): PrivateKey? =
            if (alias == identityAlias) entry.privateKey else null
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private val allowedIdentityName = Regex("[A-Za-z0-9_.-]{1,64}")

        @Synchronized
        fun load(identityName: String, create: Boolean): AdbIdentity {
            val alias = keyAlias(identityName)
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            if (create && !store.containsAlias(alias)) {
                val specification = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    // Platform TLS performs PSS encoding before asking Keystore to sign the block.
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setDigests(
                        KeyProperties.DIGEST_NONE,
                        KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384,
                        KeyProperties.DIGEST_SHA512,
                    )
                    .setSignaturePaddings(
                        KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                        KeyProperties.SIGNATURE_PADDING_RSA_PSS,
                    )
                    .build()
                val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
                generator.initialize(specification)
                generator.generateKeyPair()
            }
            val entry = store.getEntry(alias, null) as? KeyStore.PrivateKeyEntry
                ?: throw IOException("Pair this installation in Wireless debugging first.")
            return AdbIdentity(alias, entry)
        }

        private fun keyAlias(identityName: String): String {
            require(allowedIdentityName.matches(identityName)) { "Choose a valid WADB identity name." }
            return "wadb." + identityName
        }

        fun exists(identityName: String): Boolean = try {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.containsAlias(keyAlias(identityName))
        } catch (error: GeneralSecurityException) {
            throw IOException("Could not read WADB identities.", error)
        }

        fun forgetIdentity(identityName: String) {
            val alias = keyAlias(identityName)
            try {
                synchronized(this) {
                    KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias)
                }
            } catch (error: GeneralSecurityException) {
                throw IOException("Could not remove the WADB identity.", error)
            }
        }
    }
}
