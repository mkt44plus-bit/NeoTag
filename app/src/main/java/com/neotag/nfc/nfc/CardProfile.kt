package com.neotag.nfc.nfc

import android.nfc.Tag
import android.nfc.tech.IsoDep

/**
 * Nhận diện thẻ theo SAK/ATQA (chuẩn ISO 14443) và trả về hồ sơ:
 * loại thẻ, dùng phổ biến ở đâu, những gì có thể làm, lưu ý.
 *
 * Bảng SAK tham khảo từ Proxmark3 / Flipper Zero firmware (open source).
 */
object CardProfile {

    data class Info(
        val name: String,
        val typicalUse: String,
        val actions: String,
        val notes: String
    )

    fun describe(tag: Tag, sak: Int, atqa: String): Info {
        return when {
            TagReader.isClassic(tag) -> when (sak) {
                0x09 -> classicInfo("MIFARE Classic Mini (320B — SAK 09)")
                0x18 -> classicInfo("MIFARE Classic 4K (4KB — SAK 18)")
                0x28 -> classicInfo("SmartMX 4K — chạy như Classic 4K (SAK 28)")
                0x38 -> classicInfo("SmartMX 1K — chạy như Classic 1K (SAK 38)")
                0x88 -> classicInfo("MIFARE Classic 1K Infineon/clone (SAK 88)")
                0x08 -> classicInfo("MIFARE CLASSIC 1K (SAK 08)")
                else -> classicInfo("MIFARE Classic (SAK " + "%02X".format(sak) + ")")
            }
            TagReader.isUltralight(tag) -> Info(
                name = "MIFARE ULTRALIGHT / NTAG (SAK 00)",
                typicalUse = "Nhãn dán NFC, móc khóa, vé sự kiện, thiết bị thông minh, thẻ giao thông một số nơi",
                actions = "• ĐỌC TOÀN BỘ THẺ: dump toàn bộ page + nhận diện chip qua GET_VERSION\n" +
                        "• Đọc nội dung NDEF (text/URL/MIME) nếu thẻ có NDEF\n" +
                        "• SAO CHÉP data sang NTAG/Ultralight trắng khác (không đổi UID)\n" +
                        "• XÓA SẠCH: ghi 0 các page data (giữ UID/CC/lock)",
                notes = "• UID KHÔNG đổi được bằng phone — cần thẻ ma Ultralight chuyên dụng\n" +
                        "• Reader chỉ check UID → cần thẻ ma; reader chỉ đọc data → ghi data thẳng là xong"
            )
            tag.techList.contains(IsoDep::class.java.name) && sak == 0x20 -> Info(
                name = "ISO 14443-4: DESFIRE / MIFARE PLUS SL3 (SAK 20)",
                typicalUse = "Thẻ tàu điện/metro, toà nhà cao cấp, khu công nghệ, căn cước nội bộ",
                actions = "• Chỉ đọc được UID + thông tin SAK/ATQA\n" +
                        "• Lưu UID để đối chiếu; KHÔNG dump được data",
                notes = "• KHÔNG dump được data bằng phone (mã hoá AES/3DES của DESFire)\n" +
                        "• UID DESFire 7 byte không ghi được sang block 0 Classic 4 byte — full clone cần Proxmark3/Chameleon + key hệ thống"
            )
            else -> Info(
                name = "THẺ NFC KHÔNG XÁC ĐỊNH (SAK " + "%02X".format(sak) +
                        ", ATQA " + atqa.ifEmpty { "----" } + ")",
                typicalUse = "Không rõ — có thể thẻ ISO 14443 B/F, thẻ đặc chủng",
                actions = "• Đọc UID + thông tin SAK/ATQA\n" +
                        "• Thử ĐỌC TOÀN BỘ THẺ nếu app nhận diện được tech",
                notes = "• Nếu là thẻ 125kHz (EM4100 — thẻ tròn/vuông xám dày) thì điện thoại KHÔNG đọc được gì"
            )
        }
    }

    private fun classicInfo(name: String) = Info(
        name = name,
        typicalUse = "Thẻ thang máy, cửa ra vào, chấm công, chỗ đỗ xe — LOẠI PHỔ BIẾN NHẤT",
        actions = "• ĐỌC TOÀN BỘ THẺ: dump data + key map nếu key nằm trong kho (~2.600 key)\n" +
                "• SAO CHÉP sang thẻ ma Gen2/CUID (hoặc Gen1A) + tick Ghi UID → clone chạy với reader check UID\n" +
                "• XÓA SẠCH: chỉ dùng với thẻ trắng/ma — không đụng thẻ gốc\n" +
                "• XUẤT .mct chuẩn MCT / .bin / .json; xem Access Bits, Value Block, BCC",
        notes = "• Dump thiếu sector = reader dùng key riêng → thêm key ở KHO KEY hoặc vẫn clone UID được nếu reader chỉ check UID\n" +
                "• Thẻ ma Gen2/CUID mua ~10-20k, tìm 'thẻ ma CUID' (Gen1A phụ thuộc chip NFC của máy)"
    )
}
