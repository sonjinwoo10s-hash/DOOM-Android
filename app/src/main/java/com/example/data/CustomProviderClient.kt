package com.example.data

import com.example.security.SecretVault
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ProviderTestResult(
    val ok: Boolean,
    val httpStatus: Int,
    val latencyMs: Long,
    val message: String
)

data class CloudPlanResponse(
    val rawJson: String,
    val latencyMs: Long,
    val providerName: String
)

fun interface HostResolver {
    fun resolveAll(host: String): List<InetAddress>
}

class SystemHostResolver : HostResolver {
    override fun resolveAll(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

fun interface ConnectionFactory {
    fun open(url: String): HttpURLConnection
}

/**
 * OpenAI-compatible & local-network (Ollama / LM Studio / llama.cpp server) HTTP client.
 * Strictly limited to converting complex natural-language instructions into validated JSON
 * execution plans. Never receives shell access or direct Android execution rights.
 *
 * Security hardening:
 * - Disables automatic HTTP redirects (`instanceFollowRedirects = false`) and rejects redirects
 *   so API keys and prompts cannot leak to untrusted or redirected origins.
 * - Blocks link-local, cloud metadata (IPv4 169.254.0.0/16, IPv6 fd00:ec2::254, fe80::/10,
 *   IPv4-mapped IPv6 ::ffff:169.254.169.254), unspecified, and multicast targets in ALL modes.
 * - For remote providers (`allowLocalHttp == false`), resolves DNS and rejects private, loopback,
 *   link-local, and metadata IPs.
 * - Revalidates host resolution immediately prior to opening each network connection.
 *
 * Note: Full OS-level DNS-pinning against TOCTOU rebinding inside HttpURLConnection sockets is
 * not guaranteed by standard java.net.HttpURLConnection without a custom SSL/SocketFactory.
 */
class CustomProviderClient(
    private val vault: SecretVault,
    private val hostResolver: HostResolver = SystemHostResolver(),
    private val connectionFactory: ConnectionFactory = ConnectionFactory { URL(it).openConnection() as HttpURLConnection }
) {

    fun validateBaseUrl(rawUrl: String, allowLocalHttp: Boolean, resolveDns: Boolean = true): Result<String> {
        val cleaned = rawUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) return Result.failure(IllegalArgumentException("Base URL is required."))
        val uri = runCatching { URI(cleaned) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid base URL format."))
        val scheme = uri.scheme?.lowercase().orEmpty()
        val rawHost = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]").orEmpty()
        if (rawHost.isEmpty()) return Result.failure(IllegalArgumentException("Base URL must include a hostname."))

        if (scheme != "https" && !(scheme == "http" && allowLocalHttp)) {
            return Result.failure(
                IllegalArgumentException("HTTPS is required. Enable 'Allow local HTTP' only for private LAN/localhost servers.")
            )
        }

        if (isBlockedMetadataHostname(rawHost)) {
            return Result.failure(SecurityException("Cloud metadata endpoints are blocked for security."))
        }

        // Literal IP check works even when resolveDns == false.
        val literalAddr = parseIpLiteralOrNull(rawHost)
        if (literalAddr != null) {
            validateAddress(literalAddr, scheme, allowLocalHttp).onFailure { return Result.failure(it) }
        } else if (resolveDns) {
            val resolved = runCatching { hostResolver.resolveAll(rawHost) }.getOrNull().orEmpty()
            if (resolved.isEmpty()) {
                if (scheme == "http" && allowLocalHttp && !isExplicitLoopbackHost(rawHost)) {
                    return Result.failure(IllegalArgumentException("Plain HTTP host '$rawHost' could not be verified as loopback or private LAN."))
                }
                return Result.failure(IllegalArgumentException("Unable to resolve host '$rawHost'."))
            }
            for (addr in resolved) {
                validateAddress(addr, scheme, allowLocalHttp).onFailure { return Result.failure(it) }
            }
        } else if (scheme == "http" && allowLocalHttp && !isExplicitLoopbackHost(rawHost)) {
            return Result.failure(IllegalArgumentException("Plain HTTP is only permitted for localhost or private LAN addresses."))
        }

        return Result.success(cleaned)
    }

    private fun validateAddress(addr: InetAddress, scheme: String, allowLocalHttp: Boolean): Result<Unit> {
        val unwrapped = unwrapIpv4Mapped(addr)
        if (isAlwaysBlockedAddress(unwrapped)) {
            return Result.failure(SecurityException("Blocked unsafe destination IP (${unwrapped.hostAddress}): link-local, metadata, multicast, or unspecified."))
        }
        val isPrivateOrLoopback = unwrapped.isLoopbackAddress || unwrapped.isSiteLocalAddress || isUniqueLocalIpv6(unwrapped)
        if (allowLocalHttp && scheme == "http") {
            if (!isPrivateOrLoopback) {
                return Result.failure(SecurityException("Plain HTTP is only permitted for loopback or private LAN addresses (blocked ${unwrapped.hostAddress})."))
            }
        } else {
            // Remote provider mode (or HTTPS without local LAN opt-in): reject private/loopback/internal SSRF targets.
            if (isPrivateOrLoopback && !allowLocalHttp) {
                return Result.failure(SecurityException("Remote provider cannot target private or loopback address (${unwrapped.hostAddress})."))
            }
        }
        return Result.success(Unit)
    }

    private fun isBlockedMetadataHostname(host: String): Boolean {
        return host == "metadata.google.internal" ||
            host == "metadata" ||
            host == "instance-data" ||
            host.endsWith(".metadata.google.internal")
    }

    private fun isExplicitLoopbackHost(host: String): Boolean {
        return host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1"
    }

    private fun parseIpLiteralOrNull(host: String): InetAddress? {
        val looksLikeIpv4 = host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        val looksLikeIpv6 = host.contains(':')
        if (!looksLikeIpv4 && !looksLikeIpv6) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }

    private fun unwrapIpv4Mapped(addr: InetAddress): InetAddress {
        if (addr is Inet6Address) {
            val bytes = addr.address
            if (bytes.size == 16) {
                val isMappedPrefix = (0..9).all { bytes[it].toInt() == 0 } &&
                    bytes[10] == 0xFF.toByte() &&
                    bytes[11] == 0xFF.toByte()
                if (isMappedPrefix) {
                    return InetAddress.getByAddress(bytes.copyOfRange(12, 16))
                }
            }
        }
        return addr
    }

    private fun isUniqueLocalIpv6(addr: InetAddress): Boolean {
        if (addr !is Inet6Address) return false
        val first = addr.address[0].toInt() and 0xFF
        return (first and 0xFE) == 0xFC // fc00::/7
    }

    private fun isAlwaysBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) return true
        if (addr is Inet4Address) {
            val b0 = addr.address[0].toInt() and 0xFF
            val b1 = addr.address[1].toInt() and 0xFF
            if (b0 == 169 && b1 == 254) return true // 169.254.0.0/16 (AWS/GCP/Azure metadata)
            if (b0 == 0) return true                  // 0.0.0.0/8
        }
        if (addr is Inet6Address) {
            val bytes = addr.address
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // Block AWS EC2 IPv6 metadata address fd00:ec2::254
            val isAwsV6Meta = b0 == 0xFD && b1 == 0x00 &&
                bytes[2] == 0x0E.toByte() && bytes[3] == 0xC2.toByte() &&
                (4..13).all { bytes[it].toInt() == 0 } &&
                bytes[14] == 0x02.toByte() && bytes[15] == 0x54.toByte()
            if (isAwsV6Meta) return true
            // Block link-local fe80::/10 explicitly
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
        }
        return false
    }

    suspend fun testConnection(provider: ProviderEntity): ProviderTestResult = withContext(Dispatchers.IO) {
        val validUrl = validateBaseUrl(provider.baseUrl, provider.allowLocalHttp, resolveDns = true)
            .getOrElse { return@withContext ProviderTestResult(false, 0, 0L, it.message ?: "Invalid URL") }

        val apiKey = runCatching {
            if (provider.encryptedApiKey.isNotBlank()) vault.decrypt(provider.encryptedApiKey) else ""
        }.getOrElse {
            return@withContext ProviderTestResult(false, 0, 0L, "Failed to decrypt stored API key.")
        }

        val start = System.currentTimeMillis()
        try {
            val endpoint = buildChatEndpoint(validUrl, provider.compatibilityMode)
            // Revalidate immediately before opening the connection.
            validateBaseUrl(endpoint, provider.allowLocalHttp, resolveDns = true)
                .getOrElse { return@withContext ProviderTestResult(false, 0, 0L, it.message ?: "Blocked destination") }

            val payload = if (provider.compatibilityMode == "ollama") {
                JSONObject()
                    .put("model", provider.modelId.trim())
                    .put("stream", false)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with OK.")))
            } else {
                JSONObject()
                    .put("model", provider.modelId.trim())
                    .put("max_tokens", 12)
                    .put("temperature", 0)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with OK.")))
            }

            val conn = openConnection(endpoint, apiKey, provider.timeoutSec.coerceIn(5, 60))
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val latency = System.currentTimeMillis() - start
            if (isRedirectCode(code)) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                return@withContext ProviderTestResult(
                    false, code, latency,
                    "Blocked HTTP $code redirect${if (loc.isNotBlank()) " to ${sanitizeLocationForMessage(loc)}" else ""} (prevents SSRF / key leakage)."
                )
            }
            val body = readBody(conn, code)
            conn.disconnect()

            if (code in 200..299) {
                ProviderTestResult(true, code, latency, "HTTP $code · OK (${latency}ms)")
            } else {
                ProviderTestResult(false, code, latency, "HTTP $code · ${extractErrorSnippet(body)}")
            }
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - start
            ProviderTestResult(false, 0, latency, e.localizedMessage ?: "Connection failed.")
        }
    }

    suspend fun requestStructuredPlan(
        provider: ProviderEntity,
        userCommand: String,
        contactNamesHint: List<String>
    ): Result<CloudPlanResponse> = withContext(Dispatchers.IO) {
        val validUrl = validateBaseUrl(provider.baseUrl, provider.allowLocalHttp, resolveDns = true)
            .getOrElse { return@withContext Result.failure(it) }

        val apiKey = runCatching {
            if (provider.encryptedApiKey.isNotBlank()) vault.decrypt(provider.encryptedApiKey) else ""
        }.getOrElse { return@withContext Result.failure(SecurityException("Could not decrypt API key.")) }

        val start = System.currentTimeMillis()
        try {
            val endpoint = buildChatEndpoint(validUrl, provider.compatibilityMode)
            // Connection-time revalidation.
            validateBaseUrl(endpoint, provider.allowLocalHttp, resolveDns = true)
                .getOrElse { return@withContext Result.failure(it) }

            val systemPrompt = buildPlannerSystemPrompt(contactNamesHint)
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userCommand.trim().take(2000)))

            val payload = JSONObject()
                .put("model", provider.modelId.trim())
                .put("temperature", 0.1)
                .put("messages", messages)

            if (provider.compatibilityMode == "ollama") {
                payload.put("stream", false)
                payload.put("format", "json")
            } else {
                payload.put("max_tokens", provider.maxTokens.coerceIn(256, 4096))
            }

            val conn = openConnection(endpoint, apiKey, provider.timeoutSec.coerceIn(10, 90))
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val latency = System.currentTimeMillis() - start
            if (isRedirectCode(code)) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                return@withContext Result.failure(
                    SecurityException(
                        "Blocked HTTP $code redirect${if (loc.isNotBlank()) " to ${sanitizeLocationForMessage(loc)}" else ""} to prevent SSRF or API key leakage."
                    )
                )
            }
            val body = readBody(conn, code)
            conn.disconnect()

            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("Provider HTTP $code: ${extractErrorSnippet(body)}")
                )
            }

            val content = extractAssistantText(body, provider.compatibilityMode)
                ?: return@withContext Result.failure(IllegalStateException("Provider returned empty plan content."))
            Result.success(CloudPlanResponse(rawJson = content, latencyMs = latency, providerName = provider.name))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun isRedirectCode(code: Int): Boolean = code in setOf(301, 302, 303, 307, 308)

    private fun sanitizeLocationForMessage(location: String): String {
        val uri = runCatching { URI(location) }.getOrNull()
        return if (uri?.scheme != null && uri.host != null) {
            "${uri.scheme}://${uri.host}"
        } else {
            location.take(60)
        }
    }

    private fun buildChatEndpoint(baseUrl: String, mode: String): String {
        return when (mode) {
            "ollama" -> if (baseUrl.endsWith("/api/chat")) baseUrl else "$baseUrl/api/chat"
            else -> when {
                baseUrl.endsWith("/chat/completions") -> baseUrl
                baseUrl.endsWith("/v1") -> "$baseUrl/chat/completions"
                else -> "$baseUrl/v1/chat/completions"
            }
        }
    }

    private fun openConnection(endpoint: String, apiKey: String, timeoutSec: Int): HttpURLConnection {
        return connectionFactory.open(endpoint).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false // Never follow redirects automatically; prevents key leakage & SSRF.
            connectTimeout = timeoutSec * 1000
            readTimeout = timeoutSec * 1000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
        }
    }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream ?: return ""
        return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
    }

    private fun extractAssistantText(body: String, mode: String): String? {
        return runCatching {
            val root = JSONObject(body)
            if (mode == "ollama") {
                root.optJSONObject("message")?.optString("content")?.takeIf { it.isNotBlank() }
                    ?: root.optString("response").takeIf { it.isNotBlank() }
            } else {
                val choices = root.optJSONArray("choices") ?: return null
                val first = choices.optJSONObject(0) ?: return null
                first.optJSONObject("message")?.optString("content")?.takeIf { it.isNotBlank() }
                    ?: first.optString("text").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun extractErrorSnippet(body: String): String {
        val parsed = runCatching {
            val root = JSONObject(body)
            root.optJSONObject("error")?.optString("message")
                ?: root.optString("error")
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return (parsed ?: body).replace(Regex("\\s+"), " ").trim().take(120)
    }

    companion object {
        fun buildPlannerSystemPrompt(contactNamesHint: List<String>): String {
            val contacts = if (contactNamesHint.isEmpty()) "none" else contactNamesHint.take(20).joinToString(", ")
            return """
You are Doctor Doom's planning parser ONLY. You DO NOT control the device directly.
Convert the user's Arabic, Egyptian Arabic, English, or mixed command into ONE strict JSON object with NO markdown fences.

Allowed actions ONLY:
- open_app: {"app": "<name or package>"}
- open_url: {"url": "https://..."}
- youtube_search: {"query": "<text>"}
- open_settings: {"section": "wifi|bluetooth|sound|display|battery|apps|accessibility|general"}
- send_message: {"recipient": "<name or phone>", "message": "<text>", "channel": "whatsapp"}
- send_group_message: {"group": "<group name>", "message": "<text>", "channel": "whatsapp"}
- read_screen: {}
- click_text: {"text": "<visible text>"}
- type_text: {"text": "<text>"}
- scroll: {"direction": "down|up"}
- navigate: {"target": "back|home|recents"}
- wait: {"seconds": 1..10}
- device_status: {}
- weather_briefing: {"city": "<optional city>"}
- save_memory: {"category": "notes|preferences|projects|relationships|identity|wishes", "key": "<short>", "value": "<text>"}
- speak: {"text": "<short spoken reply matching user language>"}

Known saved contact/group labels: $contacts

Strict rules:
- Output ONLY valid JSON: {"summary":"<short>","reply":"<short user-language reply>","steps":[{"action":"<allowed>","description":"<short>","params":{...}}]}
- Max 12 steps.
- Never output shell commands, passwords, payments, OTPs, CAPTCHA bypass, or unsupported actions.
- If the request is ambiguous or just a question, return steps with only [{"action":"speak","description":"Answer","params":{"text":"..."}}].
            """.trimIndent()
        }
    }
}
