package tech.bitzero.screenmatetweaks;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** Applies a WLAN calibration file by running a root script through the screen's own adbd (127.0.0.1:5555). */
final class Switcher {
    static final String[] CHOICES = {"stock", "111", "10e", "203"};
    static final String DIR = "/data/local/tmp";
    static final String KEY_NAME = "tweaks@screenmate";

    // Same steps as wifi/bdf_try.sh: bind-mount the chosen board file over bdwlan.bin, then restart the
    // modem (remoteproc2 = mss), which hosts the WLAN firmware, so it reloads it. Nothing is written to flash.
    static final String SCRIPT = """
            #!/system/bin/sh
            # Installed by the Screenmate Tweaks app. Usage: sh bdfswitch.sh <stock|111|10e|203>
            IMG=/vendor/firmware_mnt/image
            MSS=/sys/class/remoteproc/remoteproc2
            PIDF=/data/local/tmp/bdfswitch.pid
            C=$1
            echo "$(date +%T) request: $C"
            if [ -f $PIDF ] && kill -0 "$(cat $PIDF)" 2>/dev/null; then echo "ERROR another switch is running"; exit 1; fi
            echo $$ > $PIDF
            trap 'rm -f $PIDF' EXIT
            case "$C" in stock|111|10e|203) ;; *) echo "ERROR unknown choice '$C'"; exit 1;; esac
            grep -q remoteproc-mss $MSS/name || { echo "ERROR remoteproc2 is not the modem"; exit 1; }
            [ "$C" = stock ] || [ -f $IMG/bdwlan.$C ] || { echo "ERROR no $IMG/bdwlan.$C"; exit 1; }
            while grep -q " $IMG/bdwlan.bin " /proc/mounts; do
              umount $IMG/bdwlan.bin || { echo "ERROR could not remove the old overlay"; exit 1; }
            done
            if [ "$C" != stock ]; then
              mkdir -p /data/local/tmp/bdf
              cp $IMG/bdwlan.$C /data/local/tmp/bdf/bdwlan.bin && chmod 444 /data/local/tmp/bdf/bdwlan.bin &&
                chcon u:object_r:firmware_file:s0 /data/local/tmp/bdf/bdwlan.bin &&
                mount --bind /data/local/tmp/bdf/bdwlan.bin $IMG/bdwlan.bin || { echo "ERROR overlay failed"; exit 1; }
            fi
            want=$(xxd -s 12 -l 1 -p $IMG/bdwlan.bin)
            ver() { dmesg | grep 'Board id:' | tail -1 | sed -n 's/.*Board version: \\([0-9a-f]*\\) .*/\\1/p'; }
            cur=$(ver)
            if [ "$cur" = "$want" ]; then echo "$(date +%T) OK $C already loaded (Board version $cur)"; exit 0; fi
            echo "$(date +%T) restarting the modem: Wi-Fi and LTE drop for about 10 s"
            before=$(dmesg | grep -c 'Board id:')
            echo stop > $MSS/state; sleep 3; echo start > $MSS/state
            sleep 2; [ "$(cat $MSS/state)" = running ] || echo start > $MSS/state
            n=0
            while [ "$(dmesg | grep -c 'Board id:')" -le "$before" ] && [ $n -lt 45 ]; do sleep 2; n=$((n+1)); done
            got=$(ver)
            if [ "$got" = "$want" ]; then echo "$(date +%T) OK Wi-Fi firmware loaded $C (Board version $got)"
            else echo "$(date +%T) ERROR expected Board version $want, firmware reports '${got:-nothing}'"; exit 1; fi
            """;

