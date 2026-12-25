package tech.bitzero.screenmatetweaks;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * Regression test for the app's detached launch: runs Switcher.detachedCommand (the exact command the app sends)
 * with a harmless script that outlives the adb stream, then checks it finished.
 * Uses the Mac's authorised ~/.android/adbkey. Usage: java -cp <classes>:<android.jar>:<test> ... DetachTest <host>
 */
public class DetachTest {
    public static void main(String[] a) throws Exception {
        Path h = Path.of(System.getProperty("user.home"), ".android");
        String pem = Files.readString(h.resolve("adbkey")).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey pr = (RSAPrivateCrtKey) kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        KeyPair kp = new KeyPair(kf.generatePublic(new RSAPublicKeySpec(pr.getModulus(), pr.getPublicExponent())), pr);

        String dir = "/data/local/tmp", script = "echo \"start $1\"\nsleep 4\necho \"finished $1\"\n";
        try (Adb adb = new Adb(a[0], 5555, kp, "detach-test", 0)) {
            String out = adb.shell(Switcher.detachedCommand(script, dir + "/detach_test.sh", "ok", dir + "/detach_test.log"));
            if (!out.trim().equals("started")) throw new AssertionError("launch output: " + out);
        } // stream closed right away, as in the app
        Thread.sleep(7000);
        try (Adb adb = new Adb(a[0], 5555, kp, "detach-test", 0)) {
            String log = adb.shell("cat " + dir + "/detach_test.log; rm -f " + dir + "/detach_test.sh " + dir + "/detach_test.log");
            if (!log.contains("finished ok")) throw new AssertionError("background script was killed; log: " + log);
            System.out.println("PASS detached script outlived the adb stream:\n" + log.trim());
        }
    }
}
