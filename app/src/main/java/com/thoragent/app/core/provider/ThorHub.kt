package com.thoragent.app.core.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.booleanOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.NumberFormat
import java.util.Locale

/** Integrasi ThorHub: preset provider, saldo, dan identitas request Thor. */
object ThorHub {
    const val LABEL = "ThorHub"
    const val BASE_URL = "https://llm.thormarket.site/v1"
    const val PORTAL_URL = "https://llm.thormarket.site"
    const val TOPUP_URL = "https://llm.thormarket.site/beli/topup"
    const val USER_AGENT = "Thor-Agent"

    fun isThorHub(baseUrl: String): Boolean =
        baseUrl.trim().trimEnd('/').equals(BASE_URL, ignoreCase = true) ||
            baseUrl.trim().trimEnd('/').equals(PORTAL_URL, ignoreCase = true)

    data class Balance(
        val tokensUsed: Long?,
        val tokenLimit: Long?,
        val tokensRemaining: Long?,
        val keyDaysLeft: Long?,
        val isActive: Boolean?
    ) {
        fun lines(): List<String> {
            val out = mutableListOf<String>()
            if (tokensUsed != null && tokenLimit != null)
                out += "Terpakai: ${fmt(tokensUsed)} / ${fmt(tokenLimit)} token"
            if (tokensRemaining != null)
                out += "Sisa kuota: ${fmt(tokensRemaining)} token"
            if (keyDaysLeft != null)
                out += "Masa aktif key: $keyDaysLeft hari lagi"
            if (isActive == false)
                out += "Key sedang nonaktif — hubungi admin ThorHub."
            return out
        }
        private fun fmt(n: Long): String =
            NumberFormat.getIntegerInstance(Locale("id", "ID")).format(n)
    }

    /** Parse payload /portal/member/me: {"data": {...}} atau objek langsung. */
    fun parseBalance(body: String): Balance? = runCatching {
        val root = Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
        val data: JsonObject = (root["data"] as? JsonObject) ?: root
        fun long(key: String): Long? = data[key]?.jsonPrimitive?.longOrNull
        val limit = long("token_limit")
        val used = long("tokens_used")
        val remaining = long("tokens_remaining")
            ?: if (limit != null && used != null) maxOf(0L, limit - used) else null
        if (limit == null && used == null && remaining == null) null else Balance(
            tokensUsed = used,
            tokenLimit = limit,
            tokensRemaining = remaining,
            keyDaysLeft = long("key_days_left"),
            isActive = data["is_active"]?.jsonPrimitive?.booleanOrNull
        )
    }.getOrNull()

    suspend fun fetchBalance(ok: OkHttpClient, apiKey: String): Balance? =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) return@withContext null
            runCatching {
                val req = Request.Builder()
                    .url("$PORTAL_URL/portal/member/me")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    // Cloudflare menolak signature bawaan; perkenalkan diri sebagai Thor.
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()
                ok.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.string()?.let { parseBalance(it) }
                }
            }.getOrNull()
        }
}
