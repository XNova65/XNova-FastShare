package com.fastshare.android.network

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

data class ServerTlsSession(
    val context: SSLContext,
    val certificateFingerprint: String,
    val comparisonCode: String,
)

/** This phone's permanent identity. The key lives in Android Keystore and never leaves the phone. */
class DeviceIdentity internal constructor(val fingerprint: String, internal val keyManagers: Array<KeyManager>) {
    /** Stable ID used in discovery and as the receiver session, so paired devices can reach this phone directly. */
    val deviceId: String get() = fingerprint.take(32)
}

object TransferTls {
    private const val IDENTITY_ALIAS = "fastshare-identity"
    private const val OLD_SESSION_PREFIX = "fastshare-session-"
    @Volatile private var cached: DeviceIdentity? = null

    @Synchronized
    fun identity(): DeviceIdentity {
        cached?.let { return it }
        var store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.aliases().toList().filter { it.startsWith(OLD_SESSION_PREFIX) }.forEach(store::deleteEntry)
        // Only make a new identity if there truly is none: replacing it would silently break every pairing.
        if (!store.containsAlias(IDENTITY_ALIAS)) {
            generate()
            store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        }
        val certificate = requireNotNull(store.getCertificate(IDENTITY_ALIAS)) { "Could not create this device's identity" }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, null) }.keyManagers
        return DeviceIdentity(sha256(certificate.encoded), keyManagers).also { cached = it }
    }

    private fun generate() {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(IDENTITY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // TLS hashes the handshake itself and asks Keystore for a raw signature, so NONE is needed too.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(X500Principal("CN=FastShare Device"))
                .setCertificateSerialNumber(BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE))
                .setCertificateNotBefore(Date(System.currentTimeMillis() - 86_400_000L))
                .setCertificateNotAfter(Date(System.currentTimeMillis() + 20L * 365 * 86_400_000L))
                .build(),
        )
        generator.generateKeyPair()
    }

    /** The receiver asks every sender for its identity. Who it is decides what happens, so any certificate is accepted here. */
    fun createServerSession(sessionId: String): ServerTlsSession {
        val identity = identity()
        val anyClient = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw CertificateException("Sender identity is missing")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                throw CertificateException("Not used by the receiver")
        }
        val tls = SSLContext.getInstance("TLS").apply { init(identity.keyManagers, arrayOf<TrustManager>(anyClient), SecureRandom()) }
        return ServerTlsSession(tls, identity.fingerprint, pairingCode(sessionId, identity.fingerprint))
    }

    fun clientSocketFactory(expectedFingerprint: String): SSLSocketFactory {
        val pin = normalizeFingerprint(expectedFingerprint)
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Not used by the sender")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("Receiver certificate is missing")
                if (!constantTimeEquals(sha256(leaf.encoded), pin)) {
                    throw CertificateException("Receiver certificate fingerprint does not match")
                }
                // The pin above already proves it is the right device. Dates are not checked, because a wrong
                // clock on either device would otherwise reject a correctly paired peer.
            }
        }
        return SSLContext.getInstance("TLS").apply {
            init(identity().keyManagers, arrayOf<TrustManager>(trustManager), SecureRandom())
        }.socketFactory
    }

    /** The other device's identity, proven during the handshake, or null if it didn't present one. */
    fun peerFingerprint(socket: SSLSocket): String? = runCatching {
        sha256(socket.session.peerCertificates.first().encoded)
    }.getOrNull()

    fun configure(socket: Socket): SSLSocket {
        val sslSocket = socket as SSLSocket
        val supported = sslSocket.supportedProtocols.toSet()
        sslSocket.enabledProtocols = listOf("TLSv1.3", "TLSv1.2").filter(supported::contains).toTypedArray()
        sslSocket.tcpNoDelay = true
        sslSocket.sendBufferSize = 4 * 1024 * 1024
        sslSocket.receiveBufferSize = 4 * 1024 * 1024
        return sslSocket
    }

    fun pairingCode(sessionId: String, fingerprint: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$sessionId:$fingerprint".toByteArray(Charsets.UTF_8))
        val value = ((digest[0].toLong() and 0xff) shl 24) or
            ((digest[1].toLong() and 0xff) shl 16) or
            ((digest[2].toLong() and 0xff) shl 8) or
            (digest[3].toLong() and 0xff)
        return (value % 1_000_000L).toString().padStart(6, '0')
    }

    private fun normalizeFingerprint(value: String): String = value.replace(":", "").trim().lowercase().also {
        require(it.length == 64 && it.all { character -> character in '0'..'9' || character in 'a'..'f' }) {
            "Invalid receiver certificate fingerprint"
        }
    }

    internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { byte -> "%02x".format(byte) }

    private fun constantTimeEquals(left: String, right: String): Boolean =
        MessageDigest.isEqual(left.toByteArray(Charsets.US_ASCII), right.toByteArray(Charsets.US_ASCII))
}
