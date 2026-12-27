package com.geeameal.uniremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.Closeable
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLProtocolException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/** Only a deliberately selected, numeric IPv4 peer on the connected private Wi-Fi/Ethernet subnet. */
internal object LocalTvEndpoint {
    @Suppress("DEPRECATION")
    fun requireNetwork(context: Context, address: String): Pair<Network, InetAddress> {
        val parts = address.split(".")
        require(parts.size == 4 && parts.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() in 0..255 })
        val ip = InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray())
        require(ip.isSiteLocalAddress || ip.isLinkLocalAddress) { "Select a TV on your private local network" }
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: error("Network unavailable")
        val networks = listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()
        val network = networks.distinct().firstOrNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return@firstOrNull false
            cm.getLinkProperties(n)?.linkAddresses?.any { link ->
                val a = ip.address
                val b = link.address.address
                val prefix = link.prefixLength
                if (a.size != b.size || prefix !in 1..32 || a.contentEquals(b)) false
                else (0 until prefix).all { bit ->
                    val mask = 1 shl (7 - bit % 8)
                    (a[bit / 8].toInt() and mask) == (b[bit / 8].toInt() and mask)
                }
            } == true
        } ?: error("Connect to the same local Wi-Fi network as this TV")
        return network to ip
    }
}

internal class TvIdentity private constructor(val key: PrivateKey, val certificate: X509Certificate) {
    companion object {
        private const val LEGACY_ALIAS = "uniremote-android-tv-client"
        private const val TLS_ALIAS = "uniremote-android-tv-client-v2"
        @Synchronized fun load(legacy: Boolean = false): TvIdentity {
            val alias = if (legacy) LEGACY_ALIAS else TLS_ALIAS
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(alias)) {
                val now = System.currentTimeMillis()
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                    initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setKeySize(2048)
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                        .setCertificateSubject(X500Principal("CN=UniRemote"))
                        .setCertificateSerialNumber(BigInteger(64, SecureRandom()).add(BigInteger.ONE))
                        .setCertificateNotBefore(Date(now - 86400000L))
                        .setCertificateNotAfter(Date(now + 315360000000L))
                        .build())
                    generateKeyPair()
                }
            }
            return TvIdentity(store.getKey(alias, null) as PrivateKey, store.getCertificate(alias) as X509Certificate)
        }
    }

    fun managers() = arrayOf<X509KeyManager>(object : X509KeyManager {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (keyType?.startsWith("RSA", true) == true) arrayOf("client") else null
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
            if (keyType?.any { it.startsWith("RSA", true) } == true) "client" else null
        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == "client") arrayOf(certificate) else null
        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == "client") key else null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    })
}

/**
 * Pairing TLS is scoped to port 6467 and a user-selected on-link device. The self-signed
 * RSA server identity is provisional until visually confirmed by the TV's pairing code.
 * Remote TLS on port 6466 ALWAYS requires that saved, PIN-confirmed certificate fingerprint.
 * This context is never installed globally or used for HTTP, discovery, or app updates.
 */
