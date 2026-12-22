package com.neotag.nfc.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.neotag.nfc.CardDetailActivity
import com.neotag.nfc.R
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.DumpStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SavedFragment : Fragment() {

    private lateinit var recycler: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: CardAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_saved, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recycler)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        adapter = CardAdapter { d -> openDetail(d) }
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refresh()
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
