package tech.bitzero.screenmatetweaks;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.os.Looper;
import android.system.Os;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Root daemon, not part of the app process: Switcher.WATCH_SCRIPT runs it with app_process from this APK.
 * Arguments pick the features: "bt" (with "btlog" to log car states, "connect=<mode>", "disconnect=<mode>" and
 * "btretry"), "windows" and "callui".
 * bt: disconnects the phone (Screenmate's preferred audio source) when the car is left, and reconnects it when
 * someone gets back in, each by the chosen mode (see CONNECT_MODES and DISCONNECT_MODES). Nothing else
 * reconnects it: Screenmate only connects the phone at boot.
 * windows: WindowKeeper, which makes apps left in freeform reopen in freeform where they were.
 */
public final class LockWatch { // public: app_process invokes main() by reflection
    static final String VHAL = "android.hardware.automotive.vehicle.IVehicle/default";
    // VCSEC_vehicleLockStatus itself is not found by get_signal; the ...2 copy read the same values (5, 15).
    static final String LOCK = "VCSEC_vehicleLockStatus2", GEAR = "DI_gear", POWER = "VCFRONT_vehiclePowerState";
    // VCFRONT_vehiclePowerState as seen in the car: 3 on, 2 idle (also when the car shuts off with you sitting
    // in it, and with climate on and nobody in it), 1 off with nobody using it (Sentry Mode too).
    static final String POWER_OFF = "1";
    static final java.util.Set<String> POWERED_ON = java.util.Set.of("2", "3");
    static final String WINDOWS_STORE = "/data/local/tmp/windows.txt";
    /** "1" while the phone is off because we disconnected it, so a restarted daemon still reconnects it. */
    static final String BT_STATE = "/data/local/tmp/btstate.txt";
    static final long POLL_MS = 2000, RETRY_MS = 30000;

    public static void main(String[] args) throws Exception {
        java.util.List<String> features = java.util.Arrays.asList(args);
        boolean bt = features.contains("bt"), windows = features.contains("windows"), callui = features.contains("callui");
        boolean logStates = features.contains("btlog"); // actions and errors are logged either way
        Looper.prepareMainLooper(); // BluetoothAdapter's Handler needs one
        // Opened while still root: after the uid drop, /data/local/tmp (shell-owned) can't be opened anew.
        java.nio.channels.FileChannel store = windows || callui
                ? new java.io.RandomAccessFile(WINDOWS_STORE, "rw").getChannel() : null;
        java.nio.channels.FileChannel btState = bt ? new java.io.RandomAccessFile(BT_STATE, "rw").getChannel() : null;
        // Bluetooth only accepts disconnect() from the active user with BLUETOOTH_PRIVILEGED or the system uid;
        // root (user 0) fails its user check. The log fd was opened by the root shell, so it stays writable.
        if (Os.getuid() != 0) {
            log("ERROR: watcher needs root (uid 0), got uid " + Os.getuid());
            System.exit(1);
        }
        Os.setgid(1000);
        Os.setuid(1000);
        log("started, uid " + Os.getuid() + ", features " + features);
        BluetoothAdapter adapter = null;
        if (bt) {
            // app_process skips the framework's per-process init, so register the Bluetooth service manager by hand.
            Class<?> bsm = Class.forName("android.os.BluetoothServiceManager");
            Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
                    .getMethod("setBluetoothServiceManager", bsm).invoke(null, bsm.getConstructor().newInstance());
            adapter = BluetoothAdapter.getDefaultAdapter();
        }
        WindowKeeper keeper = windows || callui ? new WindowKeeper(store, windows, callui) : null;

        String connectMode = option(features, "connect=", CONNECT_MODES), disconnectMode = option(features, "disconnect=", DISCONNECT_MODES);
        boolean retry = features.contains("btretry");
        CarEvents events = null;
        String last = null, lastError = null, lastCar = null, subscribeError = null, lastBtSummary = null;
        long lastDisconnect = 0, lastAttempt = 0, lastBtCheck = 0, lastSubscribe = 0;
        boolean weDisconnected = bt && readFlag(btState), connected = false, prevArrive = false;
        BluetoothDevice phone = null;
        if (bt) log("phone Bluetooth: connect " + connectMode + (retry ? " (retry)" : "") + ", disconnect " + disconnectMode);
        while (true) {
            long seen = 0; // events.version() this tick read, so a change during it wakes the next one
            try {
                if (bt) {
                    long now = System.currentTimeMillis();
                    if (events != null && events.dead()) { // seen when the Vehicle HAL crashed and car_service restarted
                        log("car_service died, polling get_signal until it is back");
                        events = null;
                    }
                    if (events == null && now - lastSubscribe >= RETRY_MS) {
                        lastSubscribe = now;
                        try {
                            events = CarEvents.subscribe(SIGNALS.keySet().stream().mapToInt(Integer::intValue).toArray());
                            log("car_service events, now " + describe(read(events, logStates, connectMode, disconnectMode)));
                            subscribeError = null;
                        } catch (Throwable t) { // logged once per distinct error; polling meanwhile
                            String err = "polling get_signal, car_service subscription failed: " + t;
                            if (!err.equals(subscribeError)) log(err);
                            subscribeError = err;
                        }
                    }
                    if (events != null) seen = events.version();
                    java.util.Map<Integer, String> car = read(events, logStates, connectMode, disconnectMode);
                    String power = car.get(CarEvents.POWER);
                    boolean leave = shouldDisconnect(disconnectMode, car);
                    boolean arrive = shouldConnect(connectMode, car) && !leave;
                    // The framework logs every Bluetooth query (it flooded logcat at one per 2 s), so only ask
                    // when a car signal changes, and every RETRY_MS while a disconnect or reconnect is pending.
                    boolean pending = leave || (weDisconnected && POWERED_ON.contains(power));
                    String carNow = car.toString();
                    if (!carNow.equals(lastCar) || (pending && now - lastBtCheck >= RETRY_MS)) {
                        phone = (BluetoothDevice) BluetoothAdapter.class.getMethod("getPreferredAudioSource").invoke(adapter);
                        // isConnected() is only the bare link, which the phone keeps bringing back while it's in
                        // range (seen every 30 s after a power-off disconnect, no profiles on it); only audio or
                        // calls count as connected.
                        boolean linkUp = phone != null && (Boolean) BluetoothDevice.class.getMethod("isConnected").invoke(phone);
                        int a2dp = adapter.getProfileConnectionState(11);
                        int hfp = adapter.getProfileConnectionState(16);
                        connected = linkUp && (a2dp == android.bluetooth.BluetoothProfile.STATE_CONNECTED
                                || hfp == android.bluetooth.BluetoothProfile.STATE_CONNECTED);
                        lastBtCheck = now;
                        String btSummary = "bt: phone=" + (phone == null ? "none" : phone.getAddress())
                                + " link=" + linkUp + " a2dp=" + a2dp + " hfp=" + hfp
                                + " connected=" + connected + " leave=" + leave + " arrive=" + arrive
                                + " weDisconnected=" + weDisconnected;
                        if (!btSummary.equals(lastBtSummary)) {
                            log(btSummary + " (" + describe(car) + ")");
                            lastBtSummary = btSummary;
                        }
                        if (connected && weDisconnected) { // by us or anyone else: our disconnect is undone
                            weDisconnected = false;
                            saveFlag(btState, false);
                        }
                    }
                    lastCar = carNow;
                    if (logStates) {
                        String state = describe(car) + " gear=" + signal(GEAR)
                                + " phone=" + (phone == null ? "none" : connected ? "connected" : "disconnected");
                        if (!state.equals(last)) log(state);
                        last = state;
                    }
                    if (leave && connected && now - lastDisconnect >= RETRY_MS) {
                        lastDisconnect = now;
                        Object rc = BluetoothDevice.class.getMethod("disconnect").invoke(phone);
                        log("disconnect (" + disconnectMode + ", " + describe(car) + "): " + phone.getAddress() + " -> " + rc + " (0 = success)");
                        if (Integer.valueOf(0).equals(rc)) { weDisconnected = true; connected = false; saveFlag(btState, true); }
                    } else if (shouldAttempt(arrive, prevArrive, weDisconnected, connected, retry, now - lastAttempt)
                            && phone != null) {
                        // One try per arrival (or every RETRY_MS with retry on); the flag stays until the phone is
                        // up, so a failed try (phone out of range) gets another go at the next arrival.
                        lastAttempt = now;
                        lastDisconnect = 0; // the rate limit is for a phone coming back by itself, not after an arrival
                        log("connect (" + connectMode + ", " + describe(car) + "): " + phone.getAddress() + " -> "
                                + BluetoothDevice.class.getMethod("connect").invoke(phone) + " (0 = success)");
                    }
                    prevArrive = arrive;
                }
                if (keeper != null) keeper.poll();
                lastError = null;
            } catch (Exception e) {
                // Once per distinct error, not every poll; clearing last logs the state again on recovery.
                String err = "ERROR " + e;
                if (!err.equals(lastError)) log(err);
                lastError = err;
                last = null;
            }
            if (events != null) events.await(seen, POLL_MS); // wakes early on any watched signal change
            else Thread.sleep(POLL_MS);
        }
    }

    // Options from the app, as "connect=<mode>" and "disconnect=<mode>" arguments; the first of each is the default.
    static final java.util.List<String> CONNECT_MODES =
            java.util.List.of("driverdoor", "wake", "unlock", "anydoor", "driverseat", "anyseat", "never");
    static final java.util.List<String> DISCONNECT_MODES = java.util.List.of("either", "off", "locked", "empty");
    // Lock values from Screenmate's VcsecVehicleLockStatus enum; locked from outside: NFC card, walk-away,
    // phone key, app (2, 5, 8, 12). 10 and 15 (locked from inside, or by driving off) never disconnect.
    static final java.util.Set<String> UNLOCKED = java.util.Set.of("1", "3", "4", "6", "7", "9", "11", "13", "14");
    static final java.util.Set<String> LOCKED_OUTSIDE = java.util.Set.of("2", "5", "8", "12");
    /** Every signal the watcher subscribes to, with its get_signal name for when car_service is down. */
    static final java.util.Map<Integer, String> SIGNALS = new java.util.LinkedHashMap<>();
    static {
        SIGNALS.put(CarEvents.POWER, POWER);
        SIGNALS.put(CarEvents.LOCK, LOCK);
        SIGNALS.put(CarEvents.DRIVER_DOOR, "VCFRONT_UP_frontDriverDoorOpen");
        SIGNALS.put(CarEvents.ANY_DOOR, "VCFRONT_anyDoorOpen");
        SIGNALS.put(CarEvents.DRIVER_PRESENT, "VCFRONT_UP_driverPresent");
        SIGNALS.put(CarEvents.OCCUPANTS, "VCFRONT_occupantCount");
    }

    static String option(java.util.List<String> features, String prefix, java.util.List<String> modes) {
        for (String f : features) {
            if (f.startsWith(prefix) && modes.contains(f.substring(prefix.length()))) return f.substring(prefix.length());
        }
        return modes.get(0);
    }

    /** Pushed values, or while car_service is down, get_signal for just the signals the modes (and log) use. */
    static java.util.Map<Integer, String> read(CarEvents events, boolean all, String connect, String disconnect) throws Exception {
        java.util.Map<Integer, String> car = new java.util.TreeMap<>();
        for (java.util.Map.Entry<Integer, String> s : SIGNALS.entrySet()) {
            int p = s.getKey();
            if (events != null) car.put(p, events.get(p));
            else if (all || p == CarEvents.POWER || uses(connect, p) || uses(disconnect, p)) car.put(p, bool(signal(s.getValue())));
        }
        return car;
    }

    static boolean uses(String mode, int prop) {
        return switch (mode) {
            case "wake", "off" -> prop == CarEvents.POWER;
            case "unlock", "locked" -> prop == CarEvents.LOCK;
            case "either" -> prop == CarEvents.POWER || prop == CarEvents.LOCK;
            case "driverdoor" -> prop == CarEvents.DRIVER_DOOR;
            case "anydoor" -> prop == CarEvents.ANY_DOOR;
            case "driverseat" -> prop == CarEvents.DRIVER_PRESENT;
            case "anyseat" -> prop == CarEvents.OCCUPANTS;
            case "empty" -> prop == CarEvents.OCCUPANTS || prop == CarEvents.ANY_DOOR;
            default -> false;
        };
    }

    /** get_signal prints booleans as true/false; the pushed properties are 1/0. */
    static String bool(String v) {
        return "true".equals(v) ? "1" : "false".equals(v) ? "0" : v;
    }

    static String describe(java.util.Map<Integer, String> car) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<Integer, String> e : car.entrySet()) {
            String n = SIGNALS.get(e.getKey());
            b.append(b.length() == 0 ? "" : " ").append(n.substring(n.lastIndexOf('_') + 1)).append('=').append(e.getValue());
        }
        return b.toString();
    }

    /** Someone is getting in (or the car woke, unlocked...), by the chosen mode; "?" (no value yet) is never true. */
    static boolean shouldConnect(String mode, java.util.Map<Integer, String> car) {
        String v;
        return switch (mode) {
            case "wake" -> POWERED_ON.contains(car.get(CarEvents.POWER));
            case "unlock" -> UNLOCKED.contains(car.get(CarEvents.LOCK));
            case "driverdoor" -> "1".equals(car.get(CarEvents.DRIVER_DOOR));
            case "anydoor" -> "1".equals(car.get(CarEvents.ANY_DOOR));
            case "driverseat" -> "1".equals(car.get(CarEvents.DRIVER_PRESENT));
            case "anyseat" -> (v = car.get(CarEvents.OCCUPANTS)) != null && v.matches("[1-9][0-9]*");
            default -> false;
        };
    }

    /** Everyone has left (or the car is off or locked), by the chosen mode. */
    static boolean shouldDisconnect(String mode, java.util.Map<Integer, String> car) {
        boolean off = POWER_OFF.equals(car.get(CarEvents.POWER)), locked = LOCKED_OUTSIDE.contains(car.get(CarEvents.LOCK));
        return switch (mode) {
            case "off" -> off;
            case "locked" -> locked;
            case "either" -> off || locked;
            case "empty" -> "0".equals(car.get(CarEvents.OCCUPANTS)) && "0".equals(car.get(CarEvents.ANY_DOOR));
            default -> false;
        };
    }

    /** Only undoes our own disconnect: once when the arrival starts, or every RETRY_MS while it lasts with retry on. */
    static boolean shouldAttempt(boolean arrive, boolean arrivedBefore, boolean weDisconnected, boolean connected,
                                 boolean retry, long sinceLastMs) {
        return arrive && weDisconnected && !connected && (!arrivedBefore || retry && sinceLastMs >= RETRY_MS);
    }

    /** Audio (A2DP sink, 11) or calls (HFP client, 16) up with any phone; the car's own link uses other profiles. */
    static boolean phoneProfilesUp(BluetoothAdapter a) {
        return a.getProfileConnectionState(11) == android.bluetooth.BluetoothProfile.STATE_CONNECTED
                || a.getProfileConnectionState(16) == android.bluetooth.BluetoothProfile.STATE_CONNECTED;
    }

    static boolean readFlag(java.nio.channels.FileChannel c) throws java.io.IOException {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(1);
        return c.read(b, 0) == 1 && b.get(0) == '1';
    }

    static void saveFlag(java.nio.channels.FileChannel c, boolean on) throws java.io.IOException {
        c.truncate(0);
        c.write(java.nio.ByteBuffer.wrap(new byte[]{(byte) (on ? '1' : '0')}), 0);
        c.force(false);
    }

    static String signal(String name) throws Exception {
        Process p = new ProcessBuilder("dumpsys", VHAL, "get_signal", name).redirectErrorStream(true).start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) { in.transferTo(out); }
        p.waitFor();
        return value(out.toString(), name);
    }

    /** Parses get_signal output ("MSG id | bytes | age" then "  NAME: value"); "?" if the car hasn't sent it. */
    static String value(String output, String name) {
        for (String line : output.split("\n")) {
            String t = line.trim();
            if (t.startsWith(name + ": ")) return t.substring(name.length() + 2).trim();
        }
        return "?";
    }

    static synchronized void log(String msg) { // daemon loop, binder and relaunch threads
        System.out.println(new SimpleDateFormat("MM-dd HH:mm:ss").format(new Date()) + " " + msg);
        // The car cuts power without warning (see NOTES.md: unflushed f2fs data); lines are rare, so sync each.
        try { Os.fsync(java.io.FileDescriptor.out); } catch (Exception ignored) { }
    }
}
