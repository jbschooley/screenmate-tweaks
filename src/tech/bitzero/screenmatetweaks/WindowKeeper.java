package tech.bitzero.screenmatetweaks;

import android.app.ActivityOptions;
import android.app.IActivityController;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Makes apps the user left in freeform reopen in freeform, where they were.
 *
 * This build saves each task's windowing mode and bounds but never applies them on launch: its
 * DesktopModeLaunchParamsModifier wipes the saved params when desktop mode is off (see NOTES.md).
 * Launch ActivityOptions are not affected, so this keeps its own record (polled from the task list)
 * and, as the system's activity controller, cancels a launcher tap on a recorded app and relaunches
 * it with freeform + bounds options. Runs inside the LockWatch daemon as uid 1000.
 */
final class WindowKeeper extends IActivityController.Stub {
    static final int FREEFORM = 5, ACTIVITY_TYPE_STANDARD = 1;
    static final long OWN_LAUNCH_MS = 5000;
    // The call screen is started by the dialer (InCallActivity.getIntent: MAIN, no category), not a launcher.
    // Its extras are lost in the relaunch: show_dialpad (keypad on return), new_outgoing_call (dismiss the
    // keyguard; drop a call with no valid account) and for_full_screen_intent (a no-op in this build).
    static final String CALL_SCREEN = "com.android.dialer/com.android.incallui.InCallActivity";
    static final String CALL_PENDING = "com.android.dialer/com.android.incallui.callpending.CallPendingActivity";
    static final int CALL_SCREEN_FLAGS = 0x10040000; // NEW_TASK | NO_USER_ACTION, as getIntent sets
    // The call overlay's request for the full call screen (see ShowCallScreen).
    static final String SHOW_CALL_SCREEN = "tech.bitzero.screenmatetweaks/.ShowCallScreen";

    // component (flattenToShortString) -> {left, top, right, bottom}; present = left in freeform.
    final Map<String, int[]> freeform = new ConcurrentHashMap<>();
    private final FileChannel store;
    private final Object atm;
    private final Method getTasks, startActivityAsUser;
    private final int user;
    private final boolean redirect, hideCallScreen;
    private final ExecutorService launcher = Executors.newSingleThreadExecutor();
    private volatile String ownLaunch;
    private volatile long ownLaunchAt;

