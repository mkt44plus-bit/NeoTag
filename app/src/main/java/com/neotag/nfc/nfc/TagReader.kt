package com.neotag.nfc.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NfcA
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex
import java.nio.charset.Charset

/**
 * Đọc / dump thẻ NFC 13.56MHz (MIFARE Classic 1K/2K/4K/Mini, MIFARE Ultralight, NTAG).
 * Kỹ thuật đọc + bộ key tham khảo MIFARE Classic Tool (ikarus23, GPLv3).
 */
object TagReader {

    interface Listener {
        fun onLog(msg: String)
        fun onProgress(done: Int, total: Int)
    }

    fun isClassic(tag: Tag) = tag.techList.contains(MifareClassic::class.java.name)
    fun isUltralight(tag: Tag) = tag.techList.contains(MifareUltralight::class.java.name)

    /**
     * Probe backdoor Gen1A: gửi 0x40 rồi 0x43 (raw). Card phản hồi 0x0A hai lần
     * = thẻ ma Gen1A thật (backdoor mở toàn thẻ, ghi được block 0/UID).
     * Gọi khi thẻ vừa được phát hiện, trước mọi thao tác khác.
     */
    fun probeGen1a(tag: Tag): Boolean {
        if (!isClassic(tag)) return false
        val nfcA = NfcA.get(tag) ?: return false
        return try {
            nfcA.connect()
            nfcA.timeout = 1500
            val r1 = runCatching { nfcA.transceive(byteArrayOf(0x40.toByte())) }.getOrNull()
            val ok1 = r1 != null && r1.isNotEmpty() && r1[0] == 0x0A.toByte()
            val r2 = if (ok1) runCatching { nfcA.transceive(byteArrayOf(0x43.toByte())) }.getOrNull() else null
            val ok2 = r2 != null && r2.isNotEmpty() && r2[0] == 0x0A.toByte()
            runCatching { nfcA.close() }
            ok1 && ok2
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Heuristic Gen2/CUID mới: block 0 còn pattern xuất xưởng ("bcdefghi" ở byte 8-15).
     * Chỉ là dấu hiệu — xác nhận cuối cùng bằng ghi thử UID rồi dump lại.
     */
    fun isFactoryBlock0(block0Hex: String): Boolean =
        block0Hex.length == 32 && block0Hex.substring(16).uppercase() == "6263646566676869"

    fun guessType(tag: Tag): String {
        if (isClassic(tag)) {
            val mfc = MifareClassic.get(tag) ?: return "MIFARE (?)"
            return when (mfc.type) {
                MifareClassic.TYPE_CLASSIC -> when (mfc.size) {
                    MifareClassic.SIZE_1K -> "MIFARE Classic 1K"
                    MifareClassic.SIZE_2K -> "MIFARE Classic 2K"
                    MifareClassic.SIZE_4K -> "MIFARE Classic 4K"
                    MifareClassic.SIZE_MINI -> "MIFARE Classic Mini"
                    else -> "MIFARE Classic"
                }
                MifareClassic.TYPE_PLUS -> "MIFARE Plus"
                MifareClassic.TYPE_PRO -> "MIFARE Pro"
                else -> "MIFARE (?)"
            }
        }
        if (isUltralight(tag)) return "MIFARE Ultralight / NTAG"
        if (tag.techList.contains(IsoDep::class.java.name)) return "ISO 14443-4 (DESFire?)"
        return "Thẻ NFC không xác định"
    }

    fun dumpUidOnly(tag: Tag): CardDump {
        val nfcA = NfcA.get(tag)
        return CardDump(
            name = "",
            type = "Chỉ UID (" + guessType(tag) + ")",
            uid = Hex.bytesToHex(tag.id),
            atqa = nfcA?.let { Hex.bytesToHex(it.atqa) } ?: "",
            sak = nfcA?.let { String.format("%02X", it.sak) } ?: "",
            bytes = tag.id.size,
            timestamp = System.currentTimeMillis(),
            blocks = mutableListOf(),
            keysA = mutableListOf(),
            keysB = mutableListOf(),
            ndef = readNdef(tag)
        )
    }

    /**
     * Đọc MIFARE Classic: mỗi sector thử Key A rồi Key B độc lập.
     * Nếu một key auth được nhưng access bits không cho đọc đủ block, tự thử key còn lại.
     * Key vừa thành công ở sector trước được ưu tiên thử trước (nhanh hơn nhiều với thẻ thật).
     */
    fun dumpClassic(tag: Tag, keys: List<String>, listener: Listener): CardDump? {
        val mfc = MifareClassic.get(tag) ?: return null
        val nfcA = NfcA.get(tag)
        val uid = Hex.bytesToHex(tag.id)
        val atqa = nfcA?.let { Hex.bytesToHex(it.atqa) } ?: ""
        val sak = nfcA?.let { String.format("%02X", it.sak) } ?: ""
        val sectors = mfc.sectorCount
        val totalBlocks = mfc.size / 16
        val blocks = mutableListOf<String>()
        val keysA = mutableListOf<String>()
        val keysB = mutableListOf<String>()
        val recent = ArrayList<String>()
        var got = 0
        var okSectors = 0

        try {
            mfc.connect()
            listener.onProgress(0, totalBlocks)
            for (s in 0 until sectors) {
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                val candidates = orderedCandidates(keys, recent)

                var best: List<String>? = null
                var bestFoundA = ""
                var bestFoundB = ""
                var bestCount = -1

                // Lượt 1: Key A. Lượt 2: Key B. Mỗi lượt thử đến khi auth được rồi đọc sector.
                for (tryKeyB in listOf(false, true)) {
                    var authKey: String? = null
                    for (k in candidates) {
                        val ok = runCatching {
                            val kb = Hex.hexToBytes(k)
                            if (tryKeyB) mfc.authenticateSectorWithKeyB(s, kb)
                            else mfc.authenticateSectorWithKeyA(s, kb)
                        }.getOrDefault(false)
                        if (ok) { authKey = k; break }
                    }
                    if (authKey == null) continue

                    val read = ArrayList<String>(cnt)
                    for (b in 0 until cnt) {
                        val data = runCatching { mfc.readBlock(start + b) }.getOrNull()
                        read.add(if (data != null && data.size == 16) Hex.bytesToHex(data) else "")
                    }
                    val count = read.count { it.length == 32 }
                    if (count > bestCount) {
                        best = read
                        bestCount = count
                        bestFoundA = if (!tryKeyB) authKey else ""
                        bestFoundB = if (tryKeyB) authKey else ""
                    }
                    // Đủ block thì không cần thử key còn lại
                    if (count == cnt) break
                    // Mất kết nối / thẻ rời ra: thử reconnect trước lượt kế tiếp
                    runCatching { if (!mfc.isConnected) mfc.connect() }
                }

                if (best == null) {
                    listener.onLog("✗ Sector $s: không có key trong kho (${keys.size} key)")
                    repeat(cnt) { blocks.add("") }
                    keysA.add("")
                    keysB.add("")
                } else {
                    blocks.addAll(best)
                    val readCount = best.count { it.length == 32 }
                    got += readCount
                    val trHex = best.getOrNull(cnt - 1) ?: ""
                    var trailerA = ""
                    var trailerB = ""
                    if (trHex.length == 32) {
                        val tr = Hex.hexToBytes(trHex)
                        trailerA = Hex.bytesToHex(tr.copyOfRange(0, 6))
                        trailerB = Hex.bytesToHex(tr.copyOfRange(10, 16))
                    }
                    val ka = if (bestFoundA.isNotEmpty()) bestFoundA else trailerA
                    val kb = if (bestFoundB.isNotEmpty()) bestFoundB else trailerB
                    keysA.add(ka)
                    keysB.add(kb)
                    if (readCount == cnt) okSectors++
                    val found = if (bestFoundA.isNotEmpty()) bestFoundA else bestFoundB
                    if (found.isNotEmpty()) {
                        recent.remove(found)
                        recent.add(0, found)
                        if (recent.size > 12) recent.removeAt(recent.size - 1)
                    }
                    listener.onLog(
                        if (readCount == cnt) "✓ Sector $s: đủ $cnt block — Key${if (bestFoundB.isNotEmpty()) "B" else "A"}=$found"
                        else "△ Sector $s: chỉ đọc được $readCount/$cnt block (access bits?)"
                    )
                }
                listener.onProgress(start + cnt, totalBlocks)
            }
        } catch (e: Exception) {
            listener.onLog("Lỗi: ${e.message}")
        } finally {
            runCatching { mfc.close() }
        }
        listener.onLog("⇒ Đọc được ${got * 16}/$totalBlocks byte — $okSectors/$sectors sector đầy đủ")
        return CardDump(
            name = "",
            type = guessType(tag),
            uid = uid,
            atqa = atqa,
            sak = sak,
            bytes = got * 16,
            timestamp = System.currentTimeMillis(),
            blocks = blocks,
            keysA = keysA,
            keysB = keysB,
            ndef = readNdef(tag)
        )
    }

    private fun orderedCandidates(keys: List<String>, recent: List<String>): List<String> {
        if (recent.isEmpty()) return keys
        val out = LinkedHashSet<String>(recent.size + keys.size)
        out.addAll(recent)
        out.addAll(keys)
        return out.toList()
    }

    /**
     * Đọc MIFARE Ultralight / NTAG.
     * Sửa lỗi cũ:
     *  - GET_VERSION: storage size nằm ở byte 6 (0F=NTAG213, 11=NTAG215, 13=NTAG216), không phải byte 2.
     *  - Đọc readPages theo khối 4 page; khối cuối vượt bộ nhớ sẽ fallback readPage từng page
     *    để không mất các page cuối (NTAG213 mất page 44, NTAG215 mất page 132-134).
     */
    fun dumpUltralight(tag: Tag, listener: Listener): CardDump? {
        val ul = MifareUltralight.get(tag) ?: return null
        val nfcA = NfcA.get(tag)
        val uid = Hex.bytesToHex(tag.id)
        val atqa = nfcA?.let { Hex.bytesToHex(it.atqa) } ?: ""
        val sak = nfcA?.let { String.format("%02X", it.sak) } ?: ""
        val pages = mutableListOf<String>()
        var typeName = "MIFARE Ultralight / NTAG"
        try {
            ul.connect()
            val ver = runCatching { ul.transceive(byteArrayOf(0x60.toByte())) }.getOrNull()
            typeName = identifyUltralight(ver)
            listener.onLog("GET_VERSION: " + (ver?.let { Hex.bytesToHex(it) } ?: "không hỗ trợ") + " → $typeName")

            var page = 0
            while (page < 256) {
                val res = runCatching { ul.readPages(page) }.getOrNull()
                if (res != null && res.size >= 16) {
                    for (i in 0 until 4) pages.add(Hex.bytesToHex(res.copyOfRange(i * 4, i * 4 + 4)))
                    page += 4
                    listener.onProgress(pages.size, 0)
                } else {
                    // Khối cuối vượt bộ nhớ (chip NAK vì READ luôn trả 4 page):
                    // lùi điểm bắt đầu 1-3 page để lấy cửa sổ 4 page hợp lệ cuối cùng,
                    // rồi ghép các page còn thiếu (tránh mất page 44 của NTAG213, 132-134 của NTAG215).
                    for (back in 1..3) {
                        val start = page - back
                        if (start < 0) continue
                        val overlap = runCatching { ul.readPages(start) }.getOrNull()
                        if (overlap != null && overlap.size >= 16) {
                            for (i in back until 4) {
                                pages.add(Hex.bytesToHex(overlap.copyOfRange(i * 4, i * 4 + 4)))
                                listener.onProgress(pages.size, 0)
                            }
                            break
                        }
                    }
                    break
                }
            }
        } catch (e: Exception) {
            listener.onLog("Lỗi: ${e.message}")
        } finally {
            runCatching { ul.close() }
        }
        listener.onLog("⇒ Đọc ${pages.size} page (${pages.size * 4} byte) — $typeName")
        return CardDump(
            name = "",
            type = typeName,
            uid = uid,
            atqa = atqa,
            sak = sak,
            bytes = pages.size * 4,
            timestamp = System.currentTimeMillis(),
            blocks = pages,
            keysA = mutableListOf(),
            keysB = mutableListOf(),
            ndef = readNdef(tag)
        )
    }

    /** Phân tích GET_VERSION (8 byte) của Ultralight/NTAG. */
    fun identifyUltralight(ver: ByteArray?): String {
        if (ver == null || ver.size < 8) return "MIFARE Ultralight / NTAG"
        val productType = ver[2].toInt() and 0xFF
        val storage = ver[6].toInt() and 0xFF
        val sizeName = when (storage) {
            0x0B -> "48B"
            0x0E -> "128B"
            0x0F -> "144B"
            0x11 -> "504B"
            0x13 -> "888B"
            else -> String.format("storage 0x%02X", storage)
        }
        return when (productType) {
            0x03 -> "MIFARE Ultralight EV1 ($sizeName)"
            0x04 -> when (storage) {
                0x0F -> "NTAG 213 (144B)"
                0x11 -> "NTAG 215 (504B)"
                0x13 -> "NTAG 216 (888B)"
                0x0B -> "NTAG 210 / NTAG 212 (48B)"
                0x0E -> "NTAG 212 / NTAG 213? (128B)"
                else -> "NTAG 21x ($sizeName)"
            }
            else -> "MIFARE Ultralight / NTAG (product 0x${"%02X".format(productType)}, $sizeName)"
        }
    }

    /** Đọc nội dung NDEF (text/URI/MIME...) nếu thẻ có NDEF. Trả về text hiển thị hoặc "". */
    fun readNdef(tag: Tag): String {
        return runCatching {
            val ndef = Ndef.get(tag) ?: return ""
            var msg: NdefMessage? = ndef.cachedNdefMessage
            if (msg == null) {
                runCatching { ndef.connect() }
                msg = ndef.ndefMessage
                runCatching { ndef.close() }
            }
            formatNdef(msg)
        }.getOrDefault("")
    }

    fun formatNdef(msg: NdefMessage?): String {
        if (msg == null || msg.records.isEmpty()) return ""
        val sb = StringBuilder()
        for (r in msg.records) {
            val line: String = when {
                r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) -> decodeText(r.payload)
                r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_URI) -> r.toUri()?.toString() ?: Hex.bytesToHex(r.payload)
                r.tnf == NdefRecord.TNF_MIME_MEDIA -> (r.toMimeType() ?: "MIME") + ": " + String(r.payload, Charsets.UTF_8)
                r.tnf == NdefRecord.TNF_EXTERNAL_TYPE -> String(r.payload, Charsets.UTF_8)
                else -> Hex.bytesToHex(r.payload)
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("• ").append(line)
        }
        return sb.toString()
    }

    private fun decodeText(payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val status = payload[0].toInt() and 0xFF
        val langLen = status and 0x3F
        val enc = if ((status and 0x80) != 0) "UTF-8" else "UTF-16"
        val off = 1 + langLen
        if (off > payload.size) return ""
        return runCatching { String(payload, off, payload.size - off, Charset.forName(enc)) }
            .getOrDefault(Hex.bytesToHex(payload))
    }
}