    // Keeps one LockWatch running and restarts it if it dies. mksh opens exec'd fds close-on-exec, so the lock
    // fd has to be handed to flock explicitly (9>&9). The APK path is looked up each time; it changes on update.
    // Arguments are the daemon's features ("bt", "btlog", "connect=…", "disconnect=…", "btretry", "windows", "callui").
    // shortcut: lockwatch.log is never rotated (it only gets a line per state change); add rotation if it grows.
    static final String WATCH_SCRIPT = """
            #!/system/bin/sh
            # Installed by the Screenmate Tweaks app. Runs the car lock watcher / window keeper, one instance.
            # Stop: kill $(cat /data/local/tmp/lockwatch.pid); pkill -f '[a-z][.]LockWatch'
            exec >> /data/local/tmp/lockwatch.log 2>&1
            exec 9>> /data/local/tmp/lockwatch.lock
            flock -n 9 9>&9 || exit 0
            echo $$ > /data/local/tmp/lockwatch.pid
            while true; do
              APK=""
              for u in 10 0; do
                APK=$(pm path --user $u tech.bitzero.screenmatetweaks 2>/dev/null | sed -n 's/^package://p' | head -1)
                [ -n "$APK" ] && break
              done
              if [ -z "$APK" ]; then
                echo "$(date '+%m-%d %T') ERROR: APK path not found for tech.bitzero.screenmatetweaks (checked users 10, 0)"
              else
                app_process -cp "$APK" / tech.bitzero.screenmatetweaks.LockWatch "$@"
                echo "$(date '+%m-%d %T') watcher exited ($?), restarting in 10 s"
              fi
              sleep 10
            done
            """;

    // Loop shell first (by pid: a pkill -f on its name would also match the shell running this command), then
    // the daemon ("[.]" keeps pkill from matching itself). Waits for the old loop so its flock is free.
    // The pattern also matches a daemon left by the app's old packages (local.screenmate.bdfswitch, .tweaks).
    static final String STOP_WATCH = "P=" + DIR + "/lockwatch.pid; [ -f $P ] && kill $(cat $P) 2>/dev/null; "
            + "pkill -f '[a-z][.]LockWatch'; "
            + "n=0; while [ -f $P ] && kill -0 $(cat $P) 2>/dev/null && [ $n -lt 25 ]; do sleep 0.2; n=$((n+1)); done; "
            + "rm -f $P; ";

    /** Daemon features from the switches, all off by default; empty means it shouldn't run. */
    static String features(Context c) {
        boolean bt = prefs(c).getBoolean("lockwatch", false);
        return ((bt ? "bt " : "") + (bt && prefs(c).getBoolean("lockwatchlog", false) ? "btlog " : "")
                + (bt ? "connect=" + mode(c, "btconnect", LockWatch.CONNECT_MODES) + " " : "")
                + (bt ? "disconnect=" + mode(c, "btdisconnect", LockWatch.DISCONNECT_MODES) + " " : "")
                + (bt && prefs(c).getBoolean("btretry", false) ? "btretry " : "")
                + (prefs(c).getBoolean("windows", false) ? "windows " : "")
                + (prefs(c).getBoolean("calloverlay", false) ? "callui" : "")).trim();
    }

    /**
     * Restarts the daemon with the current switches, or just stops it when all are off. Also grants or
     * withdraws the call overlay's app-ops: MANAGE_ONGOING_CALLS makes Telecom bind CallOverlay,
     * SYSTEM_ALERT_WINDOW lets it draw.
     */
    static String startWatch(Context c, int authWaitMs) throws Exception {
        String f = features(c);
        boolean callOn = prefs(c).getBoolean("calloverlay", false);
        String mode = callOn ? "allow" : "default";
        int userId = android.os.Process.myUid() / 100000;
        String pkg = c.getPackageName();
        String listener = pkg + "/" + pkg + ".CallNotifListener";
        String ops = "for op in MANAGE_ONGOING_CALLS SYSTEM_ALERT_WINDOW; do appops set --user "
                + userId + " " + pkg + " $op " + mode + "; done; "
                + "cmd notification " + (callOn ? "allow_listener " : "disallow_listener ")
                + listener + " " + userId + " 2>/dev/null; ";
        return shell(c, ops + STOP_WATCH + (f.isEmpty() ? "echo stopped"
                : detachedCommand(WATCH_SCRIPT, DIR + "/lockwatch.sh", f, "/dev/null")), authWaitMs);
    }

    static String country(Context c) {
        return prefs(c).getString("country", "");
    }

    /** Two letters, "00" (world mode), or empty to stop forcing one. Checked because it goes into a root shell. */
    static boolean validCountry(String cc) {
        return cc.matches("[A-Z]{2}|00|");
    }

