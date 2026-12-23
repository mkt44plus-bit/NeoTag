package com.neotag.nfc.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class CardDump(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: String,
    val uid: String,
    val atqa: String,
    val sak: String,
    val bytes: Int,
    val timestamp: Long,
    val blocks: MutableList<String>,
    val keysA: MutableList<String>,
    val keysB: MutableList<String>,
    val ndef: String = ""
) {
    val sectorCount: Int get() = keysA.size
    val blockCount: Int get() = blocks.size
    val isUltralightDump: Boolean get() = type.contains("Ultra") || type.contains("NTAG")
    val isClassicDump: Boolean get() = !isUltralightDump && keysA.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("type", type)
        put("uid", uid)
        put("atqa", atqa)
        put("sak", sak)
        put("bytes", bytes)
        put("timestamp", timestamp)
        put("blocks", JSONArray(blocks))
        put("keysA", JSONArray(keysA))
        put("keysB", JSONArray(keysB))
        put("ndef", ndef)
    }

    companion object {
        fun fromJson(o: JSONObject): CardDump {
            fun arr(name: String): MutableList<String> {
                val a = o.optJSONArray(name) ?: JSONArray()
                return (0 until a.length()).map { a.optString(it) }.toMutableList()
            }
            return CardDump(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name", "Thẻ không tên"),
                type = o.optString("type", "?"),
                uid = o.optString("uid", ""),
                atqa = o.optString("atqa", ""),
                sak = o.optString("sak", ""),
                bytes = o.optInt("bytes", 0),
                timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                blocks = arr("blocks"),
                keysA = arr("keysA"),
                keysB = arr("keysB"),
                ndef = o.optString("ndef", "")
            )
        }
    }
}
