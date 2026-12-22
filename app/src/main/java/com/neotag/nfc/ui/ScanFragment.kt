package com.neotag.nfc.ui

import android.nfc.Tag
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

    private lateinit var radar: RadarView
    private lateinit var tvStatus: TextView
    private lateinit var panelResult: View
    private lateinit var chipType: TextView
    private lateinit var chipSize: TextView
    private lateinit var tvUid: TextView
    private lateinit var tvAtqa: TextView
    private lateinit var tvSak: TextView
    private lateinit var tvProfile: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var tvProgress: TextView
    private lateinit var btnDump: MaterialButton
    private lateinit var btnSave: MaterialButton
    private lateinit var btnEmu: MaterialButton
    private lateinit var btnWrite: MaterialButton
    private lateinit var btnWipe: MaterialButton
    private lateinit var tvLog: TextView
    private lateinit var tvGuide: TextView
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
        tvProfile = view.findViewById(R.id.tvProfile)
        progress = view.findViewById(R.id.progress)
        tvProgress = view.findViewById(R.id.tvProgress)
        btnDump = view.findViewById(R.id.btnDump)
        btnSave = view.findViewById(R.id.btnSave)
        btnEmu = view.findViewById(R.id.btnEmu)
        btnWrite = view.findViewById(R.id.btnWrite)
        btnWipe = view.findViewById(R.id.btnWipe)
        tvLog = view.findViewById(R.id.tvLog)
        tvGuide = view.findViewById(R.id.tvGuide)
        scrollLog = view.findViewById(R.id.scrollLog)

        btnDump.setOnClickListener { startDump() }
        btnSave.setOnClickListener { saveCurrent(true) }
        btnEmu.setOnClickListener {
            val d = currentDump ?: return@setOnClickListener
            AlertDialog.Builder(requireContext())
                .setTitle("Mô phỏng HCE — đọc kỹ")
                .setMessage(
                    "HCE chỉ hoạt động với reader đọc ISO 14443-4 (rất hiếm).\n\n" +
                    "Reader thang máy/xe/cửa đa số chỉ check UID → KHÔNG nhận máy, vì Android không cho phép đổi UID.\n\n" +
                    "Muốn bản clone dùng thật: bấm SAO CHÉP SANG THẺ KHÁC và ghi sang thẻ ma Gen1A/CUID."
                )
                .setPositiveButton("VẪN BẬT") { _, _ ->
                    HceService.setActiveDump(requireContext(), d)
                    Toast.makeText(requireContext(), "Đang mô phỏng (HCE): ${d.name}", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }
        btnWrite.setOnClickListener { showWriteDialog() }
        btnWipe.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("⚠ XÓA SẠCH THẺ")
                .setMessage(
                    "Thẻ ĐƯA VÀO TIẾP THEO sẽ bị: data xoá về 0x00 + key trả về mặc định FFFFFFFFFFFF (cấu hình xuất xưởng).\n\n" +
                    "⚠ CHỈ dùng với thẻ trắng / thẻ ma / thẻ test của bạn.\n" +
                    "⚠ XOÁ THẺ GỐC thang máy = MẤT THẺ VĨNH VIỄN!\n" +
                    "⚠ Sector có key riêng (không trong từ điển) sẽ KHÔNG bị đụng tới."
                )
                .setPositiveButton("Tiếp tục — đưa thẻ vào") { _, _ ->
                    CardWriter.WriteQueue.wipeMode = true
                    CardWriter.WriteQueue.pending = null
                    tvStatus.text = "Đưa THẺ CẦN XOÁ vào mặt sau máy…"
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
        // Nhận thẻ bị buffer khi app vừa mở từ NFC hoặc trước đó đang ở tab khác
        act?.consumePendingTag()?.let { t -> main.post { onTag(t) } }
    }

    override fun onPause() {
        super.onPause()
        (activity as? MainActivity)?.tagSink = null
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
        chipSize.text = "UID ${tag.id.size} bytes"
        tvUid.text = uid.chunked(2).joinToString(" ")
        tvAtqa.text = "ATQA: $atqa"
        tvSak.text = "SAK: " + if (sakInt >= 0) String.format("%02X", sakInt) else "--"
        tvProfile.visibility = View.VISIBLE
        tvProfile.text = "📍 DÙNG PHỔ BIẾN: ${profile.typicalUse}\n\n🛠 LÀM ĐƯỢC:\n${profile.actions}\n\n⚠ LƯU Ý:\n${profile.notes}"

        btnSave.visibility = View.GONE
        btnEmu.visibility = View.GONE
        btnWrite.visibility = View.GONE
        btnDump.visibility = View.VISIBLE

        if (TagReader.isClassic(tag)) {
            tvStatus.text = "Đã phát hiện thẻ — bấm ĐỌC TOÀN BỘ THẺ để dump"
        } else if (TagReader.isUltralight(tag)) {
            tvStatus.text = "Thẻ Ultralight/NTAG — bấm ĐỌC TOÀN BỘ THẺ"
        } else {
            tvStatus.text = "Thẻ này chỉ đọc được UID (không hỗ trợ dump)"
            btnDump.text = "LƯU UID"
        }
        log("Đã quét: ${profile.name} | UID: $uid")
    }

    private fun startDump() {
        val tag = lastTag ?: run {
            tvStatus.text = "Không có thẻ — đưa thẻ vào lại"
            return
        }
        val ctx = requireContext()
        btnDump.isEnabled = false
        tvStatus.text = "Đang đọc thẻ…"
        progress.visibility = View.VISIBLE
        tvProgress.visibility = View.VISIBLE
        val keys = KeyDictionary.load(ctx)
        log("Bắt đầu dump với ${keys.size} key mặc định…")

        val listener = object : TagReader.Listener {
            override fun onLog(msg: String) {
                main.post { log(msg) }
            }
            override fun onProgress(done: Int, total: Int) {
                main.post {
                    if (total > 0) {
                        progress.max = total
                        progress.progress = done
                        tvProgress.text = "$done / $total"
                    } else {
                        tvProgress.text = "$done page…"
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
                btnDump.isEnabled = true
                progress.visibility = View.GONE
                tvProgress.visibility = View.GONE
                if (d == null) {
                    tvStatus.text = "Đọc thất bại — thử lại"
                    log("✗ Đọc thất bại")
                    return@post
                }
                currentDump = d
                lastTag = null
                btnDump.text = getString(R.string.btn_read_dump)
                if (d.bytes > 16) {
                    tvStatus.text = "Đọc xong! Đã lưu tự động"
                    btnSave.visibility = View.GONE
                    btnEmu.visibility = View.VISIBLE
                    btnWrite.visibility = View.VISIBLE
                    tvGuide.visibility = View.VISIBLE
                    val prefs = requireContext().getSharedPreferences("neotag", 0)
                    if (!prefs.getBoolean("clone_guide", false)) {
                        prefs.edit().putBoolean("clone_guide", true).apply()
                        AlertDialog.Builder(requireContext())
                            .setTitle("Đọc thẻ xong — cách tạo bản clone dùng thật")
                            .setMessage(
                                "Máy KHÔNG thể giả UID của thẻ (giới hạn Android, mọi app đều vậy).\n\n" +
                                "Để có bản clone chạy thật với reader thang máy/cửa:\n\n" +
                                "1. Mua THẺ MA Gen1A/CUID (~10-20k, tìm 'thẻ ma CUID')\n" +
                                "2. Bấm SAO CHÉP SANG THẺ KHÁC\n" +
                                "3. Tick GHI CẢ UID → đưa thẻ ma vào\n" +
                                "4. Thẻ ma giờ chạm reader như thẻ gốc 100%"
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                } else {
                    tvStatus.text = "Chỉ có UID — bấm LƯU UID để lưu"
                    btnSave.visibility = View.VISIBLE
                    btnEmu.visibility = View.VISIBLE
                    btnWrite.visibility = View.GONE
                }
                saveCurrent(false)
                // Cập nhật kết quả dò key vào hồ sơ thẻ
                val keyStatus = when {
                    d.keysA.any { it.isNotEmpty() } ->
                        "✓ CÓ sector dùng key xuất xưởng → clone data dễ dàng"
                    d.keysA.isNotEmpty() ->
                        "⚠ KHÔNG tìm thấy key nào → thẻ dùng key riêng (chỉ clone được UID sang thẻ ma)"
                    else -> ""
                }
                if (keyStatus.isNotEmpty()) tvProfile.append("\n\nKẾT QUẢ DUMP: $keyStatus")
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
                tvStatus.text = "Đưa THẺ ĐÍCH (thẻ trắng/ma) vào mặt sau máy…"
                log("→ Chế độ ghi: đang chờ thẻ đích")
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun performWrite(target: Tag) {
        val src = CardWriter.WriteQueue.pending ?: return
        val ctx = context ?: return
        val keys = KeyDictionary.load(ctx)
        tvStatus.text = "Đang ghi thẻ…"
        log("→ Bắt đầu ghi ${src.type} sang thẻ đích")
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
                        tvProgress.text = "ghi $done / $total"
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
                else -> "Thẻ đích không hỗ trợ ghi (loại không khớp)"
            }
            CardWriter.WriteQueue.pending = null
            main.post {
                progress.visibility = View.GONE
                tvProgress.visibility = View.GONE
                tvStatus.text = "Ghi xong — xem log"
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
        tvStatus.text = "Đang xoá thẻ…"
        log("→ WIPE: xoá sạch thẻ đích")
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
                        tvProgress.text = "wipe $done / $total"
                    }
                }
            }
        }
        Thread {
            val res: String = if (TagReader.isClassic(target)) {
                CardWriter.wipeClassic(target, keys, listener)
            } else {
                "WIPE chỉ hỗ trợ MIFARE Classic (thẻ Ultralight/NTAG không cần key nên ghi 0 trực tiếp được nếu muốn)"
            }
            CardWriter.WriteQueue.wipeMode = false
            main.post {
                progress.visibility = View.GONE
                tvProgress.visibility = View.GONE
                tvStatus.text = "Wipe xong — xem log"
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
}
