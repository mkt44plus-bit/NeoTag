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
 * - Thẻ ma Gen2/CUID/FUID: block 0 ghi được bằng lệnh write thường sau khi auth sector 0
 *   (MCT cũng dùng cách này).
 * - Thẻ ma Gen1A: thử mở backdoor 0x40/0x43 rồi auth key A0A1A2A3A4A5 và ghi block 0
 *   (một số chip NFC trên điện thoại không gửi được frame 7-bit → có thể thất bại).
 * - Thẻ thường: chỉ ghi data + key, không đổi UID.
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

    private val transportTrailer = byteArrayOf(
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        0xFF.toByte(), 0xFF.toByte(),
        0xFF.toByte(), 0x07.toByte(), 0x80.toByte(),
        0x69.toByte(),
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        0xFF.toByte(), 0xFF.toByte()
    )

    /**
     * Xoá sạch thẻ MIFARE Classic: data về 0x00, trailer về cấu hình xuất xưởng
     * (Key A/B = FFFFFFFFFFFF, access = FF0780, GPB = 0x69).
     * An toàn: bỏ qua block 0 (UID), chỉ ghi trailer nếu mọi block data ghi thành công.
     */
    fun wipeClassic(target: Tag, keys: List<String>, listener: Listener): String {
        val mfc = MifareClassic.get(target) ?: return "Thẻ không phải MIFARE Classic"
        var wiped = 0
        var skipped = 0
        var failedSectors = 0
        try {
            mfc.connect()
            val zeros = ByteArray(16)
            listener.onProgress(0, mfc.sectorCount)
            for (s in 0 until mfc.sectorCount) {
                var authed = false
                for (k in keys) {
                    val kb = Hex.hexToBytes(k)
                    if (runCatching { mfc.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) {
                        authed = true; break
                    }
                }
                if (!authed) {
                    for (k in keys) {
                        val kb = Hex.hexToBytes(k)
                        if (runCatching { mfc.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) {
                            authed = true; break
                        }
                    }
                }
                if (!authed) {
                    listener.onLog("✗ Sector $s: không có key — bỏ qua (giữ nguyên)")
                    skipped++
                    listener.onProgress(s + 1, mfc.sectorCount)
                    continue
                }
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                var ok = true
                for (b in 0 until cnt - 1) {
                    val idx = start + b
                    if (idx == 0) continue // bảo vệ UID / manufacturer block
                    if (runCatching { mfc.writeBlock(idx, zeros) }.isFailure) { ok = false; break }
                }
                if (!ok) {
                    listener.onLog("✗ Sector $s: không ghi được data (access bits?) — không đụng trailer")
                    failedSectors++
                    listener.onProgress(s + 1, mfc.sectorCount)
                    continue
                }
                if (runCatching { mfc.writeBlock(start + cnt - 1, transportTrailer) }.isSuccess) {
                    wiped++
                    listener.onLog("✓ Sector $s: đã xoá + trả key mặc định")
                } else {
                    failedSectors++
                    listener.onLog("✗ Sector $s: không ghi được trailer")
                }
                listener.onProgress(s + 1, mfc.sectorCount)
            }
        } catch (e: Exception) {
            return "Lỗi: ${e.message} (đã xoá được $wiped sector)"
        } finally {
            runCatching { mfc.close() }
        }
        return "Xoá xong $wiped sector về cấu hình xuất xưởng.\nBỏ qua: $skipped sector (không có key) · lỗi: $failedSectors sector.\n(Bảo vệ block 0 — UID không bị xoá.)"
    }

    /** Xoá data các page vùng người dùng của MIFARE Ultralight / NTAG (giữ UID, CC, lock bytes). */
    fun wipeUltralight(target: Tag, listener: Listener): String {
        val ul = MifareUltralight.get(target) ?: return "Thẻ đích không phải MIFARE Ultralight"
        var ok = 0
        var fail = 0
        try {
            ul.connect()
            val ver = runCatching { ul.transceive(byteArrayOf(0x60.toByte())) }.getOrNull()
            val userPages = userPagesFromVersion(ver)
                ?: return "Không xác định được dung lượng chip (GET_VERSION không hỗ trợ) — chỉ xoá thủ công bằng ghi dump."
            val zeros = byteArrayOf(0, 0, 0, 0)
            listener.onProgress(0, userPages)
            for (i in 0 until userPages) {
                if (runCatching { ul.writePage(4 + i, zeros) }.isSuccess) ok++ else fail++
                listener.onProgress(i + 1, userPages)
            }
        } catch (e: Exception) {
            return "Lỗi: ${e.message} (đã xoá $ok page)"
        } finally {
            runCatching { ul.close() }
        }
        return "Xoá Ultralight/NTAG: OK $ok page / lỗi $fail page (giữ nguyên UID + CC + lock bytes)."
    }

    private fun userPagesFromVersion(ver: ByteArray?): Int? {
        if (ver == null || ver.size < 8) return null
        val storage = ver[6].toInt() and 0xFF
        val bytes = when (storage) {
            0x0B -> 48
            0x0E -> 128
            0x0F -> 144
            0x11 -> 504
            0x13 -> 888
            else -> return null
        }
        return bytes / 4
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
        // Guard: dump nguồn trống (UID-only / import lỗi) → không có gì để ghi
        if (src.keysA.isEmpty() || src.blocks.none { it.length == 32 }) {
            return "⚠ Dump nguồn KHÔNG có dữ liệu sector (keysA/block trống).\n" +
                    "Hãy vào tab QUÉT → ĐỌC TOÀN BỘ THẺ trên thẻ gốc (phải thấy 'KẾT QUẢ DUMP: ✓ key xuất xưởng' hoặc 'key riêng' + có data) rồi mới sao chép."
        }
        var okBlocks = 0
        var failBlocks = 0
        var okSectors = 0
        var failSectors = 0
        var authFailed = 0
        var silentSectors = 0
        val srcSectors = src.keysA.size
        var sectorsTotal = 0
        try {
            mfc.connect()
            val targetSectors = mfc.sectorCount
            if (srcSectors > targetSectors) {
                sb.append("⚠ Nguồn có $srcSectors sector nhưng thẻ đích chỉ có $targetSectors — chỉ ghi $targetSectors sector đầu.\n")
            } else if (targetSectors > srcSectors) {
                sb.append("ℹ Thẻ đích nhiều sector hơn nguồn ($targetSectors > $srcSectors) — các sector còn lại giữ nguyên.\n")
            }
            if (writeUid && src.blocks.isNotEmpty()) {
                // UID được ghi CUỐI CÙNG (sau vòng lặp sector) — đổi UID phá phiên thẻ,
                // nếu ghi UID trước thì mọi auth sector sau đó đều fail ("0 sector OK").
            }
            val sectors = minOf(targetSectors, srcSectors)
            sectorsTotal = sectors
            listener.onProgress(0, sectors)
            for (s in 0 until sectors) {
                val auth = findAuth(mfc, s, keys, src)
                if (auth == null) {
                    listener.onLog("✗ Sector $s: không mở được khóa trên thẻ đích (key không có trong kho ${keys.size} key)")
                    authFailed++
                    failSectors++
                    listener.onProgress(s + 1, sectors)
                    continue
                }
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                var wrote = true
                var wroteAny = false
                for (b in 0 until cnt) {
                    val idx = start + b
                    if (idx == 0) continue // block 0 xử lý riêng
                    val hex = src.blocks.getOrNull(idx) ?: continue
                    if (hex.length != 32) continue
                    val isTrailer = (b == cnt - 1)
                    if (isTrailer) {
                        if (!writeKeys) continue
                        val ka = src.keysA.getOrNull(s)
                        val kb = src.keysB.getOrNull(s)
                        if (ka.isNullOrEmpty() || kb.isNullOrEmpty()) continue
                    }
                    val r = runCatching { mfc.writeBlock(idx, Hex.hexToBytes(hex)) }
                    if (r.isSuccess) { okBlocks++; wroteAny = true } else {
                        failBlocks++
                        wrote = false
                    }
                }
                when {
                    !wrote -> { failSectors++; listener.onLog("✗ Sector $s: có block ghi lỗi") }
                    wroteAny -> okSectors++
                    else -> {
                        silentSectors++
                        listener.onLog("△ Sector $s: auth OK nhưng 0 block ghi — dump nguồn thiếu block dữ liệu")
                    }
                }
                listener.onProgress(s + 1, sectors)
            }
        } catch (e: Exception) {
            sb.append("Lỗi: ").append(e.message).append('\n')
        } finally {
            runCatching { mfc.close() }
        }
        sb.append("Kết quả: OK ").append(okBlocks).append(" block / lỗi ").append(failBlocks)
            .append(" block (").append(okSectors).append(" sector OK)\n")
        if (authFailed > 0 && okBlocks == 0) {
            sb.append("\n⚠ ").append(authFailed).append("/").append(sectorsTotal)
                .append(" sector KHÔNG mở được khóa trên THẺ ĐÍCH → thẻ đích dùng key riêng, không nằm trong kho ")
                .append(keys.size).append(" key.\n")
                .append("Chỉ ghi được vào: thẻ trắng/thẻ ma MỚI (key xuất xưởng FFFFFFFFFFFF), thẻ đã biết key.\n")
                .append("MCT hay app nào cũng không ghi được thẻ khóa riêng như vậy — đây là giới hạn của thẻ, không phải lỗi app.")
        }
        if (silentSectors > 0) {
            sb.append("\n△ ").append(silentSectors)
                .append(" sector auth OK nhưng 0 block ghi — dump nguồn thiếu dữ liệu block (hãy dump lại thẻ gốc).")
        }
        // UID ghi CUỐI CÙNG: đổi UID (block 0) sẽ phá phiên kết nối thẻ — mọi auth sau đó đều fail
        // (đây là lý do "0 sector OK" khi ghi UID trước). Chuẩn workflow MCT/Proxmark: data trước, UID sau.
        if (writeUid && src.blocks.isNotEmpty()) {
            val block0 = src.blocks[0]
            if (block0.length == 32) {
                runCatching { mfc.close() }
                val res = writeManufacturerBlock(target, Hex.hexToBytes(block0), src, keys, listener)
                sb.append("\n— UID —\n").append(res).append('\n')
                sb.append("Sau khi ghi UID: rút thẻ ra rồi chạm LẠI để kích hoạt UID mới.")
            }
        }
        return sb.toString()
    }

    /**
     * Ghi block 0 (UID + BCC + SAK + ATQA).
     * 1) Thử Gen2/CUID: auth sector 0 bằng key nguồn / kho key rồi writeBlock(0) trực tiếp.
     * 2) Nếu không được, thử Gen1A: backdoor 0x40/0x43 + auth A0A1A2A3A4A5.
     */
    private fun writeManufacturerBlock(
        target: Tag,
        data: ByteArray,
        src: CardDump,
        keys: List<String>,
        listener: Listener
    ): String {
        if (data.size != 16) return "✗ Block 0: dữ liệu không hợp lệ"
        // --- Cách 1: Gen2 / CUID (write thường) ---
        val mfc = MifareClassic.get(target)
        if (mfc != null) {
            val candidates = ArrayList<String>()
            src.keysA.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
            src.keysB.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
            candidates.addAll(keys)
            var authed = false
            runCatching { mfc.connect() }
            for (k in candidates) {
                val kb = Hex.hexToBytes(k)
                if (runCatching { mfc.authenticateSectorWithKeyA(0, kb) }.getOrDefault(false)) { authed = true; break }
            }
            if (!authed) {
                for (k in candidates) {
                    val kb = Hex.hexToBytes(k)
                    if (runCatching { mfc.authenticateSectorWithKeyB(0, kb) }.getOrDefault(false)) { authed = true; break }
                }
            }
            if (authed) {
                val w = runCatching { mfc.writeBlock(0, data) }
                runCatching { mfc.close() }
                if (w.isSuccess) {
                    listener.onLog("✓ Block 0 (UID): đã ghi qua Gen2/CUID")
                    return "✓ Block 0 (UID): đã ghi qua Gen2/CUID (thẻ ma thường)"
                }
            } else {
                runCatching { mfc.close() }
            }
        }
        // --- Cách 2: Gen1A backdoor ---
        val ok1a = tryWriteGen1aBlock0(target, data)
        return if (ok1a) {
            listener.onLog("✓ Block 0 (UID): đã ghi qua backdoor Gen1A")
            "✓ Block 0 (UID): đã ghi qua backdoor Gen1A"
        } else {
            listener.onLog("✗ Ghi UID thất bại (không phải thẻ ma, hoặc máy không gửi được lệnh Gen1A)")
            "✗ Block 0 (UID): thất bại — thẻ đích không phải thẻ ma Gen2/CUID/Gen1A, hoặc chip NFC của máy không hỗ trợ raw frame Gen1A.\n  (Vẫn tiếp tục ghi data sector 1..)"
        }
    }

    fun writeUltralight(target: Tag, src: CardDump, listener: Listener): String {
        val ul = MifareUltralight.get(target) ?: return "Thẻ đích không phải MIFARE Ultralight"
        var ok = 0
        var fail = 0
        try {
            ul.connect()
            val ver = runCatching { ul.transceive(byteArrayOf(0x60.toByte())) }.getOrNull()
            val targetUserPages = userPagesFromVersion(ver) ?: (src.blocks.size - 4).coerceAtLeast(0)
            val srcPages = src.blocks.size - 4
            if (srcPages > targetUserPages) {
                listener.onLog("⚠ Nguồn có $srcPages page, thẻ đích chỉ có $targetUserPages page — ghi phần đầu, phần dư bị bỏ.")
            }
            val end = minOf(src.blocks.size, 4 + targetUserPages)
            for (i in 4 until end) {
                val hex = src.blocks[i]
                if (hex.length != 8) continue
                val r = runCatching { ul.writePage(i, Hex.hexToBytes(hex)) }
                if (r.isSuccess) ok++ else fail++
                listener.onProgress(i + 1, end)
            }
        } catch (e: Exception) {
            return "Lỗi: ${e.message}"
        } finally {
            runCatching { ul.close() }
        }
        return "Ghi Ultralight/NTAG: OK $ok page / lỗi $fail page.\n(Bỏ qua page 0–3: UID + BCC + CC; không đổi được UID bằng phần mềm.)"
    }

    private fun findAuth(mfc: MifareClassic, s: Int, keys: List<String>, src: CardDump): ByteArray? {
        val candidates = LinkedHashSet<String>()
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
