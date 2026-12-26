package com.cyberteamhelp.kaliterminal

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.widget.*
import java.io.*
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Original minimal RFB (VNC) client written for CTH Kali Terminal.
 * Supports: RFB 3.8, security None + VNC Authentication (DES),
 * Raw + CopyRect encodings, 32bpp true-colour, pointer + key events.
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

    inner class VncView(c: android.content.Context) : View(c) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        override fun onDraw(cv: Canvas) {
            cv.drawColor(Color.BLACK)
            val bmp = bitmap ?: return
            val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val left = (width - dw) / 2; val top = (height - dh) / 2
            synchronized(bmp) { cv.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint) }
        }
        private fun mapX(x: Float): Int { val s = minOf(width.toFloat() / fbW, height.toFloat() / fbH); return ((x - (width - fbW * s) / 2) / s).toInt().coerceIn(0, fbW - 1) }
        private fun mapY(y: Float): Int { val s = minOf(width.toFloat() / fbW, height.toFloat() / fbH); return ((y - (height - fbH * s) / 2) / s).toInt().coerceIn(0, fbH - 1) }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (fbW == 0) return true
            val mask = when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> 1
                else -> 0
            }
            sendPointer(mask, mapX(e.x), mapY(e.y))
            return true
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(2, 11, 24)) }
        status = TextView(this).apply { text = "🖥️ CTH VNC — Kali KeX ডেস্কটপ"; setTextColor(Color.rgb(61, 255, 122)); textSize = 15f; setPadding(24, 18, 24, 6) }
        // Windows-style taskbar (this is the Kali XFCE desktop, not Windows):
        // Start-like button, Terminal shortcut, Type, Enter, live clock, Close.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(10, 6, 10, 6)
            setBackgroundColor(Color.rgb(8, 24, 40))
        }
        fun btn(label: String, fn: () -> Unit) = Button(this).apply {
            text = label; textSize = 13f; setOnClickListener { fn() }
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
            connect(autoPass)
        } else askPassword()
    }

    private fun setStatus(t: String) = runOnUiThread { status.text = t }
    /** Passwordless local connect: credential is read only in native code. */
    private fun connectLocal() {
        val credential = LocalKexCredential.getOrCreate(this)
        setStatus("⚡ পাসওয়ার্ড ছাড়া লোকাল অটো কানেক্ট হচ্ছে…")
        connect(credential.password)
    }

    /** Full desktop login window: password -> desktop. No small dialog. */
    private fun askPassword() {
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
                setOnClickListener { connectLocal() }
            })
            addView(Button(this@VncActivity).apply {
                text = "🖥️ পাসওয়ার্ড দিয়ে ঢোকো"; textSize = 17f
                setOnClickListener {
                    val pw = input.text.toString().trim()
                    if (pw.length in 6..8) connect(pw)
                    else setStatus("⚠️ KeX পাসওয়ার্ড ৬–৮ অক্ষর দাও")
                }
            })
            addView(Button(this@VncActivity).apply {
                text = "■ বন্ধ করো"; setOnClickListener { disconnect(); finish() }
            })
        }
        AlertDialog.Builder(this).setView(card).setCancelable(false).show()
    }
    private fun askType() {
        val input = EditText(this).apply { hint = "যা টাইপ করতে চাও লেখো" }
        AlertDialog.Builder(this).setTitle("⌨️ Kali-তে টাইপ পাঠাও").setView(input)
            .setPositiveButton("পাঠাও") { _, _ -> for (ch in input.text.toString()) sendKey(ch.code) }
            .setNegativeButton("বাতিল", null).show()
    }
    private fun sendPointer(mask: Int, x: Int, y: Int) {
        val o = out ?: return
        thread { try { synchronized(o) { o.writeByte(5); o.writeByte(mask); o.writeShort(x); o.writeShort(y); o.flush() } } catch (_: Exception) {} }
    }
    private fun sendKey(keysym: Int) {
        val o = out ?: return
        thread { try { synchronized(o) {
            o.writeByte(4); o.writeByte(1); o.writeShort(0); o.writeInt(keysym)
            o.writeByte(4); o.writeByte(0); o.writeShort(0); o.writeInt(keysym); o.flush()
        } } catch (_: Exception) {} }
    }
    /** Press modifier(s)+key together, e.g. Ctrl+Alt+T for a terminal. */
    private fun sendCombo(vararg keysyms: Int) {
        val o = out ?: return
        thread { try { synchronized(o) {
            for (k in keysyms) { o.writeByte(4); o.writeByte(1); o.writeShort(0); o.writeInt(k) }
            for (k in keysyms.reversed()) { o.writeByte(4); o.writeByte(0); o.writeShort(0); o.writeInt(k) }
            o.flush()
        } } catch (_: Exception) {} }
    }
    private fun disconnect() { running = false; try { socket?.close() } catch (_: Exception) {} }
    override fun onDestroy() { disconnect(); super.onDestroy() }

    private fun connect(password: String) {
        disconnect(); running = true; setStatus("⏳ 127.0.0.1:5901-এ যুক্ত হচ্ছে…")
        thread {
            try {
                val s = Socket("127.0.0.1", 5901); socket = s
                s.tcpNoDelay = true
                val inp = DataInputStream(BufferedInputStream(s.getInputStream()))
                val o = DataOutputStream(BufferedOutputStream(s.getOutputStream())); out = o
                // ProtocolVersion
                val ver = ByteArray(12); inp.readFully(ver)
                o.write("RFB 003.008\n".toByteArray()); o.flush()
                // Security types
                val n = inp.readUnsignedByte()
                if (n == 0) { val len = inp.readInt(); val msg = ByteArray(len); inp.readFully(msg); throw IOException(String(msg)) }
                val types = ByteArray(n); inp.readFully(types)
                val chosen = when { types.contains(2) -> 2; types.contains(1) -> 1; else -> throw IOException("সমর্থিত security নেই: ${types.toList()}") }
                o.writeByte(chosen); o.flush()
                if (chosen == 2) {
                    val challenge = ByteArray(16); inp.readFully(challenge)
                    o.write(desResponse(password, challenge)); o.flush()
                }
                val secResult = inp.readInt()
                if (secResult != 0) throw IOException("পাসওয়ার্ড ভুল বা KeX বন্ধ (code $secResult)")
                // ClientInit shared=1, ServerInit
                o.writeByte(1); o.flush()
                fbW = inp.readUnsignedShort(); fbH = inp.readUnsignedShort()
                inp.skipBytes(16) // server pixel format
                val nameLen = inp.readInt(); val name = ByteArray(nameLen); inp.readFully(name)
                // SetPixelFormat: 32bpp, depth 24, little-endian, true-colour, shifts R16 G8 B0
                o.writeByte(0); o.write(ByteArray(3))
                o.writeByte(32); o.writeByte(24); o.writeByte(0); o.writeByte(1)
                o.writeShort(255); o.writeShort(255); o.writeShort(255)
                o.writeByte(16); o.writeByte(8); o.writeByte(0); o.write(ByteArray(3))
                // SetEncodings: Raw(0), CopyRect(1)
                o.writeByte(2); o.writeByte(0); o.writeShort(2); o.writeInt(1); o.writeInt(0); o.flush()
                bitmap = Bitmap.createBitmap(fbW, fbH, Bitmap.Config.ARGB_8888)
                setStatus("🟢 ${String(name)} · ${fbW}×${fbH} — টাচে মাউস চলবে")
                requestUpdate(o, false)
                val pixels = IntArray(0)
                while (running) {
                    val msgType = inp.readUnsignedByte()
                    when (msgType) {
                        0 -> { // FramebufferUpdate
                            inp.readUnsignedByte()
                            val rects = inp.readUnsignedShort()
                            repeat(rects) {
                                val x = inp.readUnsignedShort(); val y = inp.readUnsignedShort()
                                val w = inp.readUnsignedShort(); val h = inp.readUnsignedShort()
                                val enc = inp.readInt()
                                val bmp = bitmap!!
                                when (enc) {
                                    0 -> { // Raw: BGRA little-endian bytes
                                        val buf = ByteArray(w * h * 4); inp.readFully(buf)
                                        val px = IntArray(w * h)
                                        for (i in px.indices) {
                                            val j = i * 4
                                            px[i] = (0xFF shl 24) or ((buf[j + 2].toInt() and 0xFF) shl 16) or
                                                    ((buf[j + 1].toInt() and 0xFF) shl 8) or (buf[j].toInt() and 0xFF)
                                        }
                                        synchronized(bmp) { bmp.setPixels(px, 0, w, x, y, w, h) }
                                    }
                                    1 -> { // CopyRect
                                        val sx = inp.readUnsignedShort(); val sy = inp.readUnsignedShort()
                                        synchronized(bmp) {
                                            val region = Bitmap.createBitmap(bmp, sx, sy, w, h)
                                            Canvas(bmp).drawBitmap(region, x.toFloat(), y.toFloat(), null); region.recycle()
                                        }
                                    }
                                    else -> throw IOException("অজানা encoding $enc")
                                }
                            }
                            runOnUiThread { canvas.invalidate() }
                            requestUpdate(o, true)
                        }
                        1 -> { inp.readUnsignedByte(); inp.readUnsignedShort(); val c = inp.readUnsignedShort(); inp.skipBytes(c * 6) } // SetColourMapEntries
                        2 -> {} // Bell
                        3 -> { inp.skipBytes(3); val len = inp.readInt(); inp.skipBytes(len) } // ServerCutText
                        else -> throw IOException("অজানা server message $msgType")
                    }
                }
            } catch (e: Exception) {
                if (running) { setStatus("🔴 যুক্ত হয়নি: ${e.message} — পাসওয়ার্ড ভুল হলে আবার দাও, KeX বন্ধ থাকলে অ্যাপের অটো-কানেক্ট চালাও"); runOnUiThread { askPassword() } }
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