    /**
     * store: opened read/write by the root shell side before the uid drop, so it stays writable.
     * redirect: reopen freeform apps in freeform. hideCallScreen: the call overlay shows calls instead.
     */
    WindowKeeper(FileChannel store, boolean redirect, boolean hideCallScreen) throws Exception {
        this.store = store;
        this.redirect = redirect;
        this.hideCallScreen = hideCallScreen;
        atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        getTasks = find(atm, "getTasks", 4);
        startActivityAsUser = find(atm, "startActivityAsUser", 12);
        user = (Integer) Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null);
        freeform.putAll(parse(read()));
        LockWatch.log("windows: " + freeform.size() + " freeform apps remembered, user " + user
                + ", redirect=" + redirect + ", hideCallScreen=" + hideCallScreen);
        find(atm, "setActivityController", 2).invoke(atm, this, false);
        LockWatch.log("windows: activity controller installed");
    }

    static boolean isCallScreen(String key) {
        return CALL_SCREEN.equals(key) || CALL_PENDING.equals(key)
                || (key != null && (key.endsWith("/com.android.incallui.InCallActivity")
                || key.endsWith("/com.android.incallui.callpending.CallPendingActivity")));
    }

    private void logAsync(String msg) {
        launcher.execute(() -> LockWatch.log(msg));
    }

    // ---- activity controller. system_server calls these holding its global lock: no blocking work,
    // no calls back into the system, and never throw (an exception would surface in system_server).

    @Override public boolean activityStarting(Intent intent, String pkg) {
        try {
            ComponentName c = intent.getComponent();
            String key = c != null ? c.flattenToShortString() : null;
            boolean dialerRelated = hideCallScreen && (isCallScreen(key)
                    || (pkg != null && pkg.contains("dialer"))
                    || (key != null && key.contains("InCall")));
            if (key == null) {
                if (dialerRelated) logAsync("callui: allow (no component) pkg=" + pkg + " action=" + intent.getAction());
                return true;
            }
            if (key.equals(ownLaunch) && SystemClock.uptimeMillis() - ownLaunchAt < OWN_LAUNCH_MS) {
                ownLaunch = null;
                if (dialerRelated) logAsync("callui: allow (own launch) " + key);
                return true;
            }
            if (key.equals(SHOW_CALL_SCREEN)) { // the overlay's expand button: open the real one
                ComponentName call = ComponentName.unflattenFromString(CALL_SCREEN);
                int[] cb = redirect ? freeform.get(CALL_SCREEN) : null;
                ownLaunch = CALL_SCREEN;
                ownLaunchAt = SystemClock.uptimeMillis();
                launcher.execute(() -> {
                    LockWatch.log("callui: expand requested -> opening " + CALL_SCREEN);
                    relaunch(call, cb);
                });
                return false;
            }
            if (hideCallScreen && isCallScreen(key)) {
                logAsync("callui: blocked " + key + " (pkg=" + pkg + ", action=" + intent.getAction() + ")");
                return false;
            }
            if (dialerRelated) {
                logAsync("callui: allow " + key + " (pkg=" + pkg + ", action=" + intent.getAction() + ")");
            }
            if (!redirect) return true;
            int[] b = freeform.get(key);
            if (!shouldRedirect(key, intent.getAction(), intent.getCategories(), intent.getData(), b)) return true;
            ownLaunch = key;
            ownLaunchAt = SystemClock.uptimeMillis();
            launcher.execute(() -> relaunch(c, b));
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    // The remaining callbacks return the values that mean "carry on normally" (checked in services.jar).
    @Override public boolean activityResuming(String pkg) { return true; }
    @Override public boolean appCrashed(String p, int pid, String s, String l, long t, String st) { return true; }
    @Override public int appEarlyNotResponding(String p, int pid, String a) { return 0; }
    @Override public int appNotResponding(String p, int pid, String s) { return 0; }
    @Override public int systemNotResponding(String msg) { return -1; }

    /**
     * Only plain launcher taps, whose filter-only intent (the controller never sees extras) can be
     * rebuilt exactly, and the call screen. Anything else, such as a deep link, goes through untouched.
     */
    static boolean shouldRedirect(String component, String action, Set<String> categories, Uri data, int[] bounds) {
        return bounds != null && Intent.ACTION_MAIN.equals(action) && data == null
                && (CALL_SCREEN.equals(component) || categories != null && categories.contains(Intent.CATEGORY_LAUNCHER));
    }

    private void relaunch(ComponentName c, int[] b) {
        String key = c.flattenToShortString();
        Intent i = CALL_SCREEN.equals(key)
                ? new Intent(Intent.ACTION_MAIN).setComponent(c).addFlags(CALL_SCREEN_FLAGS)
                : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(c)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (b != null) try {
            ActivityOptions o = ActivityOptions.makeBasic().setLaunchBounds(new Rect(b[0], b[1], b[2], b[3]));
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, FREEFORM);
            int rc = start(i, o.toBundle());
            LockWatch.log("windows: open " + key + " freeform at " + bounds(b) + " -> " + rc);
            if (rc >= 0) return;
        } catch (Throwable t) {
            LockWatch.log("windows: freeform open of " + key + " failed: " + t);
        }
        // The tap was cancelled, so the app must still open: fall back to a plain launch (also the way to
        // open the call screen when it has no freeform bounds).
        try {
            ownLaunch = key;
            ownLaunchAt = SystemClock.uptimeMillis();
            LockWatch.log("windows: plain open " + key + " -> " + start(i, null));
        } catch (Throwable t) {
            LockWatch.log("windows: plain open of " + key + " failed: " + t);
        }
    }

    private int start(Intent i, android.os.Bundle options) throws Exception {
        return (Integer) startActivityAsUser.invoke(atm, null, "android", null, i, null, null, null, 0, 0,
                null, options, user);
    }

    /** Called from the daemon loop: record the current freeform apps and their bounds. */
    void poll() throws Exception {
        if (!redirect) return;
        boolean changed = false;
        for (Object t : (List<?>) getTasks.invoke(atm, 100, false, false, -1)) {
            // Key by the component the launcher sends (baseIntent). realActivity is the alias target, e.g.
            // Settings/.Settings starts .homepage.SettingsHomepageActivity, which would never match a tap.
            Intent base = (Intent) field(t, "baseIntent");
            ComponentName real = base != null && base.getComponent() != null
                    ? base.getComponent() : (ComponentName) field(t, "realActivity");
            if (real == null || (Integer) field(t, "userId") != user) continue;
            Object wc = Configuration.class.getField("windowConfiguration").get(field(t, "configuration"));
            if ((Integer) wc.getClass().getMethod("getActivityType").invoke(wc) != ACTIVITY_TYPE_STANDARD) continue;
            int mode = (Integer) wc.getClass().getMethod("getWindowingMode").invoke(wc);
            String key = real.flattenToShortString();
            if (mode == FREEFORM) {
                Rect r = (Rect) wc.getClass().getMethod("getBounds").invoke(wc);
                int[] b = {r.left, r.top, r.right, r.bottom};
                if (!java.util.Arrays.equals(b, freeform.put(key, b))) {
                    LockWatch.log("windows: remember " + key + " freeform at " + bounds(b));
                    changed = true;
                }
            } else if (mode == 1 && freeform.remove(key) != null) { // 1 = fullscreen
                LockWatch.log("windows: forget " + key + " (fullscreen)");
                changed = true;
            }
        }
        if (changed) write(format(freeform));
    }

    // ---- store: one line per app, "component left top right bottom"

    static Map<String, int[]> parse(String text) {
        Map<String, int[]> m = new TreeMap<>();
        for (String line : text.split("\n")) {
            String[] p = line.trim().split(" ");
            if (p.length != 5) continue;
            try {
                m.put(p[0], new int[]{Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Integer.parseInt(p[3]), Integer.parseInt(p[4])});
            } catch (NumberFormatException ignored) { }
        }
        return m;
    }

    static String format(Map<String, int[]> m) {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, int[]> e : new TreeMap<>(m).entrySet()) {
            int[] b = e.getValue();
            s.append(e.getKey()).append(' ').append(b[0]).append(' ').append(b[1]).append(' ')
                    .append(b[2]).append(' ').append(b[3]).append('\n');
        }
        return s.toString();
    }

    private String read() throws IOException {
        ByteBuffer buf = ByteBuffer.allocate((int) store.size());
        store.read(buf, 0);
        return new String(buf.array(), StandardCharsets.UTF_8);
    }

    private void write(String text) throws IOException {
        store.truncate(0);
        store.write(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), 0);
        store.force(true); // the car cuts power without warning
    }

    static String bounds(int[] b) {
        return b[0] + "," + b[1] + "-" + b[2] + "," + b[3];
    }

    private static Object field(Object o, String name) throws Exception {
        return o.getClass().getField(name).get(o);
    }

    private static Method find(Object o, String name, int params) throws NoSuchMethodException {
        for (Method m : o.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == params) return m;
        }
        throw new NoSuchMethodException(name + "/" + params);
    }
}
