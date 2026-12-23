package com.neotag.nfc.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.neotag.nfc.Config
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Cơ chế tự cập nhật:
 * 1. Đọc release "latest" từ GitHub Releases của Config.UPDATE_REPO
 * 2. So sánh VCODE (ghi trong release notes) với versionCode đang cài
 * 3. Tải file .apk về cache rồi mở trình cài đặt của Android
 *
 * Workflow GitHub Actions sẽ tự build + publish release "latest" mỗi lần push code.
 */
object UpdateManager {

    data class UpdateInfo(
        val versionCode: Long,
        val versionName: String,
        val apkUrl: String,
        val notes: String,
        val sha256: String = ""
    )

    interface Listener {
        fun onStatus(msg: String) {}
        fun onProgress(percent: Int) {}
        fun onError(msg: String) {}
    }

    enum class CheckState { UP_TO_DATE, NO_CONNECTION, NOT_CONFIGURED, AVAILABLE }

    data class CheckOutcome(val state: CheckState, val info: UpdateInfo? = null)

    fun currentVersionCode(ctx: Context): Long = try {
        val pm = ctx.packageManager
        val pi = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, 0)
        }
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    } catch (e: Exception) {
        -1L
    }

    fun currentVersionName(ctx: Context): String = try {
        val pm = ctx.packageManager
        val pi = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, 0)
        }
        pi.versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /** Chạy trên thread nền. Trả về thông tin bản mới hơn, hoặc null nếu đã là bản mới / lỗi mạng. */
    fun checkUpdate(): UpdateInfo? = fetchLatest()

    /** Kiểm tra đầy đủ 4 trạng thái: đang mới nhất / lỗi mạng / chưa cấu hình / có bản mới. */
    fun checkUpdateDetailed(ctx: Context): CheckOutcome {
        if (Config.UPDATE_REPO.contains("OWNER")) return CheckOutcome(CheckState.NOT_CONFIGURED)
        val info = fetchLatest() ?: return CheckOutcome(CheckState.NO_CONNECTION)
        return if (info.versionCode > currentVersionCode(ctx)) {
            CheckOutcome(CheckState.AVAILABLE, info)
        } else {
            CheckOutcome(CheckState.UP_TO_DATE)
        }
    }

    private fun fetchLatest(): UpdateInfo? {
        return try {
            val url = URL("https://api.github.com/repos/" + Config.UPDATE_REPO + "/releases/latest")
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "NeoTag-App")
            val code = conn.responseCode
            if (code != 200) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()

            val json = JSONObject(body)
            val vcode = parseVCode(json.optString("body"))
            val name = json.optString("name", "")
            val assets = json.optJSONArray("assets") ?: return null
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name", "").endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url", "")
                    break
                }
            }
            if (apkUrl.isEmpty() || vcode <= 0) return null
            val sha = Regex("SHA256\\s*=\\s*([0-9a-fA-F]{64})").find(json.optString("body", ""))
                ?.groupValues?.getOrNull(1)?.lowercase() ?: ""
            UpdateInfo(vcode, name, apkUrl, json.optString("body", ""), sha)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseVCode(body: String): Long {
        val m = Regex("VCODE\\s*=\\s*(\\d+)").find(body) ?: return -1
        return m.groupValues[1].toLongOrNull() ?: -1
    }

    /** Tải APK về cache. Chạy trên thread nền. */
    fun download(ctx: Context, info: UpdateInfo, listener: Listener): File? {
        return try {
            val dir = File(ctx.cacheDir, "apk").apply { mkdirs() }
            val out = File(dir, "NeoTag-update.apk")
            val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("User-Agent", "NeoTag-App")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(16384)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        fos.write(buf, 0, n)
                        read += n
                        if (total > 0) listener.onProgress((read * 100 / total).toInt())
                    }
                }
            }
            conn.disconnect()
            // Xác minh SHA-256 nếu release có ghi (workflow tự chèn SHA256=...)
            if (info.sha256.isNotBlank()) {
                val actual = sha256(out)
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    runCatching { out.delete() }
                    listener.onError("SHA-256 không khớp — đã hủy cài đặt (file có thể bị can thiệp)")
                    return null
                }
            }
            out
        } catch (e: Exception) {
            listener.onError("Lỗi tải: " + e.message)
            null
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Máy đã được phép cài app từ nguồn không xác định chưa? */
    fun canInstall(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            ctx.packageManager.canRequestPackageInstalls()
        } else true
    }

    /** Mở màn hình bật quyền "Cài ứng dụng không xác định" cho NeoTag. */
    fun openInstallPermissionSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            i.data = Uri.parse("package:" + ctx.packageName)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(i) }
        }
    }

    /** Mở trình cài đặt Android với file APK đã tải. */
    fun install(ctx: Context, apk: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(ctx, "com.neotag.nfc.files", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Toàn bộ flow: tải + mở cài đặt. Trả về true nếu đã mở được trình cài. */
    fun downloadAndInstall(ctx: Context, info: UpdateInfo, listener: Listener): Boolean {
        val apk = download(ctx, info, listener) ?: return false
        listener.onStatus("Đã tải xong — mở trình cài đặt")
        return install(ctx, apk)
    }
}
