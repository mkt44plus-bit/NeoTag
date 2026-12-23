package com.neotag.nfc.nfc

import android.content.Context
import com.neotag.nfc.util.Hex
import java.io.File

/**
 * Kho key MIFARE Classic.
 * - Bộ cơ bản (126 key phổ biến) + extended-std.keys (~2.477 key) + hotel-std.keys (24 key)
 *   lấy từ kho key cộng đồng của MIFARE Classic Tool (ikarus23) và Proxmark3/Flipper.
 * - Key người dùng: file .txt/.keys trong filesDir/keys (nhập từ UI) hoặc
 *   Android/data/com.neotag.nfc/files/keys/ (tương thích bản cũ).
 */
object KeyDictionary {

    const val BASE_ASSET = "default_key_file.mct"
    val EXTENDED_ASSETS = listOf("extended-std.keys", "hotel-std.keys")

    data class Status(val base: Int, val extended: Int, val custom: Int) {
        val total: Int get() = base + extended + custom
    }

    fun load(ctx: Context): List<String> {
        val set = LinkedHashSet<String>()
        set.addAll(readAsset(ctx, BASE_ASSET))
        for (a in EXTENDED_ASSETS) set.addAll(readAsset(ctx, a))
        for (f in customFiles(ctx)) {
            runCatching { parseKeys(f.readLines()).let { set.addAll(it) } }
        }
        // Fallback các key phổ biến nhất nếu asset lỗi
        set.add("FFFFFFFFFFFF")
        set.add("A0A1A2A3A4A5")
        set.add("000000000000")
        set.add("D3F7D3F7D3F7")
        set.add("B0B1B2B3B4B5")
        return set.toList()
    }

    fun status(ctx: Context): Status = Status(
        base = readAsset(ctx, BASE_ASSET).size,
        extended = EXTENDED_ASSETS.sumOf { readAsset(ctx, it).size },
        custom = customFiles(ctx).sumOf { f -> runCatching { parseKeys(f.readLines()).size }.getOrDefault(0) }
    )

    fun customFiles(ctx: Context): List<File> {
        val out = ArrayList<File>()
        val local = File(ctx.filesDir, "keys")
        local.listFiles()?.filter { it.isFile && it.extension.lowercase() in setOf("txt", "keys") }?.let { out.addAll(it) }
        // Tương thích bản cũ: Android/data/com.neotag.nfc/files/keys
        runCatching {
            ctx.getExternalFilesDir("keys")?.listFiles()
                ?.filter { it.isFile && it.extension.lowercase() in setOf("txt", "keys") }
                ?.let { out.addAll(it) }
        }
        return out.sortedBy { it.name }
    }

    /** Nhập nội dung file key người dùng (mỗi dòng 1 key, có thể kèm ghi chú). Trả về số key hợp lệ. */
    fun importKeys(ctx: Context, name: String, text: String): Int {
        val keys = parseKeys(text.lines())
        if (keys.isEmpty()) return 0
        val safe = name.replace(Regex("[^A-Za-z0-9_.-]+"), "_").take(40).ifEmpty { "custom" }
        val fileName = if (safe.endsWith(".txt", true) || safe.endsWith(".keys", true)) safe else "$safe.keys"
        val dir = File(ctx.filesDir, "keys").apply { mkdirs() }
        val body = buildString {
            append("# NeoTag custom key file — ").append(name).append('\n')
            for (k in keys) append(k).append('\n')
        }
        File(dir, fileName).writeText(body)
        return keys.size
    }

    fun deleteCustom(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

    private fun readAsset(ctx: Context, name: String): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            ctx.assets.open(name).bufferedReader().useLines { lines ->
                parseKeys(lines.toList()).forEach { out.add(it) }
            }
        }
        return out.toList()
    }

    private fun parseKeys(lines: Iterable<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in lines) {
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("//")) continue
            // Key là token đầu tiên (chuẩn key file của MCT), bỏ qua dòng mô tả.
            val token = t.split(" ", "\t", ",", ";").firstOrNull()?.trim()?.uppercase() ?: continue
            val key = token.removePrefix("0X")
            if (Hex.isValidKey(key)) out.add(key)
        }
        return out.toList()
    }
}