    static String ttl(Context c) {
        return prefs(c).getString("ttl", "");
    }

    /** Empty (default 64) or 1..255. Checked because it goes into a root shell. */
    static boolean validTtl(String s) {
        if (s.isEmpty()) return true;
        if (!s.matches("[0-9]{1,3}")) return false;
        int n = Integer.parseInt(s);
        return n >= 1 && n <= 255;
    }

    /** Sets IPv4 default TTL and IPv6 hop_limit on all interfaces (empty resets to 64). In-memory only; re-applied at boot. */
    static String setTtl(Context c, String ttl, int authWaitMs) throws Exception {
        if (!validTtl(ttl)) throw new IllegalArgumentException("bad ttl " + ttl);
        String val = ttl.isEmpty() ? "64" : String.valueOf(Integer.parseInt(ttl));
        return shell(c, "sysctl -w net.ipv4.ip_default_ttl=" + val + " >/dev/null; "
                + "for f in /proc/sys/net/ipv6/conf/*/hop_limit; do echo " + val + " > \"$f\" 2>/dev/null; done; "
                + "echo \"TTL: IPv4=$(cat /proc/sys/net/ipv4/ip_default_ttl), "
                + "IPv6 default=$(cat /proc/sys/net/ipv6/conf/default/hop_limit)\"", authWaitMs);
    }

    /**
     * Forces the Wi-Fi country code (or stops forcing it), then restarts Wi-Fi so the hotspot's 5 GHz channels
     * follow. Scanning-always-on would keep the radio up through the restart, so it's off for that and restored.
     * The override lives in memory only, which is why the boot receiver applies it again.
     */
    static String setCountry(Context c, String cc, int authWaitMs) throws Exception {
        if (!validCountry(cc)) throw new IllegalArgumentException("bad country code " + cc);
        return shell(c, "cmd wifi force-country-code " + (cc.isEmpty() ? "disabled" : "enabled " + cc) + "; "
                + "if cmd wifi status | grep -q 'Wifi is enabled'; then "
                + "S=$(settings get global wifi_scan_always_enabled); cmd wifi set-scan-always-available disabled; "
                + "cmd wifi set-wifi-enabled disabled; sleep 2; cmd wifi set-wifi-enabled enabled; "
                + "[ \"$S\" = 1 ] && cmd wifi set-scan-always-available enabled; fi; "
                + "echo \"Wi-Fi country: $(cmd wifi get-country-code | sed 's/.*= //')\"", authWaitMs);
    }

    /** The saved mode, or the default (first) one; only known modes reach the root shell. */
    static String mode(Context c, String key, java.util.List<String> modes) {
        String m = prefs(c).getString(key, modes.get(0));
        return modes.contains(m) ? m : modes.get(0);
    }

    static boolean valid(String choice) {
        return Arrays.asList(CHOICES).contains(choice);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tweaks", Context.MODE_PRIVATE);
    }

    static String saved(Context c) {
        String s = prefs(c).getString("choice", "stock");
        return valid(s) ? s : "stock";
    }

