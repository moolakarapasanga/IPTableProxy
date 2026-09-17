# IPTable Proxy

A tiny Android utility that redirects the device's outbound **HTTP (port 80)**
and **HTTPS (port 443)** traffic to a proxy of your choice, using root
`iptables` NAT rules. It automates the manual `su` + `iptables` commands you'd
otherwise type by hand when intercepting mobile app traffic (e.g. with Burp
Suite / mitmproxy) on a **rooted** test device.

- **Package:** `com.iptableproxy.app`
- **Min Android:** 7.0 (API 24) · **Target:** Android 14 (API 34)
- **Dependencies:** none (pure Android framework + raw `su`)

---

## What the screen does

```
 IPTable Proxy                              [ Check Root ]   <- top-right button

            Proxy IP address
            ┌───────────────────────────┐
            │ 192.168.1.3               │      <- accepts IPv4 only
            └───────────────────────────┘
            Proxy port
            ┌───────────────────────────┐
            │ 8080                      │      <- accepts 1–65535 only
            └───────────────────────────┘

            [   START (green)  ] [  STOP (red)  ]

            ● status line (green = active, red = stopped/error)
```

- **Check Root** (top-right): runs `id` through `su` and reports whether root
  (`uid=0`) was granted, plus whether an `iptables` binary is on `PATH`.
- **START**: validates the inputs, then runs (as root):
  ```
  iptables -t nat -A OUTPUT -p tcp --dport 80  -j DNAT --to-destination <IP>:<PORT>
  iptables -t nat -A OUTPUT -p tcp --dport 443 -j DNAT --to-destination <IP>:<PORT>
  ```
- **STOP**: flushes the rules (as root):
  ```
  iptables -t nat -F
  iptables -F
  ```

Input validation is enforced two ways: the fields only *accept* the right
characters as you type (digits + dots for IP, digits for port), and START
re-validates the full values (strict IPv4, each octet 0–255; port 1–65535)
before doing anything.

---

## Requirements to actually run it

- A **rooted** device/emulator with a superuser manager (Magisk, etc.) that can
  grant `su` to the app.
- An `iptables` binary present (most root ROMs / Magisk have it; the **Check
  Root** button tells you if it's missing).
- Your proxy (Burp/mitmproxy) reachable at the IP:port you enter, listening in
  **invisible / transparent** proxy mode (since traffic is DNAT-redirected, not
  sent with a normal proxy header).

---

## Build the APK

You need the Android SDK to compile. Pick whichever is easiest for you.

### Option A — GitHub Actions (no local setup) ✅ easiest
This repo ships a workflow at `.github/workflows/build.yml`.

1. Create a new GitHub repo and push this project to it.
2. Open the **Actions** tab → the **Build APK** run (it also triggers on push).
3. When it's green, download the **`iptable-proxy-debug-apk`** artifact — that's
   your installable `app-debug.apk`.

### Option B — Android Studio
1. **File → Open** this folder.
2. Let Gradle sync (it downloads the SDK bits it needs).
3. **Run ▶** on a connected device, or **Build → Build APK(s)**.

### Option C — Command line
Requires a local Android SDK and JDK 17.
```bash
export ANDROID_HOME=/path/to/Android/sdk      # or set sdk.dir in local.properties
./gradlew assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk
```

> The Gradle wrapper is pinned to Gradle 8.7 + Android Gradle Plugin 8.5.2,
> which build cleanly on JDK 17.

---

## Install it

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Or copy the APK to the device and tap it (enable "install unknown apps").

The debug APK is signed with the standard Android **debug** keystore, so it
installs on any device without extra signing setup.

---

## Typical workflow (Burp example)

1. Start Burp → **Proxy → Options** → add a listener on your machine's LAN IP
   (e.g. `192.168.1.3`), port `8080`, and enable **"Support invisible
   proxying"**.
2. Make sure the phone and your machine are on the same network.
3. In the app: tap **Check Root** (grant su), enter `192.168.1.3` and `8080`,
   tap **START**.
4. Install Burp's CA on the device to see HTTPS.
5. When done, tap **STOP** to flush the rules.

---

## Good to know

- **Repeated START appends rules.** Each START adds two more DNAT rules (matching
  your manual workflow exactly). If you change IP/port, tap **STOP** first, then
  **START**, to avoid stacking stale rules.
- **STOP also runs `iptables -F`**, which flushes the entire *filter* table — as
  in your original commands. If you rely on other custom firewall rules, be
  aware they'll be cleared too.
- Redirecting only affects traffic that actually goes out on TCP 80/443. Apps
  using other ports, QUIC/HTTP3 (UDP 443), or certificate pinning won't be
  captured by this alone.

---

## Legal / responsible use

This tool is intended for **authorized security testing and debugging on
devices you own or are permitted to test**. Redirecting traffic on devices or
networks without authorization may be illegal. You are responsible for how you
use it.

---

## Project layout

```
IPTableProxy/
├─ app/
│  ├─ build.gradle
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/iptableproxy/app/MainActivity.java
│     └─ res/  (layout, drawables, mipmap icons, strings, theme)
├─ .github/workflows/build.yml   # CI that outputs the APK
├─ build.gradle · settings.gradle · gradle.properties
└─ gradlew · gradle/wrapper/…     # Gradle wrapper (8.7)
```
