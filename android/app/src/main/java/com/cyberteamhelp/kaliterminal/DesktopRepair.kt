package com.cyberteamhelp.kaliterminal

/**
 * Desktop (XFCE/KeX) session repair, shared by MainActivity and VncActivity.
 *
 * v1.9.0 black-screen diagnosis (user screenshots 2026-12-26 23:04):
 * VNC frames WERE arriving (frame 1 -> 15) at 1920x1200, but the picture
 * stayed black with only a mouse cursor, then KeX restarted in a loop.
 * That means Xtigervnc was alive but the XFCE session never drew: the old
 * code only created xstartup when it was missing/empty, so a broken or
 * dbus-less existing xstartup was kept forever; when the session process
 * exited, the VNC server died, the app restarted KeX, and the first black
 * frame reset the repair counter -- an endless restart loop.
 *
 * Fix: force-rewrite a known-good xstartup (old one backed up once) with
 * dbus-launch/dbus-run-session fallbacks, session logging to
 * ~/.vnc/cth-session.log, a coloured root window so "X works but XFCE
 * died" is visible instead of pure black, an xterm log fallback, stale
 * X/ICE/session-cache cleanup, machine-id for dbus, and a phone-sized
 * 1280x720 geometry (1920x1200 was the TigerVNC default and is heavy).
 * Scripts use "§" for "$" so Kotlin templates do not eat shell variables.
 */
object DesktopRepair {
    private fun sh(script: String): String = script.replace("§", "$")

    /**
     * Defines cth_desktop_fix() for a script that already set $ROOTFS,
     * $HOME and $PREFIX (Termux side). Safe to call while KeX is stopped;
     * it only edits files inside the rootfs, it never starts anything.
     */
    fun sessionFixBlock(): String = sh("""
        cth_desktop_fix() {
          echo '[CTH] 🖥️ ডেস্কটপ সেশন মেরামত: xstartup + dbus + geometry 1280x720…'
          if [ ! -s "§ROOTFS/etc/machine-id" ]; then
            mkdir -p "§ROOTFS/etc" "§ROOTFS/var/lib/dbus"
            head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n' > "§ROOTFS/etc/machine-id"
            echo >> "§ROOTFS/etc/machine-id"
            cp -f "§ROOTFS/etc/machine-id" "§ROOTFS/var/lib/dbus/machine-id" 2>/dev/null || true
            echo '[CTH] machine-id তৈরি হলো (dbus সেশনের জন্য দরকার)'
          fi
          mkdir -p "§ROOTFS/tmp/.X11-unix" 2>/dev/null || true
          chmod 1777 "§ROOTFS/tmp" "§ROOTFS/tmp/.X11-unix" 2>/dev/null || true
          rm -f "§ROOTFS/tmp/.X1-lock" "§ROOTFS/tmp/.X11-unix/X1" \
                "§PREFIX/tmp/.X1-lock" "§PREFIX/tmp/.X11-unix/X1" 2>/dev/null || true
          for U in kali root; do
            if [ "§U" = root ]; then D="§ROOTFS/root"; else D="§ROOTFS/home/kali"; fi
            mkdir -p "§D/.vnc" "§D/.cache"
            if [ -s "§D/.vnc/xstartup" ] && ! grep -q CTH-XSTARTUP "§D/.vnc/xstartup" 2>/dev/null; then
              cp -n "§D/.vnc/xstartup" "§D/.vnc/xstartup.cth-bak" 2>/dev/null || true
              echo "[CTH] পুরনো xstartup ব্যাকআপ: §U/.vnc/xstartup.cth-bak"
            fi
            cat > "§D/.vnc/xstartup" <<'CTH_XEOF'
        #!/bin/sh
        # CTH-XSTARTUP v2.1.0 - XFCE session with dbus + visible failure log
        exec >>"§HOME/.vnc/cth-session.log" 2>&1
        echo "[CTH] xstartup শুরু §(date) user=§(id -un) HOME=§HOME DISPLAY=§DISPLAY"
        unset SESSION_MANAGER
        unset DBUS_SESSION_BUS_ADDRESS
        export XDG_SESSION_TYPE=x11
        export XDG_CURRENT_DESKTOP=XFCE
        export LIBGL_ALWAYS_SOFTWARE=1
        export XDG_RUNTIME_DIR="/tmp/runtime-§(id -u)"
        mkdir -p "§XDG_RUNTIME_DIR" && chmod 700 "§XDG_RUNTIME_DIR"
        xset s off -dpms 2>/dev/null || true
        xsetroot -solid "#123a52" 2>/dev/null || true
        if ! command -v startxfce4 >/dev/null 2>&1 && ! command -v xfce4-session >/dev/null 2>&1 && command -v xterm >/dev/null 2>&1; then
          echo "[CTH] XFCE নেই — xterm fallback ডেস্কটপ খুলছি (apt-এর জন্য অপেক্ষা নয়)"
          exec xterm -geometry 110x32+10+10 -title "CTH Kali Terminal (xterm fallback)" -e sh -c 'echo "XFCE নেই, xterm fallback চলছে। Kali shell ব্যবহার করা যাবে।"; exec bash'
        fi
        if command -v dbus-launch >/dev/null 2>&1 && command -v startxfce4 >/dev/null 2>&1; then
          dbus-launch --exit-with-session startxfce4
        elif command -v dbus-run-session >/dev/null 2>&1 && command -v startxfce4 >/dev/null 2>&1; then
          dbus-run-session startxfce4
        elif command -v startxfce4 >/dev/null 2>&1; then
          startxfce4
        elif command -v xfce4-session >/dev/null 2>&1; then
          xfce4-session
        else
          echo "[CTH] XFCE নেই: startxfce4/xfce4-session পাওয়া যায়নি"
        fi
        echo "[CTH] XFCE সেশন শেষ code=§? §(date) - উপরের লাইনে আসল কারণ"
        if command -v xterm >/dev/null 2>&1; then
          exec xterm -geometry 110x32+10+10 -title "CTH session log" -e sh -c 'tail -n 60 "§HOME/.vnc/cth-session.log"; echo; echo "XFCE চালু হয়নি - এই লগের স্ক্রিনশট পাঠাও"; sleep 3600'
        fi
        sleep 3600
        CTH_XEOF
            chmod +x "§D/.vnc/xstartup" 2>/dev/null || true
            printf '%s\n' 'geometry=1280x720' 'depth=24' 'localhost' > "§D/.vnc/config"
            rm -f "§D/.ICEauthority" "§D/.vnc/"*.pid 2>/dev/null || true
            if [ -d "§D/.cache/sessions" ]; then
              rm -rf "§D/.cache/sessions.cth-bak"
              mv "§D/.cache/sessions" "§D/.cache/sessions.cth-bak" 2>/dev/null || true
            fi
          done
          for B in startxfce4 xfce4-session dbus-launch dbus-run-session Xtigervnc Xvnc vncserver xterm xsetroot; do
            if [ -x "§ROOTFS/usr/bin/§B" ]; then echo "[CTH] ✅ §B আছে"; else echo "[CTH] ❌ §B নেই"; fi
          done
        }
        """.trimIndent()) + "\n"

