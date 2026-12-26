package com.cyberteamhelp.kaliterminal

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.webkit.*
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.content.FileProvider
import kotlin.concurrent.thread

/** Visible foreground keep-alive: notification always shown, Stop action inside it. No covert behaviour. */
class KeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private val tick = object : Runnable {
        override fun run() {
            val mins = (SystemClock.elapsedRealtime() - startedAt) / 60000
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(7, buildNotification("Kali/Termux session guard চলছে · $mins মিনিট"))
            handler.postDelayed(this, 60000)
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("keepalive", "CTH Kali Keep-Alive", NotificationManager.IMPORTANCE_LOW))
    }
    private fun buildNotification(text: String): android.app.Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, KeepAliveService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "keepalive")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("🐉 CTH Kali Terminal — Keep-Alive ON")
            .setContentText(text).setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop).build()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            getSharedPreferences("cth", MODE_PRIVATE).edit().putBoolean("keep", false).apply()
            handler.removeCallbacks(tick); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        getSharedPreferences("cth", MODE_PRIVATE).edit().putBoolean("keep", true).apply()
        startedAt = SystemClock.elapsedRealtime()
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(7, buildNotification("Kali/Termux session guard চলছে"),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(7, buildNotification("Kali/Termux session guard চলছে"))
        } catch (e: Exception) { startForeground(7, buildNotification("Kali/Termux session guard চলছে")) }
        handler.removeCallbacks(tick); handler.postDelayed(tick, 60000)
        return START_STICKY
    }
    override fun onDestroy() { handler.removeCallbacks(tick); super.onDestroy() }
}

