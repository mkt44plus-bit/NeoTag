package com.neotag.nfc.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.neotag.nfc.R
import com.neotag.nfc.update.UpdateManager

class UpdateFragment : Fragment() {

    private val main = Handler(Looper.getMainLooper())
    private var pendingInfo: UpdateManager.UpdateInfo? = null

    private lateinit var tvVersion: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnCheck: MaterialButton
    private lateinit var btnInstall: MaterialButton
    private lateinit var progress: LinearProgressIndicator

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_update, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        tvVersion = view.findViewById(R.id.tvVersion)
        tvStatus = view.findViewById(R.id.tvStatus)
        btnCheck = view.findViewById(R.id.btnCheck)
        btnInstall = view.findViewById(R.id.btnInstall)
        progress = view.findViewById(R.id.progress)

        val ctx = requireContext()
        tvVersion.text = "Bản đang cài: v" + UpdateManager.currentVersionName(ctx) +
                " (code " + UpdateManager.currentVersionCode(ctx) + ")"

        btnCheck.setOnClickListener { doCheck() }
        btnInstall.setOnClickListener { startDownload() }
    }

    override fun onResume() {
        super.onResume()
        // Tự kiểm tra mỗi lần mở tab
        doCheck()
    }

    private fun doCheck() {
        val ctx = context ?: return
        tvStatus.text = "⏳ Đang kiểm tra…"
        btnInstall.visibility = View.GONE
        pendingInfo = null
        Thread {
            val outcome = UpdateManager.checkUpdateDetailed(ctx)
            main.post {
                if (!isAdded) return@post
                when (outcome.state) {
                    UpdateManager.CheckState.UP_TO_DATE -> {
                        tvStatus.text = "✓ Không có bản cập nhật nào — bạn đang dùng bản mới nhất"
                    }
                    UpdateManager.CheckState.NO_CONNECTION -> {
                        tvStatus.text = "✗ Không kết nối được GitHub — kiểm tra mạng rồi thử lại"
                    }
                    UpdateManager.CheckState.NOT_CONFIGURED -> {
                        tvStatus.text = "Chưa cấu hình repo cập nhật"
                    }
                    UpdateManager.CheckState.AVAILABLE -> {
                        val info = outcome.info!!
                        pendingInfo = info
                        tvStatus.text = "● CÓ BẢN MỚI: ${info.versionName}\nBấm TẢI VÀ CÀI ĐẶT để cập nhật"
                        btnInstall.visibility = View.VISIBLE
                    }
                }
            }
        }.start()
    }

    private fun startDownload() {
        val ctx = context ?: return
        val info = pendingInfo ?: return
        if (!UpdateManager.canInstall(ctx)) {
            Toast.makeText(
                ctx,
                "Cần bật quyền \"Cài ứng dụng không xác định\" cho NeoTag — bật xong quay lại bấm CÀI ĐẶT",
                Toast.LENGTH_LONG
            ).show()
            UpdateManager.openInstallPermissionSettings(ctx)
            return
        }
        btnInstall.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        tvStatus.text = "Đang tải bản mới…"
        Thread {
            val ok = UpdateManager.downloadAndInstall(ctx, info, object : UpdateManager.Listener {
                override fun onStatus(msg: String) {
                    main.post { tvStatus.text = msg }
                }
                override fun onProgress(percent: Int) {
                    main.post { progress.progress = percent }
                }
                override fun onError(msg: String) {
                    main.post {
                        if (isAdded) {
                            tvStatus.text = msg
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            })
            main.post {
                if (!isAdded) return@post
                btnInstall.isEnabled = true
                progress.visibility = View.GONE
                if (ok) {
                    tvStatus.text = "Đã mở trình cài đặt — bấm CÀI ĐẶT để hoàn tất"
                } else {
                    tvStatus.text = "Cài đặt thất bại — thử lại"
                }
            }
        }.start()
    }
}
