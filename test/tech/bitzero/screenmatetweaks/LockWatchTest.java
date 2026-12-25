package tech.bitzero.screenmatetweaks;

/**
 * Plain-JVM checks for LockWatch's signal parsing and disconnect rule (no device needed).
 * Usage: java -ea -cp <classes>:<android.jar>:<test> tech.bitzero.screenmatetweaks.LockWatchTest
 */
public class LockWatchTest {
    public static void main(String[] a) {
        // Real get_signal output captured from the screen on 2026-12-24.
        String out = "VCSEC_authenticationWithMac 04b7 | 7c e2 c5 74 90 00 5f c5 | 858ms ago\n  VCSEC_vehicleLockStatus2: 5\n";
        check(LockWatch.value(out, "VCSEC_vehicleLockStatus2").equals("5"), "parses the value line");
        check(LockWatch.value("UI_odo not found\n", "UI_odo").equals("?"), "missing signal reads as ?");
        check(LockWatch.value("  DI_gearX: 3\n  DI_gear: 1\n", "DI_gear").equals("1"), "no prefix match on longer names");

        long retry = LockWatch.RETRY_MS;
        check(LockWatch.shouldDisconnect("5", true, retry), "walk-away locked + connected -> disconnect");
        check(!LockWatch.shouldDisconnect("15", true, retry), "driving lock (15) never disconnects");
        for (String l : new String[]{"2", "8", "12"}) check(LockWatch.shouldDisconnect(l, true, retry), "lock " + l + " from outside -> disconnect");
        check(!LockWatch.shouldDisconnect("10", true, retry), "touchscreen lock (10) never disconnects");
        check(!LockWatch.shouldDisconnect("5", false, retry), "nothing to do when the phone is off");
        check(!LockWatch.shouldDisconnect("5", true, retry - 1), "rate-limited between attempts");
        check(!LockWatch.shouldDisconnect("?", true, retry), "unknown lock state does nothing");

        check(LockWatch.POWER_OFF.equals("1") && !LockWatch.POWER_OFF.equals("2"), "only power 1 is off, not idle (2)");
        check(LockWatch.shouldReconnect(LockWatch.POWERED_ON.contains("2"), true), "idle (2) after our disconnect -> reconnect");
        check(LockWatch.shouldReconnect(LockWatch.POWERED_ON.contains("3"), true), "on (3) after our disconnect -> reconnect");
        check(!LockWatch.shouldReconnect(LockWatch.POWERED_ON.contains("?"), true), "unknown power never reconnects");

        check(LockWatch.shouldReconnect("4", true), "walk-up unlock after our disconnect -> reconnect");
        check(LockWatch.shouldReconnect("14", true), "any unlocked value reconnects");
        check(!LockWatch.shouldReconnect("4", false), "never connects a phone we didn't disconnect");
        check(!LockWatch.shouldReconnect("12", true), "app lock after walk-away keeps it off");
        check(!LockWatch.shouldReconnect("15", true), "driving lock is not an unlock");
        check(!LockWatch.shouldReconnect("?", true), "unknown does nothing");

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

        String store = "dev.local.v2xcapture/.MainActivity 811 43 1850 572\ngarbage line\nbad/.X 1 2 three 4\n";
        java.util.Map<String, int[]> m = WindowKeeper.parse(store);
        check(m.size() == 1 && java.util.Arrays.equals(m.get("dev.local.v2xcapture/.MainActivity"), new int[]{811, 43, 1850, 572}),
                "store parses valid lines and skips bad ones");
        check(WindowKeeper.parse(WindowKeeper.format(m)).keySet().equals(m.keySet()), "store round-trips");
        check(WindowKeeper.parse("").isEmpty(), "empty store");
        System.out.println("LockWatchTest OK");
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
