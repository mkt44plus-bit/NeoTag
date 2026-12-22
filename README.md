# NeoTag NFC — Quét / Sao chép / Mô phỏng thẻ NFC

App Android quét, dump, lưu, ghi (clone sang thẻ ma) và mô phỏng (HCE) thẻ NFC 13.56MHz —
UI kiểu cyber/tech. Dựng từ kỹ thuật của các project mã nguồn mở.

## Tính năng
- **Quét tự động**: đưa thẻ vào mặt sau máy → hiện type, UID, ATQA, SAK
- **Dump MIFARE Classic 1K/4K/Mini**: dò key từ điển (~130 key mặc định), đọc tất cả sector
- **Dump MIFARE Ultralight / NTAG 210-216**: đọc page, nhận dạng chip qua GET_VERSION
- **Lưu thẻ** vào bộ nhớ máy, xem dữ liệu block/sector, đổi tên, xóa
- **Sao chép sang thẻ khác**: ghi dump sang thẻ trắng; **thẻ ma Gen1A/CUID** ghi được cả UID (block 0) → clone chạy như thẻ gốc
- **Mô phỏng HCE**: máy phát dữ liệu dump qua ISO 14443-4
- **Xuất file**: `.bin` (Flipper/Chameleon/Proxmark), `.json`, `.mct` (MIFARE Classic Tool)

## Giới hạn vật lý (quan trọng!)
1. **UID của điện thoại KHÔNG đổi được** (hardware/firmware Android). Reader chỉ check UID → máy không qua được. Giải pháp: ghi dump sang **thẻ ma Gen1A/CUID** (mua ~10-20k), dùng như thẻ gốc.
2. **HCE chỉ mô phỏng được ISO 14443-4** — một số reader hỗ trợ ISO fallback mới nhận. Reader dùng crypto-1 thuần của MIFARE Classic thì không qua được (giới hạn đã xác nhận bởi cộng đồng open-source).
3. **Thẻ 125kHz (EM4100)**: điện thoại không có anten 125kHz → không đọc được. Cần Flipper Zero / Proxmark3 / Chameleon Ultra.
4. Ghi UID qua backdoor Gen1A phụ thuộc chip NFC của máy (NXP thường OK, Qualcomm có máy không làm được raw frame).

## Mã nguồn mở được tham khảo
- [MIFARE Classic Tool (MCT)](https://github.com/ikarus23/MIFAREClassicTool) — Apache-2.0: kỹ thuật dump + từ điển key mặc định
- [Flipper Zero firmware](https://github.com/flipperdevices/flipperzero-firmware) — định dạng file NFC
- [Proxmark3](https://github.com/RfidResearchGroup/proxmark3) — kỹ thuật backdoor Gen1A
- [ChameleonUltra](https://github.com/RfidResearchGroup/ChameleonUltra) — dump format
- [Android HCE docs (AOSP)](https://source.android.com/docs/core/interaction/afs/hce) — mô phỏng ISO-DEP

## Build
Cần JDK 17 + Android SDK 34:
```
gradle assembleDebug     → app/build/outputs/apk/debug/app-debug.apk
```
Hoặc mở thư mục này bằng Android Studio và bấm Run.

## Cài APK
Copy `app-debug.apk` vào máy → mở → cho phép "cài từ nguồn không xác định".
Máy phải có NFC.

## ⚠️ Sử dụng hợp pháp
Chỉ dùng với thẻ của bạn hoặc khi được ủy quyền hợp lệ. Không dùng để truy cập
trái phép. Mọi hành vi vi phạm do người dùng tự chịu trách nhiệm.
