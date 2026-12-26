package com.cyberteamhelp.kaliterminal

/**
 * Desktop (XFCE/KeX) session repair, shared by MainActivity and VncActivity.
 *
 * v2.5.0 terminal-only diagnosis (user screenshot 2026-12-26 23:58):
 * VNC frames WERE arriving (1024x600, frame 21) and a terminal window was
 * open, but the desktop behind it stayed black -- no XFCE panel, no
 * wallpaper, no window decorations. Xtigervnc and the terminal were alive;
 * xfwm4 / xfce4-panel / xfdesktop never came up. The old xstartup relied
 * solely on `startxfce4`, so a broken session-manager state or XFCE config
 * silently produced a terminal-only black desktop.
 *
 * Fix: xstartup no longer trusts the session manager. It starts a dbus
 * session itself, then launches and supervises each desktop component
 * (xfsettingsd, xfwm4 with compositor off, xfdesktop for wallpaper,
 * xfce4-panel), restarting any that dies and logging every step with PIDs
 * to ~/.vnc/cth-session.log (CTH-XFCE-READY when panel+desktop+wm are all
 * alive). A one-time XFCE config reset (old config backed up, marker file
 * prevents repeats) lets panel/desktop rebuild from defaults. The repair
 * script verifies every component binary, apt-installs only what is
 * missing, and prints the live process list + session log tail so the real
 * failure is visible instead of a black screen.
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
          echo '[CTH] 🖥️ ডেস্কটপ সেশন মেরামত: XFCE panel+wallpaper+wm + dbus + geometry 1024x600…'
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
            mkdir -p "§D/.vnc" "§D/.cache" "§D/.config"
            # One-time XFCE config reset (v2.5.0): a broken ~/.config/xfce4
            # is exactly how panel/wallpaper silently never load while a
            # terminal still opens. Back it up once, let XFCE rebuild from
            # /etc/xdg defaults, marker stops repeat resets wiping settings.
            if [ ! -f "§D/.config/.cth-xfce-desktop-v250" ]; then
              if [ -d "§D/.config/xfce4" ]; then
                BAK="§D/.config/xfce4.cth-bak-v250"
                [ -e "§BAK" ] && BAK="§BAK.§(date +%s)"
                mv "§D/.config/xfce4" "§BAK" 2>/dev/null && \
                  echo "[CTH] ভাঙা XFCE config ব্যাকআপ: §U/.config/§(basename "§BAK") — panel/wallpaper default থেকে তৈরি হবে"
              fi
              rm -rf "§D/.cache/xfce4" "§D/.cache/sessions" 2>/dev/null || true
              date > "§D/.config/.cth-xfce-desktop-v250" 2>/dev/null || true
            fi
            if [ -s "§D/.vnc/xstartup" ] && ! grep -q CTH-XSTARTUP "§D/.vnc/xstartup" 2>/dev/null; then
              cp -n "§D/.vnc/xstartup" "§D/.vnc/xstartup.cth-bak" 2>/dev/null || true
              echo "[CTH] পুরনো xstartup ব্যাকআপ: §U/.vnc/xstartup.cth-bak"
            fi
            cat > "§D/.vnc/xstartup" <<'CTH_XEOF'
        #!/bin/sh
        # CTH-XSTARTUP v2.5.0 - XFCE components supervised, no session-manager trust
        case "§(id -un 2>/dev/null)" in
          kali) HOME=/home/kali ;;
          root) HOME=/root ;;
        esac
        export HOME
        mkdir -p "§HOME/.vnc" 2>/dev/null
        exec >>"§HOME/.vnc/cth-session.log" 2>&1
        echo "[CTH] xstartup শুরু §(date) user=§(id -un) HOME=§HOME DISPLAY=§DISPLAY"
        unset SESSION_MANAGER
        unset DBUS_SESSION_BUS_ADDRESS
        export DISPLAY="§{DISPLAY:-:1}"
        export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
        export XDG_SESSION_TYPE=x11
        export XDG_CURRENT_DESKTOP=XFCE
        export XDG_CONFIG_HOME="§HOME/.config"
        export XDG_CACHE_HOME="§HOME/.cache"
        export XDG_DATA_DIRS=/usr/share:/usr/local/share
        export XDG_CONFIG_DIRS=/etc/xdg
        export LIBGL_ALWAYS_SOFTWARE=1
        export XDG_RUNTIME_DIR="/tmp/runtime-§(id -u)"
        mkdir -p "§XDG_RUNTIME_DIR" "§XDG_CONFIG_HOME" "§XDG_CACHE_HOME" && chmod 700 "§XDG_RUNTIME_DIR"
        if [ -z "§DBUS_SESSION_BUS_ADDRESS" ] && command -v dbus-launch >/dev/null 2>&1; then
          eval "§(dbus-launch --sh-syntax 2>/dev/null)"
          if [ -n "§DBUS_SESSION_BUS_ADDRESS" ]; then echo "[CTH] dbus session চালু"; else echo "[CTH] dbus session ব্যর্থ"; fi
        fi
        timeout 3 xset s off -dpms 2>/dev/null || true
        timeout 3 xsetroot -solid "#123a52" 2>/dev/null || true
        cth_alive() { [ -n "§1" ] && kill -0 "§1" 2>/dev/null; }
        PID_SETTINGS=""; PID_WM=""; PID_DESKTOP=""; PID_PANEL=""
        cth_start_components() {
          if ! cth_alive "§PID_SETTINGS" && command -v xfsettingsd >/dev/null 2>&1; then
            xfsettingsd --sm-client-disable >/dev/null 2>&1 & PID_SETTINGS=§!
            echo "[CTH] xfsettingsd pid=§PID_SETTINGS"
          fi
          if ! cth_alive "§PID_WM" && command -v xfwm4 >/dev/null 2>&1; then
            xfwm4 --sm-client-disable --compositor=off >/dev/null 2>&1 & PID_WM=§!
            echo "[CTH] xfwm4 (window manager) pid=§PID_WM"
          fi
          if ! cth_alive "§PID_DESKTOP" && command -v xfdesktop >/dev/null 2>&1; then
            xfdesktop >/dev/null 2>&1 & PID_DESKTOP=§!
            echo "[CTH] xfdesktop (wallpaper) pid=§PID_DESKTOP"
          fi
          if ! cth_alive "§PID_PANEL" && command -v xfce4-panel >/dev/null 2>&1; then
            xfce4-panel >/dev/null 2>&1 & PID_PANEL=§!
            echo "[CTH] xfce4-panel pid=§PID_PANEL"
          fi
        }
        cth_set_wallpaper() {
          command -v xfconf-query >/dev/null 2>&1 || return 0
          IMG=""
          for C in /usr/share/backgrounds/kali/kali-16x9.png /usr/share/backgrounds/kali/kali-16x9.jpg \
                   /usr/share/backgrounds/xfce/xfce-blue.jpg /usr/share/backgrounds/xfce/xfce-teal.jpg; do
            [ -f "§C" ] && { IMG="§C"; break; }
          done
          [ -z "§IMG" ] && IMG=§(ls /usr/share/backgrounds/kali/*.png /usr/share/backgrounds/kali/*.jpg /usr/share/backgrounds/xfce/*.jpg 2>/dev/null | head -1)
          [ -z "§IMG" ] && { echo "[CTH] wallpaper ছবি পাওয়া যায়নি — xfdesktop default রঙ দেখাবে"; return 0; }
          for MON in monitorVirtual-1 monitor0 monitorVNC-0 monitorVirtual1; do
            timeout 5 xfconf-query -c xfce4-desktop -p "/backdrop/screen0/§MON/workspace0/last-image" -n -t string -s "§IMG" 2>/dev/null
            timeout 5 xfconf-query -c xfce4-desktop -p "/backdrop/screen0/§MON/workspace0/image-style" -n -t int -s 5 2>/dev/null
          done
          timeout 5 xfdesktop --reload >/dev/null 2>&1 || true
          echo "[CTH] wallpaper সেট: §IMG"
        }
        if ! command -v xfce4-panel >/dev/null 2>&1 && ! command -v xfdesktop >/dev/null 2>&1 && ! command -v xfwm4 >/dev/null 2>&1; then
          echo "[CTH] XFCE component নেই (panel/desktop/wm একটাও নয়) — মেরামত বাটনে apt ইনস্টল লাগবে"
          if command -v xfce4-terminal >/dev/null 2>&1; then
            exec xfce4-terminal --geometry=110x32+10+10 -T "CTH session log" -e sh -c 'tail -n 60 "§HOME/.vnc/cth-session.log"; echo; echo "XFCE component নেই - CTH অ্যাপে Fix চাপো"; sleep 3600'
          elif command -v xterm >/dev/null 2>&1; then
            exec xterm -geometry 110x32+10+10 -title "CTH session log" -e sh -c 'tail -n 60 "§HOME/.vnc/cth-session.log"; sleep 3600'
          fi
          sleep 3600; exit 0
        fi
        cth_start_components
        sleep 3
        cth_set_wallpaper
        READY_LOGGED=0; TICKS=0
        while :; do
          cth_start_components
          if [ "§READY_LOGGED" = 0 ] && cth_alive "§PID_WM" && cth_alive "§PID_DESKTOP" && cth_alive "§PID_PANEL"; then
            echo "[CTH] CTH-XFCE-READY panel+wallpaper+wm চলছে §(date)"
            READY_LOGGED=1
          fi
          TICKS=§((TICKS + 1))
          if [ §((TICKS % 6)) -eq 0 ]; then
            echo "[CTH] component অবস্থা wm=§{PID_WM:-নেই} desktop=§{PID_DESKTOP:-নেই} panel=§{PID_PANEL:-নেই} settings=§{PID_SETTINGS:-নেই}"
          fi
          sleep 5
        done
        CTH_XEOF
            chmod +x "§D/.vnc/xstartup" 2>/dev/null || true
            printf '%s\n' 'geometry=1024x600' 'depth=24' 'localhost' > "§D/.vnc/config"
            rm -f "§D/.ICEauthority" "§D/.vnc/"*.pid 2>/dev/null || true
          done
          for B in startxfce4 xfce4-session xfwm4 xfce4-panel xfdesktop xfsettingsd xfce4-terminal dbus-launch dbus-run-session Xtigervnc Xvnc vncserver xterm xsetroot; do
            if [ -x "§ROOTFS/usr/bin/§B" ]; then echo "[CTH] ✅ §B আছে"; else echo "[CTH] ❌ §B নেই"; fi
          done
        }
        """.trimIndent()) + "\n"

    /**
     * Full visible repair: stop KeX, fix the session, install the desktop
     * component packages only if some are actually missing, sync the
     * Kali36 default, restart KeX at 1024x600, then print the live XFCE
     * process list + session log tail so the real failure reason is on
     * screen instead of a terminal-only black desktop.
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
            echo '=== CTH ডেস্কটপ মেরামত v2.5.0 — XFCE panel+wallpaper ধাপে ধাপে ==='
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
            echo '[CTH] ধাপ 3/6 xstartup/XFCE config/dbus/geometry ঠিক করছি…'
            cth_desktop_fix
            MISSING=""
            for B in xfwm4 xfce4-panel xfdesktop xfsettingsd xfce4-terminal dbus-launch; do
              [ -x "§ROOTFS/usr/bin/§B" ] || MISSING="§MISSING §B"
            done
            if [ -n "§MISSING" ]; then
              echo "[CTH] ধাপ 4/6 XFCE component নেই:§MISSING — targeted apt ইনস্টল (প্রগ্রেস এখানেই, সর্বোচ্চ 5+10 মিনিট)…"
              timeout 300 nethunter sudo apt-get update || echo '[CTH] ⚠️ apt update timeout/ব্যর্থ — তবু install চেষ্টা করছি'
              timeout 600 nethunter sudo apt-get install -y xfce4-session xfwm4 xfdesktop4 xfce4-panel xfce4-settings xfce4-terminal dbus-x11 xterm tigervnc-standalone-server x11-xserver-utils || echo '[CTH] ⚠️ apt install timeout/ব্যর্থ — নিচের লগ দেখো'
              cth_desktop_fix
            else
              echo '[CTH] ধাপ 4/6 XFCE component সব আছে (panel/wallpaper/wm) — apt লাগবে না'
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
            echo '[CTH] ধাপ 6/6 KeX চালু করছি 1024x600 (সর্বোচ্চ 60 সেকেন্ড অপেক্ষা)…'
            nohup nethunter kex > "§HOME/kex.log" 2>&1 </dev/null &
            READY=0
            for i in §(seq 1 60); do
              if (echo > /dev/tcp/127.0.0.1/5901) 2>/dev/null; then READY=1; echo "[CTH] ✅ KeX পোর্ট খুলেছে §i সেকেন্ডে"; break; fi
              if [ §((i % 10)) -eq 0 ]; then echo "[CTH] ⏳ KeX অপেক্ষা §i/60 সেকেন্ড…"; fi
              sleep 1
            done
            sleep 8
            echo '[CTH] --- XFCE process তালিকা (panel/wallpaper/wm সত্যিই চলছে কিনা) ---'
            FOUND=0
            for p in /proc/[0-9]*/cmdline; do
              CMD=§(tr '\0' ' ' < "§p" 2>/dev/null)
              case "§CMD" in
                *xfwm4*|*xfce4-panel*|*xfdesktop*|*xfsettingsd*|*Xtigervnc*|*xfce4-session*)
                  echo "[CTH] চলছে: §CMD"; FOUND=1 ;;
              esac
            done
            [ "§FOUND" = 0 ] && echo '[CTH] ❌ কোনো XFCE process চলছে না — নিচের সেশন লগেই কারণ'
            grep -q CTH-XFCE-READY "§ROOTFS/home/kali/.vnc/cth-session.log" 2>/dev/null && \
              echo '[CTH] 🟢 CTH-XFCE-READY — panel+wallpaper+wm উঠেছে' || \
              echo '[CTH] ⚠️ XFCE-READY লগ আসেনি — নিচের সেশন লগের স্ক্রিনশট পাঠাও'
            echo '[CTH] --- XFCE সেশন লগ (শেষ 60 লাইন) ---'
            tail -60 "§ROOTFS/home/kali/.vnc/cth-session.log" 2>/dev/null
            echo '[CTH] --- VNC লগ (শেষ 15 লাইন) ---'
            tail -15 "§ROOTFS/home/kali/.vnc/"*.log 2>/dev/null | tail -30
            tail -10 "§HOME/kex.log" 2>/dev/null
            if [ "§READY" = 1 ]; then
              echo '[CTH] 🟢 KEX_READY — ডেস্কটপ খুলবে। panel/wallpaper না এলে উপরের process+সেশন লগের স্ক্রিনশট পাঠাও'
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
