package com.geeameal.uniremote

import java.security.MessageDigest
import java.util.Locale

/**
 * Discovery identity is a convenience for local labels, not authentication.
 * Prefer advertised UUIDs over an IP that may change or be reassigned.
 * Store hashes so raw discovery identifiers need not be retained in preferences.
 */
internal object DiscoveryIdentity {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val compactUuid = Regex("[0-9a-f]{32}")

    fun ssdp(usn: String?): Set<String> {
        val value = usn?.substringBefore("::")?.trim()?.lowercase(Locale.ROOT) ?: return emptySet()
        if (!value.startsWith("uuid:")) return emptySet()
        val identifier = value.removePrefix("uuid:")
        return if (uuid.matches(identifier) || compactUuid.matches(identifier))
            setOf("upnp:" + identifier.replace("-", "")) else emptySet()
    }

    fun cast(service: String, id: String?): Set<String> {
        if (service.lowercase(Locale.ROOT).trimEnd('.') != "_googlecast._tcp") return emptySet()
        val identifier = id?.trim()?.lowercase(Locale.ROOT) ?: return emptySet()
        return if (uuid.matches(identifier) || compactUuid.matches(identifier))
            setOf("cast:" + identifier.replace("-", "")) else emptySet()
    }
}

internal object DeviceNaming {
    const val MAX_LENGTH = 60
    fun normalize(value: String): String = value.trim().filterNot { it.isISOControl() }.take(MAX_LENGTH).trim()

    fun defaultName(device: DeviceObservation): String =
        if (device.name.isBlank() || device.name == device.address) "TV at ${device.address}" else device.name

    fun keys(device: DeviceObservation): Set<String> {
        val identifiers = device.identityKeys.ifEmpty { setOf("address:" + device.address) }
        return identifiers.map { identifier ->
            MessageDigest.getInstance("SHA-256").digest(identifier.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        }.toSet()
    }

    // Refuse to guess when a merged discovery has conflicting saved names.
    fun alias(device: DeviceObservation, names: Map<String, String>): String? =
        keys(device).mapNotNull { names[it]?.takeIf(String::isNotBlank) }.distinct().singleOrNull()

    fun display(device: DeviceObservation, names: Map<String, String>): String =
        alias(device, names) ?: defaultName(device)

    fun change(device: DeviceObservation, value: String, names: Map<String, String>): Map<String, String> {
        val normalized = normalize(value)
        val updated = names.toMutableMap()
        keys(device).forEach { key ->
            if (normalized.isEmpty()) updated.remove(key) else updated[key] = normalized
        }
        return updated
    }
}