    /** The app's own adb key, created on first use and kept in app-private storage. */
    static synchronized KeyPair key(Context c) throws Exception {
        File priv = new File(c.getFilesDir(), "adbkey"), pub = new File(c.getFilesDir(), "adbkey.x509");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (priv.exists() && pub.exists()) {
            return new KeyPair(kf.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(pub.toPath()))),
                    kf.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(priv.toPath()))));
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        Files.write(priv.toPath(), kp.getPrivate().getEncoded());
        Files.write(pub.toPath(), kp.getPublic().getEncoded());
        return kp;
    }

    static String shell(Context c, String command, int authWaitMs) throws Exception {
        try (Adb adb = new Adb("127.0.0.1", 5555, key(c), KEY_NAME, authWaitMs)) {
            return adb.shell(command);
        }
    }

    /** Installs the script and starts it detached, so the modem restart doesn't depend on this app staying alive. */
    static String startApply(Context c, String choice, int authWaitMs) throws Exception {
        if (!valid(choice)) throw new IllegalArgumentException("unknown choice " + choice);
        return shell(c, detachedCommand(SCRIPT, DIR + "/bdfswitch.sh", choice, DIR + "/bdfswitch.log"), authWaitMs);
    }

    /**
     * Shell command that writes the script and runs it in the background. adbd hangs up the shell as soon as
     * this command returns, which killed the child before nohup could ignore SIGHUP; ignoring HUP in the parent
     * first makes the child immune from the moment it forks.
     */
    static String detachedCommand(String script, String path, String args, String log) {
        String b64 = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
        return "echo " + b64 + " | base64 -d > " + path + " && trap '' HUP && "
                + "(nohup sh " + path + " " + args + " < /dev/null > " + log + " 2>&1 &) && echo started";
    }

    /** Last switch log plus the Board version the WLAN firmware reported most recently. */
    static String status(Context c, int authWaitMs) throws Exception {
        return shell(c, "cat " + DIR + "/bdfswitch.log 2>/dev/null; echo '--'; "
                + "dmesg | grep 'Board id:' | tail -1 | sed 's/.*event: //'; "
                + "grep -q ' /vendor/firmware_mnt/image/bdwlan.bin ' /proc/mounts && echo 'overlay: mounted' || echo 'overlay: none (stock)'",
                authWaitMs);
    }

    /** Full diagnostic snapshot (watcher process, app-ops, settings, lockwatch.log, app logcat) for bug reports. */
    static String diagnostics(Context c, int authWaitMs) throws Exception {
        String ver = "?";
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            ver = pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Exception ignored) { }
        int userId = android.os.Process.myUid() / 100000;
        String pkg = c.getPackageName();
        String header = "=== Screenmate Tweaks " + ver + " ===\n"
                + "Configured features: " + (features(c).isEmpty() ? "(none)" : features(c)) + "\n"
                + "Wi-Fi BDF: " + saved(c) + ", country: " + (country(c).isEmpty() ? "(auto)" : country(c))
                + ", TTL: " + (ttl(c).isEmpty() ? "(default)" : ttl(c)) + "\n";
        String body = shell(c,
                "echo 'OS: '$(getprop ro.build.display.id)' / '$(getprop ro.build.fingerprint); "
                + "echo 'Shell id: '$(id); "
                + "echo 'APK (u" + userId + "): '$(pm path --user " + userId + " " + pkg + " 2>/dev/null | head -1); "
                + "echo 'APK (u0): '$(pm path --user 0 " + pkg + " 2>/dev/null | head -1); "
                + "echo '--- Watcher process ---'; "
                + "ps -A -o PID,UID,ARGS 2>/dev/null | grep '[a-z][.]LockWatch' || echo '(not running)'; "
                + "echo '--- App-ops (user " + userId + ") ---'; "
                + "for op in MANAGE_ONGOING_CALLS SYSTEM_ALERT_WINDOW; do "
                + "echo \"$op: $(appops get --user " + userId + " " + pkg + " $op 2>&1 | tr '\\n' ' ')\"; done; "
                + "echo \"notif_listeners: $(settings get --user " + userId + " secure enabled_notification_listeners 2>/dev/null)\"; "
                + "echo '--- btstate / windows ---'; "
                + "echo \"btstate: $(cat " + DIR + "/btstate.txt 2>/dev/null || echo none)\"; "
                + "cat " + DIR + "/windows.txt 2>/dev/null || echo '(no freeform windows saved)'; "
                + "echo '--- lockwatch.log (last 120 lines) ---'; "
                + "tail -n 120 " + DIR + "/lockwatch.log 2>/dev/null || echo '(no lockwatch.log)'; "
                + "echo '--- logcat (tweaks, last 40 lines) ---'; "
                + "logcat -d -v time -s tweaks:V 2>/dev/null | tail -n 40",
                authWaitMs);
        return header + body;
    }

    /** Saves the diagnostic text to /sdcard/Download so users without a share target can still pull it. */
    static String saveDiagnostics(Context c, String text, int authWaitMs) throws Exception {
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        String out = "/sdcard/Download/screenmate-tweaks-log.txt";
        return shell(c, "mkdir -p /sdcard/Download && echo " + b64 + " | base64 -d > " + out
                + " && echo 'Saved to " + out + "'", authWaitMs);
    }
}
