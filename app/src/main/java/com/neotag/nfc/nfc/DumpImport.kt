package com.neotag.nfc.nfc

import android.content.Context
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TreeMap

/**
 * Nhập dump từ MIFARE Classic Tool (.mct chuẩn: "+Sector: N" + 32 hex/block)
 * và dump nhị phân thô (.bin: 320/1024/2048/4096 byte) của Flipper/Proxmark/Chameleon.
 */
object DumpImport {

    fun importBytes(ctx: Context, fileName: String, data: ByteArray): CardDump? {
        val name = fileName.substringBeforeLast('.').ifBlank { "Imported" }
        val text = runCatching { String(data, Charsets.UTF_8) }.getOrNull()
        val dump = if (text != null && text.contains("+Sector:")) parseMct(name, text)
        else parseBin(name, data)
        if (dump != null) DumpStore.save(ctx, dump)
        return dump
    }

    fun parseMct(name: String, text: String): CardDump? {
        val sectorMap = TreeMap<Int, MutableList<String>>()
        var cur = -1
        for (raw in text.lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if (t.startsWith("+Sector:")) {
                cur = t.removePrefix("+Sector:").trim().split(" ", "\t").firstOrNull()?.toIntOrNull() ?: -1
                if (cur >= 0) sectorMap.getOrPut(cur) { ArrayList() }
                continue
            }
            if (cur < 0) continue
            val clean = t.replace(" ", "").replace("\t", "")
            if (clean.length == 32 && clean.all { ch -> ch in '0'..'9' || ch in 'A'..'F' || ch in 'a'..'f' || ch == '-' }) {
                sectorMap[cur]?.add(if (clean.contains('-')) "" else clean.uppercase())
            }
        }
        if (sectorMap.isEmpty()) return null
        val maxSector = sectorMap.keys.maxOrNull() ?: return null
        val totalSectors = when {
            maxSector <= 4 -> 5
            maxSector >= 32 -> 40
            maxSector >= 16 -> 32
            else -> 16
        }
        return buildClassicDump(name, totalSectors, sectorMap)
    }

    fun parseBin(name: String, data: ByteArray): CardDump? {
        val totalSectors = when (data.size) {
            320 -> 5
            1024 -> 16
            2048 -> 32
            4096 -> 40
            else -> return null
        }
        val map = TreeMap<Int, MutableList<String>>()
        var off = 0
        for (s in 0 until totalSectors) {
            val cnt = if (totalSectors == 40 && s >= 32) 16 else 4
            val list = ArrayList<String>(cnt)
            for (b in 0 until cnt) {
                if (off + 16 > data.size) break
                list.add(Hex.bytesToHex(data.copyOfRange(off, off + 16)))
                off += 16
            }
            map[s] = list
        }
        return buildClassicDump(name, totalSectors, map)
    }

    private fun buildClassicDump(
        name: String,
        totalSectors: Int,
        map: TreeMap<Int, MutableList<String>>
    ): CardDump {
        val blocks = ArrayList<String>()
        val keysA = ArrayList<String>()
        val keysB = ArrayList<String>()
        var filled = 0
        for (s in 0 until totalSectors) {
            val cnt = if (totalSectors == 40 && s >= 32) 16 else 4
            val src = map[s] ?: emptyList()
            for (b in 0 until cnt) {
                val hex = src.getOrNull(b) ?: ""
                blocks.add(hex)
                if (hex.length == 32) filled++
            }
            val tr = blocks.getOrNull(blocks.size - 1) ?: ""
            if (tr.length == 32) {
                val b = Hex.hexToBytes(tr)
                keysA.add(Hex.bytesToHex(b.copyOfRange(0, 6)))
                keysB.add(Hex.bytesToHex(b.copyOfRange(10, 16)))
            } else {
                keysA.add("")
                keysB.add("")
            }
        }
        val b0 = blocks.getOrNull(0)?.takeIf { it.length == 32 }?.let { Hex.hexToBytes(it) }
        val uid = b0?.let { Hex.bytesToHex(it.copyOfRange(0, 4)) } ?: ""
        val sak = b0?.let { String.format("%02X", it[5].toInt() and 0xFF) } ?: ""
        val atqa = b0?.let { Hex.bytesToHex(it.copyOfRange(6, 8)) } ?: ""
        val type = when (totalSectors) {
            5 -> "MIFARE Classic Mini"
            16 -> "MIFARE Classic 1K"
            32 -> "MIFARE Classic 2K"
            else -> "MIFARE Classic 4K"
        }
        val ts = System.currentTimeMillis()
        val safeName = name.ifBlank { "Import " + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(ts)) }
        return CardDump(
            name = safeName,
            type = type,
            uid = uid,
            atqa = atqa,
            sak = sak,
            bytes = filled * 16,
            timestamp = ts,
            blocks = blocks,
            keysA = keysA,
            keysB = keysB
        )
    }
}
