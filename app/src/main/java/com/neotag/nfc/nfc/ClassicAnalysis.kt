package com.neotag.nfc.nfc

import com.neotag.nfc.util.Hex

/**
 * Các công cụ phân tích MIFARE Classic (tương đương MCT):
 * - Giải mã Access Conditions (C1/C2/C3) và quyền đọc/ghi từng block
 * - Nhận dạng & giải mã Value Block
 * - Kiểm tra BCC (Block Check Character)
 * - Chuyển hex sang ASCII
 */
object ClassicAnalysis {

    private val dataAccess = mapOf(
        "000" to "R: A|B · W: A|B · Inc: A|B · Dec: A|B",
        "010" to "R: A|B · W: never · Inc: never · Dec: never",
        "100" to "R: A|B · W: B · Inc: never · Dec: never",
        "110" to "R: A|B · W: B · Inc: B · Dec: A|B",
        "001" to "R: A|B · W: never · Inc: never · Dec: A|B",
        "011" to "R: B · W: B · Inc: never · Dec: never",
        "101" to "R: B · W: never · Inc: never · Dec: never",
        "111" to "R: never · W: never · Inc: never · Dec: never"
    )

    private val trailerAccess = mapOf(
        "000" to "KeyA: W never · Access: R A / W never · KeyB: R A / W A",
        "010" to "KeyA: W never · Access: R A / W never · KeyB: R A / W never",
        "100" to "KeyA: W never · Access: R A|B / W never · KeyB: R never / W never",
        "110" to "KeyA: W never · Access: R A|B / W B · KeyB: R never / W B",
        "001" to "TRANSPORT CONFIG · KeyA: W never · Access: R A / W A · KeyB: R A / W A",
        "011" to "KeyA: W B · Access: R A|B / W B · KeyB: R never / W never",
        "101" to "KeyA: W never · Access: R A|B / W never · KeyB: R never / W never",
        "111" to "KeyA: W never · Access: R A|B / W never · KeyB: R never / W never"
    )

    /** Trả về [c1c2c3] của group 0..3 từ 3 byte access (block trailer bytes 6..8). */
    fun accessCodes(trailer: ByteArray): List<String> {
        if (trailer.size < 9) return emptyList()
        val b6 = trailer[6].toInt() and 0xFF
        val b7 = trailer[7].toInt() and 0xFF
        val out = ArrayList<String>(4)
        for (g in 0..3) {
            val c1 = ((b6.inv() shr g) and 1)
            val c2 = ((b6.inv() shr (4 + g)) and 1)
            val c3 = ((b7.inv() shr g) and 1)
            out.add("$c1$c2$c3")
        }
        return out
    }

    /**
     * Mô tả access conditions của sector.
     * @param trailerHex block trailer (32 hex)
     * @param blocksInSector 4 hoặc 16
     */
    fun describeSector(trailerHex: String, blocksInSector: Int): List<String> {
        if (trailerHex.length != 32) return listOf("Access: không đọc được trailer")
        val tr = Hex.hexToBytes(trailerHex)
        val codes = accessCodes(tr)
        if (codes.size < 4) return emptyList()
        val out = ArrayList<String>()
        out.add("Access bits: " + codes.joinToString(" | ") + "  (C1C2C3 group 0..3)")
        for (b in 0 until blocksInSector) {
            if (b == blocksInSector - 1) {
                out.add("  Trailer [${codes[3]}]: " + (trailerAccess[codes[3]] ?: "?"))
            } else {
                // Sector 4 block: group = block (0,1,2). Sector 16 block: 0-4 → group 0, 5-9 → 1, 10-14 → 2.
                val g = if (blocksInSector == 4) b else b / 5
                out.add("  Block $b [${codes[g]}]: " + (dataAccess[codes[g]] ?: "?"))
            }
        }
        return out
    }

    /** Nếu block là value block hợp lệ, trả về "Value=... Addr=...". */
    fun decodeValueBlock(hex: String): String? {
        if (hex.length != 32) return null
        val b = Hex.hexToBytes(hex)
        val v0 = b.copyOfRange(0, 4)
        val v1 = b.copyOfRange(4, 8)
        val v2 = b.copyOfRange(8, 12)
        if (!v0.contentEquals(v2)) return null
        for (i in 0..3) if ((v0[i].toInt() xor 0xFF) != (v1[i].toInt() and 0xFF)) return null
        val addr = b[12].toInt() and 0xFF
        if (addr != (b[14].toInt() and 0xFF)) return null
        if ((addr xor 0xFF) != (b[13].toInt() and 0xFF)) return null
        if ((addr xor 0xFF) != (b[15].toInt() and 0xFF)) return null
        val value = (v0[0].toInt() and 0xFF) or ((v0[1].toInt() and 0xFF) shl 8) or
                ((v0[2].toInt() and 0xFF) shl 16) or ((v0[3].toInt() and 0xFF) shl 24)
        return "Value=$value (addr=$addr)"
    }

    /** Kiểm tra BCC của MIFARE Classic block 0 (byte 4 = XOR 4 byte UID). */
    fun checkClassicBcc(block0Hex: String): String? {
        if (block0Hex.length != 32) return null
        val b = Hex.hexToBytes(block0Hex)
        if (b[0].toInt() == 0 && b[1].toInt() == 0 && b[2].toInt() == 0 && b[3].toInt() == 0) return null
        var x = 0
        for (i in 0..3) x = x xor (b[i].toInt() and 0xFF)
        val stored = b[4].toInt() and 0xFF
        return if (x == stored) "BCC OK (0x${"%02X".format(stored)})"
        else "BCC SAI: tính 0x${"%02X".format(x)} ≠ lưu 0x${"%02X".format(stored)}"
    }

    fun ascii(hex: String): String {
        val b = runCatching { Hex.hexToBytes(hex) }.getOrNull() ?: return ""
        val sb = StringBuilder()
        for (x in b) {
            val c = x.toInt() and 0xFF
            sb.append(if (c in 32..126) c.toChar() else '.')
        }
        return sb.toString()
    }
}
