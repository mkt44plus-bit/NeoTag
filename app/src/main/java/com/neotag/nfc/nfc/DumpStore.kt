package com.neotag.nfc.nfc

import android.content.Context
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DumpStore {

    fun dir(ctx: Context): File = File(ctx.filesDir, "dumps").apply { mkdirs() }

    fun list(ctx: Context): List<CardDump> =
        dir(ctx).listFiles()?.filter { it.extension == "json" }
            ?.mapNotNull { f -> runCatching { CardDump.fromJson(JSONObject(f.readText())) }.getOrNull() }
            ?.sortedByDescending { it.timestamp }
            ?: emptyList()

    fun save(ctx: Context, d: CardDump) =
        File(dir(ctx), d.id + ".json").writeText(d.toJson().toString())

    fun load(ctx: Context, id: String): CardDump? =
        File(dir(ctx), id + ".json").takeIf { it.exists() }
            ?.let { runCatching { CardDump.fromJson(JSONObject(it.readText())) }.getOrNull() }

    fun delete(ctx: Context, id: String) {
        File(dir(ctx), id + ".json").delete()
    }

    private fun unitHex(d: CardDump) = if (d.isUltralightDump) 8 else 32

    private fun nameFile(d: CardDump, ext: String): String {
        val safe = d.name.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(30).trim('_')
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(d.timestamp))
        val uidPart = d.uid.take(8).ifEmpty { "noid" }
        return "${safe}_${uidPart}_$ts.$ext"
    }

    /** File nhị phân thô (1K = 1024 bytes). Nạp được vào MCT/Flipper/Proxmark. */
    fun exportBin(ctx: Context, d: CardDump): File {
        val unit = unitHex(d)
        val data = d.blocks.fold(ByteArray(0)) { acc, s ->
            acc + (if (s.length == unit) Hex.hexToBytes(s) else ByteArray(unit / 2))
        }
        val f = File(dir(ctx), nameFile(d, "bin"))
        f.writeBytes(data)
        return f
    }

    fun exportJson(ctx: Context, d: CardDump): File {
        val f = File(dir(ctx), nameFile(d, "json"))
        f.writeText(d.toJson().toString(2))
        return f
    }

    /**
     * Export định dạng MIFARE Classic Tool (.mct dump) — chỉ áp dụng cho Classic.
     */
    fun exportMct(ctx: Context, d: CardDump): File {
        val f = File(dir(ctx), nameFile(d, "mct"))
        val sb = StringBuilder()
        sb.append("================= (NeoTag) Dump File =================\n")
        sb.append("Auth error: no\n")
        var blk = 0
        for (s in d.keysA.indices) {
            val cnt = sectorBlockCount(s, d.keysA.size)
            sb.append("= Sector: ").append(String.format(Locale.US, "0x%02X", s)).append(" =\n")
            sb.append("Key A: ").append(d.keysA[s].ifEmpty { "____________" }).append("\n")
            sb.append("Key B: ").append(d.keysB[s].ifEmpty { "____________" }).append("\n")
            sb.append("Data:\n")
            for (b in 0 until cnt) {
                val hex = d.blocks.getOrNull(blk) ?: ""
                sb.append("Block ").append(String.format(Locale.US, "%02d", blk)).append(": ")
                if (hex.length == 32) {
                    sb.append(Hex.hexToBytes(hex).joinToString(" ") { String.format("%02X", it) })
                } else {
                    sb.append("?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ??")
                }
                sb.append("\n")
                blk++
            }
        }
        f.writeText(sb.toString())
        return f
    }

    /**
     * Export .bin + JSON đóng gói cho Flipper Zero / Chameleon Ultra
     * (Chameleon Ultra nhận dump .bin qua app, Flipper nhận file JSON).
     */
    fun exportFlipperBin(ctx: Context, d: CardDump): File = exportBin(ctx, d)

    fun sectorBlockCount(sector: Int, total: Int): Int = when {
        total == 40 -> if (sector < 16) 4 else 16
        else -> 4
    }
}
