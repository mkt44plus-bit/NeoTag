package com.neotag.nfc

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.CardWriter
import com.neotag.nfc.nfc.ClassicAnalysis
import com.neotag.nfc.nfc.DumpStore
import com.neotag.nfc.nfc.HceService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CardDetailActivity : AppCompatActivity() {

    private var dump: CardDump? = null
    private lateinit var tvName: TextView
    private lateinit var tvMeta: TextView
    private lateinit var tvBlocks: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val id = intent.getStringExtra("id") ?: finish().let { return }
        val d = DumpStore.load(this, id)
        if (d == null) {
            Toast.makeText(this, "Không tìm thấy thẻ", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        dump = d

        tvName = findViewById(R.id.tvName)
        tvMeta = findViewById(R.id.tvMeta)
        tvBlocks = findViewById(R.id.tvBlocks)

        tvName.text = d.name
        tvMeta.text = d.type + " • UID " + d.uid + " • " + d.bytes + " bytes • " +
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(d.timestamp))
        refreshBlocks(d)

        findViewById<MaterialButton>(R.id.btnWrite).setOnClickListener { showWriteDialog(d) }
        findViewById<MaterialButton>(R.id.btnExport).setOnClickListener { showExportDialog(d) }
        findViewById<MaterialButton>(R.id.btnEmulate).setOnClickListener {
            val pref = HceService.enable(this, this, d)
            Toast.makeText(
                this,
                if (pref) "Đang mô phỏng (HCE): ${d.name}" else "Đang bật HCE (chưa đặt được ưu tiên): ${d.name}",
                Toast.LENGTH_LONG
            ).show()
        }
        findViewById<MaterialButton>(R.id.btnRename).setOnClickListener { showRenameDialog(d) }
        findViewById<MaterialButton>(R.id.btnEdit).setOnClickListener { showEditBlockDialog(d) }
        findViewById<MaterialButton>(R.id.btnDiff).setOnClickListener { showDiffDialog(d) }
        findViewById<MaterialButton>(R.id.btnDelete).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Xóa thẻ?")
                .setMessage(d.name)
                .setPositiveButton("Xóa") { _, _ ->
                    DumpStore.delete(this, d.id)
                    finish()
                }
                .setNegativeButton("Hủy", null)
                .show()
        }
    }

    private fun refreshBlocks(d: CardDump) {
        tvBlocks.text = buildDumpText(d)
    }

    private fun showRenameDialog(d: CardDump) {
        val input = EditText(this)
        input.setText(d.name)
        AlertDialog.Builder(this)
            .setTitle("Đổi tên")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                d.name = input.text.toString().trim().ifEmpty { d.name }
                DumpStore.save(this, d)
                tvName.text = d.name
                Toast.makeText(this, "Đã đổi tên", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showWriteDialog(d: CardDump) {
        val view = layoutInflater.inflate(R.layout.layout_write_options, null)
        val chkUid = view.findViewById<android.widget.CheckBox>(R.id.chkUid)
        val chkKeys = view.findViewById<android.widget.CheckBox>(R.id.chkKeys)
        if (d.isUltralightDump) {
            chkUid.isEnabled = false
            chkKeys.isEnabled = false
        }
        AlertDialog.Builder(this)
            .setTitle("Sao chép sang thẻ khác")
            .setView(view)
            .setPositiveButton("Xác nhận") { _, _ ->
                CardWriter.WriteQueue.pending = d
                CardWriter.WriteQueue.withUid = chkUid.isChecked
                CardWriter.WriteQueue.withKeys = chkKeys.isChecked
                Toast.makeText(this, "Về tab QUÉT và đưa thẻ đích vào để ghi", Toast.LENGTH_LONG).show()
                finish()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showExportDialog(d: CardDump) {
        val options = if (d.isUltralightDump) {
            arrayOf("File .bin (thô)", "File .json")
        } else {
            arrayOf("File .bin (thô — Flipper/Chameleon/Proxmark)", "File .json", "File .mct (chuẩn MIFARE Classic Tool)")
        }
        AlertDialog.Builder(this)
            .setTitle("Xuất dữ liệu")
            .setItems(options) { _, which ->
                val f: File = when (which) {
                    1 -> DumpStore.exportJson(this, d)
                    2 -> DumpStore.exportMct(this, d)
                    else -> DumpStore.exportBin(this, d)
                }
                share(f)
            }
            .show()
    }

    private fun showEditBlockDialog(d: CardDump) {
        if (d.blocks.isEmpty()) {
            Toast.makeText(this, "Thẻ chỉ có UID — không có block để sửa", Toast.LENGTH_SHORT).show()
            return
        }
        val isUl = d.isUltralightDump
        val unitHex = if (isUl) 8 else 32
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        val edIndex = EditText(this).apply {
            hint = "Số block / page (0..${d.blocks.size - 1})"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("0")
        }
        val edHex = EditText(this).apply {
            hint = if (isUl) "4 byte hex (8 ký tự)" else "16 byte hex (32 ký tự)"
            setText(d.blocks[0])
            setTextColor(android.graphics.Color.WHITE)
        }
        box.addView(TextView(this).apply { text = "SỬA BLOCK (hex)"; setTextColor(0xFF14F0FF.toInt()) })
        box.addView(edIndex)
        box.addView(edHex)
        AlertDialog.Builder(this)
            .setTitle("Sửa dump — ${d.name}")
            .setView(box)
            .setPositiveButton("Lưu block") { _, _ ->
                val idx = edIndex.text.toString().trim().toIntOrNull()
                if (idx == null || idx !in d.blocks.indices) {
                    Toast.makeText(this, "Số block không hợp lệ", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val hex = edHex.text.toString().replace(" ", "").trim().uppercase(Locale.US)
                if (hex.length != unitHex || !hex.all { it in '0'..'9' || it in 'A'..'F' }) {
                    Toast.makeText(this, "Cần đúng $unitHex ký tự hex", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                d.blocks[idx] = hex
                // Nếu sửa block trailer của Classic, cập nhật luôn Key A/B lưu kèm
                if (d.isClassicDump) {
                    var blk = 0
                    for (s in d.keysA.indices) {
                        val c = DumpStore.sectorBlockCount(s, d.keysA.size)
                        if (idx == blk + c - 1) {
                            val b = com.neotag.nfc.util.Hex.hexToBytes(hex)
                            d.keysA[s] = com.neotag.nfc.util.Hex.bytesToHex(b.copyOfRange(0, 6))
                            d.keysB[s] = com.neotag.nfc.util.Hex.bytesToHex(b.copyOfRange(10, 16))
                            break
                        }
                        blk += c
                    }
                }
                DumpStore.save(this, d)
                refreshBlocks(d)
                Toast.makeText(this, "Đã sửa block $idx", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showDiffDialog(d: CardDump) {
        val others = DumpStore.list(this).filter { it.id != d.id }
        if (others.isEmpty()) {
            Toast.makeText(this, "Chưa có dump khác để so sánh", Toast.LENGTH_SHORT).show()
            return
        }
        val names = others.map { "${it.name} [${it.type}] — ${it.blocks.size} block" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("So sánh với…")
            .setItems(names) { _, which -> showDiffResult(d, others[which]) }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showDiffResult(a: CardDump, b: CardDump) {
        val max = maxOf(a.blocks.size, b.blocks.size)
        val diffs = ArrayList<String>()
        var different = 0
        for (i in 0 until max) {
            val x = a.blocks.getOrNull(i) ?: "(thiếu)"
            val y = b.blocks.getOrNull(i) ?: "(thiếu)"
            if (x != y) {
                different++
                if (diffs.size < 16) diffs.add("Block $i:\n  A: ${x.ifEmpty { "(trống)" }}\n  B: ${y.ifEmpty { "(trống)" }}")
            }
        }
        val sb = StringBuilder()
        sb.append("A: ${a.name} (${a.type})\nB: ${b.name} (${b.type})\n\n")
        sb.append("Khác nhau $different/$max block")
        if (a.uid != b.uid) sb.append("\nUID khác: ${a.uid} ≠ ${b.uid}")
        if (different > 0) {
            sb.append("\n\n").append(diffs.joinToString("\n\n"))
            if (different > diffs.size) sb.append("\n\n… và ${different - diffs.size} block khác nữa")
        } else sb.append("\nGiống hệt nhau ✓")
        AlertDialog.Builder(this)
            .setTitle("Kết quả so sánh")
            .setMessage(sb.toString())
            .setPositiveButton("OK", null)
            .show()
    }

    private fun share(f: File) {
        val uri = FileProvider.getUriForFile(this, "com.neotag.nfc.files", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Chia sẻ: " + f.name))
    }

    private fun buildDumpText(d: CardDump): String {
        val sb = StringBuilder()
        if (d.ndef.isNotBlank()) {
            sb.append("📡 NDEF:\n").append(d.ndef).append("\n\n")
        }
        if (d.blocks.isEmpty()) return sb.append("(chỉ có UID — không dump được data)").toString()
        if (d.isUltralightDump) {
            d.blocks.forEachIndexed { i, hex ->
                sb.append(String.format(Locale.US, "P%02d: ", i))
                if (hex.length == 8) sb.append(hex.chunked(2).joinToString(" ")) else sb.append("?? ?? ?? ??")
                sb.append('\n')
            }
            return sb.toString()
        }
        if (d.keysA.isNotEmpty()) {
            d.blocks.getOrNull(0)?.let { b0 ->
                ClassicAnalysis.checkClassicBcc(b0)?.let { sb.append("BCC: ").append(it).append("\n\n") }
            }
            var blk = 0
            for (s in d.keysA.indices) {
                val cnt = DumpStore.sectorBlockCount(s, d.keysA.size)
                sb.append("── Sector ").append(String.format(Locale.US, "%02d", s)).append(" ──\n")
                sb.append("Key A: ").append(d.keysA[s].ifEmpty { "............" })
                sb.append("  Key B: ").append(d.keysB.getOrNull(s)?.ifEmpty { "............" } ?: "............").append("\n")
                for (b in 0 until cnt) {
                    val hex = d.blocks.getOrNull(blk) ?: ""
                    sb.append(String.format(Locale.US, "B%02d: ", blk))
                    if (hex.length == 32) {
                        sb.append(hex.chunked(2).joinToString(" "))
                        sb.append("  |").append(ClassicAnalysis.ascii(hex)).append("|")
                        ClassicAnalysis.decodeValueBlock(hex)?.let { sb.append("  ⚑ ").append(it) }
                        sb.append('\n')
                        if (b == cnt - 1) {
                            for (line in ClassicAnalysis.describeSector(hex, cnt)) sb.append("   ").append(line).append('\n')
                        }
                    } else {
                        sb.append("?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ??\n")
                    }
                    blk++
                }
                sb.append('\n')
            }
        } else {
            d.blocks.forEachIndexed { i, hex ->
                sb.append(String.format(Locale.US, "P%02d: ", i))
                if (hex.length == 8) sb.append(hex.chunked(2).joinToString(" ")) else sb.append("?? ?? ?? ??")
                sb.append('\n')
            }
        }
        return sb.toString()
    }
}
