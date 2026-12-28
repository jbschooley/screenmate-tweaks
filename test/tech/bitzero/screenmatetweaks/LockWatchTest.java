package tech.bitzero.screenmatetweaks;

/**
 * Plain-JVM checks for LockWatch's signal parsing and Bluetooth rules (no device needed).
 * Usage: java -ea -cp <classes>:<android.jar>:<test> tech.bitzero.screenmatetweaks.LockWatchTest
 */
public class LockWatchTest {
    public static void main(String[] a) {
        // Real get_signal output captured from the screen on 2026-12-24.
        String out = "VCSEC_authenticationWithMac 04b7 | 7c e2 c5 74 90 00 5f c5 | 858ms ago\n  VCSEC_vehicleLockStatus2: 5\n";
        check(LockWatch.value(out, "VCSEC_vehicleLockStatus2").equals("5"), "parses the value line");
        check(LockWatch.value("UI_odo not found\n", "UI_odo").equals("?"), "missing signal reads as ?");
        check(LockWatch.value("  DI_gearX: 3\n  DI_gear: 1\n", "DI_gear").equals("1"), "no prefix match on longer names");

        // States recorded in the car on 2026-12-25: power, lock, driver door, any door, driver present, occupants.
        var climate = car("2", "5", "0", "0", "0", "0");     // remote climate on, locked, nobody there
        var loading = car("2", "4", "0", "1", "0", "0");     // unlocked, putting things in through another door
        var doorOpen = car("2", "4", "1", "1", "0", "0");    // driver door opened
        var seated = car("2", "4", "0", "0", "1", "1");      // sat down, door shut
        var driving = car("3", "15", "0", "0", "1", "1");
        var walkedOff = car("1", "5", "0", "0", "0", "0");
        var unknown = car("?", "?", "?", "?", "?", "?");

        check(LockWatch.CONNECT_MODES.get(0).equals("driverdoor") && LockWatch.DISCONNECT_MODES.get(0).equals("either"), "defaults");
        check(LockWatch.shouldConnect("driverdoor", doorOpen), "driver door opens -> connect");
        check(!LockWatch.shouldConnect("driverdoor", climate) && !LockWatch.shouldConnect("driverdoor", loading),
                "remote climate and loading don't open the driver door");
        check(LockWatch.shouldConnect("wake", climate), "wake also fires on remote climate (that's its catch)");
        check(LockWatch.shouldConnect("unlock", loading) && !LockWatch.shouldConnect("unlock", climate), "unlock");
        check(LockWatch.shouldConnect("anydoor", loading), "any door includes loading");
        check(LockWatch.shouldConnect("driverseat", seated) && !LockWatch.shouldConnect("driverseat", doorOpen),
                "driver present only once seated");
        check(LockWatch.shouldConnect("anyseat", seated) && !LockWatch.shouldConnect("anyseat", doorOpen), "any seat");
        check(!LockWatch.shouldConnect("never", seated), "never");
        for (String m : LockWatch.CONNECT_MODES) check(!LockWatch.shouldConnect(m, unknown), "no value never connects: " + m);

        check(LockWatch.shouldDisconnect("off", walkedOff) && !LockWatch.shouldDisconnect("off", climate), "off misses climate");
        check(LockWatch.shouldDisconnect("locked", climate) && !LockWatch.shouldDisconnect("locked", driving),
                "locked from outside, not by driving off (15)");
        check(LockWatch.shouldDisconnect("either", climate) && LockWatch.shouldDisconnect("either", walkedOff), "either");
        check(!LockWatch.shouldDisconnect("either", seated) && !LockWatch.shouldDisconnect("either", driving), "not while in it");
        check(LockWatch.shouldDisconnect("empty", climate) && !LockWatch.shouldDisconnect("empty", loading)
                && !LockWatch.shouldDisconnect("empty", seated), "empty: no seats taken and doors shut");
        for (String m : LockWatch.DISCONNECT_MODES) check(!LockWatch.shouldDisconnect(m, unknown), "no value never disconnects: " + m);

        long r = LockWatch.RETRY_MS;
        check(LockWatch.shouldAttempt(true, false, true, false, false, 0), "one try when the arrival starts");
        check(!LockWatch.shouldAttempt(true, true, true, false, false, r), "no repeat while it lasts, retry off");
        check(LockWatch.shouldAttempt(true, true, true, false, true, r), "retry on: again after RETRY_MS");
        check(!LockWatch.shouldAttempt(true, true, true, false, true, r - 1), "retry on: not sooner");
        check(!LockWatch.shouldAttempt(true, false, false, false, false, 0), "never connects a phone we didn't disconnect");
        check(!LockWatch.shouldAttempt(true, false, true, true, false, 0), "already connected");
        check(!LockWatch.shouldAttempt(false, false, true, false, true, r), "no arrival, no try");
        // Regression (2026-12-28 08:54:36): driver door opens while power is still 1 (leave=true -> arrive=false),
        // then power flips to 2 (leave=false -> arrive=true). Using prevArrive (false) ensures we still connect.
        var doorBeforeWake = car("1", "4", "1", "0", "0", "0");
        boolean leave1 = LockWatch.shouldDisconnect("either", doorBeforeWake);
        boolean arrive1 = LockWatch.shouldConnect("driverdoor", doorBeforeWake) && !leave1;
        boolean leave2 = LockWatch.shouldDisconnect("either", doorOpen);
        boolean arrive2 = LockWatch.shouldConnect("driverdoor", doorOpen) && !leave2;
        check(!arrive1 && arrive2 && LockWatch.shouldAttempt(arrive2, arrive1, true, false, false, 0),
                "door opening before power wakes still triggers connect once car wakes");

        check(LockWatch.option(java.util.List.of("bt", "connect=wake"), "connect=", LockWatch.CONNECT_MODES).equals("wake"), "option");
        check(LockWatch.option(java.util.List.of("connect=rm -rf"), "connect=", LockWatch.CONNECT_MODES).equals("driverdoor"),
                "unknown option falls back to the default");
        check(LockWatch.bool("true").equals("1") && LockWatch.bool("false").equals("0") && LockWatch.bool("5").equals("5"), "bool");

        java.util.Set<String> launcher = java.util.Set.of("android.intent.category.LAUNCHER");
        int[] b = {10, 20, 30, 40};
        check(WindowKeeper.shouldRedirect("a/.B", "android.intent.action.MAIN", launcher, null, b), "launcher tap on a freeform app");
        check(!WindowKeeper.shouldRedirect("a/.B", "android.intent.action.MAIN", launcher, null, null), "apps not left in freeform open normally");
        check(!WindowKeeper.shouldRedirect("a/.B", "android.intent.action.VIEW", launcher, null, b), "other actions untouched");
        check(!WindowKeeper.shouldRedirect("a/.B", "android.intent.action.MAIN", null, null, b), "no launcher category untouched");
        String call = WindowKeeper.CALL_SCREEN;
        check(WindowKeeper.shouldRedirect(call, "android.intent.action.MAIN", null, null, b), "call screen left in freeform");
        check(!WindowKeeper.shouldRedirect(call, "android.intent.action.MAIN", null, null, null), "call screen not left in freeform");
        check(!WindowKeeper.shouldRedirect(call, "android.intent.action.VIEW", null, null, b), "call screen, other action untouched");
        check(WindowKeeper.isCallScreen(call), "stock InCallActivity");
        check(WindowKeeper.isCallScreen(WindowKeeper.CALL_PENDING), "stock CallPendingActivity");
        check(WindowKeeper.isCallScreen("com.google.android.dialer/com.android.incallui.InCallActivity"), "google dialer InCallActivity");
        check(!WindowKeeper.isCallScreen("com.android.dialer/.main.impl.MainActivity"), "dialer main activity is not call screen");
        check(!WindowKeeper.isCallScreen(null), "null is not call screen");
        check(CallNotifListener.shouldSuppress("com.android.dialer", "phone_incoming_call"), "suppress incoming call banner");
        check(!CallNotifListener.shouldSuppress("com.android.dialer", "phone_missed_call"), "keep missed call notifications");
        check(!CallNotifListener.shouldSuppress("com.android.dialer", "phone_ongoing_call"), "keep ongoing call notifications");
        check(!CallNotifListener.shouldSuppress("com.other.app", "phone_incoming_call"), "ignore other packages");

        String store = "dev.local.v2xcapture/.MainActivity 811 43 1850 572\ngarbage line\nbad/.X 1 2 three 4\n";
        java.util.Map<String, int[]> m = WindowKeeper.parse(store);
        check(m.size() == 1 && java.util.Arrays.equals(m.get("dev.local.v2xcapture/.MainActivity"), new int[]{811, 43, 1850, 572}),
                "store parses valid lines and skips bad ones");
        check(WindowKeeper.parse(WindowKeeper.format(m)).keySet().equals(m.keySet()), "store round-trips");
        check(WindowKeeper.parse("").isEmpty(), "empty store");
        // The country code goes into a root shell, so only these shapes may pass.
        check(Switcher.validCountry("US") && Switcher.validCountry("00") && Switcher.validCountry(""), "valid codes");
        check(!Switcher.validCountry("us") && !Switcher.validCountry("U") && !Switcher.validCountry("USA")
                && !Switcher.validCountry("U;") && !Switcher.validCountry("US\n"), "rejects anything else");
        check(Switcher.validTtl("") && Switcher.validTtl("1") && Switcher.validTtl("65") && Switcher.validTtl("255"), "valid TTLs");
        check(!Switcher.validTtl("0") && !Switcher.validTtl("256") && !Switcher.validTtl("-1")
                && !Switcher.validTtl("65;id") && !Switcher.validTtl("abc"), "rejects bad TTLs");
        System.out.println("LockWatchTest OK");
    }

    static java.util.Map<Integer, String> car(String power, String lock, String driverDoor, String anyDoor,
                                               String driverPresent, String occupants) {
        return java.util.Map.of(CarEvents.POWER, power, CarEvents.LOCK, lock, CarEvents.DRIVER_DOOR, driverDoor,
                CarEvents.ANY_DOOR, anyDoor, CarEvents.DRIVER_PRESENT, driverPresent, CarEvents.OCCUPANTS, occupants);
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