internal class TvTls private constructor(val socket: SSLSocket, private val raw: Socket,
    val server: X509Certificate) : Closeable {
    override fun close() {
        // Closing the underlying transport interrupts blocking handshake/read immediately.
        runCatching { raw.close() }
        runCatching { socket.close() }
    }

    companion object {
        fun open(context: Context, address: String, identity: TvIdentity, expectedPin: String?, pairing: Boolean): TvTls {
            require(pairing == (expectedPin == null))
            try {
                return openAttempt(context, address, identity, expectedPin, pairing, false)
            } catch (first: SSLException) {
                if (!canRetryTvTls(first)) throw first
                try {
                    return openAttempt(context, address, identity, expectedPin, pairing, true)
                } catch (second: Exception) {
                    throw TvTlsCompatibilityException(first, second)
                }
            }
        }

        private fun openAttempt(context: Context, address: String, identity: TvIdentity,
            expectedPin: String?, pairing: Boolean, tls12Only: Boolean): TvTls {
            val port = if (pairing) 6467 else 6466
            val (network, ip) = LocalTvEndpoint.requireNetwork(context, address)
            // A TV normally uses a private/self-signed cert. No TV command is authorized
            // by the initial pairing handshake alone: the on-screen code must succeed.
            var provisional: X509Certificate? = null
            var validationFailure: CertificateException? = null
            val trust = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    throw CertificateException("Client certificate validation is not used here")
                }
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    try {
                        val leaf = chain?.firstOrNull() ?: throw CertificateException("TV certificate missing")
                        leaf.checkValidity()
                        val rsa = leaf.publicKey as? RSAPublicKey ?: throw CertificateException("TV certificate is not RSA")
                        if (rsa.modulus.bitLength() < 2048) throw CertificateException("TV certificate key too small")
                        val actual = TvWire.fingerprint(leaf.encoded)
                        if (expectedPin != null && !actual.equals(expectedPin, ignoreCase = true))
                            throw CertificateException("TV identity changed; pair again deliberately")
                        provisional = leaf
                    } catch (e: CertificateException) {
                        validationFailure = e
                        throw e
                    }
                }
            }
            val tls = SSLContext.getInstance("TLS").apply {
                init(identity.managers(), arrayOf(trust), SecureRandom())
            }
            val raw = network.socketFactory.createSocket()
            var socket: SSLSocket? = null
            try {
                raw.connect(InetSocketAddress(ip, port), 3500)
                raw.soTimeout = 7000
                socket = tls.socketFactory.createSocket(raw, address, port, true) as SSLSocket
                socket.enabledProtocols = socket.supportedProtocols.filter {
                    it == "TLSv1.2" || (!tls12Only && it == "TLSv1.3")
                }.toTypedArray()
                socket.soTimeout = 7000
                socket.startHandshake()
                return TvTls(socket, raw, provisional ?: throw CertificateException("TV identity not verified by pairing context"))
            } catch (e: Exception) {
                runCatching { raw.close() }
                runCatching { socket?.close() }
                // Never retry a failed certificate check, even if the TLS provider
                // reports a generic handshake alert instead of preserving the cause.
                validationFailure?.let { failure ->
                    throw SSLHandshakeException("TV certificate validation failed").apply { initCause(failure) }
                }
                throw e
            }
        }
    }
}

internal fun canRetryTvTls(error: SSLException): Boolean {
    if (error !is SSLHandshakeException && error !is SSLProtocolException) return false
    return generateSequence<Throwable>(error) { it.cause }.take(8)
        .none { it is CertificateException || it is java.security.cert.CertPathValidatorException }
}

internal class TvTlsCompatibilityException(first: SSLException, second: Exception) :
    SSLHandshakeException("TLS 1.2 compatibility retry failed") {
    init {
        initCause(second)
        addSuppressed(first)
    }
}

internal class AndroidTvPairing(private val tls: TvTls, private val identity: TvIdentity) : Closeable {
    private val input = tls.socket.getInputStream()
    private val output = tls.socket.getOutputStream()
    fun begin() {
        TvWire.send(output, TvWire.pairingRequest())
        TvWire.checkPairing(TvWire.receive(input), 11)
        TvWire.send(output, TvWire.options())
        TvWire.checkPairing(TvWire.receive(input), 20)
        TvWire.send(output, TvWire.configuration())
        TvWire.checkPairing(TvWire.receive(input), 31)
    }
    fun complete(pin: String): String {
        val c = identity.certificate.publicKey as RSAPublicKey
        val s = tls.server.publicKey as RSAPublicKey
        val secret = TvWire.pinSecret(c.modulus, c.publicExponent, s.modulus, s.publicExponent, pin)
        TvWire.send(output, TvWire.secret(secret))
        TvWire.checkPairing(TvWire.receive(input), 41)
        return TvWire.fingerprint(tls.server.encoded)
    }
    override fun close() = tls.close()
}

internal class AndroidTvRemote(private val tls: TvTls) : Closeable {
    private val output = tls.socket.getOutputStream()
    private val input = tls.socket.getInputStream()
    var features: Int = 0
        private set
    @Synchronized private fun send(message: ByteArray) = TvWire.send(output, message)
    fun key(key: TvKey) {
        require(features and 2 != 0)
        send(TvWire.key(key.code))
    }
    fun run(onReady: (Int) -> Unit, onError: () -> Unit) {
        var started = false
        tls.socket.soTimeout = 20000
        while (!tls.socket.isClosed) {
            val message = TvWire.receive(input)
            when {
                message.has(1) -> {
                    features = message.nested(1).int(1) and TvWire.FEATURES
                    require(features and 2 != 0) { "TV did not advertise key control" }
                    send(TvWire.config(features))
                }
                message.has(2) -> send(TvWire.active(features))
                message.has(8) -> send(TvWire.pong(message.nested(8).int(1)))
                message.has(40) && !started -> {
                    require(features and 2 != 0)
                    started = true
                    onReady(features)
                }
                message.has(3) -> onError()
            }
        }
    }
    override fun close() = tls.close()
}
