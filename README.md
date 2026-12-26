# CTH Kali Terminal

এক অ্যাপে সব: **Terminal + অটো Kali ডাউনলোড/ইনস্টল + Built-in VNC ডেস্কটপ** (আলাদা bVNC লাগবে না)। **v1.2.0**

Developer: **MEHEBUB HASAN SHIMUL · CYBER TEAM HELP**

## ফিচার
- 🛡️ **Keep-Alive Foreground Service** — দৃশ্যমান নোটিফিকেশন + Stop বাটনসহ; বারবার মারা যাওয়া কমায়। চালু থাকলে রিবুটের পরও ফিরে আসে (নোটিফিকেশন দেখা যাবে)। লুকানো কিছু নেই।
- 🚀 **এক ট্যাপে অটো সেটআপ (v1.2.0)** — অ্যাপ নিজে অফিসিয়াল Kali Full rootfs ডাউনলোড করে অ্যানিমেটেড রিং/বার, %, MB, স্পিড আর ETA সহ (resume + Cancel + নোটিফিকেশন প্রগ্রেস)। আসল সাইজ সার্ভার থেকে আসে — Full arm64 প্রায় ১.৬ GB+ (ঠিক ১ GB নয়)। SHA-256 যাচাই করে `Download/CTH-Kali/`-তে রাখে, তারপর Termux-এ অফিসিয়াল ইনস্টলার চালায় (আগে ডাউনলোড করা ফাইলই ব্যবহার হয়, আবার নামে না), KeX পাসওয়ার্ড সেট করে KeX চালু করে, পোর্ট 5901 খুললেই **নিজে landscape ডেস্কটপ উইন্ডো খোলে**।
- 🔔 **আপডেট পপআপ** — শুধু নতুন ভার্শন থাকলেই আসে (latest-এ কখনো নয়), ডাউনলোড প্রগ্রেস + ইনস্টলার, ‘পরে করবো’ দিলে ওই ভার্শন ২৪ ঘণ্টা চুপ।
- 🪟 ডেস্কটপে Windows-এর মতো টাস্কবার (⊞ Kali মেনু, Terminal, ঘড়ি, Close) — তবে এটা **Kali Linux (XFCE) ডেস্কটপ, Windows নয়**।
- 🖥️ **Built-in VNC client** — নিজস্ব original RFB client (RFB 3.8, VNC Authentication, Raw+CopyRect, টাচ মাউস, টাইপ পাঠানো)। KeX ডেস্কটপ `127.0.0.1:5901`-এ সরাসরি অ্যাপের ভিতরে।
- 🔋 Battery No-restrictions + HyperOS Autostart সেটিংসে এক ট্যাপে যাওয়া।
- bVNC অ্যাপ বিকল্প হিসেবে খোলার বাটনও আছে।

## ব্যবহার
1. Termux (F-Droid সংস্করণ) ইনস্টল করো।
2. অ্যাপে Keep-Alive ON + Battery/Autostart সেট করো (Termux-এর জন্যও)।
3. allow-external-apps কমান্ডটা Termux-এ একবার চালাও (কপি বাটন আছে)।
4. KeX পাসওয়ার্ড বানাও (৬–৮ অক্ষর) → **🚀 অটো ডাউনলোড + ইনস্টল + ডেস্কটপ** চাপো (Wi-Fi + চার্জার, অন্তত ১২ GB ফাঁকা)।
5. প্রথমবার Termux storage permission চাইলে Allow দাও। Extract-এ ৫–২০ মিনিট লাগতে পারে — Termux স্ক্রিনে অগ্রগতি দেখা যাবে।
6. KeX চালু হলে অ্যাপ নিজে ডেস্কটপ খুলবে। না খুললে **ডেস্কটপ এখনই খোলো** চাপো।

## সৎ সীমা
- Rootless Kali = proot পরিবেশ, আসল root/kernel নয়। Monitor mode / WiFi injection / BadUSB চলবে না।
- Keep-Alive Android-কে অনুরোধ করে, গ্যারান্টি নয় — Battery + Autostart + Recent-apps lock সবচেয়ে জরুরি।
- VNC client Raw/CopyRect ব্যবহার করে; লোকাল KeX-এর জন্য যথেষ্ট, দূরের সার্ভারে ধীর হতে পারে।
- অটো ইনস্টল অফিসিয়াল ইনস্টলারের প্রম্পটে নিজে উত্তর দেয় (Full + ফাইল রাখো); ইনস্টলার বদলে গেলে Termux স্ক্রিনে নিজে উত্তর দিতে হতে পারে। KeX পাসওয়ার্ড অ্যাপে সেভ হয় না।
- **Real phone-এ v1.2.0 এখনো NOT TESTED** — ডাউনলোড/extract/KeX অটো-কানেক্ট ফোনেই শেষ যাচাই হবে।
- টুলস শুধু নিজের/অনুমোদিত সিস্টেমে পরীক্ষার জন্য।

## Build
GitHub Actions: `.github/workflows/build-apk.yml` (রিপোতে পেস্ট করতে হয় — workflow permission নেই)।
আগে খালি public repo `cth-kali-terminal` তৈরি করো, তারপর সোর্স পুশ + workflow পেস্ট → APK release `v1.2.0`।

## v1.3.0 — অটো-কানেক্ট + ডেস্কটপ লগইন
- অ্যাপ খুললেই: Keep-Alive ON → Termux/পারমিশন/KeX (5901) চেক → KeX বন্ধ থাকলে Termux-কে ব্যাকগ্রাউন্ডে চালু করার কমান্ড → ২৮ সেকেন্ডে না হলে Termux সামনে খুলে চালু করে নিজে অ্যাপে ফেরে।
- লগইন উইন্ডোতে KeX পাসওয়ার্ড দিলেই ডেস্কটপ; KeX তৈরি না হলে পাসওয়ার্ড ধরে রেখে তৈরি হলেই নিজে ঢোকে। পাসওয়ার্ড সেভ হয় না।
- ফিক্স: `com.termux.permission.RUN_COMMAND` dangerous পারমিশন runtime-এ চাওয়া হয়নি বলে v1.2.0-তে Termux কমান্ড নীরবে ব্যর্থ হতো — এখন অ্যাপ খুললেই Allow চাইবে।
- Kali ইনস্টল না থাকলে অটো সেটআপ একবার চালাতে হবে; KeX পাসওয়ার্ড সেট না থাকলে `nethunter kex passwd` লাগবে।

## v1.4.0 — KeX আটকে থাকা ফিক্স (step 3 blank)
কারণ: KeX/VNC পাসওয়ার্ড সেট না থাকলে `nethunter kex` ব্যাকগ্রাউন্ডে পাসওয়ার্ড চেয়ে অনন্ত অপেক্ষা করত — Termux-এ শুধু হেডার, অ্যাপ step 3-তে আটকে থাকত।
ফিক্স: launcher + rootfs (`~/kali-*`) আলাদা করে যাচাই, `.vnc/passwd` না থাকলে অ্যাপে লেখা পাসওয়ার্ড দিয়ে নিজে সেট, stdin `/dev/null` (prompt-hang অসম্ভব), `kex stop`-এ timeout, single-flight lock (দুইবার চালু নয়), ব্যর্থ হলে `kex.log`-এর শেষ লাইন + পরের ধাপ Termux স্ক্রিনেই, পুরনো Play Store Termux (<0.118) হলে সতর্কবার্তা।
