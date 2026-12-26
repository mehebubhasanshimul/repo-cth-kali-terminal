package com.cyberteamhelp.kaliterminal

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Shared live state for the in-app Kali rootfs download (polled by the WebView UI). */
object DownloadState {
    @Volatile var stage = "idle"        // idle|downloading|verifying|copying|done|error|cancelled
    @Volatile var downloaded = 0L
    @Volatile var total = 0L
    @Volatile var speedBps = 0L
    @Volatile var etaSec = -1L
    @Volatile var message = ""
    @Volatile var fileName = ""
    @Volatile var verified = false
    @Volatile var cancelRequested = false

    fun arch(): String =
        if (Build.SUPPORTED_ABIS.any { it.contains("arm64") }) "arm64" else "armhf"
    fun rootfsName(): String =
        if (arch() == "arm64") "kali-nethunter-rootfs-full-arm64.tar.xz"
        else "kali-nethunter-rootfs-minimal-armhf.tar.xz"

    fun json(): String = JSONObject()
        .put("stage", stage).put("downloaded", downloaded).put("total", total)
        .put("speed", speedBps).put("eta", etaSec).put("message", message)
        .put("fileName", fileName).put("verified", verified)
        .put("percent", if (total > 0) (downloaded * 100 / total).toInt() else 0)
        .toString()
}

/**
 * Downloads the official Kali NetHunter full rootfs inside the app with a visible
 * foreground notification (progress + Cancel), resume support, SHA-256 check
 * against the official SHA256SUMS, then copies it to Download/CTH-Kali/ so
 * Termux (after termux-setup-storage) can install it. Nothing is hidden.
 */
class DownloadService : Service() {
    @Volatile private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("download", "CTH Kali Download", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(text: String, percent: Int): android.app.Notification {
        val open = PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 11,
            Intent(this, DownloadService::class.java).setAction("CANCEL"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "download")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("🐉 Kali rootfs ডাউনলোড হচ্ছে")
            .setContentText(text).setOngoing(true).setContentIntent(open)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
            .build()
    }

    private fun notifyProgress() {
        val pct = if (DownloadState.total > 0)
            (DownloadState.downloaded * 100 / DownloadState.total).toInt() else -1
        val mb = { b: Long -> "%.0f MB".format(b / 1048576.0) }
        val text = when (DownloadState.stage) {
            "downloading" -> "$pct% · ${mb(DownloadState.downloaded)} / ${mb(DownloadState.total)}" +
                " · ${"%.1f".format(DownloadState.speedBps / 1048576.0)} MB/s"
            "verifying" -> "SHA-256 যাচাই হচ্ছে…"
            "copying" -> "Download/CTH-Kali-তে কপি হচ্ছে…"
            else -> DownloadState.message
        }
        getSystemService(NotificationManager::class.java).notify(8, notification(text, pct))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "CANCEL") {
            DownloadState.cancelRequested = true
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) return START_STICKY
        DownloadState.cancelRequested = false
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(8, notification("শুরু হচ্ছে…", -1),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(8, notification("শুরু হচ্ছে…", -1))
        } catch (e: Exception) { startForeground(8, notification("শুরু হচ্ছে…", -1)) }
        worker = thread { runDownload() }
        return START_STICKY
    }

    private fun fail(msg: String) {
        DownloadState.stage = "error"; DownloadState.message = msg
        getSystemService(NotificationManager::class.java).notify(8, notification("❌ $msg", 0))
        stopForeground(STOP_FOREGROUND_DETACH); stopSelf()
    }

