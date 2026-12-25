import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import local.screenmate.bdfswitch.Adb;

/**
 * Desktop check of the Adb client, using the Mac's already-authorised ~/.android/adbkey:
 *  1. our public-key encoding must equal adb's own ~/.android/adbkey.pub;
 *  2. connect to the Screenmate and run a root shell command.
 * Usage: java -cp out AdbTest <host> <port>
 */
public class AdbTest {
    public static void main(String[] a) throws Exception {
        Path home = Path.of(System.getProperty("user.home"), ".android");
        String pem = Files.readString(home.resolve("adbkey")).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey priv = (RSAPrivateCrtKey) kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(new RSAPublicKeySpec(priv.getModulus(), priv.getPublicExponent()));

        String ours = Adb_publicKey(pub);
        String theirs = Files.readString(home.resolve("adbkey.pub")).trim().split(" ")[0];
        if (!ours.equals(theirs)) throw new AssertionError("public key encoding differs from adbkey.pub");
        System.out.println("PASS public key encoding matches ~/.android/adbkey.pub");

        try (Adb adb = new Adb(a[0], Integer.parseInt(a[1]), new KeyPair(pub, priv), "bdfswitch-test", 0)) {
            String outp = adb.shell("id -u; getprop ro.product.model; echo done");
            System.out.print(outp);
            if (!outp.startsWith("0\n") || !outp.trim().endsWith("done")) throw new AssertionError("unexpected shell output");
            System.out.println("PASS authenticated and ran a root shell command");
            String second = adb.shell("echo second-stream");
            if (!second.trim().equals("second-stream")) throw new AssertionError("second stream failed: " + second);
            System.out.println("PASS second command on the same connection");
        }
    }

    // Adb.publicKeyString is package-private; reach it reflectively from this test.
    static String Adb_publicKey(RSAPublicKey pk) throws Exception {
        var m = Adb.class.getDeclaredMethod("publicKeyString", RSAPublicKey.class);
        m.setAccessible(true);
        return (String) m.invoke(null, pk);
    }
}
