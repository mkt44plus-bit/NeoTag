package com.neotag.nfc.nfc

import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.NfcA
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex

/**
 * Đọc / dump thẻ NFC 13.56MHz (MIFARE Classic 1K/4K/Mini, MIFARE Ultralight, NTAG).
 * Tham khảo kỹ thuật đọc dump từ project mã nguồn mở MIFARE Classic Tool (Apache-2.0).
 */
object TagReader {

    interface Listener {
        fun onLog(msg: String)
        fun onProgress(done: Int, total: Int)
    }

    fun isClassic(tag: Tag) = tag.techList.contains(MifareClassic::class.java.name)
    fun isUltralight(tag: Tag) = tag.techList.contains(MifareUltralight::class.java.name)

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
            keysB = mutableListOf()
        )
    }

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
        var got = 0
        try {
            mfc.connect()
            listener.onProgress(0, totalBlocks)
            for (s in 0 until sectors) {
                val start = mfc.sectorToBlock(s)
                val cnt = mfc.getBlockCountInSector(s)
                var keyA = ""
                var keyB = ""
                var authed = false

                for (k in keys) {
                    val kb = Hex.hexToBytes(k)
                    if (runCatching { mfc.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) {
                        keyA = k.uppercase()
                        authed = true
                        break
                    }
                }
                if (!authed) {
                    for (k in keys) {
                        val kb = Hex.hexToBytes(k)
                        if (runCatching { mfc.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) {
                            keyB = k.uppercase()
                            authed = true
                            break
                        }
                    }
                }

                if (!authed) {
                    listener.onLog("✗ Sector $s: không có key trong từ điển")
                    repeat(cnt) { blocks.add("") }
                    keysA.add("")
                    keysB.add("")
                } else {
                    for (b in 0 until cnt) {
                        val idx = start + b
                        val data = runCatching { mfc.readBlock(idx) }.getOrNull()
                        val hex = if (data != null && data.size == 16) Hex.bytesToHex(data) else ""
                        blocks.add(hex)
                        if (hex.isNotEmpty()) got++
                        listener.onProgress(start + b + 1, totalBlocks)
                    }
                    val trHex = blocks[start + cnt - 1]
                    if (trHex.length == 32) {
                        val tr = Hex.hexToBytes(trHex)
                        val a = Hex.bytesToHex(tr.copyOfRange(0, 6))
                        val b2 = Hex.bytesToHex(tr.copyOfRange(10, 16))
                        keysA.add(if (keyA.isNotEmpty()) keyA else a)
                        keysB.add(if (keyB.isNotEmpty()) keyB else b2)
                        listener.onLog("✓ Sector $s: KeyA=$keyA KeyB=$keyB")
                    } else {
                        keysA.add(keyA)
                        keysB.add(keyB)
                        listener.onLog("△ Sector $s: auth OK nhưng trailer lỗi")
                    }
                }
            }
        } catch (e: Exception) {
            listener.onLog("Lỗi: ${e.message}")
        } finally {
            runCatching { mfc.close() }
        }
        listener.onLog("⇒ Đọc được ${got * 16}/$totalBlocks byte")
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
            keysB = keysB
        )
    }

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
            if (ver != null && ver.size >= 8) {
                val prod = ver[2].toInt() and 0xFF
                typeName = when (prod) {
                    0x03 -> "MIFARE Ultralight"
                    0x04 -> "MIFARE Ultralight C"
                    0x26 -> "NTAG 210"
                    0x27 -> "NTAG 212"
                    0x2E -> "NTAG 213"
                    0x3D -> "NTAG 215"
                    0x3E -> "NTAG 216"
                    else -> "NTAG (không rõ: " + "%02X".format(prod) + ")"
                }
            }
            var page = 0
            while (page < 232) {
                val res = runCatching { ul.readPages(page) }.getOrNull() ?: break
                if (res.size < 16) break
                for (i in 0 until 4) pages.add(Hex.bytesToHex(res.copyOfRange(i * 4, i * 4 + 4)))
                page += 4
                listener.onProgress(page, 0)
            }
        } catch (e: Exception) {
            listener.onLog("Lỗi: ${e.message}")
        } finally {
            runCatching { ul.close() }
        }
        listener.onLog("⇒ Đọc ${pages.size} page — $typeName")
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
            keysB = mutableListOf()
        )
    }
}