    private fun runDownload() {
        val name = DownloadState.rootfsName()
        DownloadState.fileName = name
        DownloadState.verified = false
        val base = "https://kali.download/nethunter-images/current/rootfs"
        val dir = getExternalFilesDir(null) ?: filesDir
        val part = File(dir, "$name.part")
        try {
            // ---- download with resume ----
            DownloadState.stage = "downloading"
            DownloadState.message = "Kali সার্ভার থেকে rootfs নামছে…"
            var existing = if (part.exists()) part.length() else 0L
            var conn = (URL("$base/$name").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000; readTimeout = 60000
                setRequestProperty("User-Agent", "CTHKaliTerminal/1.5.0")
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            var code = conn.responseCode
            if (code == 416) { // already complete
                DownloadState.downloaded = existing; DownloadState.total = existing
            } else {
                if (code == 200) existing = 0 // server ignored Range -> restart
                if (code != 200 && code != 206) { fail("সার্ভার উত্তর দিল $code — পরে আবার চেষ্টা করো"); return }
                val len = conn.contentLengthLong
                DownloadState.total = if (len > 0) existing + len else 0
                DownloadState.downloaded = existing
                val raf = RandomAccessFile(part, "rw"); raf.seek(existing)
                val input = conn.inputStream
                val buf = ByteArray(256 * 1024)
                var lastT = System.currentTimeMillis(); var lastB = DownloadState.downloaded
                while (true) {
                    if (DownloadState.cancelRequested) {
                        raf.close(); input.close(); conn.disconnect()
                        DownloadState.stage = "cancelled"
                        DownloadState.message = "বাতিল — আবার চাপলে যেখান থেকে থেমেছিল সেখান থেকে নামবে (resume)"
                        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return
                    }
                    val n = input.read(buf)
                    if (n < 0) break
                    raf.write(buf, 0, n)
                    DownloadState.downloaded += n
                    val now = System.currentTimeMillis()
                    if (now - lastT >= 700) {
                        val inst = (DownloadState.downloaded - lastB) * 1000 / (now - lastT)
                        DownloadState.speedBps =
                            if (DownloadState.speedBps == 0L) inst else (DownloadState.speedBps * 2 + inst) / 3
                        DownloadState.etaSec = if (DownloadState.speedBps > 0 && DownloadState.total > 0)
                            (DownloadState.total - DownloadState.downloaded) / DownloadState.speedBps else -1
                        lastT = now; lastB = DownloadState.downloaded
                        notifyProgress()
                    }
                }
                raf.close(); input.close(); conn.disconnect()
            }
            if (DownloadState.total > 0 && part.length() < DownloadState.total) {
                fail("ডাউনলোড অসম্পূর্ণ (${part.length()}/${DownloadState.total}) — আবার চাপলে resume হবে"); return
            }

            // ---- SHA-256 verify against official SHA256SUMS (best effort, reported honestly) ----
            DownloadState.stage = "verifying"; DownloadState.message = "SHA-256 যাচাই হচ্ছে…"; notifyProgress()
            try {
                val sums = (URL("$base/SHA256SUMS").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000; readTimeout = 20000
                }.inputStream.bufferedReader().readText()
                val expected = sums.lineSequence()
                    .firstOrNull { it.contains(name) }?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                if (!expected.isNullOrBlank()) {
                    val md = MessageDigest.getInstance("SHA-256")
                    FileInputStream(part).use { fis ->
                        val b = ByteArray(1024 * 1024); var read: Int
                        var hashed = 0L
                        while (fis.read(b).also { read = it } > 0) {
                            if (DownloadState.cancelRequested) { DownloadState.stage = "cancelled"; stopSelf(); return }
                            md.update(b, 0, read); hashed += read
                            DownloadState.downloaded = hashed; DownloadState.total = part.length()
                        }
                    }
                    val actual = md.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        part.delete()
                        fail("SHA-256 মেলেনি — ফাইল নষ্ট, মুছে ফেলেছি। আবার ডাউনলোড করো"); return
                    }
                    DownloadState.verified = true
                }
            } catch (e: Exception) {
                // Sums unreachable: continue, UI says unverified; official installer also checks.
                DownloadState.message = "SHA তালিকা পাওয়া যায়নি — ইনস্টলার নিজে যাচাই করবে"
            }

            // ---- copy to public Download/CTH-Kali/ for Termux ----
            DownloadState.stage = "copying"; DownloadState.message = "Download/CTH-Kali-তে রাখছি…"; notifyProgress()
            copyToDownloads(part, name)

            DownloadState.stage = "done"
            DownloadState.downloaded = part.length(); DownloadState.total = part.length()
            DownloadState.etaSec = 0
            DownloadState.message = "ডাউনলোড শেষ ✅ এখন Termux-এ ইনস্টল শুরু হবে"
            getSystemService(NotificationManager::class.java)
                .notify(8, notification("✅ Kali rootfs ডাউনলোড শেষ", 100))
            stopForeground(STOP_FOREGROUND_DETACH); stopSelf()
        } catch (e: Exception) {
            fail("ডাউনলোড ব্যর্থ: ${e.message} — আবার চাপলে resume হবে")
        }
    }

    private fun copyToDownloads(src: File, name: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = contentResolver
            // remove an older copy with the same name first
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf(name, "%CTH-Kali%"), null)?.use { c ->
                while (c.moveToNext())
                    resolver.delete(Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0).toString()), null, null)
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/x-xz")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CTH-Kali")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads-এ ফাইল তৈরি হয়নি")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(src).use { it.copyTo(out, 1024 * 1024) }
            } ?: throw IllegalStateException("Downloads-এ লেখা যায়নি")
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val outDir = File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "CTH-Kali")
            outDir.mkdirs()
            FileInputStream(src).use { input ->
                FileOutputStream(File(outDir, name)).use { input.copyTo(it, 1024 * 1024) }
            }
        }
    }
}
