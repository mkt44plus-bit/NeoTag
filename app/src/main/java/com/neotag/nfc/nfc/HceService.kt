package com.neotag.nfc.nfc

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.util.Hex

/**
 * HCE (Host Card Emulation): phát dữ liệu dump qua ISO 14443-4.
 *
 * Giới hạn vật lý của Android: UID do chip NFC phát ra là của máy, không thể đổi
 * bằng app thường. Do đó chỉ những reader đọc dữ liệu qua ISO-DEP (APDU) mới nhận.
 * Reader chỉ check UID (phần lớn thẻ chạm thang máy) sẽ không nhận máy thay thẻ.
 */
class HceService : HostApduService() {

    companion object {
        const val AID_NEO = "F04E454F544147"
        const val AID_MIFARE = "F00102030405"

        @Volatile private var dumpBytes: ByteArray = ByteArray(0)
        @Volatile private var name: String = ""

        fun emulating(): Boolean = dumpBytes.isNotEmpty()
        fun activeName(): String = name

        fun setActiveDump(ctx: Context, d: CardDump?) {
            dumpBytes = if (d == null) ByteArray(0) else flatten(d)
            name = d?.name ?: ""
        }

        /** Bật mô phỏng + đặt NeoTag làm HCE ưu tiên (giữ ưu tiên đến khi người dùng tắt). */
        fun enable(ctx: Context, activity: Activity, d: CardDump): Boolean {
            setActiveDump(ctx, d)
            return setPreferred(ctx, activity)
        }

        fun setPreferred(ctx: Context, activity: Activity): Boolean {
            val nfc = NfcAdapter.getDefaultAdapter(ctx) ?: return false
            return runCatching {
                CardEmulation.getInstance(nfc)
                    .setPreferredService(activity, ComponentName(ctx, HceService::class.java))
            }.getOrDefault(false)
        }

        fun disable(ctx: Context, activity: Activity?) {
            setActiveDump(ctx, null)
            if (activity != null) {
                runCatching {
                    NfcAdapter.getDefaultAdapter(activity)?.let { nfc ->
                        CardEmulation.getInstance(nfc).unsetPreferredService(activity)
                    }
                }
            }
        }

        private fun flatten(d: CardDump): ByteArray {
            val unit = if (d.isUltralightDump) 8 else 32
            return d.blocks.fold(ByteArray(0)) { acc, s ->
                acc + (if (s.length == unit) Hex.hexToBytes(s) else ByteArray(unit / 2))
            }
        }
    }

    private val ok = byteArrayOf(0x90.toByte(), 0x00)
    private val err = byteArrayOf(0x6F.toByte(), 0x00)

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val apdu = commandApdu ?: return err
        val d = dumpBytes
        if (d.isEmpty()) return err

        // SELECT AID
        if (apdu.size >= 5 && apdu[1] == 0xA4.toByte() && apdu[2] == 0x04.toByte()) {
            return ok
        }
        // READ BINARY: 00 B0 p1 p2 [le]
        if (apdu.size >= 5 && apdu[1] == 0xB0.toByte()) {
            val off = ((apdu[2].toInt() and 0xFF) shl 8) or (apdu[3].toInt() and 0xFF)
            var le = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else 0
            if (le == 0) le = 256
            if (off >= d.size) return err
            val end = minOf(off + le, d.size)
            return d.copyOfRange(off, end) + ok
        }
        // MIFARE READ bọc ISO (INS 0x30, P1 = block): một số reader dùng dạng này
        if (apdu.size >= 4 && apdu[1] == 0x30.toByte()) {
            val blk = apdu[2].toInt() and 0xFF
            val off = blk * 16
            if (off + 16 > d.size) return err
            return d.copyOfRange(off, off + 16) + ok
        }
        // UPDATE BINARY: 00 D6 ... — nhận và bỏ qua (chỉ session)
        if (apdu.size >= 5 && apdu[1] == 0xD6.toByte()) {
            return ok
        }
        return err
    }

    override fun onDeactivated(reason: Int) {
        // giữ nguyên dump giữa các lần chạm
    }
}
