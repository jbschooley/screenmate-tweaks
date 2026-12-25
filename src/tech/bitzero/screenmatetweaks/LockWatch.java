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
 * the phone (Screenmate's preferred audio source) when the car powers off, and reconnects it when the car
 * wakes (nothing else does: the screen only connects the phone at boot).
 * windows: WindowKeeper, which makes apps left in freeform reopen in freeform where they were.
 */
public final class LockWatch { // public: app_process invokes main() by reflection
    static final String VHAL = "android.hardware.automotive.vehicle.IVehicle/default";
    // VCSEC_vehicleLockStatus itself is not found by get_signal; the ...2 copy read the same values (5, 15).
    static final String LOCK = "VCSEC_vehicleLockStatus2", GEAR = "DI_gear", POWER = "VCFRONT_vehiclePowerState";
    // VCFRONT_vehiclePowerState as seen in the car: 3 on, 2 idle (also when the car shuts off with you sitting
    // in it), 1 off with nobody using it. 1 disconnects at once; 2 or 3 reconnects.
    // Getting out it went 1, 2, 1 within a minute, so the phone may drop and come back as you walk off.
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

        CarEvents events = null;
        String last = null, lastError = null, lastPower = null, subscribeError = null;
        long lastDisconnect = 0, lastBtCheck = 0, lastSubscribe = 0;
        boolean weDisconnected = bt && readFlag(btState), connected = false;
        BluetoothDevice phone = null;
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
                            events = CarEvents.subscribe(CarEvents.LOCK, CarEvents.POWER);
                            log("car_service events, now lock " + events.get(CarEvents.LOCK) + ", power " + events.get(CarEvents.POWER));
                            subscribeError = null;
                        } catch (Throwable t) { // logged once per distinct error; polling meanwhile
                            String err = "polling get_signal, car_service subscription failed: " + t;
                            if (!err.equals(subscribeError)) log(err);
                            subscribeError = err;
                        }
                    }
                    if (events != null) seen = events.version();
                    String power = events != null ? events.get(CarEvents.POWER) : signal(POWER);
                    // The framework logs every Bluetooth query (it flooded logcat at one per 2 s), so only ask
                    // when the power state changes, and every RETRY_MS while it's off.
                    if (!power.equals(lastPower) || (POWER_OFF.equals(power) && now - lastBtCheck >= RETRY_MS)) {
                        phone = (BluetoothDevice) BluetoothAdapter.class.getMethod("getPreferredAudioSource").invoke(adapter);
                        // isConnected() is only the bare link, which the phone keeps bringing back while it's in
                        // range (seen every 30 s after a power-off disconnect, no profiles on it); only audio or
                        // calls count as connected.
                        connected = phone != null && (Boolean) BluetoothDevice.class.getMethod("isConnected").invoke(phone)
                                && phoneProfilesUp(adapter);
                        lastBtCheck = now;
                    }
                    lastPower = power;
                    if (logStates) { // lock and gear are read only for this log
                        String lock = events != null ? events.get(CarEvents.LOCK) : signal(LOCK);
                        String state = "lock=" + lock + " gear=" + signal(GEAR) + " power=" + power
                                + " phone=" + (phone == null ? "none" : connected ? "connected" : "disconnected");
                        if (!state.equals(last)) log(state);
                        last = state;
                    }
                    if (shouldDisconnect(power, connected, now - lastDisconnect)) {
                        lastDisconnect = now;
                        Object rc = BluetoothDevice.class.getMethod("disconnect").invoke(phone);
                        log("power off (" + power + "): disconnect " + phone.getAddress() + " -> " + rc + " (0 = success)");
                        if (Integer.valueOf(0).equals(rc)) { weDisconnected = true; connected = false; saveFlag(btState, true); }
                    } else if (shouldReconnect(power, weDisconnected) && phone != null) {
                        weDisconnected = false;
                        saveFlag(btState, false);
                        log("power on (" + power + "): reconnect " + phone.getAddress() + " -> "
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
            if (events != null) events.await(seen, POLL_MS); // wakes early on a lock or power change
            else Thread.sleep(POLL_MS);
        }
    }

    /** Only while the car is off, and at most every RETRY_MS so a phone that reconnects is dropped again. */
    static boolean shouldDisconnect(String power, boolean phoneConnected, long sinceLastMs) {
        return POWER_OFF.equals(power) && phoneConnected && sinceLastMs >= RETRY_MS;
    }


    /** Undo our own disconnect once the car wakes; never connects a phone we didn't disconnect. */
    static boolean shouldReconnect(String power, boolean weDisconnected) {
        return weDisconnected && POWERED_ON.contains(power);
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
