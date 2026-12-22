package com.neotag.nfc

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.CardWriter
import com.neotag.nfc.nfc.DumpStore
import com.neotag.nfc.nfc.HceService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CardDetailActivity : AppCompatActivity() {

    private var dump: CardDump? = null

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

        val tvName = findViewById<TextView>(R.id.tvName)
        val tvMeta = findViewById<TextView>(R.id.tvMeta)
        val tvBlocks = findViewById<TextView>(R.id.tvBlocks)

        tvName.text = d.name
        tvMeta.text = d.type + " • UID " + d.uid + " • " + d.bytes + " bytes • " +
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(d.timestamp))
        tvBlocks.text = buildDumpText(d)

        findViewById<MaterialButton>(R.id.btnWrite).setOnClickListener { showWriteDialog(d) }
        findViewById<MaterialButton>(R.id.btnExport).setOnClickListener { showExportDialog(d) }
        findViewById<MaterialButton>(R.id.btnEmulate).setOnClickListener {
            HceService.setActiveDump(this, d)
            Toast.makeText(this, "Đang mô phỏng (HCE): ${d.name}", Toast.LENGTH_LONG).show()
        }
        findViewById<MaterialButton>(R.id.btnRename).setOnClickListener { showRenameDialog(d, tvName, tvBlocks) }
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

    private fun showRenameDialog(d: CardDump, tvName: TextView, tvBlocks: TextView) {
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
            arrayOf("File .bin (thô — Flipper/Chameleon/MCT)", "File .json", "File .mct (MIFARE Classic Tool)")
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
        if (d.blocks.isEmpty()) return "(chỉ có UID — không dump được data)"
        if (d.keysA.isNotEmpty()) {
            var blk = 0
            for (s in d.keysA.indices) {
                val cnt = DumpStore.sectorBlockCount(s, d.keysA.size)
                sb.append("── Sector ").append(String.format(Locale.US, "%02d", s)).append(" ──\n")
                sb.append("Key A: ").append(d.keysA[s].ifEmpty { "............" })
                sb.append("  Key B: ").append(d.keysB[s].ifEmpty { "............" }).append("\n")
                for (b in 0 until cnt) {
                    val hex = d.blocks.getOrNull(blk) ?: ""
                    sb.append(String.format(Locale.US, "B%02d: ", blk))
                    if (hex.length == 32) {
                        sb.append(hex.chunked(2).joinToString(" "))
                    } else {
                        sb.append("?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ?? ??")
                    }
                    sb.append("\n")
                    blk++
                }
                sb.append("\n")
            }
        } else {
            d.blocks.forEachIndexed { i, hex ->
                sb.append(String.format(Locale.US, "P%02d: ", i))
                if (hex.length == 8) {
                    sb.append(hex.chunked(2).joinToString(" "))
                } else {
                    sb.append("?? ?? ?? ??")
                }
                sb.append("\n")
            }
        }
        return sb.toString()
    }
}
