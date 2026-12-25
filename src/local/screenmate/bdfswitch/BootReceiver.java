package local.screenmate.bdfswitch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starts the daemon if a feature is on, and re-applies the saved calibration file (a reboot drops the overlay). */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        String choice = Switcher.saved(c);
        boolean watch = !Switcher.features(c).isEmpty();
        if ("stock".equals(choice) && !watch) return; // nothing to do
        PendingResult done = goAsync();
        new Thread(() -> {
            try {
                // adbd may not be accepting yet; retry for ~40 s (background broadcasts get 60 s).
                for (int i = 0; i < 8; i++) {
                    try {
                        // Safe to repeat on a retry: it restarts the single daemon instance.
                        if (watch) Log.i("bdfswitch", "boot watcher: " + Switcher.startWatch(c, 0).trim());
                        // Stock needs no apply: the modem already loaded the stock file at boot.
                        if (!"stock".equals(choice)) {
                            Log.i("bdfswitch", "boot apply " + choice + ": " + Switcher.startApply(c, choice, 0).trim());
                        }
                        return;
                    } catch (Exception e) {
                        Log.w("bdfswitch", "boot apply attempt " + (i + 1) + " failed: " + e);
                        Thread.sleep(5000);
                    }
                }
            } catch (InterruptedException ignored) {
            } finally {
                done.finish();
            }
        }).start();
    }
}
