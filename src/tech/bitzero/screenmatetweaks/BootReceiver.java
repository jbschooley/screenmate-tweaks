package tech.bitzero.screenmatetweaks;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * At boot: starts the daemon if a feature is on, forces the saved Wi-Fi country code, and re-applies the saved
 * calibration file (a reboot drops the overlay and the country code). After an app update: restarts the daemon only, since the old one keeps running the old APK's code.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction());
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        // An update leaves the overlay mounted, and re-applying it would restart the modem for nothing.
        String choice = boot ? Switcher.saved(c) : "stock";
        String country = boot ? Switcher.country(c) : ""; // an update keeps the in-memory override too
        String ttl = boot ? Switcher.ttl(c) : "";
        boolean watch = !Switcher.features(c).isEmpty();
        if ("stock".equals(choice) && !watch && country.isEmpty() && ttl.isEmpty()) return; // nothing to do
        PendingResult done = goAsync();
        new Thread(() -> {
            try {
                // adbd may not be accepting yet; retry for ~40 s (background broadcasts get 60 s).
                for (int i = 0; i < 8; i++) {
                    try {
                        // Safe to repeat on a retry: it restarts the single daemon instance.
                        if (watch) Log.i("tweaks", "boot watcher: " + Switcher.startWatch(c, 0).trim());
                        if (!country.isEmpty()) Log.i("tweaks", "boot " + Switcher.setCountry(c, country, 0).trim());
                        if (!ttl.isEmpty()) Log.i("tweaks", "boot " + Switcher.setTtl(c, ttl, 0).trim());
                        // Stock needs no apply: the modem already loaded the stock file at boot.
                        if (!"stock".equals(choice)) {
                            Log.i("tweaks", "boot apply " + choice + ": " + Switcher.startApply(c, choice, 0).trim());
                        }
                        return;
                    } catch (Exception e) {
                        Log.w("tweaks", "boot apply attempt " + (i + 1) + " failed: " + e);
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
