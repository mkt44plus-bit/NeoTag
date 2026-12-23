package com.neotag.nfc.ui

import android.app.Activity
import android.content.Intent
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.neotag.nfc.MainActivity
import com.neotag.nfc.R
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.CardProfile
import com.neotag.nfc.nfc.CardWriter
import com.neotag.nfc.nfc.DumpStore
import com.neotag.nfc.nfc.HceService
import com.neotag.nfc.nfc.KeyDictionary
import com.neotag.nfc.nfc.TagReader
import com.neotag.nfc.util.Hex
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScanFragment : Fragment() {

    private val main = Handler(Looper.getMainLooper())
    private var lastTag: Tag? = null
    private var currentDump: CardDump? = null
    private var detailsOpen = false
    private var gen1aDetected = false

    private lateinit var radar: RadarView
    private lateinit var tvStatus: TextView
    private lateinit var panelResult: View
    private lateinit var chipType: TextView
    private lateinit var chipSize: TextView
    private lateinit var tvUid: TextView
    private lateinit var tvAtqa: TextView
    private lateinit var tvSak: TextView
    private lateinit var tvMagic: TextView
    private lateinit var tvProfile: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnDump: MaterialButton
    private lateinit var btnSave: MaterialButton
    private lateinit var btnEmu: MaterialButton
    private lateinit var btnWrite: MaterialButton
    private lateinit var btnWipe: MaterialButton
    private lateinit var btnKeys: MaterialButton
    private lateinit var btnDetail: MaterialButton
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: android.widget.ScrollView

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_scan, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        radar = view.findViewById(R.id.radar)
        tvStatus = view.findViewById(R.id.tvStatus)
        panelResult = view.findViewById(R.id.panelResult)
        chipType = view.findViewById(R.id.chipType)
        chipSize = view.findViewById(R.id.chipSize)
        tvUid = view.findViewById(R.id.tvUid)
        tvAtqa = view.findViewById(R.id.tvAtqa)
        tvSak = view.findViewById(R.id.tvSak)
        tvMagic = view.findViewById(R.id.tvMagic)
        tvProfile = view.findViewById(R.id.tvProfile)
        progress = view.findViewById(R.id.progress)
        btnDump = view.findViewById(R.id.btnDump)
        btnSave = view.findViewById(R.id.btnSave)
        btnEmu = view.findViewById(R.id.btnEmu)
        btnWrite = view.findViewById(R.id.btnWrite)
        btnWipe = view.findViewById(R.id.btnWipe)
        btnKeys = view.findViewById(R.id.btnKeys)
        btnDetail = view.findViewById(R.id.btnDetail)
        tvLog = view.findViewById(R.id.tvLog)
        scrollLog = view.findViewById(R.id.scrollLog)

        btnDump.setOnClickListener { startDump() }
        btnSave.setOnClickListener { saveCurrent(true) }
        btnDetail.setOnClickListener { toggleDetails() }
        btnKeys.setOnClickListener { showKeysDialog() }
        btnEmu.setOnClickListener {
            val d = currentDump ?: return@setOnClickListener
            AlertDialog.Builder(requireContext())
                .setTitle("Mô phỏng HCE — lưu ý")
                .setMessage(
                    "HCE chỉ hoạt động với reader đọc ISO 14443-4 (rất hiếm).\n\n" +
                    "Reader thang máy/xe/cửa đa số chỉ check UID → KHÔNG nhận máy, vì Android không cho phép đổi UID.\n\n" +
                    "Muốn bản clone dùng thật: bấm SAO CHÉP SANG THẺ KHÁC và ghi sang thẻ ma Gen2/CUID (hoặc Gen1A nếu máy hỗ trợ)."
                )
                .setPositiveButton("VẪN BẬT") { _, _ ->
                    val pref = HceService.enable(requireContext(), requireActivity(), d)
                    Toast.makeText(
                        requireContext(),
                        if (pref) "Đang mô phỏng (HCE): ${d.name}" else "Đang bật HCE (chưa đặt được ưu tiên): ${d.name}",
                        Toast.LENGTH_LONG
                    ).show()
                    log("→ HCE: ${d.name}")
                }
                .setNegativeButton("Hủy", null)
                .show()
        }
        btnWrite.setOnClickListener { showWriteDialog() }
        btnWipe.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("⚠ XOÁ SẠCH THẺ")
                .setMessage(
                    "Thẻ ĐƯA VÀO TIẾP THEO sẽ bị:\n" +
                    "• MIFARE Classic: data về 0x00 + key trả về mặc định FFFFFFFFFFFF (bỏ qua block 0 – UID).\n" +
                    "• Ultralight/NTAG: data page 4..cuối về 0 (giữ UID + CC + lock).\n\n" +
                    "⚠ CHỈ dùng với thẻ trắng / thẻ ma / thẻ test của bạn.\n" +
                    "⚠ XOÁ THẺ GỐC thang máy = MẤT THẺ VĨNH VIỄN!\n" +
                    "⚠ Sector có key riêng sẽ KHÔNG bị đụng tới."
                )
                .setPositiveButton("Tiếp tục — đưa thẻ vào") { _, _ ->
                    CardWriter.WriteQueue.wipeMode = true
                    CardWriter.WriteQueue.pending = null
                    setState("⏳ Đưa THẺ CẦN XOÁ vào…")
                    log("→ Chế độ WIPE: chờ thẻ đích")
                }
                .setNegativeButton("Hủy", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        val act = activity as? MainActivity
        act?.tagSink = { t -> main.post { onTag(t) } }
        act?.consumePendingTag()?.let { t -> main.post { onTag(t) } }
    }

    override fun onPause() {
        super.onPause()
        (activity as? MainActivity)?.tagSink = null
    }

    private fun showKeysDialog() {
        val ctx = context ?: return
        val st = KeyDictionary.status(ctx)
        val customs = KeyDictionary.customFiles(ctx)
        val sb = StringBuilder()
        sb.append("Tổng key đang dùng: ").append(st.total).append("\n")
        sb.append("• Cơ bản (default_key_file): ").append(st.base).append("\n")
        sb.append("• Extended + Hotel (MCT): ").append(st.extended).append("\n")
        sb.append("• Key tự nhập: ").append(st.custom).append(" key / ").append(customs.size).append(" file\n")
        if (customs.isNotEmpty()) {
            sb.append("\nFile đã nhập:\n")
            customs.take(8).forEach { sb.append("• ").append(it.name).append('\n') }
        }
        sb.append("\nNhập file .txt/.keys (mỗi dòng 1 key 12 hex, có thể kèm ghi chú) — file được lưu trong bộ nhớ app, không cần quyền bộ nhớ.")
        AlertDialog.Builder(requireContext())
            .setTitle("KHO KEY")
            .setMessage(sb.toString())
            .setPositiveButton("NHẬP FILE KEY") { _, _ -> pickKeyFile() }
            .setNeutralButton("XOÁ KEY ĐÃ NHẬP") { _, _ ->
                if (customs.isEmpty()) {
                    Toast.makeText(ctx, "Chưa có file key tự nhập", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Xoá ${customs.size} file key đã nhập?")
                        .setPositiveButton("Xoá") { _, _ ->
                            customs.forEach { KeyDictionary.deleteCustom(it) }
                            log("→ Đã xoá key tự nhập")
                            Toast.makeText(ctx, "Đã xoá key tự nhập", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Hủy", null).show()
                }
            }
            .setNegativeButton("ĐÓNG", null)
            .show()
    }

    private fun pickKeyFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(i, "Chọn file key .txt / .keys"), REQ_KEY_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_KEY_FILE || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = context ?: return
        val name = runCatching {
            var n: String? = null
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) n = c.getString(idx)
                }
            }
            n
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "custom.keys"
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        if (text == null) {
            Toast.makeText(ctx, "Không đọc được file", Toast.LENGTH_SHORT).show()
            return
        }
        val added = KeyDictionary.importKeys(ctx, name, text)
        if (added > 0) {
            log("→ Nhập key file $name: +$added key")
            Toast.makeText(ctx, "Đã nhập $added key từ $name", Toast.LENGTH_LONG).show()
            // Cập nhật lại thông báo số key nếu đang có dump
            setState("✓ Đã nhập $added key — tổng kho: ${KeyDictionary.status(ctx).total} key")
        } else {
            Toast.makeText(ctx, "File không có key hex 12 ký tự hợp lệ", Toast.LENGTH_LONG).show()
        }
    }

    private fun toggleDetails() {
        detailsOpen = !detailsOpen
        tvProfile.visibility = if (detailsOpen) View.VISIBLE else View.GONE
        scrollLog.visibility = if (detailsOpen) View.VISIBLE else View.GONE
        btnDetail.text = if (detailsOpen) "THU GỌN ▴" else "CHI TIẾT THẺ & LOG ▾"
        if (detailsOpen) scrollLog.post { scrollLog.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setState(s: String) {
        tvStatus.text = s
    }

    private fun onTag(tag: Tag) {
        // Đang chờ thẻ đích để WIPE → ưu tiên xoá
        if (CardWriter.WriteQueue.wipeMode) {
            performWipe(tag)
            return
        }
        // Đang chờ thẻ đích để ghi → ưu tiên ghi
        if (CardWriter.WriteQueue.pending != null) {
            performWrite(tag)
            return
        }
        lastTag = tag
        currentDump = null
        radar.detected = true
        val uid = Hex.bytesToHex(tag.id)

        panelResult.visibility = View.VISIBLE
        val a = android.nfc.tech.NfcA.get(tag)
        val atqa = a?.let { Hex.bytesToHex(it.atqa) } ?: "--"
        val sakInt = (a?.sak ?: -1).toInt()
        val profile = CardProfile.describe(tag, sakInt, atqa)
        chipType.text = profile.name
        chipSize.text = "UID ${tag.id.size}B"
        tvUid.text = uid.chunked(2).joinToString(" ")
        tvAtqa.text = "ATQA: $atqa"
        tvSak.text = "SAK: " + if (sakInt >= 0) String.format("%02X", sakInt) else "--"
        val ndefPreview = runCatching { TagReader.formatNdef(Ndef.get(tag)?.cachedNdefMessage) }.getOrDefault("")
        tvProfile.text = "📍 DÙNG PHỔ BIẾN: ${profile.typicalUse}\n\n🛠 LÀM ĐƯỢC:\n${profile.actions}\n\n⚠ LƯU Ý:\n${profile.notes}" +
                if (ndefPreview.isNotBlank()) "\n\n📡 NDEF:\n$ndefPreview" else ""

        btnSave.visibility = View.GONE
        btnEmu.visibility = View.GONE
        btnWrite.visibility = View.GONE
        btnDump.visibility = View.VISIBLE
        btnDump.text = getString(R.string.btn_read_dump)

        if (TagReader.isClassic(tag)) {
            setState("✓ Nhận thẻ — bấm ĐỌC TOÀN BỘ THẺ")
            // KIỂM TRA THẺ MA: probe backdoor Gen1A (không cần auth)
            gen1aDetected = false
            tvMagic.visibility = View.VISIBLE
            tvMagic.setTextColor(android.graphics.Color.parseColor("#7C8FA5"))
            tvMagic.text = "⏳ Đang kiểm tra backdoor Gen1A…"
            val ctx = context
            Thread {
                val gen1a = TagReader.probeGen1a(tag)
                main.post {
                    val c = context
                    if (!isAdded || c == null) return@post
                    gen1aDetected = gen1a
                    if (gen1a) {
                        tvMagic.setTextColor(ContextCompat.getColor(c, R.color.green))
                        tvMagic.text = "🟢 THẺ MA GEN1A — backdoor OK → ghi UID được (SAO CHÉP + tick Ghi cả UID)"
                    } else {
                        tvMagic.setTextColor(ContextCompat.getColor(c, R.color.textDim))
                        tvMagic.text = "⚪ Không phản hồi backdoor Gen1A — kết luận sau khi dump block 0"
                    }
                }
            }.start()
        } else if (TagReader.isUltralight(tag)) {
            setState("✓ Nhận thẻ Ultralight/NTAG — bấm ĐỌC TOÀN BỘ THẺ")
            tvMagic.visibility = View.GONE
        } else {
            setState("✓ Nhận thẻ — chỉ đọc được UID")
            btnDump.text = "LƯU UID"
            tvMagic.visibility = View.GONE
        }
        log("Quét: ${profile.name} | UID: $uid")
    }

    private fun startDump() {
        val tag = lastTag ?: run {
            setState("Không có thẻ — đưa thẻ vào lại")
            return
        }
        val ctx = requireContext()
        btnDump.isEnabled = false
        setState("⏳ Đang đọc…")
        progress.visibility = View.VISIBLE
        val keys = KeyDictionary.load(ctx)
        log("Dump với ${keys.size} key (cơ bản + extended + hotel + tự nhập)…")

        val listener = object : TagReader.Listener {
            override fun onLog(msg: String) {
                main.post { log(msg) }
            }

            override fun onProgress(done: Int, total: Int) {
                main.post {
                    if (total > 0) {
                        progress.max = total
                        progress.progress = done
                        setState("⏳ Đang đọc… $done/$total")
                    } else {
                        setState("⏳ Đang đọc… $done page")
                    }
                }
            }
        }

        Thread {
            val d: CardDump? = when {
                TagReader.isClassic(tag) -> TagReader.dumpClassic(tag, keys, listener)
                TagReader.isUltralight(tag) -> TagReader.dumpUltralight(tag, listener)
                else -> TagReader.dumpUidOnly(tag)
            }
            main.post {
                if (!isAdded) return@post
                btnDump.isEnabled = true
                progress.visibility = View.GONE
                if (d == null) {
                    setState("✗ Đọc thất bại — thử lại")
                    log("✗ Đọc thất bại")
                    return@post
                }
                currentDump = d
                lastTag = null
                btnDump.text = getString(R.string.btn_read_dump)
                if (d.bytes > 16) {
                    var keyLine: String
                    if (d.isUltralightDump) {
                        keyLine = "không cần key"
                    } else {
                        val total = d.keysA.size
                        val found = d.keysA.indices.count { d.keysA[it].isNotEmpty() || d.keysB.getOrNull(it)?.isNotEmpty() == true }
                        keyLine = "key $found/$total sector"
                    }
                    setState("✅ Đọc xong ${d.bytes}B • đã lưu • $keyLine")
                    btnEmu.visibility = View.VISIBLE
                    btnWrite.visibility = View.VISIBLE
                } else {
                    setState("✅ Đã lưu UID ${d.bytes}B")
                    btnEmu.visibility = View.VISIBLE
                }
                var extra = ""
                if (!d.isUltralightDump && d.keysA.isNotEmpty()) {
                    val total = d.keysA.size
                    val found = d.keysA.indices.count { d.keysA[it].isNotEmpty() || d.keysB.getOrNull(it)?.isNotEmpty() == true }
                    extra = if (found == 0) "\n\nKẾT QUẢ DUMP: ⚠ Không mở được sector nào — thẻ dùng key riêng (có thể clone UID sang thẻ ma nếu reader chỉ check UID)."
                    else "\n\nKẾT QUẢ DUMP: mở được $found/$total sector bằng kho key."
                    if (found < total) extra += "\n→ Thêm key riêng ở KHO KEY nếu bạn biết key."
                }
                if (d.ndef.isNotBlank()) extra += "\n\n📡 NDEF:\n${d.ndef}"
                if (extra.isNotEmpty()) tvProfile.append(extra)
                // Kiểm tra pattern xuất xưởng Gen2/CUID sau khi có block 0
                if (!d.isUltralightDump && d.blocks.isNotEmpty() && d.blocks[0].length == 32) {
                    val ctx2 = context
                    if (ctx2 != null) {
                        when {
                            TagReader.isFactoryBlock0(d.blocks[0]) -> {
                                tvMagic.setTextColor(ContextCompat.getColor(ctx2, R.color.amber))
                                tvMagic.text = "🟡 Block 0 còn pattern xuất xưởng → THẺ MA Gen2/CUID (mới) — bấm SAO CHÉP + Ghi cả UID để xác nhận"
                            }
                            !gen1aDetected -> {
                                tvMagic.setTextColor(ContextCompat.getColor(ctx2, R.color.red))
                                tvMagic.text = "🔴 THẺ THƯỜNG — block 0 đã khóa cứng, KHÔNG đổi được UID (cần thẻ ma Gen1A/CUID)"
                            }
                        }
                    }
                }
                saveCurrent(false)
            }
        }.start()
    }

    private fun saveCurrent(showToast: Boolean) {
        val d = currentDump ?: return
        val ctx = context ?: return
        if (d.name.isBlank()) {
            d.name = "Thẻ " + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        }
        DumpStore.save(ctx, d)
        if (showToast) {
            Toast.makeText(ctx, "Đã lưu: ${d.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showWriteDialog() {
        val src = currentDump ?: run {
            Toast.makeText(requireContext(), "Phải dump thẻ trước khi sao chép", Toast.LENGTH_SHORT).show()
            return
        }
        val view = layoutInflater.inflate(R.layout.layout_write_options, null)
        val chkUid = view.findViewById<android.widget.CheckBox>(R.id.chkUid)
        val chkKeys = view.findViewById<android.widget.CheckBox>(R.id.chkKeys)
        if (src.isUltralightDump) {
            chkUid.isEnabled = false
            chkKeys.isEnabled = false
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Sao chép sang thẻ khác")
            .setView(view)
            .setPositiveButton("Xác nhận — đưa thẻ đích vào") { _, _ ->
                CardWriter.WriteQueue.pending = src
                CardWriter.WriteQueue.withUid = chkUid.isChecked
                CardWriter.WriteQueue.withKeys = chkKeys.isChecked
                setState("⏳ Đưa THẺ ĐÍCH (trắng/ma) vào…")
                log("→ Chế độ ghi: chờ thẻ đích")
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun performWrite(target: Tag) {
        val src = CardWriter.WriteQueue.pending ?: return
        val ctx = context ?: return
        val keys = KeyDictionary.load(ctx)
        setState("⏳ Đang ghi…")
        log("→ Ghi ${src.type} sang thẻ đích")
        val listener = object : CardWriter.Listener {
            override fun onLog(msg: String) {
                main.post { log(msg) }
            }

            override fun onProgress(done: Int, total: Int) {
                main.post {
                    if (total > 0) {
                        progress.max = total
                        progress.progress = done
                        progress.visibility = View.VISIBLE
                        setState("⏳ Đang ghi… $done/$total")
                    }
                }
            }
        }
        Thread {
            val res: String = when {
                TagReader.isClassic(target) -> CardWriter.writeClassic(
                    target, src, CardWriter.WriteQueue.withUid, CardWriter.WriteQueue.withKeys, keys, listener
                )
                TagReader.isUltralight(target) && src.isUltralightDump ->
                    CardWriter.writeUltralight(target, src, listener)
                else -> "Thẻ đích không hỗ trợ ghi (loại không khớp: nguồn ${src.type})"
            }
            CardWriter.WriteQueue.pending = null
            main.post {
                if (!isAdded) return@post
                progress.visibility = View.GONE
                setState("✍️ Ghi xong")
                AlertDialog.Builder(requireContext())
                    .setTitle("Kết quả ghi")
                    .setMessage(res)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.start()
    }

    private fun performWipe(target: Tag) {
        val ctx = context ?: return
        val keys = KeyDictionary.load(ctx)
        setState("⏳ Đang xoá thẻ…")
        log("→ WIPE thẻ đích")
        val listener = object : CardWriter.Listener {
            override fun onLog(msg: String) {
                main.post { log(msg) }
            }

            override fun onProgress(done: Int, total: Int) {
                main.post {
                    if (total > 0) {
                        progress.max = total
                        progress.progress = done
                        progress.visibility = View.VISIBLE
                        setState("⏳ Đang xoá… $done/$total")
                    }
                }
            }
        }
        Thread {
            val res: String = when {
                TagReader.isClassic(target) -> CardWriter.wipeClassic(target, keys, listener)
                TagReader.isUltralight(target) -> CardWriter.wipeUltralight(target, listener)
                else -> "WIPE chỉ hỗ trợ MIFARE Classic / Ultralight / NTAG"
            }
            CardWriter.WriteQueue.wipeMode = false
            main.post {
                if (!isAdded) return@post
                progress.visibility = View.GONE
                setState("✅ Xoá xong")
                AlertDialog.Builder(requireContext())
                    .setTitle("Kết quả xoá thẻ")
                    .setMessage(res)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.start()
    }

    private fun log(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        tvLog.append("[$ts] $msg\n")
        scrollLog.post { scrollLog.fullScroll(View.FOCUS_DOWN) }
    }

    companion object {
        private const val REQ_KEY_FILE = 7002
    }
}
