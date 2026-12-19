package com.thoragent.app.core.provider

import java.net.URI

/**
 * Nama tampilan provider otomatis — meniru `_auto_provider_name` Thor
 * Agent: pengguna custom provider cukup isi alamat + key, nama dibuatkan
 * dari host ("Lokal (localhost:11434)", "RunPod (xyz.runpod.io)").
 * Formulir tidak lagi meminta "Nama profil" yang membingungkan.
 */
object ProviderNames {

    fun autoName(baseUrl: String): String {
        val trimmed = baseUrl.trim()
        if (trimmed.isBlank()) return "Custom provider"
        val uri = runCatching {
            URI(if (trimmed.contains("://")) trimmed else "https://$trimmed")
        }.getOrNull()
        val host = uri?.host?.takeIf { it.isNotBlank() }
            ?: return "Custom provider"
        val port = uri.port.takeIf { it > 0 }
        val hostPort = if (port != null) "$host:$port" else host
        return when {
            host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" ->
                "Lokal ($hostPort)"
            host.endsWith(".runpod.io") || host.contains("runpod") ->
                "RunPod ($hostPort)"
            else -> host.removePrefix("api.").removePrefix("www.")
                .replaceFirstChar { it.uppercase() }
        }
    }

    /** Alamat ringkas untuk label kecil: "https://host/path/" -> "host/path". */
    fun shortUrl(baseUrl: String): String =
        baseUrl.trim()
            .removePrefix("https://").removePrefix("http://")
            .trimEnd('/')
}
