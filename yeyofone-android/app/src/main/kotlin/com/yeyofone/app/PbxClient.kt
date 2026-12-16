package com.yeyofone.app

import android.content.Context
import com.yeyofone.core.account.PbxKeyStore
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Client for the FusionPBX add-on (`/app/yeyofone/api.php`, see yeyofone-desktop/pbx). The user's
 * FusionPBX API key lives in [PbxKeyStore]; the add-on's address is a plain preference. Every call
 * blocks: run it off the main thread.
 */
object PbxClient {
    private const val PREFS = "yeyofone_pbx"
    private const val URL_KEY = "url"
    private const val TIMEOUT_MS = 15_000
    private const val MAX_BYTES = 50 * 1024 * 1024

    fun savedUrl(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(URL_KEY, "").orEmpty()

    fun configured(context: Context): Boolean = savedUrl(context).isNotEmpty() && PbxKeyStore.create(context).contains()

    /** Checks the address and key against the PBX, and keeps them only if it accepts them. */
    fun connect(context: Context, address: String, key: String): PbxReply {
        val endpoint = pbxEndpoint(address) ?: return PbxReply.Err(PbxError.NotConfigured)
        if (!validPbxKey(key)) return PbxReply.Err(PbxError.KeyRejected)
        val reply = parsePbxReply(post(endpoint, key.trim(), mapOf("action" to "me")))
        if (reply is PbxReply.Ok) {
            PbxKeyStore.create(context).save(key.trim().toCharArray())
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(URL_KEY, endpoint.toString()).apply()
        }
        return reply
    }

    fun disconnect(context: Context) {
        PbxKeyStore.create(context).delete()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(URL_KEY).apply()
    }

    fun call(context: Context, action: String, params: Map<String, String> = emptyMap()): PbxReply {
        val (endpoint, key) = target(context) ?: return PbxReply.Err(PbxError.NotConfigured)
        return parsePbxReply(post(endpoint, key, params + ("action" to action)))
    }

    /** One voicemail's audio, saved to the cache; null when it couldn't be fetched. */
    fun voicemailAudio(context: Context, uuid: String): java.io.File? {
        if (!isUuid(uuid)) return null
        val (endpoint, key) = target(context) ?: return null
        val response = post(endpoint, key, mapOf("action" to "voicemail_audio", "uuid" to uuid), binary = true) ?: return null
        val bytes = response.bytes
        if (response.status != 200 || bytes.size < 12) return null
        val isWav = String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF"
        val isMp3 = String(bytes, 0, 3, Charsets.ISO_8859_1) == "ID3" || (bytes[0] == 0xFF.toByte())
        if (!isWav && !isMp3) return null
        val dir = java.io.File(context.cacheDir, "pbx-voicemail").apply { mkdirs() }
        return java.io.File(dir, "$uuid.${if (isWav) "wav" else "mp3"}").apply { writeBytes(bytes) }
    }

    /** One fax as a PDF or TIFF in the cache (for sharing); null when it couldn't be fetched. */
    fun faxFile(context: Context, uuid: String): java.io.File? {
        if (!isUuid(uuid)) return null
        val (endpoint, key) = target(context) ?: return null
        val response = post(endpoint, key, mapOf("action" to "fax_file", "uuid" to uuid), binary = true) ?: return null
        val bytes = response.bytes
        if (response.status != 200 || bytes.size < 8) return null
        val extension = when {
            String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF" -> "pdf"
            String(bytes, 0, 2, Charsets.ISO_8859_1).let { it == "II" || it == "MM" } -> "tif"
            else -> return null
        }
        val dir = java.io.File(context.cacheDir, "pbx-fax").apply { mkdirs() }
        return java.io.File(dir, "fax-$uuid.$extension").apply { writeBytes(bytes) }
    }

    fun clearCache(context: Context) {
        java.io.File(context.cacheDir, "pbx-voicemail").deleteRecursively()
        java.io.File(context.cacheDir, "pbx-fax").deleteRecursively()
    }

    private fun target(context: Context): Pair<URL, String>? {
        val endpoint = pbxEndpoint(savedUrl(context)) ?: return null
        val chars = PbxKeyStore.create(context).read() ?: return null
        return try { endpoint to String(chars) } finally { chars.fill('\u0000') }
    }

    private class Response(val status: Int, val bytes: ByteArray)

    private fun parsePbxReply(response: Response?): PbxReply =
        if (response == null) PbxReply.Err(PbxError.Unreachable) else parsePbxReply(response.status, String(response.bytes, Charsets.UTF_8))

    private fun post(endpoint: URL, key: String, params: Map<String, String>, binary: Boolean = false): Response? {
        val connection = runCatching { endpoint.openConnection() as HttpURLConnection }.getOrNull() ?: return null
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val form = (mapOf("key" to key) + params).entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
            }
            connection.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            // FusionPBX redirects to its login page when the key is wrong.
            if (status in 300..399) return Response(status, ByteArray(0))
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { readBounded(it, if (binary) MAX_BYTES else 2 * 1024 * 1024) } ?: ByteArray(0)
            Response(status, bytes)
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > max) return ByteArray(0)
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
