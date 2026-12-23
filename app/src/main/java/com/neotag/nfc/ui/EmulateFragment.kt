package com.neotag.nfc.ui

import android.content.ComponentName
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.neotag.nfc.R
import com.neotag.nfc.model.CardDump
import com.neotag.nfc.nfc.DumpStore
import com.neotag.nfc.nfc.HceService

class EmulateFragment : Fragment() {

    private lateinit var spinner: Spinner
    private lateinit var tvStatus: TextView
    private lateinit var tvDefault: TextView
    private lateinit var btnToggle: MaterialButton
    private lateinit var btnStop: MaterialButton
    private lateinit var btnPref: MaterialButton
    private var dumps: List<CardDump> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_emulate, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        spinner = view.findViewById(R.id.spinner)
        tvStatus = view.findViewById(R.id.tvStatus)
        tvDefault = view.findViewById(R.id.tvDefault)
        btnToggle = view.findViewById(R.id.btnToggle)
        btnStop = view.findViewById(R.id.btnStop)
        btnPref = view.findViewById(R.id.btnPref)

        btnToggle.setOnClickListener {
            val pos = spinner.selectedItemPosition
            if (pos < 0 || pos >= dumps.size) {
                Toast.makeText(requireContext(), "Chưa có thẻ nào đã lưu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val d = dumps[pos]
            val pref = HceService.enable(requireContext(), requireActivity(), d)
            updateStatus()
            Toast.makeText(
                requireContext(),
                if (pref) "Đang mô phỏng: ${d.name}" else "Đang mô phỏng (chưa đặt được HCE ưu tiên): ${d.name}",
                Toast.LENGTH_LONG
            ).show()
        }

        btnStop.setOnClickListener {
            HceService.disable(requireContext(), activity)
            updateStatus()
        }

        btnPref.setOnClickListener {
            val nfc = NfcAdapter.getDefaultAdapter(requireContext()) ?: return@setOnClickListener
            val ok = CardEmulation.getInstance(nfc)
                .setPreferredService(requireActivity(), ComponentName(requireContext(), HceService::class.java))
            Toast.makeText(
                requireContext(),
                if (ok) "Đã đặt làm dịch vụ ưu tiên (khi app mở)" else "Thiết lập thất bại",
                Toast.LENGTH_SHORT
            ).show()
            updateStatus()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        updateStatus()
    }

    override fun onPause() {
        super.onPause()
        // Không unset preferred service ở đây nữa: HCE cần duy trì khi chuyển tab / tắt màn hình.
        // Ưu tiên chỉ bị bỏ khi người dùng bấm TẮT MÔ PHỎNG.
    }

    private fun refresh() {
        val ctx = context ?: return
        dumps = DumpStore.list(ctx)
        val names = dumps.map { it.name + "  [" + it.type + "]" }
        spinner.adapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, names
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    private fun updateStatus() {
        val ctx = context ?: return
        val nfc = NfcAdapter.getDefaultAdapter(ctx)
        val cn = ComponentName(requireContext(), HceService::class.java)
        val isDefault = if (nfc != null) {
            CardEmulation.getInstance(nfc).isDefaultServiceForCategory(cn, CardEmulation.CATEGORY_OTHER)
        } else false

        tvStatus.text = if (HceService.emulating()) {
            "● ĐANG MỞ: mô phỏng \"" + HceService.activeName() + "\""
        } else {
            "○ TẮT — chọn thẻ rồi bấm BẬT MÔ PHỎNG"
        }
        tvDefault.text = if (isDefault) {
            "✓ NeoTag là ứng dụng HCE mặc định của máy"
        } else {
            "! Chưa phải mặc định — bấm ĐẶT LÀ DỊCH VỤ ƯU TIÊN, hoặc chọn NeoTag trong Cài đặt NFC > Tap & pay"
        }
    }
}
