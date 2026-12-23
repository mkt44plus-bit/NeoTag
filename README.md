# NeoTag NFC — Quét / Sao chép / Phân tích / Mô phỏng thẻ NFC

App Android quét, dump, phân tích, lưu, ghi (clone sang thẻ ma) và mô phỏng (HCE) thẻ NFC 13.56MHz —
UI kiểu cyber/tech. Dựng từ kỹ thuật của các project mã nguồn mở.

## Tính năng (v2.0)

**Đọc / ghi**
- Quét tự động: type, UID, ATQA, SAK, hồ sơ thẻ (dùng ở đâu, làm được gì, lưu ý).
- **MIFARE Classic 1K/2K/4K/Mini**: dump với kho **~2.600 key** (cơ bản + `extended-std.keys` 2.477 key + `hotel-std.keys` 24 key), thử **Key A và Key B độc lập**, fallback khi access bits chặn đọc, ưu tiên key vừa thành công để đọc nhanh hơn.
- **MIFARE Ultralight / NTAG 210-216**: nhận diện chip chuẩn qua `GET_VERSION` (byte storage: 0F/11/13), đọc đủ page kể cả các page cuối (fallback `readPage`).
- **Đọc NDEF**: hiển thị text/URL/MIME của thẻ NDEF.
- **Ghi / clone**: ghi dump sang thẻ trắng; ghi UID block 0 cho **thẻ ma Gen2/CUID/FUID** (write thường, giống MCT) và thử **Gen1A** (0x40/0x43); kiểm tra kích thước nguồn/đích.
- **Wipe**: Classic về cấu hình xuất xưởng (bảo vệ block 0 – UID, chỉ trả trailer khi ghi data thành công); Ultralight/NTAG xoá page 4..hết vùng user.
- **Kho key**: nhập file `.txt/.keys` từ bộ nhớ (SAF), xem/xoá key tự nhập, không cần quyền bộ nhớ.

**Phân tích (ngang MCT)**
- Giải mã **Access Conditions** (C1/C2/C3) + quyền đọc/ghi từng block.
- Nhận dạng & giải mã **Value Block**.
- Kiểm tra **BCC** của block 0.
- Hiển thị hex + ASCII, NDEF.
- **Sửa block** (Dump Editor) và **So sánh 2 dump** (Diff).
- **Nhập dump** `.mct` chuẩn MCT hoặc `.bin` Classic (320/1024/2048/4096B).
- **Xuất** `.mct` chuẩn MCT (`+Sector: N` + 32 hex/block), `.bin` (Flipper/Chameleon/Proxmark), `.json`.

**Khác**
- Mô phỏng HCE thử nghiệm (duy trì preferred service khi chuyển tab; chỉ reader ISO-DEP mới nhận).
- Tự cập nhật qua GitHub Releases (xác minh **SHA-256** khi release có ghi `SHA256=...`).

## Giới hạn vật lý (quan trọng!)
1. **UID của điện thoại KHÔNG đổi được** — reader chỉ check UID sẽ không nhận máy. Dùng **thẻ ma Gen2/CUID** (mua ~10-20k) để ghi UID.
2. **HCE chỉ mô phỏng được ISO 14443-4** — reader dùng Crypto-1 thuần của MIFARE Classic thì không qua được.
3. **Thẻ 125kHz (EM4100)**: điện thoại không có anten 125kHz → không đọc được. Cần Flipper Zero / Proxmark3 / Chameleon Ultra.
4. Gen1A phụ thuộc chip NFC của máy (NFC 7-bit frame); Gen2/CUID ổn định hơn.

## Mã nguồn mở tham khảo
- [MIFARE Classic Tool (MCT)](https://github.com/ikarus23/MifareClassicTool) — GPLv3: kỹ thuật dump, kho key (`std.keys`, `extended-std.keys`, `hotel-std.keys`).
- [Flipper Zero firmware](https://github.com/flipperdevices/flipperzero-firmware)
- [Proxmark3](https://github.com/RfidResearchGroup/proxmark3)
- [ChameleonUltra](https://github.com/RfidResearchGroup/ChameleonUltra)

## Build
Cần JDK 17 + Android SDK 34:
```
gradlew assembleDebug
```
CI GitHub Actions build release đã ký bằng keystore cố định, cập nhật release `latest` mỗi lần push.

## ⚠️ Sử dụng hợp pháp
Chỉ dùng với thẻ của bạn hoặc khi được ủy quyền hợp lệ. Không dùng để truy cập
trái phép. Mọi hành vi vi phạm do người dùng tự chịu trách nhiệm.
