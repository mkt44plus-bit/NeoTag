package com.neotag.nfc.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.neotag.nfc.CardDetailActivity
import com.neotag.nfc.R
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.DumpImport
import com.neotag.nfc.nfc.DumpStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SavedFragment : Fragment() {

    private lateinit var recycler: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: CardAdapter
    private val main = Handler(Looper.getMainLooper())

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_saved, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recycler)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        adapter = CardAdapter { d -> openDetail(d) }
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter
        view.findViewById<MaterialButton>(R.id.btnImport).setOnClickListener { pickDump() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun pickDump() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(i, "Chọn file dump .mct / .bin"), REQ_IMPORT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = context ?: return
        Thread {
            val outcome = runCatching {
                val name = displayName(ctx, uri)
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching Pair<String, CardDump?>("Không đọc được file", null)
                val d = DumpImport.importBytes(ctx, name, bytes)
                if (d == null) Pair("File không hợp lệ (chỉ nhận .mct chuẩn hoặc .bin Classic 320/1024/2048/4096B)", null)
                else Pair("Đã nhập: ${d.name} — ${d.type}", d)
            }.getOrElse { Pair("Lỗi nhập: ${it.message}", null) }
            main.post {
                if (!isAdded) return@post
                Toast.makeText(requireContext(), outcome.first, Toast.LENGTH_LONG).show()
                refresh()
            }
        }.start()
    }

    private fun displayName(ctx: android.content.Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Imported"
    }

    private fun refresh() {
        val ctx = context ?: return
        val items = DumpStore.list(ctx)
        adapter.items = items
        adapter.notifyDataSetChanged()
        tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openDetail(d: CardDump) {
        val i = Intent(requireContext(), CardDetailActivity::class.java)
        i.putExtra("id", d.id)
        startActivity(i)
    }

    companion object {
        private const val REQ_IMPORT = 7001
    }
}

class CardAdapter(val onClick: (CardDump) -> Unit) : RecyclerView.Adapter<CardAdapter.VH>() {

    var items: List<CardDump> = emptyList()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tvName)
        val chipType: TextView = v.findViewById(R.id.chipType)
        val tvUid: TextView = v.findViewById(R.id.tvUid)
        val tvDate: TextView = v.findViewById(R.id.tvDate)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_card, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val d = items[position]
        holder.tvName.text = d.name
        holder.chipType.text = d.type
        holder.tvUid.text = d.uid.chunked(2).joinToString(" ")
        holder.tvDate.text = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(d.timestamp)) +
                "  •  " + d.bytes + " bytes"
        holder.itemView.setOnClickListener { onClick(d) }
    }
}
