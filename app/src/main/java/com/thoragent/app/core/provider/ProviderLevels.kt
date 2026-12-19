package com.thoragent.app.core.provider

/**
 * Pilihan sederhana ala Thor Agent untuk pengaturan provider.
 *
 * Nilai teknis tetap disimpan di profil, tetapi pengguna hanya memilih
 * Low / Medium / High. Medium adalah bawaan aman untuk profil baru.
 */
enum class ProviderLevel(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High")
}

object ProviderLevels {
    val DEFAULT: ProviderLevel = ProviderLevel.MEDIUM

    fun temperature(level: ProviderLevel): Double = when (level) {
        ProviderLevel.LOW -> 0.2
        ProviderLevel.MEDIUM -> 0.7
        ProviderLevel.HIGH -> 1.0
    }

    fun maxTokens(level: ProviderLevel): Int = when (level) {
        ProviderLevel.LOW -> 4096
        ProviderLevel.MEDIUM -> 8192
        ProviderLevel.HIGH -> 16384
    }

    fun temperatureLevel(value: Double): ProviderLevel = when {
        value.isNaN() -> DEFAULT
        value <= 0.45 -> ProviderLevel.LOW
        value <= 0.85 -> ProviderLevel.MEDIUM
        else -> ProviderLevel.HIGH
    }

    fun maxTokensLevel(value: Int): ProviderLevel = when {
        value <= 6144 -> ProviderLevel.LOW
        value <= 12288 -> ProviderLevel.MEDIUM
        else -> ProviderLevel.HIGH
    }

    /** Normalkan nilai lama/ekstrem ke nilai aman milik level terdekat. */
    fun normalizedTemperature(value: Double): Double =
        temperature(temperatureLevel(value))

    /** Normalkan batas lama/ekstrem ke nilai aman milik level terdekat. */
    fun normalizedMaxTokens(value: Int): Int =
        maxTokens(maxTokensLevel(value))
}
