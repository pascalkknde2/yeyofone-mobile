package com.yeyofone.app

import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** What the FusionPBX add-on says the signed-in user may do. */
data class PbxMe(
    val domain: String = "",
    val voicemail: Boolean = false,
    val voicemailDelete: Boolean = false,
    val ringGroups: Boolean = false,
    val ringGroupEdit: Boolean = false,
    val queues: Boolean = false,
    val fax: Boolean = false,
    val hotDesk: Boolean = false,
)

data class PbxVoicemail(val uuid: String, val mailbox: String, val epoch: Long, val callerName: String, val callerNumber: String, val seconds: Int, val heard: Boolean)
data class PbxDestination(val number: String, val delay: Int, val timeout: Int, val enabled: Boolean)
data class PbxRingGroup(val uuid: String, val name: String, val extension: String, val strategy: String, val enabled: Boolean, val destinations: List<PbxDestination>)
data class PbxAgent(val uuid: String, val name: String, val id: String, val status: String, val mine: Boolean)
data class PbxQueue(val uuid: String, val name: String, val extension: String, val strategy: String, val waiting: Int?, val agents: List<PbxAgent>)
data class PbxFaxFile(val uuid: String, val sent: Boolean, val type: String, val remote: String, val epoch: Long, val read: Boolean)
/** One of the user's extensions and the desk its calls also ring. */
data class PbxHotDesk(val extension: String, val signedIn: Boolean, val desks: List<String>)
data class PbxFaxBox(val uuid: String, val name: String, val extension: String, val files: List<PbxFaxFile>)

val PBX_AGENT_STATUSES = listOf("Available", "On Break", "Logged Out")

/** Why a PBX request didn't produce data. */
enum class PbxError { NotConfigured, KeyRejected, NotInstalled, Permission, NotFound, SwitchDown, Unreachable, MeetingsOff, Failed }

sealed interface PbxReply {
    data class Ok(val data: Any?) : PbxReply
    data class Err(val error: PbxError) : PbxReply
}

/** `https://<pbx>/app/yeyofone/api.php` from the PBX's address or that page's URL; HTTPS only. */
internal fun pbxEndpoint(input: String): URL? {
    val uri = runCatching { java.net.URI(input.trim()) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() != "https" || uri.host.isNullOrBlank()) return null
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
    val path = uri.rawPath.orEmpty()
    if (path != "" && path != "/" && path != PBX_API_PATH) return null
    val port = if (uri.port > 0) ":${uri.port}" else ""
    return runCatching { URL("https://${uri.host}$port$PBX_API_PATH") }.getOrNull()
}

internal const val PBX_API_PATH = "/app/yeyofone/api.php"

/** FusionPBX ignores API keys of 30 characters or fewer. */
internal fun validPbxKey(key: String): Boolean {
    val k = key.trim()
    return k.length in 31..128 && k.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }
}

internal fun isUuid(v: String) = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(v)

/** Reads the add-on's `{ "version": 1, "data": … }` reply. A rejected key gets FusionPBX's HTML login page. */
internal fun parsePbxReply(status: Int, body: String?): PbxReply {
    val json = body?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?: return PbxReply.Err(if (status == 404) PbxError.NotInstalled else PbxError.KeyRejected)
    if (json.optInt("version") != 1) return PbxReply.Err(PbxError.Failed)
    val data = json.opt("data")
    val error = (data as? JSONObject)?.optString("error")?.takeIf { it.isNotEmpty() }
    return when {
        status == 200 && error == null -> PbxReply.Ok(data)
        error == "permission" -> PbxReply.Err(PbxError.Permission)
        error == "not_found" || error == "audio_missing" -> PbxReply.Err(PbxError.NotFound)
        error == "switch_unavailable" -> PbxReply.Err(PbxError.SwitchDown)
        error == "meetings_not_set_up" -> PbxReply.Err(PbxError.MeetingsOff)
        else -> PbxReply.Err(PbxError.Failed)
    }
}

/** A pass into a video meeting room. */
data class PbxMeetingPass(val url: String, val token: String)

/** The same rule the PBX applies: starts with a letter or number, up to 40 characters. */
internal fun validRoomName(room: String) = Regex("^[\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,39}$").matches(room.trim())

/** The name without its extension: "Sam · 1005" is shown as "Sam". */
internal fun meetingBaseName(name: String) = name.substringBefore(" · ").trim()

/** Up to two capital letters for an avatar: "Sarah Ndion" is SN, "meet1005" is ME. */
internal fun meetingInitials(name: String): String {
    val words = meetingBaseName(name).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val letters = if (words.size > 1) "${words[0].first()}${words[1].first()}" else words.firstOrNull().orEmpty().take(2)
    return letters.uppercase().ifEmpty { "?" }
}

/** 04:25 for 265 seconds, 1:02:03 after an hour. */
internal fun meetingClock(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    val two = { n: Int -> n.toString().padStart(2, '0') }
    return if (s >= 3600) "${s / 3600}:${two(s / 60 % 60)}:${two(s % 60)}" else "${two(s / 60 % 60)}:${two(s % 60)}"
}

/** The add-on's meeting pass; the meeting server must be reached over TLS. */
internal fun parsePbxMeetingPass(data: Any?): PbxMeetingPass? {
    val json = data as? JSONObject ?: return null
    val url = json.optString("url")
    val token = json.optString("token")
    val secure = runCatching { java.net.URI(url) }.getOrNull()?.let { it.scheme == "wss" && !it.host.isNullOrBlank() } == true
    return if (secure && token.length <= 4096 && token.count { it == '.' } == 2) PbxMeetingPass(url, token) else null
}

