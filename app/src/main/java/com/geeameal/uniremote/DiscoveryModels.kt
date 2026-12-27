package com.geeameal.uniremote

import java.util.Locale
import java.net.URI

enum class TvProtocol(val label: String) {
    ANDROID_REMOTE("Android / Google TV remote"),
    ANDROID_REMOTE_LEGACY("Legacy Android TV remote"),
    ROKU_ECP("Roku ECP"),
    VIDAA_HINT("Possible VIDAA"),
    WEBOS_HINT("Possible LG webOS"),
    TIZEN_HINT("Possible Samsung Tizen"),
    FIRE_TV_HINT("Possible Fire TV"),
    GOOGLE_CAST("Google Cast"),
    DIAL("DIAL app discovery"),
    UPNP_RENDERER("UPnP media renderer"),
    UNKNOWN_TV("TV / platform unverified")
}

data class DeviceObservation(
    val address: String,
    val name: String,
    val protocols: Set<TvProtocol>,
    val evidence: Set<String>,
    val ports: Set<Int> = emptySet(),
    val namePriority: Int = 0,
    val descriptorLocations: Set<String> = emptySet(),
    val identityKeys: Set<String> = emptySet()
)

data class ScanResult(val devices: List<DeviceObservation>, val notices: List<String> = emptyList())

object DiscoveryClassifier {
    fun mdns(serviceType: String, name: String, attributes: Map<String, String>): Set<TvProtocol> {
        val type = serviceType.lowercase(Locale.ROOT).trimEnd('.')
        val found = mutableSetOf<TvProtocol>()
        when (type) {
            "_androidtvremote2._tcp" -> found += TvProtocol.ANDROID_REMOTE
            "_androidtvremote._tcp" -> found += TvProtocol.ANDROID_REMOTE_LEGACY
            "_googlecast._tcp" -> found += TvProtocol.GOOGLE_CAST
        }
        val hints = hints((listOf(name) + attributes.values).joinToString(" "))
        return found + hints
    }

    fun ssdp(headers: Map<String, String>, description: DeviceDescription?): Set<TvProtocol> {
        val raw = listOfNotNull(headers["st"], headers["usn"], headers["server"],
            description?.deviceType, description?.manufacturer, description?.model,
            description?.name).joinToString(" ").lowercase(Locale.ROOT)
        val found = hints(raw).toMutableSet()
        if ("roku:ecp" in raw) found += TvProtocol.ROKU_ECP
        if ("dial-multiscreen-org" in raw) found += TvProtocol.DIAL
        if ("mediarenderer" in raw) found += TvProtocol.UPNP_RENDERER
        return found
    }

    private fun hints(text: String): Set<TvProtocol> {
        val s = text.lowercase(Locale.ROOT)
        val hints = mutableSetOf<TvProtocol>()
        if ("vidaa" in s) hints += TvProtocol.VIDAA_HINT
        if ("webos" in s || "web os" in s) hints += TvProtocol.WEBOS_HINT
        if ("tizen" in s) hints += TvProtocol.TIZEN_HINT
        if ("fire tv" in s || "firetv" in s) hints += TvProtocol.FIRE_TV_HINT
        // A TV brand is a hint, not proof that it runs one particular OS.
        if (Regex("\\b(devant|television|tv)\\b").containsMatchIn(s))
            hints += TvProtocol.UNKNOWN_TV
        return hints
    }
}

data class DeviceDescription(val name: String, val manufacturer: String, val model: String, val deviceType: String)

object SsdpResponse {
    /** Accept only HTTP(S) descriptor URLs from the same numeric local peer. */
    fun safeLocation(raw: String?, peerAddress: String): URI? = runCatching {
        val uri = URI(raw ?: return null)
        require(uri.scheme == "http" || uri.scheme == "https")
        require(uri.host == peerAddress)
        require(uri.userInfo == null && uri.fragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        require(uri.toASCIIString().length <= 1024)
        uri
    }.getOrNull()

    /** Copy only the advertised endpoint. Queries can carry tokens; omit them. */
    fun reportLocation(uri: URI): String = uri.toASCIIString().substringBefore('?') +
        (if (uri.rawQuery != null) " (query omitted)" else "")

    fun parse(raw: String): Map<String, String> {
        val lines = raw.lineSequence().toList()
        if (!lines.firstOrNull().orEmpty().startsWith("HTTP/1.1 200", ignoreCase = true)) return emptyMap()
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val i = line.indexOf(':')
            if (i > 0) headers.putIfAbsent(line.substring(0, i).trim().lowercase(Locale.ROOT), line.substring(i + 1).trim())
        }
        return headers
    }
}

fun mergeObservations(input: List<DeviceObservation>): List<DeviceObservation> =
    input.groupBy { it.address }.values.mapNotNull { observations ->
        val best = observations.maxBy { it.namePriority }
        val protocols = observations.flatMap { it.protocols }.toSet()
        if (protocols.isEmpty()) return@mapNotNull null
        best.copy(protocols = if (protocols.size > 1) protocols - TvProtocol.UNKNOWN_TV else protocols,
            evidence = observations.flatMap { it.evidence }.toSet(),
            ports = observations.flatMap { it.ports }.toSet(),
            descriptorLocations = observations.flatMap { it.descriptorLocations }.toSet(),
            identityKeys = observations.flatMap { it.identityKeys }.toSet())
    }.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.address }))
