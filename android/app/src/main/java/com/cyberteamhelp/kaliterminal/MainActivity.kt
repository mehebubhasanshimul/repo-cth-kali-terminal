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
            text = "🐉\nCTH KALI TERMINAL\nv2.6.0 · ২৪৭ টুলস + সরাসরি ডেস্কটপ\nMEHEBUB HASAN SHIMUL · CYBER TEAM HELP"
            gravity = Gravity.CENTER; textSize = 24f; setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(3, 20, 13))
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
            packageManager.getPackageInfo(packageName, 0).versionName ?: "2.5.0"
        } catch (_: Exception) { "2.5.0" }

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
            Socket().use { sk ->
                sk.connect(InetSocketAddress("127.0.0.1", 5901), 900)
                sk.soTimeout = 900
                val buf = ByteArray(12); var got = 0
                val inp = sk.getInputStream()
                while (got < 12) { val r = inp.read(buf, got, 12 - got); if (r < 0) break; got += r }
                got == 12 && String(buf).startsWith("RFB ")
            }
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
         * Shell prelude for every Termux script. Scripts are written with
         * "§" standing for "$" (see sh()) so Kotlin string templates do not
         * eat shell variables. Sets a real PATH (the screenshot showed
         * $PATH=(null) inside proot) and defines rootfs integrity checks:
         * a rootfs directory existing is NOT enough — the user's extract
         * was half done, usr/bin/env was missing, and proot died with
         * "'/usr/bin/env' not found ... $PATH=(null)". PATH was a symptom;
         * the missing env binary was the cause.
         */
        private fun sh(script: String): String = script.replace("§", "$")

        private fun shellPrelude(): String = sh("""
            # CTH-SCRIPT prelude
            export PREFIX="§{PREFIX:-/data/data/com.termux/files/usr}"
            export HOME="§{HOME:-/data/data/com.termux/files/home}"
            export PATH="§PREFIX/bin:/data/data/com.termux/files/usr/bin:/usr/bin:/bin:§{PATH:-}"
            export TERM="§{TERM:-xterm-256color}"
            cd "§HOME" 2>/dev/null || cd /data/data/com.termux/files/home
            cth_rootfs_ok() {
              [ -d "§1" ] || return 1
              [ -x "§1/usr/bin/env" ] || return 1
              [ -x "§1/usr/bin/bash" ] || return 1
              [ -f "§1/etc/passwd" ] || return 1
              grep -q '^kali:' "§1/etc/passwd" 2>/dev/null || return 1
              [ -d "§1/home/kali" ] || return 1
              return 0
            }
            cth_rootfs_missing() {
              M=""
              [ -x "§1/usr/bin/env" ] || M="§M usr/bin/env"
              [ -x "§1/usr/bin/bash" ] || M="§M usr/bin/bash"
              [ -f "§1/etc/passwd" ] || M="§M etc/passwd"
              grep -q '^kali:' "§1/etc/passwd" 2>/dev/null || M="§M kali-user"
              [ -d "§1/home/kali" ] || M="§M home/kali"
              echo "§M"
            }
            cth_find_rootfs() {
              for d in "§HOME/kali-arm64" "§HOME/kali-armhf" "§HOME"/kali-*; do
                if [ -d "§d" ]; then echo "§d"; return 0; fi
              done
              return 1
            }
            mkdir -p ~/.termux
            grep -q allow-external-apps ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties
            """.trimIndent()) + "\n"

        /** Gate for manual commands: never run nethunter against a half-extracted rootfs. */
        private fun rootfsGateScript(): String = sh("""
            ROOTFS=§(cth_find_rootfs)
            if [ -z "§ROOTFS" ] || ! cth_rootfs_ok "§ROOTFS"; then
              echo '[CTH] ❌ Kali rootfs অসম্পূর্ণ — extract অর্ধেক হয়েছে'
              [ -n "§ROOTFS" ] && echo "[CTH] নেই:§(cth_rootfs_missing "§ROOTFS")"
              echo '[CTH] এই কারণেই proot error: /usr/bin/env not found'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত বাটন চাপো (archive resume/re-extract হবে)'
              exit 0
            fi
            """.trimIndent()) + "\n"

        /**
         * KeX start with visible steps + hard timeouts.
         * v1.3.0 hung blank when no KeX password was set (fixed v1.4.0).
         * v1.4.0 still said "Kali পাওয়া গেছে" for a half-extracted rootfs
         * (only the folder was checked), then `nethunter kex passwd` died
         * in proot ('/usr/bin/env' not found, $PATH=(null)) and the script
         * misleadingly printed "পাসওয়ার্ড সেট শেষ". v1.5.0: integrity gate
         * (usr/bin/env + bash + kali user) BEFORE any nethunter call, real
         * PATH exported, password-set verified by the passwd file existing,
         * and a clear repair next-step instead of a proot error.
         */
        private fun kexStartScript(
            returnToApp: Boolean,
            password: String = "",
            localSyncId: String = "",
            forceLocalSync: Boolean = false
        ): String {
            val ret = if (returnToApp)
                "am start -n com.cyberteamhelp.kaliterminal/.MainActivity >/dev/null 2>&1" else ":"
            val pass = if (password.matches(Regex("[A-Za-z0-9]{6,8}"))) password else ""
            val syncId = if (localSyncId.matches(Regex("[a-f0-9]{32}"))) localSyncId else ""
            val localMode = pass.isNotEmpty() && syncId.isNotEmpty()
            // In local mode the password is only embedded when KeX is not
            // already synced. The sync id is not a credential; it only marks
            // that KeX was set from this app's encrypted local credential.
            val passwdBlock = if (pass.isNotEmpty()) sh("""
              echo '[CTH] 🔑 KeX পাসওয়ার্ড সিঙ্ক/রিসেট করছি (ডিফল্ট Kali36 অটো)…'
              rm -f "§ROOTFS/home/kali/.vnc/passwd" "§ROOTFS/root/.vnc/passwd" "§ROOTFS/home/kali/.vnc/.cth-local-sync"
              printf '%s\n%s\nn\n' '__PASS__' '__PASS__' | timeout 90 nethunter kex passwd
              chmod 600 "§ROOTFS/home/kali/.vnc/passwd" "§ROOTFS/root/.vnc/passwd" 2>/dev/null || true
              if [ ! -s "§ROOTFS/home/kali/.vnc/passwd" ] && [ ! -s "§ROOTFS/root/.vnc/passwd" ]; then
                echo '[CTH] ❌ পাসওয়ার্ড সেট হয়নি — উপরের এরর দেখো'
                echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত চাপো, অথবা এই স্ক্রিনের স্ক্রিনশট পাঠাও'
                __RET__; exit 0
              fi
              __MARKER_WRITE__
              echo '[CTH] 🔑 KeX পাসওয়ার্ড সিঙ্ক হয়েছে — KeX রিস্টার্ট হচ্ছে যাতে চলমান সার্ভার এই পাসওয়ার্ডই নেয়'
              """.trimIndent()).replace("__PASS__", pass)
                .replace("__MARKER_WRITE__", if (localMode) sh("""
              mkdir -p "§ROOTFS/home/kali/.vnc"
              printf '%s' '__SYNC_ID__' > "§ROOTFS/home/kali/.vnc/.cth-local-sync"
              chmod 600 "§ROOTFS/home/kali/.vnc/.cth-local-sync" 2>/dev/null || true
              """.trimIndent()).replace("__SYNC_ID__", syncId)
                else sh("""rm -f "§ROOTFS/home/kali/.vnc/.cth-local-sync" """.trimIndent()))
            else """
              echo '[CTH] ❌ KeX পাসওয়ার্ড সেট করা নেই — তাই ডেস্কটপ চালু আটকে যাচ্ছিল'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে ⚡ পাসওয়ার্ড ছাড়া অটো কানেক্ট চাপো,'
              echo '[CTH] অথবা এখানে চালাও: nethunter kex passwd'
              __RET__; exit 0
              """.trimIndent()
            // v1.8.0 disconnect-loop fix: v1.7.0 re-synced Kali36 and
            // restarted KeX on EVERY connect. The JS poller saw the old
            // server's port open, opened the VNC desktop, then this script
            // stopped KeX underneath it -> disconnect -> password prompt,
            // repeatedly. Now a running KeX is never restarted here: the
            // VNC auth itself is the test, and only a real code-1 mismatch
            // triggers VncActivity's sync + restart + auto-retry. A forced
            // reset (resetLocalKexPassword) still syncs + restarts.
            // When KeX is stopped: local mode syncs only if no passwd file
            // exists (auth repair covers a stale one); a manually typed
            // password is always synced before starting.
            val localGate = if (forceLocalSync) "__PASSWD_BLOCK__"
            else if (localMode) sh("""
            if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then
              echo '[CTH] 🟢 KEX_READY (আগেই চলছে — রিস্টার্ট করা হবে না, সরাসরি ডেস্কটপ)'; __RET__; exit 0
            fi
            if [ ! -f "§ROOTFS/home/kali/.vnc/passwd" ] && [ ! -f "§ROOTFS/root/.vnc/passwd" ]; then
            __PASSWD_BLOCK__
            fi
            """.trimIndent())
            else if (pass.isNotEmpty()) sh("""
            if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then
              echo '[CTH] 🟢 KEX_READY (আগেই চলছে — রিস্টার্ট করা হবে না)'; __RET__; exit 0
            fi
            __PASSWD_BLOCK__
            """.trimIndent())
            else sh("""
            if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then
              echo '[CTH] 🟢 KEX_READY (আগেই চলছে)'; __RET__; exit 0
            fi
            if [ ! -f "§ROOTFS/home/kali/.vnc/passwd" ] && [ ! -f "§ROOTFS/root/.vnc/passwd" ]; then
            __PASSWD_BLOCK__
            fi
            """.trimIndent())
            return shellPrelude() + sh("""
            # CTH-SCRIPT kex-start
            echo '=== CTH Kali auto-connect ==='
            LOCK="§HOME/.cth-kex-lock"
            NOW=§(date +%s)
            if [ -f "§LOCK" ]; then
              AGE=§((NOW - §(cat "§LOCK" 2>/dev/null || echo 0)))
              if [ "§AGE" -lt 150 ]; then echo '[CTH] KeX চালু ইতিমধ্যে চলছে — অপেক্ষা করো, আবার চাপ দিও না'; exit 0; fi
            fi
            echo "§NOW" > "§LOCK"
            trap 'rm -f "§LOCK"' EXIT
            if ! command -v nethunter >/dev/null 2>&1; then
              echo '[CTH] ❌ Kali ইনস্টল হয়নি (nethunter কমান্ড নেই)'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত / 🚀 অটো সেটআপ চালাও (Wi-Fi + ১২GB ফাঁকা)'
              __RET__; exit 0
            fi
            ROOTFS=§(cth_find_rootfs)
            if [ -z "§ROOTFS" ]; then
              echo '[CTH] ❌ Kali launcher আছে কিন্তু rootfs ফোল্ডার নেই — ইনস্টল অর্ধেক হয়েছে'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত চাপো (resume ডাউনলোড + extract হবে)'
              __RET__; exit 0
            fi
            if ! cth_rootfs_ok "§ROOTFS"; then
              echo '[CTH] ❌ Kali rootfs অসম্পূর্ণ — extract অর্ধেক হয়েছে'
              echo "[CTH] নেই:§(cth_rootfs_missing "§ROOTFS")"
              echo '[CTH] এই কারণেই proot error: /usr/bin/env not found — PATH=(null) আসল কারণ নয়, env ফাইলটাই নেই'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত বাটন চাপো'
              echo '[CTH] archive থাকলে আবার ডাউনলোড ছাড়াই re-extract হবে; না থাকলে resume ডাউনলোড হবে। ভাঙা rootfs মুছলেও archive থাকবে'
              __RET__; exit 0
            fi
            echo "[CTH] ✅ Kali rootfs ঠিক আছে: §ROOTFS"
            if [ ! -x "§ROOTFS/usr/bin/kex" ]; then
              echo '[CTH] ❌ KeX launcher (usr/bin/kex) নেই — ইনস্টল শেষ হয়নি'
              echo '[CTH] পরের ধাপ: CTH অ্যাপে 🛠️ Kali মেরামত চাপো'
              __RET__; exit 0
            fi
            __LOCAL_GATE__
            # v1.9.0 black-screen fix: frames arrived but XFCE never drew
            # (broken/dbus-less existing xstartup was kept forever). Force
            # the known-good session script + 1024x600 geometry every start;
            # port is closed here so lock cleanup is safe. See DesktopRepair.
            __DESKTOP_FIX_DEF__
            cth_desktop_fix
            echo '[CTH] ⏳ পুরনো KeX বন্ধ করে নতুন চালু করছি…'
            timeout 25 nethunter kex stop </dev/null >/dev/null 2>&1 || true
            : > "§HOME/kex.log"
            nohup nethunter kex > "§HOME/kex.log" 2>&1 </dev/null &
            READY=0
            for i in §(seq 1 45); do
              if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then READY=1; break; fi
              [ §((i % 5)) -eq 0 ] && echo "[CTH] ⏳ অপেক্ষা… §((i*2)) সেকেন্ড"
              sleep 2
            done
            if [ "§READY" = 1 ]; then
              echo '[CTH] 🟢 KEX_READY — CTH অ্যাপ থেকে ডেস্কটপ খুলবে'
              __RET__
            else
              echo '[CTH] ❌ KeX চালু হয়নি। আসল কারণ (kex.log শেষ লাইন):'
              tail -20 "§HOME/kex.log" 2>/dev/null
              echo '[CTH] পরের ধাপ: ১) CTH অ্যাপে 🛠️ Kali মেরামত চাপো  ২) ⚡ পাসওয়ার্ড ছাড়া অটো কানেক্ট আবার চাপো  ৩) এই স্ক্রিনের স্ক্রিনশট পাঠাও'
            fi
            """.trimIndent())
                .replace("__DESKTOP_FIX_DEF__", DesktopRepair.sessionFixBlock())
                .replace("__LOCAL_GATE__", localGate)
                .replace("__PASSWD_BLOCK__", passwdBlock)
                .replace("__RET__", ret)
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
            if (!password.matches(Regex("[A-Za-z0-9]{6,8}"))) return openVncLocal()
            val i = Intent(this@MainActivity, VncActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            i.putExtra("password", password); i.putExtra("auto", true)
            startActivity(i); return "Kali ডেস্কটপ খুলছে 🖥️"
        }

        /**
         * One-button passwordless connect. The generated credential stays in
         * native code / Android Keystore; JavaScript only receives status.
         */
        @JavascriptInterface fun autoConnectNoPassword(): String {
            val credential = LocalKexCredential.getOrCreate(this@MainActivity)
            return sendToTermux(
                kexStartScript(false, credential.password, credential.syncId),
                background = true
            )
        }

        @JavascriptInterface fun openTermuxAndStartNoPassword(): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val credential = LocalKexCredential.getOrCreate(this@MainActivity)
            val i = packageManager.getLaunchIntentForPackage("com.termux")
            if (i != null) startActivity(i)
            Handler(Looper.getMainLooper()).postDelayed(
                {
                    sendToTermux(
                        kexStartScript(true, credential.password, credential.syncId),
                        background = false
                    )
                }, 1800)
            return "Termux খুলছে — লোকাল অটো পাসওয়ার্ড সিঙ্ক হয়ে ডেস্কটপে ফিরবে"
        }

        /** Open VNC with the encrypted local credential; no password extra. */
        @JavascriptInterface fun openVncLocal(): String {
            LocalKexCredential.getOrCreate(this@MainActivity)
            val i = Intent(this@MainActivity, VncActivity::class.java)
            // Persistent session: bring the already-connected desktop forward
            // instead of opening a second VNC connection every time.
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            i.putExtra("localAuto", true); i.putExtra("auto", true)
            startActivity(i); return "পাসওয়ার্ড ছাড়া Kali ডেস্কটপ খুলছে 🖥️"
        }

        /** Generate a fresh local credential and force KeX to re-sync. */
        @JavascriptInterface fun resetLocalKexPassword(): String {
            val credential = LocalKexCredential.reset(this@MainActivity)
            return sendToTermux(
                kexStartScript(false, credential.password, credential.syncId, forceLocalSync = true),
                background = true
            )
        }

        /**
         * Repair-aware install (v1.5.0). The old auto-install answered the
         * official installer's "Existing rootfs directory found. Delete?"
         * with "n" (keep) every time, so re-running setup kept the broken
         * half-extracted rootfs forever and extraction never re-ran; a
         * partial archive was also "kept" without resume. Now:
         *  - complete rootfs (env+bash+kali+kex) -> skip reinstall, just KeX
         *  - archive candidates (Termux home + Download/CTH-Kali, both the
         *    current and legacy file names) are xz-tested; a good archive is
         *    reused with NO re-download, a partial one is resumed with
         *    wget -c, a corrupt one is replaced once
         *  - the broken rootfs is deleted ONLY after the archive verifies,
         *    so a failed download never destroys the only copy
         *  - installer prompts are answered by state (edition, then keep
         *    image / keep archive); if its extraction still ends incomplete
         *    (it hides tar errors), we re-extract directly with errors
         *    visible and re-run the installer to recreate launcher/KeX
         *  - final integrity verify before passwd/KeX; honest failure with
         *    the missing files + free space instead of a proot error
         */
        private fun installScript(password: String, localSyncId: String = ""): String {
            return shellPrelude() + sh("""
            # CTH-SCRIPT install-repair
            echo '=== CTH Kali মেরামত / ইনস্টল (resume সহ) ==='
            LOCKDIR="§HOME/.cth-install.lockdir"
            if [ -d "§LOCKDIR" ]; then
              AGE=§(( §(date +%s) - §(cat "§LOCKDIR/ts" 2>/dev/null || echo 0) ))
              if [ "§AGE" -lt 7200 ]; then echo '[CTH] ইনস্টল/মেরামত ইতিমধ্যে চলছে — Termux বন্ধ কোরো না, অপেক্ষা করো'; exit 0; fi
              rm -rf "§LOCKDIR"
            fi
            mkdir "§LOCKDIR" 2>/dev/null || { echo '[CTH] ইনস্টল/মেরামত ইতিমধ্যে চলছে — অপেক্ষা করো'; exit 0; }
            date +%s > "§LOCKDIR/ts"
            trap 'rm -rf "§LOCKDIR"' EXIT
            termux-setup-storage >/dev/null 2>&1 || true
            echo '[CTH] প্যাকেজ যাচাই (wget proot tar xz)…'
            pkg update -y
            pkg install -y wget proot tar axel xz-utils
            ABI=§(getprop ro.product.cpu.abi 2>/dev/null)
            case "§ABI" in
              arm64*) ARCH=arm64; EDITION=full ;;
              arm*) ARCH=armhf; EDITION=minimal ;;
              *) ARCH=arm64; EDITION=full ;;
            esac
            NAME="kali-nethunter-rootfs-§EDITION-§ARCH.tar.xz"
            ALT="kalifs-§ARCH-§EDITION.tar.xz"
            URL="https://kali.download/nethunter-images/current/rootfs/§NAME"
            ROOTFS="§HOME/kali-§ARCH"
            echo "[CTH] ডিভাইস: §ABI → §NAME"
            df -h "§HOME" 2>/dev/null | tail -1 | sed 's/^/[CTH] জায়গা: /'
            AVAIL_KB=§(df -Pk "§HOME" 2>/dev/null | awk 'NR==2{print §4}')
            if [ -n "§AVAIL_KB" ] && [ "§AVAIL_KB" -lt 6291456 ]; then
              echo '[CTH] ⚠️ ফাঁকা জায়গা ৬GB-এর কম — extract অর্ধেক হতে পারে। জায়গা খালি করে আবার মেরামত চাপো'
            fi
            if cth_rootfs_ok "§ROOTFS" && [ -x "§ROOTFS/usr/bin/kex" ]; then
              echo '[CTH] ✅ rootfs সম্পূর্ণ আছে — reinstall লাগবে না, KeX চালু করছি'
            else
              if [ -d "§ROOTFS" ]; then
                echo "[CTH] ⚠️ rootfs অসম্পূর্ণ (নেই:§(cth_rootfs_missing "§ROOTFS")) — archive যাচাইয়ের পর ভাঙাটা মুছে re-extract হবে"
              fi
              cth_archive_ok() {
                [ -f "§1" ] || return 1
                [ "§(stat -c%s "§1" 2>/dev/null || echo 0)" -gt 10000000 ] || return 1
                xz -t "§1" 2>/dev/null
              }
              ARCHIVE=""
              for CAND in "§HOME/§NAME" "§HOME/§ALT" "§HOME/storage/downloads/CTH-Kali/§NAME" "/sdcard/Download/CTH-Kali/§NAME" "§HOME/storage/downloads/CTH-Kali/§ALT" "/sdcard/Download/CTH-Kali/§ALT"; do
                [ -f "§CAND" ] || continue
                echo "[CTH] archive পাওয়া গেছে: §CAND (§(du -h "§CAND" 2>/dev/null | cut -f1)) — xz যাচাই হচ্ছে (কিছুক্ষণ লাগতে পারে)…"
                if cth_archive_ok "§CAND"; then
                  if [ "§CAND" != "§HOME/§NAME" ]; then
                    mv -f "§CAND" "§HOME/§NAME" 2>/dev/null || cp -f "§CAND" "§HOME/§NAME"
                  fi
                  if [ -f "§HOME/§NAME" ]; then
                    ARCHIVE="§HOME/§NAME"
                    echo '[CTH] ✅ archive ঠিক আছে — আবার ডাউনলোড লাগবে না'
                    break
                  fi
                fi
                echo '[CTH] ⚠️ এই archive অসম্পূর্ণ/নষ্ট'
                if [ "§CAND" != "§HOME/§NAME" ] && [ ! -f "§HOME/§NAME" ]; then
                  mv -f "§CAND" "§HOME/§NAME" 2>/dev/null || true
                fi
              done
              if [ -z "§ARCHIVE" ]; then
                echo '[CTH] ⬇️ rootfs ডাউনলোড/resume হচ্ছে — মাঝপথে বন্ধ হলে আবার মেরামত চাপলে যেখান থেকে থেমেছিল সেখান থেকে নামবে…'
                wget -c --tries=20 --timeout=30 --waitretry=5 -O "§HOME/§NAME" "§URL"
                echo '[CTH] xz যাচাই হচ্ছে…'
                if ! cth_archive_ok "§HOME/§NAME"; then
                  echo '[CTH] ⚠️ resume-এর পরও archive নষ্ট — নষ্ট ফাইল মুছে নতুন করে নামাচ্ছি…'
                  rm -f "§HOME/§NAME"
                  wget -c --tries=20 --timeout=30 --waitretry=5 -O "§HOME/§NAME" "§URL"
                fi
                if cth_archive_ok "§HOME/§NAME"; then
                  ARCHIVE="§HOME/§NAME"
                  echo '[CTH] ✅ archive ডাউনলোড + যাচাই শেষ'
                else
                  echo '[CTH] ❌ archive এখনো ঠিক হয়নি — Wi-Fi দেখে আবার 🛠️ মেরামত চাপো (resume হবে), এই স্ক্রিনের স্ক্রিনশট পাঠাও'
                  exit 0
                fi
              fi
              if [ -d "§ROOTFS" ] && ! cth_rootfs_ok "§ROOTFS"; then
                echo '[CTH] 🗑️ ভাঙা rootfs মুছছি (archive অক্ষত থাকবে)…'
                rm -rf "§ROOTFS"
              fi
              echo '[CTH] অফিসিয়াল ইনস্টলার নামাচ্ছি…'
              wget -O "§HOME/install-nethunter-termux" https://offs.ec/2MceZWr && chmod +x "§HOME/install-nethunter-termux"
              if grep -q 'kalifs-' "§HOME/install-nethunter-termux" 2>/dev/null && [ ! -f "§HOME/§ALT" ]; then
                ln "§HOME/§NAME" "§HOME/§ALT" 2>/dev/null || true
              fi
              echo '[CTH] 📦 ইনস্টল/extract চলছে — ৫–২০ মিনিট লাগতে পারে, Termux বন্ধ কোরো না…'
              { echo 1; echo n; echo n; echo n; echo n; } | "§HOME/install-nethunter-termux"
              if ! cth_rootfs_ok "§ROOTFS" || [ ! -x "§ROOTFS/usr/bin/kex" ]; then
                echo "[CTH] ⚠️ ইনস্টলারের extract অসম্পূর্ণ (নেই:§(cth_rootfs_missing "§ROOTFS")) — সরাসরি re-extract করছি…"
                rm -rf "§ROOTFS"
                proot --link2symlink tar -xJf "§HOME/§NAME"
                echo '[CTH] extract শেষ — launcher/KeX তৈরি করতে ইনস্টলার আবার চালাচ্ছি (rootfs রাখা হবে)…'
                { echo 1; echo n; echo n; echo n; echo n; } | "§HOME/install-nethunter-termux"
              fi
              if ! cth_rootfs_ok "§ROOTFS"; then
                echo "[CTH] ❌ rootfs এখনো অসম্পূর্ণ (নেই:§(cth_rootfs_missing "§ROOTFS"))"
                echo '[CTH] সম্ভাব্য কারণ: জায়গা শেষ / extract মাঝপথে বন্ধ। জায়গা খালি করে Wi-Fi+চার্জারে আবার 🛠️ মেরামত চাপো; স্ক্রিনশট পাঠাও'
                df -h "§HOME" 2>/dev/null | tail -1
                exit 0
              fi
              echo '[CTH] ✅ rootfs সম্পূর্ণ — usr/bin/env, bash, kali user সব আছে'
            fi
            rm -f "§ROOTFS/home/kali/.vnc/passwd" "§ROOTFS/root/.vnc/passwd"
            printf '%s\n%s\nn\n' '__PASS__' '__PASS__' | timeout 90 nethunter kex passwd
            if [ ! -s "§ROOTFS/home/kali/.vnc/passwd" ] && [ ! -s "§ROOTFS/root/.vnc/passwd" ]; then
              echo '[CTH] ❌ KeX পাসওয়ার্ড সেট হয়নি — উপরের এরর দেখো, স্ক্রিনশট পাঠাও'
              exit 0
            fi
            __MARKER_WRITE__
            echo '[CTH] 🔑 KeX পাসওয়ার্ড সেট হয়েছে'
            __DESKTOP_FIX_DEF__
            cth_desktop_fix
            timeout 25 nethunter kex stop </dev/null >/dev/null 2>&1 || true
            : > "§HOME/kex.log"
            nohup nethunter kex > "§HOME/kex.log" 2>&1 </dev/null &
            READY=0
            for i in §(seq 1 60); do
              if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then READY=1; break; fi
              [ §((i % 5)) -eq 0 ] && echo "[CTH] ⏳ KeX অপেক্ষা… §((i*2)) সেকেন্ড"
              sleep 2
            done
            if [ "§READY" = 1 ]; then
              echo '[CTH] 🟢 KEX_READY — CTH অ্যাপে ফিরে পাসওয়ার্ড দিয়ে ডেস্কটপে ঢোকো'
            else
              echo '[CTH] ❌ KeX চালু হয়নি। আসল কারণ (kex.log শেষ লাইন):'
              tail -20 "§HOME/kex.log" 2>/dev/null
              echo '[CTH] পরের ধাপ: আবার 🛠️ মেরামত চাপো, অথবা এই স্ক্রিনের স্ক্রিনশট পাঠাও'
            fi
            echo '=== CTH Kali মেরামত/ইনস্টল শেষ ==='
            """.trimIndent())
                .replace("__DESKTOP_FIX_DEF__", DesktopRepair.sessionFixBlock())
                .replace("__PASS__", password)
                .replace("__MARKER_WRITE__", if (localSyncId.matches(Regex("[a-f0-9]{32}"))) sh("""
              mkdir -p "§ROOTFS/home/kali/.vnc"
              printf '%s' '__SYNC_ID__' > "§ROOTFS/home/kali/.vnc/.cth-local-sync"
              chmod 600 "§ROOTFS/home/kali/.vnc/.cth-local-sync" 2>/dev/null || true
              """.trimIndent()).replace("__SYNC_ID__", localSyncId)
                else sh("""rm -f "§ROOTFS/home/kali/.vnc/.cth-local-sync" """.trimIndent()))
        }

        /**
         * Full auto install in Termux: uses the rootfs this app already
         * downloaded (verified + reused, no second download), repairs a
         * half-extracted rootfs, sets the KeX password typed in the app,
         * starts KeX and waits for port 5901.
         */
        @JavascriptInterface fun runAutoInstall(password: String): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            if (password.isBlank()) {
                val credential = LocalKexCredential.getOrCreate(this@MainActivity)
                return sendToTermux(installScript(credential.password, credential.syncId))
            }
            if (!password.matches(Regex("[A-Za-z0-9]{6,8}")))
                return "KeX পাসওয়ার্ড ৬–৮ অক্ষরের ইংরেজি/সংখ্যা দাও, অথবা ফাঁকা রেখে লোকাল অটো পাসওয়ার্ড ব্যবহার করো"
            return sendToTermux(installScript(password))
        }

        /**
         * One-tap repair for the proot '/usr/bin/env' not found state:
         * opens Termux visibly and runs the repair-aware install (archive
         * xz-verify -> resume download if needed -> delete broken rootfs ->
         * re-extract -> verify -> KeX). Archive is kept for future repairs.
         */
        @JavascriptInterface fun repairKali(password: String): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val credential = if (password.isBlank())
                LocalKexCredential.getOrCreate(this@MainActivity) else null
            if (credential == null && !password.matches(Regex("[A-Za-z0-9]{6,8}")))
                return "KeX পাসওয়ার্ড ৬–৮ অক্ষরের ইংরেজি/সংখ্যা দাও, অথবা ফাঁকা রেখে লোকাল অটো পাসওয়ার্ড ব্যবহার করো"
            val effectivePassword = credential?.password ?: password
            val effectiveSyncId = credential?.syncId ?: ""
            val i = packageManager.getLaunchIntentForPackage("com.termux")
            if (i != null) startActivity(i)
            Handler(Looper.getMainLooper()).postDelayed(
                { sendToTermux(installScript(effectivePassword, effectiveSyncId), background = false) }, 1500)
            return "🛠️ মেরামত শুরু — Termux-এ ধাপগুলো দেখা যাবে। archive থাকলে ডাউনলোড ছাড়াই re-extract, না থাকলে resume ডাউনলোড। Termux বন্ধ কোরো না"
        }

        /**
         * Black-screen repair button: visible Termux run that rewrites the
         * XFCE xstartup (dbus session + log), sets 1024x600 geometry,
         * clears stale locks/session cache, syncs Kali36, restarts KeX and
         * prints the session/VNC log tails, then opens the desktop.
         */
        @JavascriptInterface fun repairDesktop(): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val credential = LocalKexCredential.getOrCreate(this@MainActivity)
            val i = packageManager.getLaunchIntentForPackage("com.termux")
            if (i != null) startActivity(i)
            Handler(Looper.getMainLooper()).postDelayed(
                { sendToTermux(DesktopRepair.script(credential.password, credential.syncId, true), background = false) }, 1500)
            return "🖥️ ডেস্কটপ মেরামত শুরু — Termux-এ xstartup/dbus/geometry ঠিক হয়ে লগ দেখা যাবে, শেষে ডেস্কটপ নিজে খুলবে। Termux বন্ধ কোরো না"
        }


        /**
         * v2.6.0 tool catalog actions. JS sends a spec; every field is
         * validated against strict patterns here and only fixed command
         * templates run — no arbitrary shell from JS. Foreground Termux
         * shows apt/git progress. apt = Kali/Debian ARM64 package;
         * git = official github.com owner/repo cloned to ~/cth-tools.
         */
        @JavascriptInterface fun toolAction(specJson: String): String {
            if (!installed("com.termux")) return "আগে Termux (F-Droid) ইনস্টল করো"
            val o = try { JSONObject(specJson) } catch (_: Exception) { return "ভুল টুল তথ্য" }
            val action = o.optString("action"); val name = o.optString("name").take(60)
            val method = o.optString("method"); val pkg = o.optString("pkg")
            val run = o.optString("run"); val req = o.optString("req")
            if (action !in setOf("install", "update", "open", "check", "checkAll")) return "অজানা অ্যাকশন"
            if (run.isNotEmpty() && !run.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,40}"))) return "ভুল রান কমান্ড"
            val safeName = name.replace(Regex("[^\\p{L}\\p{N} .+()/-]"), "")
            val head = shellPrelude() + rootfsGateScript() +
                "echo '=== CTH টুলস স্টোর: $safeName ==='\n" +
                "echo '[CTH] শুধু নিজের ডিভাইস/সাইট/অনুমোদিত ল্যাবে ব্যবহার করো। ARM64 + rootless সীমা প্রযোজ্য।'\n"
            val script = when {
                action == "checkAll" -> head +
                    "echo '[CTH] apt প্যাকেজ (dpkg) তালিকার প্রথম অংশ:'\n" +
                    "nethunter dpkg-query -W -f='\\${Package}\\n' 2>/dev/null | head -100\n" +
                    "echo '[CTH] GitHub টুলস (~/cth-tools):'\n" +
                    "nethunter bash -lc 'ls -1 ~/cth-tools 2>/dev/null || echo \"(এখনো কোনো GitHub টুল ক্লোন করা হয়নি)\"'\n"
                method == "apt" -> {
                    if (!pkg.matches(Regex("[a-z0-9][a-z0-9+.-]{0,60}"))) return "ভুল apt প্যাকেজ নাম"
                    when (action) {
                        "install", "update" -> head +
                            "echo '[CTH] ধাপ 1/2 apt update…'\n" +
                            "timeout 600 nethunter sudo apt-get update || echo '[CTH] apt update ব্যর্থ — নেট দেখো'\n" +
                            "echo '[CTH] ধাপ 2/2 ${if (action == "update") "আপডেট" else "ইনস্টল"}: $pkg (বড় হলে কয়েক মিনিট, Termux বন্ধ কোরো না)…'\n" +
                            "timeout 1800 nethunter sudo apt-get install -y $pkg && echo '[CTH] ✅ শেষ — ${if (run.isNotEmpty()) "চালাও: $run (ডেস্কটপ অ্যাপ হলে XFCE মেনু)" else "ডেস্কটপের XFCE মেনু থেকে খোলো"}' || echo '[CTH] ❌ ব্যর্থ/timeout — উপরের apt লাইনের স্ক্রিনশট দাও (ARM64 প্যাকেজ না থাকলেও এমন হয়)'\n"
                        "check" -> head +
                            "nethunter dpkg -s $pkg 2>/dev/null | grep -E '^(Package|Version|Status):' || echo '[CTH] ❌ $pkg ইনস্টল করা নেই — ইনস্টল বাটন চাপো'\n"
                        else -> head + // open / guide
                            if (run.isEmpty()) "echo '[CTH] গাইড: ডেস্কটপে গিয়ে XFCE মেনু থেকে $safeName খোলো। না থাকলে আগে ইনস্টল বাটন চাপো।'\n"
                            else "echo '[CTH] $safeName চালু করছি (GUI হলে ডেস্কটপে খুলবে, KeX চালু থাকতে হবে)…'\n" +
                                "timeout 120 nethunter bash -lc 'command -v $run >/dev/null && DISPLAY=:1 $run || echo \"[CTH] ❌ $run পাওয়া যায়নি — আগে ইনস্টল বাটন চাপো\"'\n" +
                                "echo '[CTH] শেষ। সাহায্য: $run --help'\n"
                    }
                }
                method == "git" -> {
                    if (!pkg.matches(Regex("[A-Za-z0-9_.-]{1,60}/[A-Za-z0-9_.-]{1,80}"))) return "ভুল GitHub রিপো"
                    val dir = pkg.substringAfter("/")
                    val url = "https://github.com/$pkg"
                    val reqLine = if (req == "pip")
                        "if [ -f requirements.txt ]; then echo \"[CTH] Python requirements ইনস্টল হচ্ছে…\"; timeout 900 pip3 install --break-system-packages -r requirements.txt || echo \"[CTH] requirements ব্যর্থ — README দেখো\"; fi; "
                    else ""
                    when (action) {
                        "install" -> head +
                            "echo '[CTH] অফিসিয়াল রিপো: $url'\n" +
                            "timeout 1200 nethunter bash -lc 'mkdir -p ~/cth-tools && cd ~/cth-tools && if [ -d $dir/.git ]; then echo \"[CTH] আগেই আছে — আপডেট (git pull) হচ্ছে\"; cd $dir && git pull --ff-only; else git clone --depth 1 $url $dir; fi && cd ~/cth-tools/$dir && $reqLine ls | head -20 && echo \"[CTH] ✅ তৈরি: ~/cth-tools/$dir — README পড়ে চালাও${if (run.isNotEmpty()) " ($run)" else ""}\"' || echo '[CTH] ❌ ক্লোন ব্যর্থ — নেট/জায়গা দেখে আবার চাপো, স্ক্রিনশট দাও'\n"
                        "update" -> head +
                            "timeout 900 nethunter bash -lc 'cd ~/cth-tools/$dir 2>/dev/null && git pull --ff-only && $reqLine echo \"[CTH] ✅ আপডেট শেষ\" || echo \"[CTH] ❌ আগে ইনস্টল বাটনে ক্লোন করো\"'\n"
                        "check" -> head +
                            "nethunter bash -lc 'if [ -d ~/cth-tools/$dir/.git ]; then echo \"[CTH] ✅ আছে: ~/cth-tools/$dir\"; git -C ~/cth-tools/$dir log -1 --oneline; else echo \"[CTH] ❌ ক্লোন করা নেই — ইনস্টল বাটন চাপো\"; fi'\n"
                        else -> head + // open / guide
                            "nethunter bash -lc 'cd ~/cth-tools/$dir 2>/dev/null && { pwd; ls | head -30; echo \"--- README (প্রথম অংশ) ---\"; head -60 README.md 2>/dev/null || head -60 README* 2>/dev/null; echo \"[CTH] গাইড: উপরের README অনুযায়ী চালাও${if (run.isNotEmpty()) " — সাধারণ কমান্ড: $run" else ""}. Go/Rust/C টুলে বিল্ড লাগতে পারে (README দেখো)।\"; } || echo \"[CTH] ❌ আগে ইনস্টল বাটনে ক্লোন করো ($url)\"'\n"
                    }
                }
                else -> return "অজানা টুল ধরন"
            }
            val i = packageManager.getLaunchIntentForPackage("com.termux")
            if (i != null) startActivity(i)
            Handler(Looper.getMainLooper()).postDelayed({ sendToTermux(script, background = false) }, 1200)
            return "🛒 $safeName: Termux-এ প্রগ্রেস দেখা যাবে"
        }

        /** Sends a fixed, allowlisted command to Termux via its official RUN_COMMAND intent. */
        @JavascriptInterface fun runTermux(key: String): String {
            // v2.5.0 PC-like App Store: fixed allowlist only (no arbitrary
            // package names from JS). Foreground Termux = visible apt progress.
            val apps = mapOf(
                "app_firefox" to "firefox-esr", "app_chromium" to "chromium",
                "app_libreoffice" to "libreoffice", "app_vlc" to "vlc",
                "app_gimp" to "gimp", "app_vscode" to "code-oss",
                "app_synaptic" to "synaptic", "app_files" to "thunar mousepad xfce4-terminal",
                "app_dev" to "git python3 python3-pip nodejs npm build-essential",
                "app_tools" to "htop fastfetch curl wget unzip zip",
                "app_nmap" to "nmap", "app_wireshark" to "wireshark"
            )
            if (key == "aptUpdate" || apps.containsKey(key)) {
                val pkgs = apps[key] ?: ""
                val installLine = if (pkgs.isEmpty()) ":\n" else
                    "echo '[CTH] ধাপ 2/2 ইনস্টল চলছে (বড় অ্যাপে কয়েক মিনিট, Termux বন্ধ কোরো না)…'\n" +
                    "timeout 1800 nethunter sudo apt-get install -y " + pkgs + " || echo '[CTH] ইনস্টল ব্যর্থ/timeout — উপরের apt লাইনের স্ক্রিনশট দাও'\n"
                val storeScript = shellPrelude() + rootfsGateScript() +
                    "echo '=== CTH App Store (apt) ==='\n" +
                    "echo '[CTH] ধাপ 1/2 apt update (প্রগ্রেস এখানেই দেখা যাবে)…'\n" +
                    "timeout 600 nethunter sudo apt-get update || echo '[CTH] apt update ব্যর্থ/timeout — নেট দেখে আবার চাপো'\n" +
                    installLine +
                    "echo '[CTH] শেষ — ডেস্কটপে গিয়ে XFCE মেনু থেকে অ্যাপ খোলো। ARM64 প্যাকেজই চলবে; Windows exe / x86 deb চলবে না।'\n"
                val i = packageManager.getLaunchIntentForPackage("com.termux")
                if (i != null) startActivity(i)
                Handler(Looper.getMainLooper()).postDelayed({ sendToTermux(storeScript, background = false) }, 1200)
                return "🛒 App Store: Termux-এ apt প্রগ্রেস দেখা যাবে — শেষ হলে ডেস্কটপের XFCE মেনু থেকে অ্যাপ খোলো"
            }
            when (key) {
                "kexStart" -> return sendToTermux(kexStartScript(false, ""))
                "kexPasswd" -> return sendToTermux(
                    shellPrelude() + rootfsGateScript() + "nethunter kex passwd\n")
                "kali" -> return sendToTermux(
                    shellPrelude() + rootfsGateScript() + "exec nethunter\n")
                "kaliRoot" -> return sendToTermux(
                    shellPrelude() + rootfsGateScript() + "exec nethunter -r\n")
            }
            val script = when (key) {
                "install" -> shellPrelude() +
                    "pkg update -y && pkg install -y wget && wget -O install-nethunter-termux https://offs.ec/2MceZWr && chmod +x install-nethunter-termux && ./install-nethunter-termux\n"
                "kexStop" -> shellPrelude() + "timeout 25 nethunter kex stop </dev/null; echo 'KeX বন্ধ করা হয়েছে'\n"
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
