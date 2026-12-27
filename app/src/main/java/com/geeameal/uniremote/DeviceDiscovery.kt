package com.geeameal.uniremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.util.Xml
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URI

class DeviceDiscovery(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val wifi = app.getSystemService(WifiManager::class.java)
    private val serviceTypes = listOf("_androidtvremote2._tcp.", "_androidtvremote._tcp.", "_googlecast._tcp.")
    private val targets = listOf(
        "roku:ecp",
        "urn:dial-multiscreen-org:service:dial:1",
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:schemas-upnp-org:service:RenderingControl:1",
        "urn:schemas-upnp-org:service:AVTransport:1",
        "upnp:rootdevice"
    )

    @Suppress("DEPRECATION")
    private fun localNetwork(): Network? {
        fun suitable(n: Network) = connectivity?.getNetworkCapabilities(n)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } == true
        val active = connectivity?.activeNetwork
        return active?.takeIf(::suitable) ?: connectivity?.allNetworks?.firstOrNull(::suitable)
    }

    suspend fun scan(): ScanResult = coroutineScope {
        val network = localNetwork()
            ?: return@coroutineScope ScanResult(emptyList(), listOf("Connect your phone to the same Wi-Fi network as the TVs."))
        val links = connectivity?.getLinkProperties(network)?.linkAddresses.orEmpty()
        if (links.isEmpty()) return@coroutineScope ScanResult(emptyList(), listOf("The network is not ready. Reconnect and rescan."))
        val ownAddresses = links.map { it.address.hostAddress?.substringBefore('%') }.toSet()
        val lock = runCatching {
            wifi?.createMulticastLock("UniRemoteDiscovery")?.apply {
                setReferenceCounted(false); acquire()
            }
        }.getOrNull()
        try {
            val mdns = async { scanMdns(network, links, ownAddresses) }
            val ssdp = async(Dispatchers.IO) { scanSsdp(network, links, ownAddresses) }
            val a = mdns.await()
            val b = ssdp.await()
            ScanResult(mergeObservations(a.devices + b.devices), a.notices + b.notices)
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }

    private fun onLink(address: InetAddress, links: List<LinkAddress>, own: Set<String?>): Boolean {
        val ip = address.hostAddress?.substringBefore('%')
        if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isMulticastAddress || ip in own) return false
        return links.any { link ->
            val a = address.address
            val b = link.address.address
            if (a.size != b.size || link.prefixLength <= 0 || link.prefixLength > a.size * 8) false
            else {
                val bits = link.prefixLength
                val full = bits / 8
                val remaining = bits % 8
                (0 until full).all { a[it] == b[it] } &&
                    (remaining == 0 || (((a[full].toInt() xor b[full].toInt()) and (0xff shl (8 - remaining))) == 0))
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun scanMdns(network: Network, links: List<LinkAddress>, own: Set<String?>): ScanResult {
        val manager = nsd ?: return ScanResult(emptyList(), listOf("mDNS unavailable on this phone."))
        val found = Channel<Pair<String, NsdServiceInfo>>(96)
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val observations = mutableListOf<DeviceObservation>()
        val seen = mutableSetOf<String>()
        try {
            serviceTypes.forEach { type ->
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { failures.add(type) }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onServiceFound(serviceInfo: NsdServiceInfo) { found.trySend(type to serviceInfo) }
                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                }
                try {
                    if (Build.VERSION.SDK_INT >= 33) manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, network, app.mainExecutor, listener)
                    else manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                    listeners += listener
                } catch (_: Exception) { failures.add(type) }
            }
            withTimeoutOrNull(8_000L) {
                while (true) {
                    val (type, info) = found.receive()
                    if (!seen.add("$type|${info.serviceName}")) continue
                    // The legacy resolver supports one outstanding resolution; resolve sequentially.
                    val resolved = CompletableDeferred<NsdServiceInfo?>()
                    try {
                        manager.resolveService(info, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { resolved.complete(null) }
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) { resolved.complete(serviceInfo) }
                        })
                    } catch (_: Exception) { resolved.complete(null) }
                    val service = withTimeoutOrNull(2_500L) { resolved.await() } ?: continue
                    val address = service.host ?: continue
                    if (!onLink(address, links, own)) continue
                    val attrs = service.attributes.mapValues { String(it.value, Charsets.UTF_8) }
                    val name = attrs["fn"]?.takeIf { it.isNotBlank() } ?: service.serviceName
                    val protocols = DiscoveryClassifier.mdns(type, name, attrs)
                    observations += DeviceObservation(address.hostAddress.orEmpty(), name.take(120), protocols,
                        setOf("mDNS: $type"), setOf(service.port).filter { it in 1..65535 }.toSet(),
                        if (attrs.containsKey("fn")) 3 else 2,
                        identityKeys = DiscoveryIdentity.cast(type, attrs["id"]))
                }
            }
        } finally {
            found.close()
            listeners.forEach { runCatching { manager.stopServiceDiscovery(it) } }
        }
        return ScanResult(observations, if (failures.isEmpty()) emptyList() else listOf("Some mDNS service searches could not start."))
    }

    private data class Reply(val address: InetAddress, val headers: Map<String, String>)

    private suspend fun scanSsdp(network: Network, links: List<LinkAddress>, own: Set<String?>): ScanResult = coroutineScope {
        val local = links.firstOrNull { it.address is Inet4Address }?.address as? Inet4Address
            ?: return@coroutineScope ScanResult(emptyList(), listOf("SSDP requires IPv4 on the local network; mDNS was still scanned."))
        val replies = linkedMapOf<String, Reply>()
        try {
            DatagramSocket(null).use { socket ->
                network.bindSocket(socket)
                socket.bind(InetSocketAddress(local, 0))
                socket.soTimeout = 350
                val multicast = InetAddress.getByName("239.255.255.250")
                targets.forEach { target ->
                    val message = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    socket.send(DatagramPacket(message, message.size, multicast, 1900))
                }
                val deadline = SystemClock.elapsedRealtime() + 3500
                while (SystemClock.elapsedRealtime() < deadline && replies.size < 36) {
                    val packet = DatagramPacket(ByteArray(8192), 8192)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    if (!onLink(packet.address, links, own)) continue
                    val headers = SsdpResponse.parse(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                    if (headers.isEmpty()) continue
                    val key = "${packet.address.hostAddress}|${headers["location"]}|${headers["st"]}"
                    replies.putIfAbsent(key, Reply(packet.address, headers))
                }
            }
        } catch (_: Exception) { return@coroutineScope ScanResult(emptyList(), listOf("SSDP scan unavailable. Check your Wi-Fi connection.")) }

        // Fetch HTTPS descriptions from each unique advertisement at most once;
        // plain HTTP is intentionally not used. Cap concurrency.
        val descriptors = replies.values.groupBy { "${it.address.hostAddress}|${it.headers["location"]}" }.values.take(24)
        val slots = Semaphore(6)
        val observations = descriptors.map { group ->
            async {
                slots.withPermit {
                    val first = group.first()
                    val description = readDescription(network, first)
                    val protocols = group.flatMap { DiscoveryClassifier.ssdp(it.headers, description) }.toSet()
                    // Keep root/service descriptors from the same host, even when
                    // this individual reply does not identify it as a television.
                    DeviceObservation(first.address.hostAddress.orEmpty(),
                        description?.name?.takeIf { it.isNotBlank() }?.take(120) ?: first.address.hostAddress.orEmpty(),
                        protocols, group.map { "SSDP: ${it.headers["st"]?.take(160) ?: "UPnP"}" }.toSet(),
                        group.mapNotNull { safeLocation(it)?.let { u -> if (u.port != -1) u.port else if (u.scheme == "https") 443 else 80 } }.toSet(),
                        if (description?.name?.isNotBlank() == true) 4 else 0,
                        group.mapNotNull { safeLocation(it)?.let(SsdpResponse::reportLocation) }.toSet(),
                        group.flatMap { DiscoveryIdentity.ssdp(it.headers["usn"]) }.toSet())
                }
            }
        }.awaitAll()
        ScanResult(observations, if (replies.size >= 36) listOf("Many UPnP replies; the scan was capped.") else emptyList())
    }

    // Never follow a URL supplied by an advertisement to a different host, public IP,
    // hostname, credentials, or redirect. The sender was already checked as on-link.
    private fun safeLocation(reply: Reply): URI? {
        if (!reply.address.isSiteLocalAddress && !reply.address.isLinkLocalAddress) return null
        return SsdpResponse.safeLocation(reply.headers["location"], reply.address.hostAddress.orEmpty())
    }

    private fun readDescription(network: Network, reply: Reply): DeviceDescription? = runCatching {
        val location = safeLocation(reply)?.takeIf { it.scheme == "https" } ?: return null
        val conn = network.openConnection(location.toURL()) as HttpURLConnection
        conn.connectTimeout = 1000
        conn.readTimeout = 1000
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        try {
            require(conn.responseCode == 200)
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val deadline = SystemClock.elapsedRealtime() + 3000
                val buffer = ByteArray(4096)
                while (true) {
                    require(SystemClock.elapsedRealtime() < deadline)
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= 65536)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            parseDescription(bytes)
        } finally { conn.disconnect() }
    }.getOrNull()

    private fun parseDescription(bytes: ByteArray): DeviceDescription? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(bytes.inputStream(), null)
        val values = mutableMapOf<String, String>()
        var event = parser.eventType
        var rootDeviceDepth = -1
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                if (rootDeviceDepth == -1 && parser.name == "device") rootDeviceDepth = parser.depth
                else if (rootDeviceDepth > 0 && parser.depth == rootDeviceDepth + 1 &&
                    parser.name in setOf("friendlyName", "manufacturer", "modelName", "deviceType")) {
                    val key = parser.name
                    values.putIfAbsent(key, parser.nextText().take(200))
                }
            }
            if (event == XmlPullParser.END_TAG && parser.name == "device" && parser.depth == rootDeviceDepth) break
            event = parser.nextToken()
            require(event != XmlPullParser.DOCDECL)
        }
        if (rootDeviceDepth < 0) return null
        return DeviceDescription(values["friendlyName"].orEmpty(), values["manufacturer"].orEmpty(),
            values["modelName"].orEmpty(), values["deviceType"].orEmpty())
    }
}
