package tech.bitzero.screenmatetweaks;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * Suppresses the stock dialer's incoming-call heads-up banner while CallOverlay is enabled.
 *
 * The dialer's phone_incoming_call channel is locked as a default-app channel (importance 4) and posted as
 * an ongoing foreground-service notification, so channel edits and cancelNotification() are ignored; snoozing
 * it dismisses the banner while leaving missed-call and voicemail notifications untouched.
 */
public class CallNotifListener extends NotificationListenerService {
    private static final long SNOOZE_MS = 60_000L;

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !Switcher.prefs(this).getBoolean("calloverlay", false)) return;
        String pkg = sbn.getPackageName();
        Notification n = sbn.getNotification();
        if (pkg == null || n == null) return;
        if (!shouldSuppress(pkg, n.getChannelId())) return;
        try {
            snoozeNotification(sbn.getKey(), SNOOZE_MS);
            cancelNotification(sbn.getKey());
            Log.i("tweaks", "call notif suppressed: " + sbn.getKey() + " channel=" + n.getChannelId());
        } catch (Throwable t) {
            Log.w("tweaks", "call notif suppress failed: " + sbn.getKey(), t);
        }
    }

    static boolean shouldSuppress(String pkg, String channelId) {
        return ("com.android.dialer".equals(pkg) || "com.google.android.dialer".equals(pkg))
                && "phone_incoming_call".equals(channelId);
    }
}
