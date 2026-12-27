package com.geeameal.uniremote

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Read-only, user-requested diagnostic for the selected private on-link TV.
 * Never sends an MQTT message or a credential, and never trusts a peer certificate. */
internal suspend fun probeVidaaService(context: Context, address: String): String = withContext(Dispatchers.IO) {
    val port = 36669
    try {
        val (network, ip) = LocalTvEndpoint.requireNetwork(context, address)
        network.socketFactory.createSocket().use { raw ->
            raw.connect(InetSocketAddress(ip, port), 2500)
            raw.soTimeout = 4000
            var certificateSeen = false
            val probeTrust = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    throw CertificateException("Diagnostic does not authenticate")
                }
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    certificateSeen = !chain.isNullOrEmpty()
                    throw CertificateException("Diagnostic stops before establishing trust")
                }
            }
            val tls = SSLContext.getInstance("TLS").apply { init(emptyArray<javax.net.ssl.KeyManager>(), arrayOf(probeTrust), SecureRandom()) }
            try {
                (tls.socketFactory.createSocket(raw, address, port, true) as SSLSocket).use { socket ->
                    socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                    socket.soTimeout = 4000
                    socket.startHandshake()
                }
            } catch (_: Exception) {
                // Expected when the server offers a certificate, or no compatible TLS service responds.
            }
            if (certificateSeen) "VIDAA port 36669: reachable; TLS certificate presented. Authentication not tested."
            else "VIDAA port 36669: reachable; TLS certificate not observed. Protocol or authentication remains unverified."
        }
    } catch (_: SocketTimeoutException) {
        "VIDAA port 36669: timed out."
    } catch (_: Exception) {
        "VIDAA port 36669: not reachable from this local network."
    }
}
