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
 * Arguments pick the features: "bt" (with "btlog" to log car states), "windows" and "callui".
 * bt: logs every change in the car's lock status, gear, power state and the phone's connection, disconnects
 * the phone (Screenmate's preferred audio source) while the car is locked from outside, and reconnects it on
 * unlock (nothing else does: the screen only connects the phone at boot).
 * windows: WindowKeeper, which makes apps left in freeform reopen in freeform where they were.
 */
public final class LockWatch { // public: app_process invokes main() by reflection
    static final String VHAL = "android.hardware.automotive.vehicle.IVehicle/default";
    // VCSEC_vehicleLockStatus itself is not found by get_signal; the ...2 copy read the same values (5, 15).
    static final String LOCK = "VCSEC_vehicleLockStatus2", GEAR = "DI_gear", POWER = "VCFRONT_vehiclePowerState";
    // Locked from outside: key card (2), walk-away (5), phone key (8), app over the internet (12).
    // Not 10 (touchscreen: you may be inside) or 15 (PASSIVE_INTERNAL_LOCKED, the lock while driving).
    static final java.util.Set<String> DISCONNECT_LOCKS = java.util.Set.of("2", "5", "8", "12");
    // Screenmate's own "unlocked" set (VcsecVehicleLockStatus): NFC, selective, BLE, UI, remote, crash, internal.
    static final java.util.Set<String> UNLOCKED = java.util.Set.of("1", "3", "4", "6", "7", "9", "11", "13", "14");
    static final String WINDOWS_STORE = "/data/local/tmp/windows.txt";
    static final long POLL_MS = 2000, RETRY_MS = 30000;

    public static void main(String[] args) throws Exception {
        java.util.List<String> features = java.util.Arrays.asList(args);
        boolean bt = features.contains("bt"), windows = features.contains("windows"), callui = features.contains("callui");
        boolean logStates = features.contains("btlog"); // actions and errors are logged either way
        Looper.prepareMainLooper(); // BluetoothAdapter's Handler needs one
        // Opened while still root: after the uid drop, /data/local/tmp (shell-owned) can't be opened anew.
        java.nio.channels.FileChannel store = windows || callui
                ? new java.io.RandomAccessFile(WINDOWS_STORE, "rw").getChannel() : null;
        // Bluetooth only accepts disconnect() from the active user with BLUETOOTH_PRIVILEGED or the system uid;
        // root (user 0) fails its user check. The log fd was opened by the root shell, so it stays writable.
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

        LockEvents events = null;
        String last = null, lastError = null, lastLock = null, subscribeError = null;
        long lastDisconnect = 0, lastBtCheck = 0, lastSubscribe = 0;
        boolean weDisconnected = false, connected = false;
        BluetoothDevice phone = null;
        while (true) {
            try {
                if (bt) {
                    long now = System.currentTimeMillis();
                    if (events != null && events.dead()) { // seen when the Vehicle HAL crashed and car_service restarted
                        log("lock status: car_service died, polling get_signal until it is back");
                        events = null;
                    }
                    if (events == null && now - lastSubscribe >= RETRY_MS) {
                        lastSubscribe = now;
                        try {
                            events = LockEvents.subscribe();
                            log("lock status: car_service events, now " + events.lock());
                            subscribeError = null;
                        } catch (Throwable t) { // logged once per distinct error; polling meanwhile
                            String err = "lock status: polling get_signal, car_service subscription failed: " + t;
                            if (!err.equals(subscribeError)) log(err);
                            subscribeError = err;
                        }
                    }
                    String lock = events != null ? events.lock() : signal(LOCK);
                    // The framework logs every Bluetooth query (it flooded logcat at one per 2 s), so only ask
                    // when the lock changes, and every RETRY_MS while locked from outside.
                    if (!lock.equals(lastLock) || (DISCONNECT_LOCKS.contains(lock) && now - lastBtCheck >= RETRY_MS)) {
                        phone = (BluetoothDevice) BluetoothAdapter.class.getMethod("getPreferredAudioSource").invoke(adapter);
                        connected = phone != null && (Boolean) BluetoothDevice.class.getMethod("isConnected").invoke(phone);
                        lastBtCheck = now;
                    }
                    lastLock = lock;
                    if (logStates) { // gear and power are read only for this log
                        String state = "lock=" + lock + " gear=" + signal(GEAR) + " power=" + signal(POWER)
                                + " phone=" + (phone == null ? "none" : connected ? "connected" : "disconnected");
                        if (!state.equals(last)) log(state);
                        last = state;
                    }
                    if (shouldDisconnect(lock, connected, now - lastDisconnect)) {
                        lastDisconnect = now;
                        Object rc = BluetoothDevice.class.getMethod("disconnect").invoke(phone);
                        log("locked (" + lock + "): disconnect " + phone.getAddress() + " -> " + rc + " (0 = success)");
                        if (Integer.valueOf(0).equals(rc)) { weDisconnected = true; connected = false; }
                    } else if (shouldReconnect(lock, weDisconnected) && phone != null) {
                        weDisconnected = false;
                        log("unlocked: reconnect " + phone.getAddress() + " -> "
                                + BluetoothDevice.class.getMethod("connect").invoke(phone) + " (0 = success)");
                    }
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
            if (events != null) events.await(lastLock, POLL_MS); // wakes early on a lock change
            else Thread.sleep(POLL_MS);
        }
    }

    /** Only on a lock from outside, and at most every RETRY_MS so a phone that reconnects is dropped again. */
    static boolean shouldDisconnect(String lock, boolean phoneConnected, long sinceLastMs) {
        return DISCONNECT_LOCKS.contains(lock) && phoneConnected && sinceLastMs >= RETRY_MS;
    }

    /** Undo our own disconnect once the car is unlocked; other locks (app, key card) keep it off. */
    static boolean shouldReconnect(String lock, boolean weDisconnected) {
        return weDisconnected && UNLOCKED.contains(lock);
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
