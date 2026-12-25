# Screenmate Tweaks

Screenmate Tweaks is an Android app for the Screenmate One (Teslogic) car screen. It does five things:

1. **Wi-Fi calibration switch.** Swaps the WLAN board data file (BDF) the Wi-Fi firmware loads, without
   flashing anything. In testing, the stock file gave weak, unstable Wi-Fi; another board's file made
   5 GHz usable. The chosen file is re-applied after every boot.
2. **Phone Bluetooth watcher (optional, off by default).** Screenmate connects your phone's Bluetooth
   at boot but never disconnects it, so the phone stays connected until the car sleeps, which can take
   hours. The watcher disconnects the phone when you leave the car, and reconnects it when you get back in,
   by rules you pick.
3. **Freeform window keeper (optional, off by default).** Android on Screenmate saves each app's
   freeform window position but never applies it. The keeper reopens apps you left in freeform in
   freeform, where they were. Apps you left fullscreen open fullscreen.
4. **Call overlay (optional, off by default).** Calls show in a small draggable pill (caller, answer,
   end, mute, keypad) instead of the dialer's call screen, which stays one tap away.
5. **Wi-Fi country (optional, off by default).** Forces the Wi-Fi country code, for countries where
   Screenmate's hotspot gets no 5 GHz channels. Re-applied after every boot.

Tested on one Screenmate One in a Model Y, firmware 1.1.1 (Android 14 Automotive, build
`AP2A.240805.005.S4`, `eng.tdrk.20261222.122853`). Nothing here comes from Screenmate or Teslogic.

> **Caution:** the non-stock calibration files belong to other boards. Their transmit power limits may
> exceed what Screenmate was certified for. Use them at your own risk. Stock is always one tap away,
> and a reboot without the app also returns to stock.

## How it works

The Screenmate's adb shell runs as root by vendor design (a patched adbd in the `u:r:sosp:s0` SELinux
domain). The app contains a minimal adb client (`Adb.java`) that connects to Screenmate's own adbd at
`127.0.0.1:5555` with its own RSA key, and runs its root work there as detached scripts in
`/data/local/tmp`.

### Calibration switch

- The firmware loads `/vendor/firmware_mnt/image/bdwlan.bin`, because this chip reports board id 0.
  The partition also holds 33 other `bdwlan.*` files for other boards (30 distinct by hash).
- To switch, the app bind-mounts a copy of the chosen file (labelled `firmware_file`) over
  `bdwlan.bin`, then restarts the modem (`/sys/class/remoteproc/remoteproc2`, which hosts the WLAN
  firmware) so it reloads the file. Wi-Fi and LTE drop for about 10 s.
- Afterwards it checks that the firmware reports the expected Board version: the dmesg
  `wma_rx_service_ready_event: Board version` line is byte 0x0C of the loaded file. It skips the
  restart when the wanted file is already loaded.
- Nothing is written to flash. The overlay disappears on reboot, which is why the app re-applies it at
  boot. Choices are limited to `stock`, `111`, `10e` and `203`. Log: `/data/local/tmp/bdfswitch.log`.

### Phone Bluetooth watcher

- Screenmate reads the car's CAN bus itself. Teslogic's Vehicle HAL decodes Tesla signals, and any
  one of them can be read from a root shell with
  `dumpsys android.hardware.automotive.vehicle.IVehicle/default get_signal <NAME>`.
