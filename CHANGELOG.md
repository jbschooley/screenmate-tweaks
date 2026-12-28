# Changelog

## 1.2.5 (2026-12-28)

- Fixed: when installed directly on the Screenmate (via Obtainium, browser, or Files — user 10 only, not
  user 0), `lockwatch.sh` couldn't find the APK and crashed in a loop, breaking both the Bluetooth watcher
  and call-screen blocking. It now checks user 10 first and falls back to user 0.
- Fixed: Bluetooth reconnect could be skipped when the driver door opened a moment before the car's power
  state woke from off (`1` → `2`).
- Call overlay now also suppresses the stock dialer's incoming-call heads-up notification banner via a
  notification listener (`phone_incoming_call` channel only; missed calls and voicemails are untouched).
- New "Default TTL / Hop Limit" setting: override IPv4 default TTL and IPv6 `hop_limit` (1–255, e.g. 65),
  re-applied at every boot.
- Diagnostics now also log the shell `id`, per-user APK paths, enabled notification listeners, and a clear
  error if the watcher isn't started as root.

## 1.2.4 (2026-12-27)

- Call overlay now also blocks `CallPendingActivity` (shown when starting an outgoing call) and matches
  `InCallActivity` across other dialer packages.
- Better logging in the watcher: logs dialer/call-screen activity launches (blocked vs. allowed), activity
  controller startup, and Bluetooth phone/profile/rule state transitions.
- New "Diagnostics & log" section in the app showing watcher status, app permissions, car/Bluetooth events,
  and recent logs, with Refresh, Copy, and Share / Save buttons (also saves a copy to
  `/sdcard/Download/screenmate-tweaks-log.txt`).

## 1.2.3 (2026-12-25)

- Pick when the Bluetooth watcher disconnects and reconnects your phone, with two new dropdowns. By default
  it now disconnects when the car powers off or is locked from outside, so remote climate no longer keeps
  your phone connected after you lock and walk away. It reconnects when the driver door opens, so remote
  climate no longer reconnects it while you're away. Other choices: when the car wakes, is
  unlocked, any door opens, the driver sits down, anyone sits down, or never; and disconnect when the car
  powers off, is locked from outside, or nobody is in it.
- Reconnecting is tried once each time you get in, so a phone you leave disconnected on purpose stays that
  way. A new "Keep trying to connect" switch (off by default) retries every 30 seconds instead.
- Fixed: if a reconnect failed because your phone was out of range (for example when remote climate woke
  the car), the watcher gave up and didn't reconnect when you actually got in.
- Updating the app now restarts the Bluetooth watcher and window keeper on the new version. Before, the
  old version kept running until a reboot or until a switch was changed.
- New Wi-Fi country setting: force the Wi-Fi country code (for example US) where Screenmate's hotspot gets
  no 5 GHz channels. It's set again at every boot.

## 1.2.2 (2026-12-25)

- The Bluetooth watcher now goes by the car's power state instead of the lock status: it disconnects
  your phone when the car powers off and reconnects it when the car wakes up. It works whether or not
  Walk-Away Door Lock is on. The lock-based trigger is gone.
- It remembers that it disconnected your phone, so it still reconnects after the watcher restarts.
- Fixed the phone being disconnected over and over, every 30 seconds, while it stayed near the car.
- The watcher picks the car's signals back up after car_service restarts.
- The app and README now call the device "Screenmate" instead of "screen".
- Release notes on GitHub now come from this changelog.

## 1.2.1 (2026-12-25)

- Your phone is disconnected on any lock from outside the car (key card, walk-away, phone key or the
  Tesla app), not only on a walk-away lock.
- Uses less CPU: the car pushes lock changes to the watcher instead of the watcher asking every 2 seconds.

## 1.2.0 (2026-12-25)

- New call overlay: a small pill you can drag anywhere, with answer, end, mute, keypad and a button to
  open the full call screen. It sticks to the nearest edge, the keypad opens away from that edge, and it
  follows Screenmate's dashboard transparency setting.

## 1.1.0 (2026-12-24)

- Renamed to Screenmate Tweaks, with a new package name and signing key. Uninstall the old app before
  installing this one.
- Your phone reconnects when you unlock the car.
- Much less Bluetooth log spam.
- New window keeper: apps you put in freeform windows reopen there, including the call screen.
- Settings are grouped, and the calibration file is picked from a dropdown.
- New app icon.
- A switch for the car state log.
- Releases are signed and built on GitHub.

## 1.0 (2026-12-24)

- First release: a switch for the Wi-Fi calibration file, applied again at every boot, and a watcher that
  disconnects your phone's Bluetooth when the car locks as you walk away.
