package com.neotag.nfc.nfc

import android.content.Context
import com.neotag.nfc.util.Hex

/**
 * Từ điển key MIFARE Classic mặc định.
 * Danh sách key lấy từ project mã nguồn mở MIFARE Classic Tool (Apache-2.0, ikarus23).
 */
object KeyDictionary {

    fun load(ctx: Context): List<String> {
        val set = LinkedHashSet<String>()
        runCatching {
            ctx.assets.open("default_key_file.mct").bufferedReader().forEachLine { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEachLine
                val key = t.split(" ", "\t")[0].trim().uppercase()
                if (Hex.isValidKey(key)) set.add(key)
            }
        }
        // Key do người dùng bổ sung: Android/data/com.neotag.nfc/files/keys/*.txt (1 key/dòng)
        runCatching {
            val ext = ctx.getExternalFilesDir("keys")
            ext?.listFiles()?.filter { it.extension == "txt" }?.forEach { f ->
                f.readLines().forEach { line ->
                    val t = line.trim().uppercase()
                    if (Hex.isValidKey(t)) set.add(t)
                }
            }
        }
        // Fallback các key phổ biến nhất nếu asset lỗi
        set.add("FFFFFFFFFFFF")
        set.add("A0A1A2A3A4A5")
        set.add("000000000000")
        set.add("D3F7D3F7D3F7")
        set.add("B0B1B2B3B4B5")
        return set.toList()
    }
}