private fun JSONObject.text(name: String, max: Int = 200) = optString(name, "").filter { !it.isISOControl() }.take(max)
private fun JSONArray.objects(limit: Int): List<JSONObject> = (0 until minOf(length(), limit)).mapNotNull { optJSONObject(it) }
private fun Any?.array(): JSONArray = this as? JSONArray ?: JSONArray()

internal fun parsePbxMe(data: Any?): PbxMe {
    val o = data as? JSONObject ?: return PbxMe()
    fun f(k: String) = o.optBoolean(k, false)
    return PbxMe(o.text("domain", 255), f("voicemail"), f("voicemailDelete"), f("ringGroups"), f("ringGroupEdit"), f("queues"), f("fax"), f("hotDesk"))
}

internal fun parseVoicemails(data: Any?): List<PbxVoicemail> = data.array().objects(200).mapNotNull {
    val uuid = it.text("uuid", 36)
    if (!isUuid(uuid)) null
    else PbxVoicemail(uuid, it.text("mailbox", 32), it.optLong("createdEpoch"), it.text("callerName", 80), it.text("callerNumber", 40), it.optInt("seconds"), it.text("status", 20) == "saved")
}

internal fun parseRingGroups(data: Any?): List<PbxRingGroup> = data.array().objects(200).map { g ->
    PbxRingGroup(
        g.text("uuid", 36), g.text("name", 80), g.text("extension", 32), g.text("strategy", 40), g.optBoolean("enabled", true),
        g.optJSONArray("destinations").array().objects(100).map { PbxDestination(it.text("number", 40), it.optInt("delay"), it.optInt("timeout"), it.optBoolean("enabled", true)) },
    )
}

internal fun parseQueues(data: Any?): List<PbxQueue> = data.array().objects(100).map { q ->
    PbxQueue(
        q.text("uuid", 36), q.text("name", 80), q.text("extension", 32), q.text("strategy", 40),
        if (q.has("waiting") && !q.isNull("waiting")) q.optInt("waiting") else null,
        q.optJSONArray("agents").array().objects(200).map { PbxAgent(it.text("uuid", 36), it.text("name", 80), it.text("id", 32), it.text("status", 24), it.optBoolean("mine", false)) },
    )
}

internal fun parseFaxes(data: Any?): List<PbxFaxBox> = data.array().objects(100).map { f ->
    PbxFaxBox(
        f.text("uuid", 36), f.text("name", 80), f.text("extension", 32),
        f.optJSONArray("files").array().objects(100).map {
            PbxFaxFile(it.text("uuid", 36), it.text("direction", 10) == "sent", it.text("type", 8), it.text("remote", 80), it.optLong("epoch"), it.optBoolean("read", false))
        },
    )
}

/** A desk is an extension or phone number: digits, and * for feature codes. */
internal fun validDesk(desk: String, own: String = ""): Boolean = Regex("^[*0-9]{2,32}$").matches(desk) && desk != own

internal fun parseHotDesk(data: Any?): List<PbxHotDesk> = data.array().objects(50).map { e ->
    PbxHotDesk(
        e.text("extension", 32), e.optBoolean("signedIn", false),
        e.optJSONArray("destinations").array().objects(10).map { it.text("number", 40) }.filter { it.isNotEmpty() },
    )
}

/** The longest chat message, in characters. */
internal const val MEETING_CHAT_MAX = 500

/** A message ready to send: trimmed and cut to the limit, or null when there is nothing to say. */
internal fun meetingChatText(raw: String): String? {
    val text = raw.trim()
    val cut = if (text.codePointCount(0, text.length) > MEETING_CHAT_MAX) text.substring(0, text.offsetByCodePoints(0, MEETING_CHAT_MAX)) else text
    return cut.ifEmpty { null }
}

/** What arrived on the chat channel, or null when it is empty or not text. */
internal fun meetingChatReceived(bytes: ByteArray): String? = try {
    meetingChatText(
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString(),
    )
} catch (_: java.nio.charset.CharacterCodingException) {
    null
}

/** What arrived on the hand channel: true for a raised hand, false for a lowered one, null for anything else. */
internal fun meetingHandReceived(bytes: ByteArray): Boolean? = when {
    bytes.size != 1 -> null
    bytes[0] == '1'.code.toByte() -> true
    bytes[0] == '0'.code.toByte() -> false
    else -> null
}

/** The longest announced name, in characters. */
internal const val MEETING_NAME_MAX = 60

/** A name ready to announce: trimmed and cut to the limit, or null when it is empty. */
internal fun meetingNameText(raw: String): String? {
    val text = raw.trim()
    val cut = if (text.codePointCount(0, text.length) > MEETING_NAME_MAX) text.substring(0, text.offsetByCodePoints(0, MEETING_NAME_MAX)) else text
    return cut.ifEmpty { null }
}

/** What arrived on the name channel, or null when it is empty or not text. */
internal fun meetingNameReceived(bytes: ByteArray): String? = try {
    meetingNameText(
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString(),
    )
} catch (_: java.nio.charset.CharacterCodingException) {
    null
}

/** The name to show: the announced one, else the participant's own, without its extension. */
internal fun meetingShownName(announced: String?, own: String): String =
    meetingBaseName(announced.orEmpty()).ifEmpty { meetingBaseName(own) }
/** The longest private note, in characters. */
internal const val MEETING_NOTES_MAX = 20000

/** Where a room's private notes are kept: the same name rule the PBX uses for the room. */
internal fun meetingNotesKey(room: String) = "notes." + room.trim().lowercase()

/** Notes cut to the limit. */
internal fun meetingClipNotes(text: String): String =
    if (text.codePointCount(0, text.length) > MEETING_NOTES_MAX) text.substring(0, text.offsetByCodePoints(0, MEETING_NOTES_MAX)) else text
