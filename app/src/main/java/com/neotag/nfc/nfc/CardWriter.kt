package com.neotag.nfc.nfc

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.NfcA
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex

/**
 * Ghi dump sang thẻ khác (thẻ trắng / thẻ ma).
 *
 * - Thẻ ma Gen1A/CUID: cho phép ghi block 0 (UID) qua backdoor (40/43).
 * - Thẻ thường: chỉ ghi được data + key (không đổi UID).
 *
 * Tham khảo kỹ thuật backdoor Gen1A từ cộng đồng NFC mã nguồn mở
 * (Proxmark3 / Flipper Zero / ChameleonUltra firmware).
 */
object CardWriter {

    interface Listener {
        fun onLog(msg: String)
        fun onProgress(done: Int, total: Int)
    }

    /** Hàng đợi "sao chép": set từ ScanFragment/CardDetailActivity, tiêu thụ khi quét thẻ đích. */
    object WriteQueue {
        @Volatile var pending: CardDump? = null
        @Volatile var withUid: Boolean = false
        @Volatile var withKeys: Boolean = true
        /** Chế độ WIPE: thẻ tiếp theo được quét sẽ bị xoá sạch (không cần dump nguồn). */
        @Volatile var wipeMode: Boolean = false
    }

    /**
     * Xoá sạch thẻ MIFARE Classic: data về 0x00, trailer về cấu hình xuất xưởng
     * (Key A/B = FFFFFFFFFFFF, access = FF0780, GPB = 0x69).
     * Chỉ động được vào sector có key nằm trong từ điển (hoặc key đã biết).
     */
    fun wipeClassic(target: Tag, keys: List<String>, listener: Listener): String {
        val mfc = MifareClassic.get(target) ?: return "Thẻ không phải MIFARE Classic"
        var wiped = 0
        var skipped = 0
        try {
            mfc.connect()
            val transportTrailer = byteArrayOf(
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0x07.toByte(), 0x80.toByte(),
                0x69.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte()
            )
            val zeros = ByteArray(16)
            listener.onProgress(0, mfc.sectorCount)
            for (s in 0 until mfc.sectorCount) {
                var auth: ByteArray? = null
                for (k in keys) {
                    val kb = Hex.hexToBytes(k)
                    if (runCatching { mfc.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) {
                        auth = kb; break
                    }
                }
                if (auth == null) {
                    for (k in keys) {
                        val kb = Hex.hexToBytes(k)
                        if (runCatching { mfc.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) {
                            auth = kb; break
                        }
                    }
                }
                if (auth == null) {
                    listener.onLog("✗ Sector $s: không có key — bỏ qua (sector này giữ nguyên)")
                    skipped++
                    listener.onProgress(s + 1, mfc.sectorCount)
                    continue
                }
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                for (b in 0 until cnt - 1) {
                    runCatching { mfc.writeBlock(start + b, zeros) }
                }
                runCatching { mfc.writeBlock(start + cnt - 1, transportTrailer) }
                wiped++
                listener.onLog("✓ Sector $s: đã xoá + trả key mặc định")
                listener.onProgress(s + 1, mfc.sectorCount)
            }
        } catch (e: Exception) {
            return "Lỗi: ${e.message} (đã xoá được $wiped sector)"
        } finally {
            runCatching { mfc.close() }
        }
        return "Xoá xong $wiped sector về cấu hình xuất xưởng. Bỏ qua: $skipped sector (không có key)."
    }

    fun writeClassic(
        target: Tag,
        src: CardDump,
        writeUid: Boolean,
        writeKeys: Boolean,
        keys: List<String>,
        listener: Listener
    ): String {
        val mfc = MifareClassic.get(target) ?: return "Thẻ đích không phải MIFARE Classic"
        val sb = StringBuilder()
        var okBlocks = 0
        var failBlocks = 0
        var okSectors = 0
        var failSectors = 0
        try {
            mfc.connect()
            if (writeUid && src.blocks.isNotEmpty()) {
                val block0 = src.blocks[0]
                if (block0.length == 32) {
                    val ok0 = tryWriteGen1aBlock0(target, Hex.hexToBytes(block0))
                    if (ok0) {
                        sb.append("✓ Block 0 (UID): đã ghi qua backdoor Gen1A\n")
                        listener.onLog("✓ UID đã ghi sang thẻ ma")
                    } else {
                        sb.append("✗ Block 0 (UID): thất bại — thẻ đích không phải thẻ ma Gen1A/CUID, hoặc máy không hỗ trợ raw NFC\n")
                        listener.onLog("✗ Ghi UID thất bại (thẻ thường chỉ ghi được data)")
                    }
                }
            }
            val sectors = minOf(mfc.sectorCount, src.keysA.size)
            listener.onProgress(0, sectors)
            for (s in 0 until sectors) {
                val auth = findAuth(mfc, s, keys, src)
                if (auth == null) {
                    listener.onLog("✗ Sector $s: không mở được khóa trên thẻ đích")
                    failSectors++
                    listener.onProgress(s + 1, sectors)
                    continue
                }
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                var wrote = true
                for (b in 0 until cnt) {
                    val idx = start + b
                    if (idx == 0) continue // block 0 xử lý riêng
                    val hex = src.blocks.getOrNull(start + b) ?: continue
                    if (hex.length != 32) continue
                    val isTrailer = (b == cnt - 1)
                    if (isTrailer) {
                        if (!writeKeys) continue
                        // Chỉ ghi trailer khi biết chắc key nguồn, tránh kẹt thẻ đích
                        val ka = src.keysA.getOrNull(s)
                        val kb = src.keysB.getOrNull(s)
                        if (ka.isNullOrEmpty() || kb.isNullOrEmpty()) continue
                    }
                    val r = runCatching { mfc.writeBlock(idx, Hex.hexToBytes(hex)) }
                    if (r.isSuccess) okBlocks++ else {
                        failBlocks++
                        wrote = false
                    }
                }
                if (wrote) okSectors++ else failSectors++
                listener.onLog("Sector $s: ${if (wrote) "✓" else "△ có block lỗi"}")
                listener.onProgress(s + 1, sectors)
            }
        } catch (e: Exception) {
            sb.append("Lỗi: ").append(e.message).append("\n")
        } finally {
            runCatching { mfc.close() }
        }
        sb.append("Kết quả: OK ").append(okBlocks).append(" block / lỗi ").append(failBlocks)
            .append(" block (").append(okSectors).append(" sector OK)\n")
        return sb.toString()
    }

    fun writeUltralight(target: Tag, src: CardDump, listener: Listener): String {
        val ul = MifareUltralight.get(target) ?: return "Thẻ đích không phải MIFARE Ultralight"
        var ok = 0
        var fail = 0
        try {
            ul.connect()
            for (i in 4 until src.blocks.size) {
                val hex = src.blocks[i]
                if (hex.length != 8) continue
                val r = runCatching { ul.writePage(i, Hex.hexToBytes(hex)) }
                if (r.isSuccess) ok++ else fail++
                listener.onProgress(i + 1, src.blocks.size)
            }
        } catch (e: Exception) {
            return "Lỗi: ${e.message}"
        } finally {
            runCatching { ul.close() }
        }
        return "Ghi Ultralight: OK $ok page / lỗi $fail page (bỏ qua page 0-3: UID + CC)"
    }

    private fun findAuth(mfc: MifareClassic, s: Int, keys: List<String>, src: CardDump): ByteArray? {
        val candidates = mutableListOf<String>()
        src.keysA.getOrNull(s)?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
        src.keysB.getOrNull(s)?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
        candidates.addAll(keys)
        for (k in candidates) {
            val kb = Hex.hexToBytes(k)
            if (runCatching { mfc.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) return kb
        }
        for (k in candidates) {
            val kb = Hex.hexToBytes(k)
            if (runCatching { mfc.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) return kb
        }
        return null
    }

    /**
     * Backdoor Gen1A: gửi 0x40 rồi 0x43 khi thẻ ở trạng thái raw,
     * sau đó auth sector 0 với key A0A1A2A3A4A5 và write block 0.
     */
    private fun tryWriteGen1aBlock0(target: Tag, data: ByteArray): Boolean {
        if (data.size != 16) return false
        val nfcA = NfcA.get(target) ?: return false
        return try {
            nfcA.connect()
            nfcA.timeout = 1500
            val r1 = runCatching { nfcA.transceive(byteArrayOf(0x40.toByte())) }.getOrNull()
            val r2 = runCatching { nfcA.transceive(byteArrayOf(0x43.toByte())) }.getOrNull()
            val unlocked = r1 != null && r1.isNotEmpty() && r1[0] == 0x0A.toByte() &&
                    r2 != null && r2.isNotEmpty() && r2[0] == 0x0A.toByte()
            runCatching { nfcA.close() }
            if (!unlocked) return false
            val mfc = MifareClassic.get(target) ?: return false
            mfc.connect()
            val magicKey = byteArrayOf(
                0xA0.toByte(), 0xA1.toByte(), 0xA2.toByte(),
                0xA3.toByte(), 0xA4.toByte(), 0xA5.toByte()
            )
            val auth = runCatching { mfc.authenticateSectorWithKeyA(0, magicKey) }.getOrDefault(false)
            if (!auth) {
                runCatching { mfc.close() }
                return false
            }
            val w = runCatching { mfc.writeBlock(0, data) }.isSuccess
            runCatching { mfc.close() }
            w
        } catch (e: Exception) {
            false
        }
    }
}
