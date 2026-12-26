package com.cyberteamhelp.kaliterminal

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.widget.*
import java.io.*
import java.net.Socket
import java.net.InetSocketAddress
import android.content.ComponentName
import android.content.Intent
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import java.util.concurrent.Executors

/**
 * Original minimal RFB (VNC) client written for CTH Kali Terminal.
 * Supports: RFB 3.8, security None + VNC Authentication (DES),
 * Hextile + CopyRect + Raw encodings, DesktopSize + Cursor pseudo-
 * encodings, 32bpp true-colour, pointer + key events.
 * v1.8.0: black-screen watchdog (full refresh + wake), auto-reconnect
 * without password prompt, frame diagnostic in the status line.
 * Enough for a local Kali KeX (TigerVNC) desktop on 127.0.0.1:5901.
 */
class VncActivity : Activity() {
    private lateinit var canvas: VncView
    private lateinit var status: TextView
    @Volatile private var out: DataOutputStream? = null
    @Volatile private var running = false
    @Volatile private var fbW = 0; @Volatile private var fbH = 0
    @Volatile private var bitmap: Bitmap? = null
    private var socket: Socket? = null
    @Volatile private var localMode = false
    @Volatile private var authRepairAttempts = 0
    @Volatile private var reconnectAttempts = 0
    @Volatile private var desktopRepairAttempts = 0
    @Volatile private var repairing = false
    @Volatile private var healthySince = 0L
    private var loginDialog: AlertDialog? = null
    @Volatile private var generation = 0
    @Volatile private var framesReceived = 0L
    @Volatile private var lastFrameAt = 0L
    @Volatile private var connectedAt = 0L
    @Volatile private var dialogShowing = false
    @Volatile private var cursorBitmap: Bitmap? = null
    @Volatile private var cursorHotX = 0; @Volatile private var cursorHotY = 0
    @Volatile private var pointerX = -1; @Volatile private var pointerY = -1
    @Volatile private var serverName = ""
    // v2.4.0 fast: one sender thread + pointer coalescing (was: new thread per touch-move)
    private val sender = Executors.newSingleThreadExecutor()
    @Volatile private var lastPointerAt = 0L
    class AuthException(val code: Int) : IOException("পাসওয়ার্ড ভুল বা KeX বন্ধ (code $code)")

