package com.yeyofone.app.chat

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** SENT: the PBX accepted it. DELIVERED: the other app confirmed it. */
enum class TextStatus { SENDING, SENT, DELIVERED, FAILED, RECEIVED }

/** One stored chat message. [peer] is the other person's extension. */
data class StoredText(
    val id: String,
    val peer: String,
    val body: String,
    val atMillis: Long,
    val outgoing: Boolean,
    val status: TextStatus,
)

/** Chat history kept in one JSON file, written atomically, newest [MAX_PER_PEER] per person. */
class ChatStore(private val file: File) {
    fun load(): List<StoredText> = runCatching {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            val status = runCatching { TextStatus.valueOf(item.getString("status")) }.getOrNull() ?: return@mapNotNull null
            StoredText(
                id = item.getString("id"),
                peer = item.getString("peer"),
                body = item.getString("body"),
                atMillis = item.getLong("at"),
                outgoing = item.getBoolean("out"),
                status = status,
            )
        }
    }.getOrDefault(emptyList())

    fun save(messages: List<StoredText>) {
        val trimmed = messages.groupBy { it.peer }.values.flatMap { it.takeLast(MAX_PER_PEER) }.sortedBy { it.atMillis }
        val array = JSONArray()
        trimmed.forEach {
            array.put(
                JSONObject().put("id", it.id).put("peer", it.peer).put("body", it.body)
                    .put("at", it.atMillis).put("out", it.outgoing).put("status", it.status.name),
            )
        }
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.writeText(array.toString())
        if (!temporary.renameTo(file)) {
            file.delete()
            temporary.renameTo(file)
        }
    }

    companion object {
        const val MAX_PER_PEER = 500
    }
}