    /**
     * Full visible repair: stop KeX, fix the session, install the desktop
     * packages only if they are actually missing, sync the Kali36 default,
     * restart KeX at 1280x720 and print the session/VNC log tails so the
     * real failure reason is on screen instead of a black desktop.
     */
    fun script(password: String, syncId: String, openDesktopAfter: Boolean): String {
        val pass = if (password.matches(Regex("[A-Za-z0-9]{6,8}"))) password else "Kali36"
        val sync = if (syncId.matches(Regex("[a-f0-9]{32}"))) syncId else ""
        val open = if (openDesktopAfter)
            "am start -n com.cyberteamhelp.kaliterminal/.VncActivity --ez localAuto true --ez auto true >/dev/null 2>&1"
        else ":"
        return sh("""
            export HOME=/data/data/com.termux/files/home
            export PREFIX=/data/data/com.termux/files/usr
            export PATH=§PREFIX/bin:/usr/bin:/bin:§{PATH:-}
            export TERM=xterm-256color
            cd §HOME || exit 0
            echo '=== CTH ডেস্কটপ মেরামত v2.1.0 — ধাপে ধাপে প্রগ্রেস ==='
            echo '[CTH] ধাপ 1/6 rootfs যাচাই…'
            rm -f "§HOME/.cth-kex-lock"
            ROOTFS=""
            for dir in "§HOME/kali-arm64" "§HOME/kali-armhf" "§HOME"/kali-*; do
              if [ -x "§dir/usr/bin/env" ] && [ -x "§dir/usr/bin/kex" ]; then ROOTFS="§dir"; break; fi
            done
            if [ -z "§ROOTFS" ]; then
              echo '[CTH] ❌ Kali rootfs অসম্পূর্ণ — আগে CTH অ্যাপে 🛠️ Kali মেরামত চাপো'
              exit 0
            fi
            echo "[CTH] rootfs: §ROOTFS"
            __SESSION_FIX__
            echo '[CTH] ধাপ 2/6 পুরনো KeX বন্ধ করছি (সর্বোচ্চ 12 সেকেন্ড)…'
            timeout 12 nethunter kex stop </dev/null >/dev/null 2>&1 || true
            echo '[CTH] ধাপ 3/6 xstartup/dbus/geometry ঠিক করছি…'
            cth_desktop_fix
            if [ ! -x "§ROOTFS/usr/bin/startxfce4" ] && [ -x "§ROOTFS/usr/bin/xterm" ]; then
              echo '[CTH] ধাপ 4/6 XFCE নেই কিন্তু xterm আছে — apt-এ আটকে না থেকে xterm fallback ডেস্কটপ খুলবো'
            elif [ ! -x "§ROOTFS/usr/bin/startxfce4" ] || [ ! -x "§ROOTFS/usr/bin/dbus-launch" ]; then
              echo '[CTH] ধাপ 4/6 XFCE/dbus/xterm নেই — ছোট প্যাকেজ ইনস্টল (সর্বোচ্চ 5+8 মিনিট, প্রগ্রেস এখানেই দেখা যাবে)…'
              timeout 300 nethunter sudo apt-get update || echo '[CTH] ⚠️ apt update timeout/ব্যর্থ — তবু install চেষ্টা করছি'
              timeout 480 nethunter sudo apt-get install -y dbus-x11 xterm tigervnc-standalone-server x11-xserver-utils || echo '[CTH] ⚠️ apt install timeout/ব্যর্থ — xterm থাকলে fallback-এ ঢুকবো'
              cth_desktop_fix
            else
              echo '[CTH] ধাপ 4/6 XFCE/dbus আছে — apt লাগবে না'
            fi
            echo '[CTH] ধাপ 5/6 Kali36 পাসওয়ার্ড সিঙ্ক (সর্বোচ্চ 30 সেকেন্ড)…'
            rm -f "§ROOTFS/home/kali/.vnc/passwd" "§ROOTFS/root/.vnc/passwd" "§ROOTFS/home/kali/.vnc/.cth-local-sync"
            printf '%s\n%s\nn\n' '__PASS__' '__PASS__' | timeout 30 nethunter kex passwd
            if [ ! -s "§ROOTFS/home/kali/.vnc/passwd" ] && [ ! -s "§ROOTFS/root/.vnc/passwd" ]; then
              echo '[CTH] ❌ Kali36 সিঙ্ক হয়নি — এই স্ক্রিনের স্ক্রিনশট পাঠাও'; exit 0
            fi
            __MARKER__
            : > "§HOME/kex.log"
            : > "§ROOTFS/home/kali/.vnc/cth-session.log" 2>/dev/null || true
            echo '[CTH] ধাপ 6/6 KeX চালু করছি 1280x720 (সর্বোচ্চ 60 সেকেন্ড অপেক্ষা)…'
            nohup nethunter kex > "§HOME/kex.log" 2>&1 </dev/null &
            READY=0
            for i in §(seq 1 60); do
              if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then READY=1; echo "[CTH] ✅ KeX পোর্ট খুলেছে §i সেকেন্ডে"; break; fi
              if [ §((i % 10)) -eq 0 ]; then echo "[CTH] ⏳ KeX অপেক্ষা §i/60 সেকেন্ড…"; fi
              sleep 1
            done
            sleep 3
            echo '[CTH] --- XFCE সেশন লগ (শেষ 25 লাইন) ---'
            tail -25 "§ROOTFS/home/kali/.vnc/cth-session.log" 2>/dev/null
            echo '[CTH] --- VNC লগ (শেষ 15 লাইন) ---'
            tail -15 "§ROOTFS/home/kali/.vnc/"*.log 2>/dev/null | tail -30
            tail -10 "§HOME/kex.log" 2>/dev/null
            if [ "§READY" = 1 ]; then
              echo '[CTH] 🟢 KEX_READY — ডেস্কটপ খুলবে। তবু কালো থাকলে উপরের সেশন লগের স্ক্রিনশট পাঠাও'
              __OPEN__
            else
              echo '[CTH] ❌ KeX চালু হয়নি — উপরের লগের স্ক্রিনশট পাঠাও'
            fi
            echo '=== CTH ডেস্কটপ মেরামত শেষ ==='
            """.trimIndent())
            .replace("__SESSION_FIX__", sessionFixBlock())
            .replace("__PASS__", pass)
            .replace("__MARKER__", if (sync.isNotEmpty()) sh("""
                mkdir -p "§ROOTFS/home/kali/.vnc"
                printf '%s' '__SYNC__' > "§ROOTFS/home/kali/.vnc/.cth-local-sync"
                chmod 600 "§ROOTFS/home/kali/.vnc/.cth-local-sync" 2>/dev/null || true
                """.trimIndent()).replace("__SYNC__", sync) else ":")
            .replace("__OPEN__", open) + "\n"
    }
}
