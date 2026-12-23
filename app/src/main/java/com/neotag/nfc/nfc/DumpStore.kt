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
     * Export định dạng MIFARE Classic Tool (.mct dump chuẩn):
     * mỗi sector bắt đầu bằng "+Sector: N", sau đó mỗi block 32 ký tự hex trên 1 dòng;
     * block không đọc được ghi bằng 32 dấu '-'. MCT/Flipper/Proxmark đều đọc được định dạng này.
     */
    fun exportMct(ctx: Context, d: CardDump): File {
        val f = File(dir(ctx), nameFile(d, "mct"))
        val sb = StringBuilder()
        var blk = 0
        for (s in d.keysA.indices) {
            val cnt = sectorBlockCount(s, d.keysA.size)
            sb.append("+Sector: ").append(s).append('\n')
            for (b in 0 until cnt) {
                val hex = d.blocks.getOrNull(blk) ?: ""
                if (hex.length == 32) sb.append(hex.uppercase(Locale.US)) else sb.append("--------------------------------")
                sb.append('\n')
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
        // MIFARE Classic 4K: 32 sector nhỏ (0..31, 4 block) + 8 sector lớn (32..39, 16 block)
        total == 40 && sector >= 32 -> 16
        else -> 4
    }
}
