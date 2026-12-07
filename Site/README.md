# Private DNS

**Blocks ads and trackers — including YouTube ads — on Windows, Android and iPhone.**

![Private DNS on Windows: Protection is on, Wi-Fi 8, encrypted](../assets/screenshot-windows.png)

Private DNS blocks ads and trackers before they load. It runs as a system-wide DNS over HTTPS filter, so it works in every app and browser, on Wi-Fi and mobile data — not just inside one browser.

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

All three files are on one page: **https://private-dns-amber.vercel.app/**

Open the link, pick your device, and install. Windows SmartScreen may warn because the installer is not code-signed, and the app requests administrator approval when it opens so it can change system DNS. Android may ask permission to install from your browser, and iPhone requires confirmation in Settings. Turning the switch off, or removing the profile in Settings, restores your previous DNS settings.

Windows and Android check for updates at launch, ask before downloading, and show download progress. Windows installs and restarts after the download; Android asks for confirmation in the system installer.

The primary site is deployed on Vercel: https://private-dns-amber.vercel.app/

The same static site is mirrored on GitHub Pages: https://jhonmark0.github.io/Private-DNS/

The download buttons load their current GitHub Release URLs from `downloads/manifest.json`. Installers remain release assets rather than being duplicated in the repository.
