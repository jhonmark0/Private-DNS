# Private DNS

**Blocks ads and trackers — including YouTube ads — on Windows, Android and iPhone.**

![Private DNS on Windows: Protection is on, Wi-Fi 8, encrypted](assets/screenshot-windows.png)

Private DNS blocks ads and trackers before they load using the NextDNS profile `df7239`. It runs as a system-wide DNS over HTTPS filter, so it works in every app and browser, on Wi-Fi and mobile data — not just inside one browser.

## What it does

- ✅ Blocks ads and trackers system-wide — not just inside one browser
- ✅ 🎬 Removes YouTube ads (pre-roll, mid-roll, banners) on PC, Android and iPhone
- ✅ Encrypts every DNS lookup with DNS over HTTPS, so your ISP or public Wi-Fi can't see the sites you open
- ✅ One on/off switch, no account and no subscription
- ✅ Works everywhere: Wi-Fi and mobile data, in every app and browser

## Supported devices

- 💻 Windows 10 / 11 — installer (~97 MB)
- 📱 Android 7.0+ — APK
- 🍏 iPhone iOS 14+ — configuration profile

## Download

All three files are on the [Private DNS download page](https://private-dns-amber.vercel.app/).

Open the link, pick your device, and install. Windows SmartScreen may warn because the installer is not code-signed, and the app requests administrator approval when it opens so it can change system DNS. Android may ask permission to install from your browser. Turning the switch off, or removing the profile in Settings, restores your previous DNS settings.


## Source and builds

The Windows application source is in PC/. Build it with Node.js 20 or newer:

    cd PC
    npm ci
    npm run dist

The Android source is in Android/app/. It requires JDK 17, Android platform 34,
and Android build tools 34.0.0. Run bash Android/build.sh from Git Bash, or set
ANDROID_SDK_ROOT and JAVA_HOME to your local installations.

The signed iPhone configuration profile is in iPhone/Private-DNS-iPhone.mobileconfig
and uses the same NextDNS profile. Keep this signed file unchanged; regenerating a
modified profile requires its original signing key, which is not stored in this repository.

Signing keys and generated build directories are local-only and excluded from Git.
Android release APKs must use the existing release signing key to install as updates.
Release installers and update metadata are attached to GitHub releases.

Windows and Android check for updates at launch and ask before downloading a newer version.
Both show download progress; Windows installs and restarts when the download finishes, while
Android requires confirmation in its system installer.
