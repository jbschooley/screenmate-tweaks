package local.screenmate.bdfswitch;

/**
 * Plain-JVM checks for LockWatch's signal parsing and disconnect rule (no device needed).
 * Usage: java -ea -cp <classes>:<android.jar>:<test> local.screenmate.bdfswitch.LockWatchTest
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
        check(!LockWatch.shouldDisconnect("2", true, retry), "other locks are only logged for now");
        check(!LockWatch.shouldDisconnect("5", false, retry), "nothing to do when the phone is off");
        check(!LockWatch.shouldDisconnect("5", true, retry - 1), "rate-limited between attempts");
        check(!LockWatch.shouldDisconnect("?", true, retry), "unknown lock state does nothing");

        check(LockWatch.shouldReconnect("4", true), "walk-up unlock after our disconnect -> reconnect");
        check(LockWatch.shouldReconnect("14", true), "any unlocked value reconnects");
        check(!LockWatch.shouldReconnect("4", false), "never connects a phone we didn't disconnect");
        check(!LockWatch.shouldReconnect("12", true), "app lock after walk-away keeps it off");
        check(!LockWatch.shouldReconnect("15", true), "driving lock is not an unlock");
        check(!LockWatch.shouldReconnect("?", true), "unknown does nothing");

        System.out.println("LockWatchTest OK");
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