/** Restarts keep-alive after reboot ONLY if the user had turned it on (visible notification returns). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED &&
            c.getSharedPreferences("cth", Context.MODE_PRIVATE).getBoolean("keep", false)) {
            try { ContextCompat.startForegroundService(c, Intent(c, KeepAliveService::class.java)) } catch (_: Exception) {}
        }
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val needPerms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            needPerms.add(Manifest.permission.POST_NOTIFICATIONS)
        // com.termux.permission.RUN_COMMAND is a dangerous permission: declaring it
        // in the manifest is NOT enough, it must be granted at runtime or every
        // command to Termux silently fails (the v1.2.0 "connect হয় না" bug).
        if (ContextCompat.checkSelfPermission(this, "com.termux.permission.RUN_COMMAND") != PackageManager.PERMISSION_GRANTED)
            needPerms.add("com.termux.permission.RUN_COMMAND")
        if (needPerms.isNotEmpty()) ActivityCompat.requestPermissions(this, needPerms.toTypedArray(), 5)
        web = WebView(this)
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.settings.useWideViewPort = true; web.settings.loadWithOverviewMode = false; web.settings.textZoom = 100
        web.addJavascriptInterface(Bridge(), "CTHNative")
        val frame = FrameLayout(this); frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        val splash = TextView(this).apply {
            text = "🐉\nCTH KALI TERMINAL\nMEHEBUB HASAN SHIMUL · CYBER TEAM HELP"
            gravity = Gravity.CENTER; textSize = 24f; setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(2, 11, 24))
        }
        frame.addView(splash, FrameLayout.LayoutParams(-1, -1)); setContentView(frame)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) {
                splash.animate().alpha(0f).setDuration(400).withEndAction { frame.removeView(splash) }.start()
            }
        }
        web.loadUrl("file:///android_asset/index.html")
    }
    override fun onBackPressed() { if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed() }

    private fun installed(pkg: String) = try { packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }
    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }

    inner class Bridge {
        @JavascriptInterface fun status(): String = JSONObject()
            .put("termux", installed("com.termux"))
            .put("bvnc", installed("com.iiordanov.freebVNC") || installed("com.iiordanov.bVNC"))
            .put("keep", getSharedPreferences("cth", MODE_PRIVATE).getBoolean("keep", false)).toString()

        @JavascriptInterface fun keepAlive(on: Boolean): String {
            return if (on) {
                ContextCompat.startForegroundService(this@MainActivity, Intent(this@MainActivity, KeepAliveService::class.java))
                "Keep-Alive ON — উপরে নোটিফিকেশন দেখো, সেখান থেকে Stop করা যাবে"
            } else {
                startService(Intent(this@MainActivity, KeepAliveService::class.java).setAction("STOP"))
                "Keep-Alive OFF"
            }
        }
        @JavascriptInterface fun copy(t: String) {
            val cm = getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("cth", t)); toast("কপি হয়েছে 📋")
        }
        @JavascriptInterface fun action(a: String): String {
            when (a) {
                "openTermux" -> {
                    val i = packageManager.getLaunchIntentForPackage("com.termux")
                    if (i != null) { startActivity(i); return "Termux খুলছে…" }
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/")))
                    return "Termux নেই — F-Droid পেজ খুললাম (Play Store সংস্করণ পুরনো, নিও না)"
                }
                "openVnc" -> { startActivity(Intent(this@MainActivity, VncActivity::class.java)); return "Built-in VNC খুলছে — KeX পাসওয়ার্ড দাও" }
                "openBvnc" -> {
                    for (p in listOf("com.iiordanov.freebVNC", "com.iiordanov.bVNC")) {
                        val i = packageManager.getLaunchIntentForPackage(p)
                        if (i != null) { startActivity(i); return "bVNC খুলছে — 127.0.0.1 : 5901 · user kali" }
                    }
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.iiordanov.freebVNC")))
                    return "bVNC নেই — Store পেজ খুললাম"
                }
                "battery" -> {
                    try {
                        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")))
                    } catch (_: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    return "Allow দাও — তারপর Termux-এর জন্যও Settings থেকে No restrictions করো"
                }
                "autostart" -> {
                    // Xiaomi/HyperOS autostart screen, fallback to app settings
                    val tries = listOf(
                        Intent().setComponent(ComponentName("com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    for (i in tries) try { startActivity(i); return "Autostart-এ CTH Kali Terminal + Termux ON করো" } catch (_: Exception) {}
                    return "Settings → Apps → Autostart থেকে ON করো"
                }
            }
            return "unknown"
        }
        @JavascriptInterface fun appVersion(): String = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.4.0"
        } catch (_: Exception) { "1.4.0" }

        /** Latest GitHub release; UI shows popup ONLY if newer than installed. */
        @JavascriptInterface fun checkUpdate(): String {
            return try {
                val conn = (URL("https://api.github.com/repos/mehebubhasanshimul/repo-cth-kali-terminal/releases/latest")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "CTHKaliTerminal")
                }
                if (conn.responseCode != 200) return JSONObject().put("error", "http " + conn.responseCode).toString()
                val j = JSONObject(conn.inputStream.bufferedReader().readText())
                var apk = ""
                val assets = j.optJSONArray("assets")
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) apk = a.optString("browser_download_url")
                }
                JSONObject().put("tag", j.optString("tag_name"))
                    .put("name", j.optString("name"))
                    .put("notes", j.optString("body").take(600))
                    .put("apk", apk).put("current", appVersion()).toString()
            } catch (e: Exception) { JSONObject().put("error", e.message ?: "network").toString() }
        }

        @JavascriptInterface fun updateStatus(): String = UpdateState.json()

        /** Download the new APK (official repo only) then open the installer. */
        @JavascriptInterface fun downloadUpdate(url: String): String {
            val prefix = "https://github.com/mehebubhasanshimul/repo-cth-kali-terminal/releases/download/"
            if (!url.startsWith(prefix) || !url.endsWith(".apk")) return "অফিসিয়াল APK লিংক নয়"
            if (UpdateState.stage == "downloading") return "আপডেট ডাউনলোড চলছে"
            UpdateState.stage = "downloading"; UpdateState.percent = 0; UpdateState.message = "নতুন APK নামছে…"
            thread {
                try {
                    val dir = File(getExternalFilesDir(null), "updates").apply { mkdirs() }
                    val out = File(dir, "cth-kali-terminal-update.apk")
                    var conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 30000; readTimeout = 60000; instanceFollowRedirects = true
                    }
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        FileOutputStream(out).use { fos ->
                            val buf = ByteArray(128 * 1024); var done = 0L; var n: Int
                            while (input.read(buf).also { n = it } > 0) {
                                fos.write(buf, 0, n); done += n
                                if (total > 0) UpdateState.percent = (done * 100 / total).toInt()
                            }
                        }
                    }
                    val head = ByteArray(2); out.inputStream().use { it.read(head) }
                    if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte())
                        throw IllegalStateException("APK ফাইল ঠিক নয়")
                    UpdateState.stage = "installing"; UpdateState.percent = 100
                    UpdateState.message = "ইনস্টলার খুলছে — Install/Update চাপো (আনইনস্টল লাগবে না)"
                    runOnUiThread {
                        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", out)
                        startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                } catch (e: Exception) {
                    UpdateState.stage = "error"; UpdateState.message = "আপডেট ব্যর্থ: ${e.message}"
                }
            }
            return "নতুন APK ডাউনলোড শুরু"
        }

        @JavascriptInterface fun startDownload(): String {
            if (DownloadState.stage == "downloading") return "ডাউনলোড ইতিমধ্যে চলছে"
            ContextCompat.startForegroundService(this@MainActivity,
                Intent(this@MainActivity, DownloadService::class.java))
            return "rootfs ডাউনলোড শুরু — নোটিফিকেশনেও প্রগ্রেস দেখবে"
        }
        @JavascriptInterface fun downloadStatus(): String = DownloadState.json()
        @JavascriptInterface fun cancelDownload(): String {
            DownloadState.cancelRequested = true; return "বাতিল হচ্ছে…"
        }
        /** True when the KeX VNC server is listening on 127.0.0.1:5901. */
        @JavascriptInterface fun portOpen(): Boolean = try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5901), 900); true }
        } catch (_: Exception) { false }

        /** Connection diagnosis shown in the app so a failure stage is visible. */
        @JavascriptInterface fun diag(): String = JSONObject()
            .put("termux", installed("com.termux"))
            .put("runCmdPerm", ContextCompat.checkSelfPermission(this@MainActivity,
                "com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED)
            .put("termuxVer", try { packageManager.getPackageInfo("com.termux", 0).versionName ?: "" } catch (_: Exception) { "" })
            .put("port", portOpen())
            .put("keep", getSharedPreferences("cth", MODE_PRIVATE).getBoolean("keep", false)).toString()

        @JavascriptInterface fun requestRunCmdPerm(): String {
            ActivityCompat.requestPermissions(this@MainActivity,
                arrayOf("com.termux.permission.RUN_COMMAND"), 6)
            return "Termux কমান্ডের পারমিশন চাওয়া হয়েছে — Allow দাও"
        }

        /**
         * KeX start with visible steps + hard timeouts. v1.3.0 hung blank at
         * step 3: if no KeX/VNC password was set, `nethunter kex` prompts for
         * one interactively and waits forever in the background (screenshot:
         * Termux showed only the header). Fixes: detect launcher AND rootfs,
         * detect missing VNC password, set it from the app password field if
         * given, stdin from /dev/null so nothing can prompt-hang, timeout on
         * kex stop, single-flight lock, and on failure print kex.log tail +
         * exact next step instead of a blank screen.
         */
        private fun kexStartScript(returnToApp: Boolean, password: String = ""): String {
            val ret = if (returnToApp)
                "am start -n com.cyberteamhelp.kaliterminal/.MainActivity >/dev/null 2>&1" else ":"
            val pass = if (password.matches(Regex("[A-Za-z0-9]{6,8}"))) password else ""
            return """
            echo '=== CTH Kali auto-connect ==='
            mkdir -p ~/.termux
            grep -q allow-external-apps ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties
            LOCK="${'$'}HOME/.cth-kex-lock"
            NOW=${'$'}(date +%s)
            if [ -f "${'$'}LOCK" ]; then
              AGE=${'$'}((NOW - ${'$'}(cat "${'$'}LOCK" 2>/dev/null || echo 0)))
              if [ "${'$'}AGE" -lt 150 ]; then echo '[CTH] KeX চালু ইতিমধ্যে চলছে — অপেক্ষা করো, আবার চাপ দিও না'; exit 0; fi
            fi
            echo "${'$'}NOW" > "${'$'}LOCK"
            trap 'rm -f "${'$'}LOCK"' EXIT
            if ! command -v nethunter >/dev/null 2>&1; then
              echo '[CTH] ❌ Kali ইনস্টল হয়নি (nethunter কমান্ড নেই)'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে নিচের 🚀 অটো সেটআপ একবার চালাও (Wi-Fi + ১২GB ফাঁকা)'
              $ret; exit 0
            fi
            ROOTFS=""
            for d in "${'$'}HOME"/kali-*; do [ -d "${'$'}d" ] && ROOTFS="${'$'}d" && break; done
            if [ -z "${'$'}ROOTFS" ]; then
              echo '[CTH] ❌ Kali launcher আছে কিন্তু rootfs ফোল্ডার নেই — ইনস্টল অর্ধেক হয়েছে'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🚀 অটো সেটআপ আবার চালাও, শেষ পর্যন্ত অপেক্ষা করো'
              $ret; exit 0
            fi
            echo "[CTH] ✅ Kali পাওয়া গেছে: ${'$'}ROOTFS"
            if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then
              echo '[CTH] 🟢 KEX_READY (আগেই চলছে)'; $ret; exit 0
            fi
            if [ ! -f "${'$'}ROOTFS/home/kali/.vnc/passwd" ] && [ ! -f "${'$'}ROOTFS/root/.vnc/passwd" ]; then
              ${if (pass.isNotEmpty()) """
              echo '[CTH] 🔑 KeX পাসওয়ার্ড ছিল না — অ্যাপে দেওয়া পাসওয়ার্ড সেট করছি…'
              printf '%s\n%s\nn\n' '$pass' '$pass' | timeout 90 nethunter kex passwd
              echo '[CTH] 🔑 পাসওয়ার্ড সেট শেষ'
              """ else """
              echo '[CTH] ❌ KeX পাসওয়ার্ড সেট করা নেই — তাই ডেস্কটপ চালু আটকে যাচ্ছিল'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে পাসওয়ার্ড লিখে 🖥️ ডেস্কটপে ঢোকো চাপো (নিজে সেট হবে),'
              echo '[CTH] অথবা এখানে চালাও: nethunter kex passwd'
              $ret; exit 0
              """}
            fi
            echo '[CTH] ⏳ পুরনো KeX বন্ধ করে নতুন চালু করছি…'
            timeout 25 nethunter kex stop </dev/null >/dev/null 2>&1 || true
            : > "${'$'}HOME/kex.log"
            nohup nethunter kex > "${'$'}HOME/kex.log" 2>&1 </dev/null &
            READY=0
            for i in ${'$'}(seq 1 45); do
              if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then READY=1; break; fi
              [ ${'$'}((i % 5)) -eq 0 ] && echo "[CTH] ⏳ অপেক্ষা… ${'$'}((i*2)) সেকেন্ড"
              sleep 2
            done
            if [ "${'$'}READY" = 1 ]; then
              echo '[CTH] 🟢 KEX_READY — CTH অ্যাপে পাসওয়ার্ড দিয়ে ডেস্কটপে ঢোকো'
              $ret
            else
              echo '[CTH] ❌ KeX চালু হয়নি। আসল কারণ (kex.log শেষ লাইন):'
              tail -20 "${'$'}HOME/kex.log" 2>/dev/null
              echo '[CTH] পরের ধাপ: ১) nethunter kex passwd দিয়ে পাসওয়ার্ড আবার সেট করো'
              echo '[CTH] ২) তবু না হলে CTH অ্যাপে 🚀 অটো সেটআপ আবার চালাও  ৩) এই স্ক্রিনের স্ক্রিনশট পাঠাও'
            fi
            """.trimIndent()
        }

        /** Background: start KeX without leaving this app. Password (if typed) sets KeX passwd when missing. */
        @JavascriptInterface fun autoStartKex(password: String): String =
            sendToTermux(kexStartScript(false, password), background = true)

        /** Foreground fallback: open Termux visibly, start KeX, script returns to this app. */
        @JavascriptInterface fun openTermuxAndStart(password: String): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val i = packageManager.getLaunchIntentForPackage("com.termux")
            if (i != null) startActivity(i)
            Handler(Looper.getMainLooper()).postDelayed(
                { sendToTermux(kexStartScript(true, password), background = false) }, 1800)
            return "Termux খুলছে — ধাপগুলো স্ক্রিনে দেখা যাবে; KeX চালু হলে নিজে এই অ্যাপে ফিরবে"
        }

        @JavascriptInterface fun openVncAuto(password: String): String {
            val i = Intent(this@MainActivity, VncActivity::class.java)
            i.putExtra("password", password); i.putExtra("auto", true)
            startActivity(i); return "Kali ডেস্কটপ খুলছে 🖥️"
        }

        /**
         * Full auto install in Termux: uses the rootfs this app already downloaded
         * (so the official installer does not download it again), answers its
         * prompts (Full edition, keep existing files), sets the KeX password the
         * user typed in the app, starts KeX and waits for port 5901.
         */
        @JavascriptInterface fun runAutoInstall(password: String): String {
            if (!password.matches(Regex("[A-Za-z0-9]{6,8}")))
                return "KeX পাসওয়ার্ড ৬–৮ অক্ষরের ইংরেজি/সংখ্যা দাও"
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val name = DownloadState.rootfsName()
            val answers = "1\n" + "n\n".repeat(20)
            val script = """
                echo '=== CTH Kali Auto Install ==='
                termux-setup-storage || true
                mkdir -p ~/.termux
                grep -q allow-external-apps ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties
                pkg update -y
                pkg install -y wget proot tar axel
                SRC="${'$'}HOME/storage/downloads/CTH-Kali/$name"
                [ -f "${'$'}SRC" ] || SRC="/sdcard/Download/CTH-Kali/$name"
                if [ -f "${'$'}SRC" ]; then mv -f "${'$'}SRC" "${'$'}HOME/$name"; echo '[CTH] rootfs Termux-এ নেওয়া হয়েছে'; fi
                wget -O install-nethunter-termux https://offs.ec/2MceZWr && chmod +x install-nethunter-termux
                printf '$answers' | ./install-nethunter-termux
                printf '%s\n%s\nn\n' '$password' '$password' | nethunter kex passwd
                nethunter kex stop || true
                nohup nethunter kex > "${'$'}HOME/kex.log" 2>&1 &
                for i in ${'$'}(seq 1 90); do
                  if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then echo '[CTH] KEX_READY - CTH অ্যাপে ফিরে যাও, ডেস্কটপ নিজে খুলবে'; break; fi
                  sleep 2
                done
                echo '=== CTH Kali Auto Install শেষ ==='
            """.trimIndent()
            return sendToTermux(script)
        }

        /** Sends a fixed, allowlisted command to Termux via its official RUN_COMMAND intent. */
        @JavascriptInterface fun runTermux(key: String): String {
            val script = when (key) {
                "install" -> "pkg update -y && pkg install -y wget && wget -O install-nethunter-termux https://offs.ec/2MceZWr && chmod +x install-nethunter-termux && ./install-nethunter-termux"
                "kexPasswd" -> "nethunter kex passwd"
                "kexStart" -> "nethunter kex & sleep 2; echo 'KeX ready: bVNC 127.0.0.1:5901 user kali'"
                "kexStop" -> "nethunter kex stop"
                "kali" -> "nethunter"
                "kaliRoot" -> "nethunter -r"
                else -> return "unknown command"
            }
            return sendToTermux(script)
        }

        private fun sendToTermux(script: String, background: Boolean = false): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            return try {
                val i = Intent().apply {
                    component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                    action = "com.termux.RUN_COMMAND"
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", script))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
                    putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                }
                startService(i)
                "Termux-এ পাঠানো হয়েছে — Termux খুলে দেখো। যদি কিছু না হয়, উপরের allow-external-apps কমান্ডটা আগে Termux-এ চালাও।"
            } catch (e: Exception) {
                "Termux কমান্ড নেয়নি (${e.message}) — allow-external-apps চালু করে আবার চেষ্টা করো, অথবা কমান্ড কপি করে নিজে চালাও"
            }
        }
    }
}

object UpdateState {
    @Volatile var stage = "idle"
    @Volatile var percent = 0
    @Volatile var message = ""
    fun json(): String = JSONObject().put("stage", stage).put("percent", percent)
        .put("message", message).toString()
}