    inner class VncView(c: android.content.Context) : View(c) {
        private val paint = Paint() // no filtering = faster scaling
        override fun onDraw(cv: Canvas) {
            cv.drawColor(Color.BLACK)
            val bmp = bitmap ?: return
            val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val left = (width - dw) / 2; val top = (height - dh) / 2
            synchronized(bmp) { cv.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint) }
            val cur = cursorBitmap
            if (cur != null && pointerX >= 0) {
                val cx = left + (pointerX - cursorHotX) * scale
                val cy = top + (pointerY - cursorHotY) * scale
                cv.drawBitmap(cur, null, RectF(cx, cy, cx + cur.width * scale, cy + cur.height * scale), paint)
            }
        }
        private fun mapX(x: Float): Int { val s = minOf(width.toFloat() / fbW, height.toFloat() / fbH); return ((x - (width - fbW * s) / 2) / s).toInt().coerceIn(0, fbW - 1) }
        private fun mapY(y: Float): Int { val s = minOf(width.toFloat() / fbW, height.toFloat() / fbH); return ((y - (height - fbH * s) / 2) / s).toInt().coerceIn(0, fbH - 1) }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (fbW == 0) return true
            val mask = when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> 1
                else -> 0
            }
            pointerX = mapX(e.x); pointerY = mapY(e.y)
            sendPointer(mask, pointerX, pointerY); invalidate()
            return true
        }
    }

    /** v2.3.0 fullscreen immersive desktop: system bars hidden, swipe edge reveals temporarily. */
    private fun immersive() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.apply {
                    hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
            }
        } catch (_: Exception) {}
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus); if (hasFocus) immersive()
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); immersive()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(2, 11, 24)) }
        status = TextView(this).apply { text = "🖥️ CTH VNC — Kali KeX ডেস্কটপ"; setTextColor(Color.rgb(61, 255, 122)); textSize = 15f; setPadding(24, 18, 24, 6) }
        // Windows-style taskbar (this is the Kali XFCE desktop, not Windows):
        // Start-like button, Terminal shortcut, Type, Enter, live clock, Close.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(10, 6, 10, 6)
            setBackgroundColor(Color.rgb(3, 20, 16))
        }
        fun btn(label: String, fn: () -> Unit) = Button(this).apply {
            text = label; textSize = 13f; isAllCaps = false
            setTextColor(Color.rgb(234, 255, 240))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 26f
                setColor(Color.rgb(10, 42, 34))
                setStroke(2, Color.rgb(0, 200, 120))
            }
            setPadding(22, 10, 22, 10)
            val lp = LinearLayout.LayoutParams(-2, -2); lp.setMargins(4, 4, 4, 4); layoutParams = lp
            setOnClickListener { fn() }
        }
        val clock = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; setPadding(18, 14, 10, 0)
        }
        val clockHandler = Handler(Looper.getMainLooper())
        val clockTick = object : Runnable {
            override fun run() {
                clock.text = SimpleDateFormat("HH:mm  dd MMM", Locale.ENGLISH).format(Date())
                clockHandler.postDelayed(this, 20000)
            }
        }
        clockHandler.post(clockTick)
        bar.addView(btn("⊞ Kali") { sendKey(0xffeb) })                 // Super key -> XFCE menu
        bar.addView(btn("⌨ Terminal") { sendCombo(0xffe3, 0xffe9, 't'.code) }) // Ctrl+Alt+T
        bar.addView(btn("⚡ Auto") { connectLocal() })
        bar.addView(btn("🔄 Refresh") { fullRefresh() })
        bar.addView(btn("🛠️ Fix") { desktopRepairAndRetry("ম্যানুয়াল ডেস্কটপ মেরামত", force = true) })
        bar.addView(btn("⌨️ Type") { askType() })
        bar.addView(btn("⏎") { sendKey(0xff0d) })
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(clock)
        bar.addView(btn("■ Close") { disconnect(); finish() })
        canvas = VncView(this)
        root.addView(status)
        root.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar)
        setContentView(root)
        val autoPass = intent.getStringExtra("password")
        if (intent.getBooleanExtra("localAuto", false)) {
            connectLocal()
        } else if (intent.getBooleanExtra("auto", false) && !autoPass.isNullOrEmpty()) {
            setStatus("🖥️ Kali ডেস্কটপে নিজে যুক্ত হচ্ছে… (landscape)")
            localMode = false; connect(autoPass)
        } else askPassword()
    }

    private fun setStatus(t: String) = runOnUiThread { status.text = t }
    /** Passwordless local connect: credential is read only in native code. */
    private fun connectLocal() {
        val credential = LocalKexCredential.getOrCreate(this)
        localMode = true
        setStatus("⚡ ডিফল্ট পাসওয়ার্ড Kali36 অটো সিঙ্ক — ডেস্কটপে যুক্ত হচ্ছে…")
        connect(credential.password)
    }

    /**
     * Desktop repair + retry (v1.9.0). Two triggers share one path:
     *  - auth code 1: running KeX still holds an old password;
     *  - black screen: frames arrive but XFCE never draws (broken
     *    xstartup / dbus session), then the session dies and KeX drops.
     * Runs DesktopRepair.script in Termux (xstartup+dbus+XFCE components+1024x600,
     * Kali36 sync, KeX restart, log tails), waits for the port cycle,
     * then reconnects. The repairing flag stops the dropped-connection
     * handler from racing a second restart -- that race plus the old
     * "first frame resets the counter" rule was the restart loop.
     */
    private fun autoRepairAuthAndRetry(reason: String = "পাসওয়ার্ড মিলেনি (code 1)") =
        desktopRepairAndRetry(reason)

    private fun desktopRepairAndRetry(reason: String, force: Boolean = false) {
        if (repairing) return
        if (!localMode && !force) { runOnUiThread { askPassword() }; return }
        localMode = true
        repairing = true
        desktopRepairAttempts++
        val attempt = desktopRepairAttempts
        // Invalidate the old connection thread without stopping the
        // activity: its catch handler must not start a competing retry.
        generation++
        try { socket?.close() } catch (_: Exception) {}
        out = null; running = true
        setStatus("🛠️ $reason — ডেস্কটপ মেরামত করছি (xstartup/dbus/XFCE panel+wallpaper, চেষ্টা $attempt)…")
        thread {
            try {
                val credential = LocalKexCredential.getOrCreate(this)
                val script = DesktopRepair.script(credential.password, credential.syncId, false)
                val i = Intent().apply {
                    component = ComponentName("com.termux", "com.termux.app.RunCommandService")
                    action = "com.termux.RUN_COMMAND"
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", script))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                    putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                }
                // v2.1.0: foreground Termux so repair progress is visible;
                // background repair looked frozen for minutes (54s screenshot).
                try { startActivity(packageManager.getLaunchIntentForPackage("com.termux")) } catch (_: Exception) {}
                Thread.sleep(1200)
                startService(i)
                Thread.sleep(2000)
                var waited = 0
                while (running && portOpen() && waited < 20) {
                    setStatus("⏳ মেরামত ধাপ 2/6: পুরনো KeX বন্ধ হচ্ছে… ($waited/20 সেকেন্ড) — প্রগ্রেস Termux-এ দেখো")
                    Thread.sleep(1000); waited++
                }
                waited = 0
                while (running && !portOpen() && waited < 150) {
                    setStatus("⏳ মেরামত চলছে ($waited/150 সেকেন্ড) — ধাপ Termux স্ক্রিনে দেখো; KeX খুললেই নিজে ঢুকবো")
                    Thread.sleep(1000); waited++
                }
                if (!running) { repairing = false; return@thread }
                repairing = false
                if (portOpen()) connectLocal()
                else {
                    setStatus("🔴 150 সেকেন্ডে KeX খোলেনি — Termux-এর শেষ [CTH] লাইনের স্ক্রিনশট দাও (কোন ধাপে আটকেছে সেখানেই আছে)")
                    runOnUiThread { askPassword() }
                }
            } catch (e: Exception) {
                repairing = false
                if (running) {
                    setStatus("🔴 ডেস্কটপ মেরামত ব্যর্থ: ${e.message} — Termux পারমিশন/allow-external-apps দেখো")
                    runOnUiThread { askPassword() }
                }
            }
        }
    }
    private fun portOpen(): Boolean = try {
        Socket().use { sk ->
            sk.connect(InetSocketAddress("127.0.0.1", 5901), 900)
            sk.soTimeout = 900
            val buf = ByteArray(12); var got = 0
            val inp = sk.getInputStream()
            while (got < 12) { val r = inp.read(buf, got, 12 - got); if (r < 0) break; got += r }
            got == 12 && String(buf).startsWith("RFB ")
        }
    } catch (_: Exception) { false }


    /** Full desktop login window: password -> desktop. No small dialog. */
    private fun askPassword() {
        if (dialogShowing) return
        dialogShowing = true
        val input = EditText(this).apply {
            hint = "KeX পাসওয়ার্ড"; inputType = 0x81; textSize = 18f
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); gravity = android.view.Gravity.CENTER
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
            setPadding(60, 40, 60, 40); setBackgroundColor(Color.rgb(4, 20, 13))
            addView(TextView(this@VncActivity).apply {
                text = "🐉\nKali ডেস্কটপ লগইন"; textSize = 26f; gravity = android.view.Gravity.CENTER
                setTextColor(Color.rgb(61, 255, 122))
            })
            addView(TextView(this@VncActivity).apply {
                text = "127.0.0.1 : 5901 · user kali\n⚡ বাটন চাপলেই পাসওয়ার্ড ছাড়া ডেস্কটপ খুলবে"
                textSize = 14f; gravity = android.view.Gravity.CENTER; setTextColor(Color.rgb(143, 216, 255))
                setPadding(0, 16, 0, 24)
            })
            addView(input)
            addView(Button(this@VncActivity).apply {
                text = "⚡ পাসওয়ার্ড ছাড়া অটো কানেক্ট"; textSize = 17f
                setOnClickListener { loginDialog?.dismiss(); connectLocal() }
            })
            addView(Button(this@VncActivity).apply {
                text = "🖥️ কালো স্ক্রিন / ডেস্কটপ মেরামত"; textSize = 17f
                setOnClickListener { loginDialog?.dismiss(); desktopRepairAndRetry("কালো স্ক্রিন মেরামত", force = true) }
            })
            addView(Button(this@VncActivity).apply {
                text = "🖥️ পাসওয়ার্ড দিয়ে ঢোকো"; textSize = 17f
                setOnClickListener {
                    val pw = input.text.toString().trim()
                    if (pw.length in 6..8) { loginDialog?.dismiss(); localMode = false; connect(pw) }
                    else setStatus("⚠️ KeX পাসওয়ার্ড ৬–৮ অক্ষর দাও")
                }
            })
            addView(Button(this@VncActivity).apply {
                text = "■ বন্ধ করো"; setOnClickListener { disconnect(); finish() }
            })
        }
        loginDialog = AlertDialog.Builder(this).setView(card).setCancelable(false)
            .setOnDismissListener { dialogShowing = false }.show()
    }
    private fun askType() {
        val input = EditText(this).apply { hint = "যা টাইপ করতে চাও লেখো" }
        AlertDialog.Builder(this).setTitle("⌨️ Kali-তে টাইপ পাঠাও").setView(input)
            .setPositiveButton("পাঠাও") { _, _ -> for (ch in input.text.toString()) sendKey(ch.code) }
            .setNegativeButton("বাতিল", null).show()
    }
    private fun sendPointer(mask: Int, x: Int, y: Int) {
        val o = out ?: return
        val now = System.currentTimeMillis()
        if (mask == 1 && now - lastPointerAt < 16) return // coalesce moves ~60fps max
        lastPointerAt = now
        sender.execute { try { synchronized(o) { o.writeByte(5); o.writeByte(mask); o.writeShort(x); o.writeShort(y); o.flush() } } catch (_: Exception) {} }
    }
    private fun sendKey(keysym: Int) {
        val o = out ?: return
        sender.execute { try { synchronized(o) {
            o.writeByte(4); o.writeByte(1); o.writeShort(0); o.writeInt(keysym)
            o.writeByte(4); o.writeByte(0); o.writeShort(0); o.writeInt(keysym); o.flush()
        } } catch (_: Exception) {} }
    }
    /** Press modifier(s)+key together, e.g. Ctrl+Alt+T for a terminal. */
    private fun sendCombo(vararg keysyms: Int) {
        val o = out ?: return
        sender.execute { try { synchronized(o) {
            for (k in keysyms) { o.writeByte(4); o.writeByte(1); o.writeShort(0); o.writeInt(k) }
            for (k in keysyms.reversed()) { o.writeByte(4); o.writeByte(0); o.writeShort(0); o.writeInt(k) }
            o.flush()
        } } catch (_: Exception) {} }
    }
    private fun disconnect() { running = false; generation++; try { socket?.close() } catch (_: Exception) {} }
    /** Full non-incremental refresh + pointer wake (black-screen recovery). */
    private fun fullRefresh() {
        val o = out ?: run { if (localMode) connectLocal(); return }
        thread { try {
            requestUpdate(o, false)
            if (fbW > 0) sendPointer(0, fbW / 2, fbH / 2)
            setStatus("🔄 পুরো স্ক্রিন আবার চাওয়া হয়েছে — ফ্রেম: $framesReceived")
        } catch (_: Exception) {} }
    }
    override fun onDestroy() { disconnect(); super.onDestroy() }
    // Persistent session (v1.8.1): reopening the app brings this activity
    // forward; if already connected, keep the same VNC connection and just
    // refresh — no reconnect, no password. The XFCE session itself lives in
    // KeX on 127.0.0.1 and survives VNC disconnect/background; it works fully
    // offline (internet is only needed for download/update).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (running && out != null && framesReceived > 0) {
            setStatus("🟢 আগের ডেস্কটপ সেশনই চলছে — আবার কানেক্ট লাগবে না · ফ্রেম $framesReceived")
            fullRefresh()
        } else if (intent.getBooleanExtra("localAuto", false)) connectLocal()
    }
    override fun onResume() {
        super.onResume(); immersive()
        if (running && out != null && framesReceived > 0) fullRefresh()
    }

    private fun discardFully(inp: DataInputStream, n: Int) {
        var left = n; val buf = ByteArray(minOf(8192, maxOf(1, n)))
        while (left > 0) { val r = inp.read(buf, 0, minOf(buf.size, left)); if (r < 0) throw EOFException(); left -= r }
    }
    private fun readPixel(inp: DataInputStream): Int {
        val b = ByteArray(4); inp.readFully(b)
        return (0xFF shl 24) or ((b[2].toInt() and 0xFF) shl 16) or
                ((b[1].toInt() and 0xFF) shl 8) or (b[0].toInt() and 0xFF)
    }
    private fun fillRect(bmp: Bitmap, x: Int, y: Int, w: Int, h: Int, color: Int) {
        if (w <= 0 || h <= 0) return
        synchronized(bmp) { Canvas(bmp).drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), Paint().apply { this.color = color }) }
    }
    /** Hextile (encoding 5): 16x16 tiles, far less data than Raw on a phone. */
    private fun decodeHextile(inp: DataInputStream, x: Int, y: Int, w: Int, h: Int, bmp: Bitmap) {
        var bg = Color.BLACK; var fg = Color.WHITE
        var ty = 0
        while (ty < h) {
            val th = minOf(16, h - ty); var tx = 0
            while (tx < w) {
                val tw = minOf(16, w - tx)
                val sub = inp.readUnsignedByte()
                if (sub and 1 != 0) { // Raw tile
                    val buf = ByteArray(tw * th * 4); inp.readFully(buf)
                    val px = IntArray(tw * th)
                    for (i in px.indices) { val j = i * 4
                        px[i] = (0xFF shl 24) or ((buf[j + 2].toInt() and 0xFF) shl 16) or
                                ((buf[j + 1].toInt() and 0xFF) shl 8) or (buf[j].toInt() and 0xFF) }
                    synchronized(bmp) {
                        val cx = x + tx; val cy = y + ty
                        if (cx + tw <= bmp.width && cy + th <= bmp.height) bmp.setPixels(px, 0, tw, cx, cy, tw, th)
                    }
                } else {
                    if (sub and 2 != 0) bg = readPixel(inp)
                    fillRect(bmp, x + tx, y + ty, tw, th, bg)
                    if (sub and 4 != 0) fg = readPixel(inp)
                    if (sub and 8 != 0) {
                        val n = inp.readUnsignedByte()
                        repeat(n) {
                            val col = if (sub and 16 != 0) readPixel(inp) else fg
                            val xy = inp.readUnsignedByte(); val wh = inp.readUnsignedByte()
                            fillRect(bmp, x + tx + (xy shr 4), y + ty + (xy and 15),
                                (wh shr 4) + 1, (wh and 15) + 1, col)
                        }
                    }
                }
                tx += 16
            }
            ty += 16
        }
    }
    private fun sampleMostlyBlack(bmp: Bitmap): Boolean {
        return try {
            synchronized(bmp) {
                var dark = 0; var total = 0
                for (fy in 1..4) for (fx in 1..4) {
                    val px = bmp.getPixel(bmp.width * fx / 5, bmp.height * fy / 5)
                    val lum = ((px shr 16) and 0xFF) * 3 + ((px shr 8) and 0xFF) * 6 + (px and 0xFF)
                    total++; if (lum < 160) dark++
                }
                total > 0 && dark >= total - 1
            }
        } catch (_: Exception) { false }
    }
    /** Watchdog: if frames stop or screen stays black, force full refresh + wake. */
    private fun startWatchdog(gen: Int) {
        thread {
            var lastFull = 0L; var woke = false
            while (running && gen == generation) {
                Thread.sleep(2000)
                if (!running || gen != generation) break
                val o = out ?: continue
                val now = System.currentTimeMillis()
                val age = if (lastFrameAt == 0L) now - connectedAt else now - lastFrameAt
                val bmp = bitmap
                val black = bmp != null && framesReceived > 0 && now - connectedAt > 10000 && sampleMostlyBlack(bmp)
                if (bmp != null && framesReceived > 0 && !black) {
                    if (healthySince == 0L) healthySince = now
                    // Only a sustained healthy (non-black) desktop resets the
                    // repair counters. Resetting on the first black frame was
                    // the endless KeX restart loop in v1.8.1.
                    if (now - healthySince > 45000) {
                        authRepairAttempts = 0; reconnectAttempts = 0; desktopRepairAttempts = 0
                    }
                } else healthySince = 0L
                if (black && localMode && !repairing && desktopRepairAttempts < 2 &&
                    now - connectedAt > 20000) {
                    setStatus("🖥️ ফ্রেম আসছে কিন্তু স্ক্রিন কালো — XFCE সেশন ওঠেনি। নিজে ডেস্কটপ মেরামত করছি…")
                    desktopRepairAndRetry("কালো স্ক্রিন (XFCE সেশন ওঠেনি)")
                    break
                }
                if ((age > 8000 || black) && now - lastFull > 8000) {
                    lastFull = now
                    try {
                        requestUpdate(o, false)
                        if (fbW > 0) sendPointer(0, fbW / 2, fbH / 2)
                        if (!woke) { woke = true; sendKey(0xffe1) } // Shift_L: wake screensaver
                    } catch (_: Exception) {}
                    setStatus("🖥️ $serverName · ${fbW}×${fbH} · ফ্রেম $framesReceived · " +
                        (if (black) "স্ক্রিন কালো — মেরামতের পরও কালো থাকলে 🛠️ Fix চাপো, Termux-এ সেশন লগ দেখা যাবে"
                         else "ফ্রেম আসছে না (${age / 1000}s) — পুরো রিফ্রেশ পাঠানো হয়েছে"))
                } else if (framesReceived > 0 && black) {
                    // Terminal-only / black desktop (2026-12-26 23:58 screenshot):
                    // never paint this green -- panel/wallpaper never loaded.
                    setStatus("🖥️ $serverName · ${fbW}×${fbH} · ফ্রেম $framesReceived · ডেস্কটপ কালো/শুধু terminal — 🛠️ Fix চাপো")
                } else if (framesReceived > 0) {
                    setStatus("🟢 $serverName · ${fbW}×${fbH} · ফ্রেম $framesReceived · টাচে মাউস চলবে")
                }
            }
        }
    }

    private fun connect(password: String) {
        disconnect(); running = true
        val gen = ++generation
        framesReceived = 0; lastFrameAt = 0; healthySince = 0
        setStatus("⏳ 127.0.0.1:5901-এ যুক্ত হচ্ছে…")
        thread {
            try {
                val s = Socket(); socket = s
                s.connect(InetSocketAddress("127.0.0.1", 5901), 5000)
                s.tcpNoDelay = true; s.keepAlive = true; s.soTimeout = 15000
                val inp = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
                val o = DataOutputStream(BufferedOutputStream(s.getOutputStream())); out = o
                // ProtocolVersion
                val ver = ByteArray(12); inp.readFully(ver)
                o.write("RFB 003.008\n".toByteArray()); o.flush()
                // Security types
                val n = inp.readUnsignedByte()
                if (n == 0) { val len = inp.readInt(); val msg = ByteArray(len.coerceIn(0, 4096)); inp.readFully(msg); throw IOException(String(msg)) }
                val types = ByteArray(n); inp.readFully(types)
                val chosen = when { types.contains(2) -> 2; types.contains(1) -> 1; else -> throw IOException("সমর্থিত security নেই: ${types.toList()}") }
                o.writeByte(chosen); o.flush()
                if (chosen == 2) {
                    val challenge = ByteArray(16); inp.readFully(challenge)
                    o.write(desResponse(password, challenge)); o.flush()
                }
                val secResult = inp.readInt()
                if (secResult != 0) throw AuthException(secResult)
                // ClientInit shared=1, ServerInit
                o.writeByte(1); o.flush()
                fbW = inp.readUnsignedShort(); fbH = inp.readUnsignedShort()
                discardFully(inp, 16) // server pixel format
                val nameLen = inp.readInt()
                if (nameLen < 0 || nameLen > 4096) throw IOException("খারাপ desktop name length $nameLen")
                val name = ByteArray(nameLen); inp.readFully(name)
                serverName = String(name)
                if (fbW <= 0 || fbH <= 0 || fbW > 8192 || fbH > 8192) throw IOException("খারাপ framebuffer ${fbW}×${fbH}")
                // SetPixelFormat: 32bpp, depth 24, little-endian, true-colour, shifts R16 G8 B0
                o.writeByte(0); o.write(ByteArray(3))
                o.writeByte(32); o.writeByte(24); o.writeByte(0); o.writeByte(1)
                o.writeShort(255); o.writeShort(255); o.writeShort(255)
                o.writeByte(16); o.writeByte(8); o.writeByte(0); o.write(ByteArray(3))
                // SetEncodings: Hextile(5), CopyRect(1), Raw(0),
                // DesktopSize(-223), Cursor(-239)
                o.writeByte(2); o.writeByte(0); o.writeShort(5)
                o.writeInt(5); o.writeInt(1); o.writeInt(0); o.writeInt(-223); o.writeInt(-239); o.flush()
                bitmap = Bitmap.createBitmap(fbW, fbH, Bitmap.Config.ARGB_8888)
                s.soTimeout = 0
                connectedAt = System.currentTimeMillis()
                setStatus("🟢 $serverName · ${fbW}×${fbH} — প্রথম ফ্রেমের অপেক্ষা…")
                startWatchdog(gen)
                requestUpdate(o, false)
                while (running && gen == generation) {
                    val msgType = inp.readUnsignedByte()
                    when (msgType) {
                        0 -> { // FramebufferUpdate
                            inp.readUnsignedByte()
                            val rects = inp.readUnsignedShort()
                            var resized = false
                            repeat(rects) {
                                val x = inp.readUnsignedShort(); val y = inp.readUnsignedShort()
                                val w = inp.readUnsignedShort(); val h = inp.readUnsignedShort()
                                val enc = inp.readInt()
                                when (enc) {
                                    0 -> { // Raw: BGRA little-endian bytes
                                        if (w > 8192 || h > 8192) throw IOException("খারাপ Raw rect ${w}×${h}")
                                        val buf = ByteArray(w * h * 4); inp.readFully(buf)
                                        val bmp = bitmap!!
                                        val px = IntArray(w * h)
                                        for (i in px.indices) {
                                            val j = i * 4
                                            px[i] = (0xFF shl 24) or ((buf[j + 2].toInt() and 0xFF) shl 16) or
                                                    ((buf[j + 1].toInt() and 0xFF) shl 8) or (buf[j].toInt() and 0xFF)
                                        }
                                        synchronized(bmp) {
                                            if (x + w <= bmp.width && y + h <= bmp.height)
                                                bmp.setPixels(px, 0, w, x, y, w, h)
                                            else { // clip rows
                                                val cw = minOf(w, bmp.width - x); val ch = minOf(h, bmp.height - y)
                                                if (cw > 0 && ch > 0) for (row in 0 until ch)
                                                    bmp.setPixels(px, row * w, w, x, y + row, cw, 1)
                                            }
                                        }
                                    }
                                    1 -> { // CopyRect
                                        val sx = inp.readUnsignedShort(); val sy = inp.readUnsignedShort()
                                        val bmp = bitmap!!
                                        synchronized(bmp) {
                                            val cw = minOf(w, bmp.width - x, bmp.width - sx)
                                            val ch = minOf(h, bmp.height - y, bmp.height - sy)
                                            if (cw > 0 && ch > 0 && sx >= 0 && sy >= 0) {
                                                val region = Bitmap.createBitmap(bmp, sx, sy, cw, ch)
                                                Canvas(bmp).drawBitmap(region, x.toFloat(), y.toFloat(), null); region.recycle()
                                            }
                                        }
                                    }
                                    5 -> decodeHextile(inp, x, y, w, h, bitmap!!)
                                    -223 -> { // DesktopSize: w,h are the new size
                                        if (w in 16..8192 && h in 16..8192) {
                                            fbW = w; fbH = h
                                            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                            resized = true
                                        }
                                    }
                                    -239 -> { // Cursor: x,y = hotspot, w,h = shape
                                        if (w in 1..256 && h in 1..256) {
                                            val buf = ByteArray(w * h * 4); inp.readFully(buf)
                                            val maskRow = (w + 7) / 8
                                            val mask = ByteArray(maskRow * h); inp.readFully(mask)
                                            val px = IntArray(w * h)
                                            for (i in px.indices) {
                                                val cx = i % w; val cy = i / w
                                                val bit = (mask[cy * maskRow + cx / 8].toInt() shr (7 - cx % 8)) and 1
                                                val j = i * 4
                                                px[i] = if (bit == 1)
                                                    (0xFF shl 24) or ((buf[j + 2].toInt() and 0xFF) shl 16) or
                                                    ((buf[j + 1].toInt() and 0xFF) shl 8) or (buf[j].toInt() and 0xFF)
                                                else 0
                                            }
                                            val cur = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                            cur.setPixels(px, 0, w, 0, 0, w, h)
                                            cursorBitmap = cur; cursorHotX = x; cursorHotY = y
                                        } else if (w == 0 || h == 0) cursorBitmap = null
                                    }
                                    else -> throw IOException("অজানা encoding $enc")
                                }
                            }
                            framesReceived++; lastFrameAt = System.currentTimeMillis()
                            runOnUiThread { canvas.invalidate() }
                            requestUpdate(o, !resized)
                        }
                        1 -> { inp.readUnsignedByte(); inp.readUnsignedShort(); val c = inp.readUnsignedShort(); discardFully(inp, c * 6) } // SetColourMapEntries
                        2 -> {} // Bell
                        3 -> { discardFully(inp, 3); val len = inp.readInt(); if (len < 0 || len > 1048576) throw IOException("খারাপ cut text $len"); discardFully(inp, len) } // ServerCutText
                        else -> throw IOException("অজানা server message $msgType")
                    }
                }
            } catch (e: Exception) {
                if (!running || gen != generation || repairing) return@thread
                when {
                    e is AuthException && localMode && authRepairAttempts < 2 ->
                        autoRepairAuthAndRetry()
                    e is AuthException && localMode -> {
                        setStatus("🔴 Kali36 অটো সিঙ্কের পরও code ${e.code} — Termux স্ক্রিনে [CTH] লাইনের স্ক্রিনশট দাও, অথবা Kali মেরামত চালাও")
                        runOnUiThread { askPassword() }
                    }
                    // v1.8.0: a dropped connection in local mode reconnects by
                    // itself — no password prompt, no typing. If KeX itself
                    // died (port closed), restart it through the repair path.
                    localMode && reconnectAttempts < 3 -> {
                        reconnectAttempts++
                        val attempt = reconnectAttempts
                        setStatus("🔄 ডেস্কটপ ডিসকানেক্ট হয়েছে (${e.message}) — নিজে আবার যুক্ত হচ্ছি ($attempt/3), পাসওয়ার্ড লাগবে না…")
                        thread {
                            Thread.sleep(2000L * attempt)
                            if (!running || gen != generation) return@thread
                            if (portOpen()) connectLocal()
                            else if (authRepairAttempts < 2) autoRepairAuthAndRetry("KeX বন্ধ হয়ে গেছে")
                            else { setStatus("🔴 KeX চালু হচ্ছে না — Termux [CTH] লাইনের স্ক্রিনশট দাও"); runOnUiThread { askPassword() } }
                        }
                    }
                    else -> {
                        setStatus("🔴 যুক্ত হয়নি: ${e.message} — পাসওয়ার্ড ভুল হলে আবার দাও, KeX বন্ধ থাকলে অ্যাপের অটো-কানেক্ট চালাও")
                        runOnUiThread { askPassword() }
                    }
                }
            }
        }
    }
    private fun requestUpdate(o: DataOutputStream, incremental: Boolean) {
        synchronized(o) {
            o.writeByte(3); o.writeByte(if (incremental) 1 else 0)
            o.writeShort(0); o.writeShort(0); o.writeShort(fbW); o.writeShort(fbH); o.flush()
        }
    }
    /** VNC auth: DES-ECB with bit-reversed password bytes as key. */
    private fun desResponse(password: String, challenge: ByteArray): ByteArray {
        val key = ByteArray(8)
        val pw = password.toByteArray(Charsets.ISO_8859_1)
        for (i in 0 until minOf(8, pw.size)) {
            var b = pw[i].toInt() and 0xFF; var r = 0
            for (bit in 0 until 8) { r = (r shl 1) or (b and 1); b = b ushr 1 }
            key[i] = r.toByte()
        }
        val cipher = Cipher.getInstance("DES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "DES"))
        return cipher.doFinal(challenge)
    }
}