- The watcher (`LockWatch.java`) is a small daemon started with `app_process` from the app's own APK.
  It gets the power state, lock status, driver door, any door, driver present and occupant count pushed
  from `car_service` (see [Bluetooth rules](#bluetooth-rules) for the property IDs). While that fails it
  polls the signals the chosen rules need every 2 s with `get_signal`, retrying the subscription every 30 s
  (car_service restarts when the Vehicle HAL crashes). Gear (`DI_gear`) is polled every 2 s, and only
  while the car state log is on. Idle, the daemon used 0.09 s of CPU per 30 s, against 1.18 s when it
  started three `dumpsys` processes every 2 s. It asks Bluetooth for the phone's state only when one of
  those signals changes, and every 30 s while a disconnect or reconnect is pending, because the framework
  logs every such query.
- Disconnecting a single Bluetooth device needs the system uid: Android's Bluetooth service rejects
  root (user 0) in its user check. The daemon therefore drops from root to uid 1000, sets up the
  Bluetooth framework by hand, and calls `BluetoothDevice.disconnect()` on Screenmate's preferred audio
  source, which is the phone. When someone gets in it calls `connect()`. The Tesla's Bluetooth link is left alone.
- `/data/local/tmp/lockwatch.sh` keeps a single instance (`flock`) and restarts the daemon if it exits.
  The same daemon runs the window keeper; its arguments (`bt`, `windows`) say which features are on.

### Freeform window keeper

- On this build, Android's `LaunchParamsPersister` saves per-app window bounds, but the desktop-mode
  launch params modifier runs first and, with desktop mode off, discards them. The flag that would
  change this is read-only, and so is the system partition.
- Launch options are not affected. So the keeper (`WindowKeeper.java`) registers as the system's
  activity controller (`IActivityTaskManager.setActivityController`; the slot was unused on the tested
  Screenmate) and does two things:
  - Every 2 s it lists the user's tasks. A freeform task's bounds are remembered per component; a
    fullscreen task forgets them. They're kept in `/data/local/tmp/windows.txt`.
  - When a launcher-style start (`MAIN` + `LAUNCHER`, no data) begins for a remembered component, it
    aborts that start and relaunches the app itself with freeform mode and the saved bounds.
- The call screen (`com.android.dialer/com.android.incallui.InCallActivity`) is redirected too. The
  dialer starts it itself, not through a launcher. The controller never sees a start's extras, so the
  relaunch drops them: the keypad request when returning to a call, the new-outgoing-call flag (it
  dismisses the keyguard and drops a call that has no valid account), and the full-screen-notification
  flag (a no-op in this build).
- No other start is redirected. An app started by component name from another app opens the way
  Android would open it.
- If the daemon dies, Android drops the controller and launches behave as normal again.

### Call overlay

- `CallOverlay.java` is a non-UI `InCallService`. Telecom binds one for any app holding the
  `MANAGE_ONGOING_CALLS` app-op (`signature|appop`), so the switch grants it, and
  `SYSTEM_ALERT_WINDOW` for the window, with `appops set` through the root shell. Turning the switch
  off sets both back to default. Calls from the phone over Bluetooth come through Telecom like any
  other (`HfpClientConnectionService`).
- The pill is a `TYPE_APPLICATION_OVERLAY` window, bottom centre by default. Dragging it by its text
  moves it, and the position is kept. It shows the contact name Telecom matched, else the network's
  caller name, else the number; and the state or call time.
- The pill and keypad use the Screenmate dashboard's transparency (`screenmate_dashboard_transparency_dark`
  or `_light` in global settings, picked by night mode), turned into an alpha the way the dashboard does it.
- With the switch on, the window keeper cancels every start of the dialer's call screen. The pill's
  expand button launches the app's own `ShowCallScreen`; the keeper intercepts that and opens the
  call screen itself (as uid 1000 it may start the dialer's non-exported activity), in freeform if
  it was left in freeform.
- If the daemon isn't running, the stock call screen isn't cancelled and shows as before.

## Switches and Bluetooth watcher modes

The app has these switches, all off by default:

| Switch | Off | On |
|---|---|---|
| Phone Bluetooth ("Disconnect my phone's Bluetooth when I leave the car, and reconnect it when I get back in") | No Bluetooth watching. | Watches the car by the two rules below, now and at every boot. |
| Keep retrying ("Keep trying to connect"; greyed out while Phone Bluetooth is off) | One connect try each time the reconnect rule starts to hold. | Another try every 30 s while it holds, until the phone connects. |
| Car state log ("Log car states"; greyed out while Phone Bluetooth is off) | Only disconnects, reconnects and errors are logged. | Also logs every change in lock status, gear, power state and phone connection. |
| Freeform windows ("Reopen apps I left in freeform in freeform, where they were") | No window keeper. | Remembers freeform windows, now and at every boot. |
| Call overlay ("Show calls in a small overlay instead of the full call screen") | Stock call screen. | Calls show in the pill; the stock call screen opens only from its expand button. |

Under Phone Bluetooth, two dropdowns pick the rules: **Disconnect my phone when** and **Reconnect it when**
(see [Bluetooth rules](#bluetooth-rules)). Changing a switch or a rule restarts the daemon with the features
that are on, or stops it when all are off.

Below the switches, the Wi-Fi calibration file is picked from a dropdown and applied with **Apply**. The
log under it shows the last switch and the Board version the firmware reports.

Under that, **Wi-Fi country** takes a two-letter code (or `00` for world mode) and **Set** runs
`cmd wifi force-country-code enabled <code>`, then turns Wi-Fi off and on so the hotspot's channels follow
(scanning-always-on is switched off for that and restored after). An empty field and **Set** stops forcing
it. Android keeps the forced code in memory only, so the app sets it again at boot. Using another
country's code may not follow your local radio rules.

### Bluetooth rules

Disconnect my phone when:

| Rule | Signals | Notes |
|---|---|---|
| **The car powers off or is locked from outside** (default) | power state, lock status | Covers remote climate when you lock as you leave. |
| The car powers off | power state | The 1.2.2 rule. Climate keeps the car at power 2, so it waits until climate stops. |
| The car is locked from outside | lock status (2, 5, 8, 12) | The 1.2.1 rule. Never fires for a car that stays unlocked. |
| Nobody is in the car | occupant count 0, all doors shut | Covers climate with the car unlocked. Not yet tested leaving the car. |

Reconnect it when (only a phone the watcher disconnected):

| Rule | Signals | Notes |
|---|---|---|
| **The driver door opens** (default) | driver door | Not fired by remote climate, Sentry Mode, or loading through other doors. |
| The car wakes | power state 2 or 3 | The 1.2.2 rule. Also fires on remote climate and app wake-ups. |
| The car is unlocked | lock status | Also fires on an unlock from the app. |
| Any door opens | any door | Also fires when loading the trunk or back seat. |
| The driver sits down | driver present | The car's own "driver present", true once seated with the door shut: about 6 s after the door opens. |
| Anyone sits down | occupant count ≥ 1 | The passenger and rear seats are untested. |
| Never | | The watcher only disconnects. |

- Reconnecting is tried once each time the rule starts to hold (the door opens, say), not over and over, so
  a phone you leave disconnected on purpose stays that way. If the try fails (the phone was out of range),
  the next time the rule starts to hold tries again. **Keep retrying** tries every 30 s while it holds.
- The watcher remembers its own disconnect in `/data/local/tmp/btstate.txt` until the phone is connected
  again, by the watcher or anything else, so a restarted daemon still reconnects it.
- If the phone reconnects while the disconnect rule still holds, the watcher disconnects it again, at most
  every 30 s. Only audio (A2DP sink) or calls (HFP client) count as connected: while still in range the
  phone kept bringing back the bare Bluetooth link with no profiles on it, and the watcher used to drop
  that every 30 s.
- Recorded in the car on 2026-12-25 (power, lock, driver door, any door, driver present, occupants):
  remote climate on and locked `2 5 0 0 0 0`; unlocked and loading `2 4 0 1 0 0`; driver door opened
  `2 4 1 1 0 0`; sat down, door shut `2 4 0 0 1 1` (6 s after opening); driving `3 15 0 0 1 1`.
  Sentry Mode left the power state at 1.
- Tested with the defaults at 14:05–14:07 the same day. Getting out, the power state went to 1 about 1 s
  after the door shut and the phone was disconnected then, 4 s before the walk-away lock. Opening the
  driver door again reconnected it in the same second. A front passenger counted in the occupant count
  (driver present stayed 0), and opening a rear door didn't reconnect. Disconnects used to be held 30 s
  apart even after a reconnect, which kept the phone connected for a few seconds after that brief
  re-entry; the 30 s limit now only applies until the next reconnect.
- The power state read 3 while on, 2 when idle (also when the car shut itself off with the driver still
  sitting there, and with climate on and nobody in it), and 1 once nobody was using it. Getting out it went
  1, 2, 1 within a minute. On three walk-aways power first reached 1 19-85 s before the walk-away lock.

Property IDs (all `car_service` pushes them):

| Signal | Property |
|---|---|
| `VCFRONT_vehiclePowerState` | `0x21400424` |
| `VCSEC_vehicleLockStatus` | `0x214004bc` |
| `VCFRONT_UP_frontDriverDoorOpen` | `0x214003a0` |
| `VCFRONT_anyDoorOpen` | `0x214003af` |
| `VCFRONT_UP_driverPresent` | `0x2140039f` |
| `VCFRONT_occupantCount` | `0x21400403` |

The IDs come from the name-to-ID table in Teslogic's Vehicle HAL library
(`/odm/lib64/android.hardware.automotive.vehicle.impl-teslogic.so`, in `.data.rel.ro`: 24-byte entries of
the ID's low 12 bits, a pointer to the signal name, and the CAN message ID shifted left 16 bits OR'd with
the low bits), read from the firmware file. The table has 2,475 entries and gives the power and lock IDs
found earlier. The power ID was first found by snapshotting every vendor property while the power state
changed; reading all 2,475 properties in one go crashed the Vehicle HAL once (car_service, the launcher
and System UI restarted with it), so don't repeat that.

Lock status values come from Screenmate's own `VcsecVehicleLockStatus` enum:

| Value | Name | Seen in the car |
|---|---|---|
| 1 | ACTIVE_NFC_UNLOCKED |  |
| 2 | ACTIVE_NFC_LOCKED |  |
| 3 | PASSIVE_SELECTIVE_UNLOCKED |  |
| 4 | PASSIVE_BLE_UNLOCKED | phone key near the car |
| 5 | PASSIVE_BLE_LOCKED | walk-away lock, in Park |
| 6 | ACTIVE_SELECTIVE_UNLOCKED |  |
| 7 | ACTIVE_BLE_UNLOCKED |  |
| 8 | ACTIVE_BLE_LOCKED |  |
| 9 | ACTIVE_UI_UNLOCKED |  |
| 10 | ACTIVE_UI_LOCKED | touchscreen lock |
| 11 | ACTIVE_REMOTE_UNLOCKED |  |
| 12 | ACTIVE_REMOTE_LOCKED |  |
| 13 | CRASH_UNLOCKED |  |
| 14 | PASSIVE_INTERNAL_UNLOCKED | parked |
| 15 | PASSIVE_INTERNAL_LOCKED | **driving**, gear D |

- Disconnects, reconnects and errors are logged to `/data/local/tmp/lockwatch.log`, each with the car's
  state at the time. With the car state log on, every change in those signals, gear or the phone's
  connection is too, one line each.
  Each line is synced, because the car can cut power without warning. An error is logged once per
  distinct error, not every poll.

## Requirements and install

- A Screenmate One whose adbd listens on TCP port 5555. On the tested Screenmate it did
  (`persist.adb.tcp.port=5555`). Whether that is the factory default is unverified.
- Install: `adb install screenmate-tweaks.apk`. To update, use `adb install -r` with an APK signed with
  the same key. From 1.2.3 an update restarts the watcher on the new code by itself (the calibration file
  isn't re-applied). Before 1.2.3 the old watcher kept running until a reboot or a switch change.
- Upgrading from the earlier "Wi-Fi Calibration" app (`local.screenmate.bdfswitch`): it's a different
  package, so settings don't carry over. Uninstall it (`adb uninstall local.screenmate.bdfswitch`),
  install this one, and set the switches and calibration file again. Its watcher, if running, is
  stopped the first time a switch here changes, or by a reboot.
- First use: open the app. Screenmate shows "Allow USB debugging?" for key `tweaks@screenmate`;
  choose **Always allow**. It can be revoked later in Developer options → Revoke USB debugging
  authorisations.
- Open the app once after installing. Android doesn't deliver the boot broadcast to an app that has
  never been opened, or one that has been force-stopped.

## Build

No Gradle and no libraries: `build.sh` uses javac, d8, aapt2, zipalign and apksigner from Android SDK
build-tools 35.0.0 and `platforms;android-35`. It needs JDK 17 or newer.

```sh
ANDROID_HOME=/path/to/sdk sh build.sh   # default SDK path: /opt/homebrew/share/android-commandlinetools
```

Without a key configured, the first build creates `debug.keystore` and signs with it. Release builds
use a dedicated key, given by environment variables (PKCS12, one password for store and key):

```sh
KEYSTORE=/path/to/release.p12 KEYSTORE_PASS=... KEY_ALIAS=screenmatetweaks sh build.sh
```

The version comes from git: `git describe` names it (a `v1.1` tag gives `1.1`) and the commit count
numbers it. Android only installs a build over another one signed with the same key, so keep the release
key: losing it means everyone has to uninstall before the next update. No key is in this repository.

### Releases

`.github/workflows/release.yml` runs the unit tests, then builds and signs the APK with the release key
from the repository secrets `KEYSTORE_B64` (the keystore, base64) and `KEYSTORE_PASS`.
Pushing a `v*` tag publishes the APK as a GitHub release. A manual run of the workflow only builds, and
keeps the APK as a run artifact.

The release notes are the tag's section of `CHANGELOG.md` (`## 1.2.3` for `v1.2.3`). Move the
`## Unreleased` notes under the new version before tagging; the release fails if the section is missing.

## Tests

- `test/tech/bitzero/screenmatetweaks/LockWatchTest.java` runs on a plain JVM. It checks signal parsing
  and every Bluetooth rule against the states recorded in the car (remote climate, loading, the driver
  door opening, seated, driving, walked off), that unknown values never act, that reconnecting is tried
  once per arrival unless Keep retrying is on and only after our own disconnect, and that unknown rule
  arguments fall back to the defaults. It also checks the Wi-Fi country code check, which starts the
  window keeper redirects (launcher taps and the call screen), and its store format. Compile
  it with `javac -cp <android.jar> -sourcepath src:stubs -d <classes> <the test>`, then run it with
  `java -cp <classes>:<android.jar> tech.bitzero.screenmatetweaks.LockWatchTest`.
- `test/tech/bitzero/screenmatetweaks/DetachTest.java` runs against a device. It checks that the app's
  detached launch survives adbd hanging up the shell (it once didn't; the fix is `trap '' HUP`).
- `test/calltest/` is a separate fixture app (`sh test/calltest/build.sh`, never shipped) that makes fake
  calls through Telecom: `am broadcast --user 10 -n tech.bitzero.calltest/.Control -a register|ring|hangup`.
  After `register`, enable its account with `telecom set-phone-account-enabled
  tech.bitzero.calltest/.FakeConnectionService fake <user serial>`.
- `test/AdbTest.java` checks the adb client against a real device.
- `test/BtProbe.java` is a device probe run with `app_process`. It reads Bluetooth state as uid 1000
  and can `connect` or `disconnect` the preferred audio source.

## Test results

All results are from one Screenmate, parked in a garage, with the access point indoors.

### Wi-Fi calibration files

Each run lasted 5 min with Android choosing the band, then 5 min locked to 2.4 GHz
(`wpa_cli driver SETBAND 2`). Pings went to the router over wlan0, and samples were taken every
2–3 s. "Retries per frame" comes from Android's link-layer stats.

| File | Phase | Connected | Ping OK | Ping median | Band used: RSSI min/med/max (rate) | Retries per good frame |
|---|---|---|---|---|---|---|
| stock | auto | 94% | 77% | 92 ms | 2.4 GHz: −86/−80/−73 (26 Mbps) | 9.75 |
| stock | 2.4 lock | 29% | 28% | 87 ms | 2.4 GHz: −82/−78/−76 (19 Mbps) | 9.90 |
| 111 | auto | 99% | 98% | 38 ms | 5 GHz: −80/−78/−73 (117 Mbps) | 1.56 |
| 111 | 2.4 lock | 0% | 0% | – | never connected | – |
| 10e | auto | 94% | 94% | 27 ms | 5 GHz: −78/−77/−77 (117 Mbps) | 1.97 |
| 10e | 2.4 lock | 0% | 0% | – | never connected | – |
| 203 | auto | 99% | 99% | 22 ms | 5 GHz: −76/−75/−74 (175 Mbps) | 0.85 |
| 203 | 2.4 lock | 31% | 28% | 37 ms | 2.4 GHz: −92/−80/−76 (19 Mbps) | 3.18 |

A fifth file, `b15`, never connected in a shorter run.

- **203 did best**: 5 GHz became reliable, and 2.4 GHz still connects about as often as with stock,
  with fewer retries.
- With 111 and 10e, 5 GHz works but 2.4 GHz doesn't connect at all, so they would be worse wherever
  only 2.4 GHz reaches.
- Much of the gain is that 5 GHz becomes usable, not a like-for-like improvement on one band.
- RSSI offsets differ between files, so the ping and retry figures are the fair comparison.
- Each file had a single run, and runs were up to 1.5 h apart.
- After switching, the app's own Apply loaded 203, and 40 s later Screenmate was on 5 GHz at
  175 Mbps with 3/3 pings.

### Bluetooth watcher (2026-12-24)

- Root → uid 1000 → `BluetoothDevice.disconnect()` returned 0 (success). The phone was disconnected
  3 s later and stayed disconnected for the 90 s observed.
- With the car walk-away locked (status 5, gear P), the phone was reconnected by hand. The watcher
  disconnected it within 2 s. The phone reconnected once 11 s later (probably the rest of the manual
  connect request), and the watcher dropped it again 30 s after the first attempt. It then stayed
  disconnected.
- A second start of the watcher didn't create a second instance. The stop command ended both
  processes, and nothing restarted.
- After a reboot with the switch on, the watcher started by itself as uid 1000, and the calibration
  file was re-applied. The first logged state was `lock=4 gear=1 power=2 phone=connected`: phone key
  near the car, phone connected, watcher idle as intended.
- Seen while driving: `lock=15 gear=4` (D). The watcher ignores this.
- On a real stop, the watcher disconnected the phone at the walk-away lock. At the unlock 6 min later
  (status 4) nothing reconnected it, which is why the watcher now reconnects it itself.
- With the reconnect in place, two real stops went through the whole cycle: walk-away lock (5),
  disconnect returned 0; unlock 40 min and 1 h 36 min later (4), reconnect returned 0, and the phone
  read as connected by the time the car was driving (15).
- Statuses seen so far: 4, 5, 14 and 15. **Not yet seen:** 2, 8, 10 and 12.

### Freeform window keeper (2026-12-24)

Tested with the display back at its stock fullscreen default, using this app's own activity:

- Opened in freeform and resized to 250,120–950,820: the keeper logged `remember`.
- Closed, then started the way a launcher does (`MAIN` + `LAUNCHER`): within 0.6 s it reopened in
  freeform at exactly those bounds.
- Switched to fullscreen: the keeper logged `forget`. The next launcher-style start opened fullscreen.
- Before the daemon started, `dumpsys activity` showed no activity controller, and none of the 30
  system_ext apps refer to `setActivityController`. Afterwards it showed the keeper's.
- Settings in its two-pane layout once didn't record a resize; a fresh Settings window did.
- **Not yet verified:** taps from Screenmate's own dock or launcher (only `am start` was used), whether
  the redirect is visible, and other apps.
- Call screen: a start made the way the dialer makes it was cancelled (`result code=102`) and reopened
  at the saved 50,86–523,971 (`result code=0`). With no call in progress, the window then closed itself.
- In the car, incoming calls and calls started from the phone opened the call screen in freeform.
  **Not yet verified:** a call started from Screenmate.
- Android's minimum freeform size (220 dp, 330 px on Screenmate) limits how small the call window gets.

### Call overlay (2026-12-24 and 25)

With fake calls from `test/calltest`, on Screenmate:

- Telecom bound `CallOverlay` once the app-op was granted, and the stock call screen never opened.
- Ringing: the pill showed the caller with expand, answer and end. Answer moved the call to active.
- Active: a running call time, plus mute (Telecom muted; the status bar showed it), keypad (the tone
  reached the call) and expand (the keeper opened the dialer's call screen, in freeform at its saved
  size). End disconnected the call, the pill showed "Call ended" and closed, and so did the call screen.
- The far end hanging up while ringing also ended cleanly.
- With the dashboard transparency at 0.38 (dark), the pill looked as see-through as the dashboard
  (by eye, not measured).
- In the car (2026-12-25): real calls from the phone over Bluetooth and calls placed from Screenmate
  both worked through the pill.

### Lock status from car_service (2026-12-25)

- The daemon subscribed to `0x214004bc` as uid 1000; `car_service` listed it as a second subscriber next
  to Screenmate's own, and the value it read (14) matched `get_signal`.
- A touchscreen lock (10) reached the daemon as an event: it checked the phone's state at the change,
  with no polling running, and left the phone connected.
- A walk-away lock (5) disconnected the phone in the same second the event arrived.
- **Not yet verified:** the fallback to polling.

### Power state trigger (2026-12-25)

- Opening the door took the power state from 1 to 2, and the watcher reconnected the phone it had
  disconnected (`connect()` returned 0); shutting the door took it back to 1, and the phone was
  disconnected in the same second. The power state arrived as `car_service` events.
- Remembered across a daemon restart: after one, the next door opening still reconnected the phone.
- Before only audio and calls counted as connected, the phone was "disconnected" every 30 s for 6 min
  while still near the car. With the profile check, the real connection was still seen and dropped at
  the door closing, and no repeats followed in the next 2 min.
- **Not yet verified:** a full drive and park with this build.

## Stop or remove

- Turn both switches off, or from adb run
  `pkill -f 'lockwatch[.]sh'; pkill -f '[a-z][.]LockWatch'`.
- Choose Stock and Apply to remove the calibration overlay, or reboot after uninstalling.
- `adb uninstall tech.bitzero.screenmatetweaks` removes the app. Its scripts and logs in
  `/data/local/tmp` (`lockwatch.*`, `windows.txt`, `btstate.txt`, `bdfswitch.*`) stay until deleted.
