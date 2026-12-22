package com.neotag.nfc

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NfcA
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.neotag.nfc.Config
import com.neotag.nfc.ui.EmulateFragment
import com.neotag.nfc.ui.SavedFragment
import com.neotag.nfc.ui.ScanFragment
import com.neotag.nfc.ui.UpdateFragment
import com.neotag.nfc.update.UpdateManager

class MainActivity : AppCompatActivity() {

    /** Fragment đang hoạt động đăng ký để nhận Tag khi quét. */
    var tagSink: ((Tag) -> Unit)? = null

    /** Thẻ phát hiện khi fragment chưa sẵn sàng / đang ở tab khác — ScanFragment sẽ lấy khi resume. */
    private var pendingTag: Tag? = null

    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottom_nav)
        bottomNav.setOnItemSelectedListener { item ->
            val f: Fragment = when (item.itemId) {
                R.id.nav_saved -> SavedFragment()
                R.id.nav_emu -> EmulateFragment()
                R.id.nav_update -> UpdateFragment()
                else -> ScanFragment()
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, f)
                .commit()
            true
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, ScanFragment())
                .commit()
        }

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        if (nfcAdapter == null) {
            AlertDialog.Builder(this)
                .setTitle("Không có NFC")
                .setMessage("Thiết bị này không có NFC. App cần NFC để quét và mô phỏng thẻ.")
                .setPositiveButton("OK", null)
                .show()
        }

        showFirstRunDisclaimer()
        handleIntent(intent)
        autoCheckUpdate()
    }

    /** Kiểm tra bản mới 1 lần mỗi lần mở app; có bản mới → hỏi cài luôn. */
    private fun autoCheckUpdate() {
        if (Config.UPDATE_REPO.contains("OWNER")) return // chưa cấu hình repo
        val myCode = UpdateManager.currentVersionCode(this)
        Thread {
            val info = UpdateManager.checkUpdate() ?: return@Thread
            runOnUiThread {
                if (info.versionCode <= myCode) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("Có bản mới: ${info.versionName}")
                    .setMessage(
                        "Bản đang cài: code $myCode\nBản mới: code ${info.versionCode}\n\n" +
                        "Tải và cài đặt ngay?"
                    )
                    .setPositiveButton("Cài ngay") { _, _ ->
                        if (!UpdateManager.canInstall(this)) {
                            UpdateManager.openInstallPermissionSettings(this)
                        } else {
                            Toast.makeText(this, "Đang tải bản mới…", Toast.LENGTH_LONG).show()
                            Thread {
                                val ok = UpdateManager.downloadAndInstall(
                                    this, info, object : UpdateManager.Listener {}
                                )
                                if (!ok) {
                                    runOnUiThread {
                                        Toast.makeText(this, "Tải bản mới thất bại — thử lại ở tab Cập nhật", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.start()
                        }
                    }
                    .setNegativeButton("Để sau", null)
                    .show()
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == NfcAdapter.ACTION_TECH_DISCOVERED ||
            intent.action == NfcAdapter.ACTION_TAG_DISCOVERED ||
            intent.action == NfcAdapter.ACTION_NDEF_DISCOVERED
        ) {
            val tag: Tag? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
            }
            if (tag == null) return
            val sink = tagSink
            if (sink != null) {
                sink(tag)
            } else {
                // Đang ở tab khác hoặc app vừa mở từ NFC → lưu thẻ, tự chuyển về tab Quét
                pendingTag = tag
                val nav = findViewById<BottomNavigationView>(R.id.bottom_nav)
                if (nav.selectedItemId != R.id.nav_scan) {
                    nav.selectedItemId = R.id.nav_scan
                    Toast.makeText(this, "Thẻ NFC — chuyển tới tab Quét", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun consumePendingTag(): Tag? {
        val t = pendingTag
        pendingTag = null
        return t
    }

    override fun onResume() {
        super.onResume()
        enableDispatch()
    }

    override fun onPause() {
        super.onPause()
        disableDispatch()
    }

    private fun enableDispatch() {
        val ad = nfcAdapter ?: return
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val filters = arrayOf(
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED)
        )
        val techs = arrayOf(
            arrayOf(NfcA::class.java.name),
            arrayOf(MifareClassic::class.java.name),
            arrayOf(MifareUltralight::class.java.name),
            arrayOf(IsoDep::class.java.name),
            arrayOf(Ndef::class.java.name)
        )
        try {
            ad.enableForegroundDispatch(this, pi, filters, techs)
        } catch (_: IllegalStateException) {
        }
    }

    private fun disableDispatch() {
        try {
            nfcAdapter?.disableForegroundDispatch(this)
        } catch (_: IllegalStateException) {
        }
    }

    private fun showFirstRunDisclaimer() {
        val prefs = getSharedPreferences("neotag", MODE_PRIVATE)
        if (!prefs.getBoolean("disclaimer", false)) {
            AlertDialog.Builder(this)
                .setTitle("Lưu ý sử dụng")
                .setMessage(
                    "App chỉ dùng để sao lưu thẻ NFC CỦA BẠN, hoặc khi bạn được ủy quyền hợp lệ.\n\n" +
                    "Không dùng để truy cập trái phép hệ thống của người khác. Mọi rủi ro pháp lý do người dùng tự chịu."
                )
                .setPositiveButton("Tôi hiểu") { _, _ ->
                    prefs.edit().putBoolean("disclaimer", true).apply()
                }
                .setCancelable(false)
                .show()
        }
    }
}
