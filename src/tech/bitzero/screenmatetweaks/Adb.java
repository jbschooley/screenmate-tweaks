package tech.bitzero.screenmatetweaks;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;

/**
 * Minimal ADB client: TCP transport, RSA key auth, one shell command per stream.
 * Protocol: AOSP packages/modules/adb/protocol.txt. The Screenmate's adbd runs shells as root.
 */
public final class Adb implements AutoCloseable {
    static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    static final int VERSION = 0x01000001, MAXDATA = 256 * 1024;
    static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;
    // DER prefix of a SHA-1 DigestInfo; adbd verifies the 20-byte token as if it were a SHA-1 digest.
    static final byte[] SHA1_PREFIX = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private final Socket sock;
    private final DataInputStream in;
    private final OutputStream out;
    private int nextLocalId = 1;

    private static final class Msg { int cmd, a0, a1; byte[] data; }

    /**
     * Connects and authenticates. If the key isn't authorised yet, sends the public key and waits up to
     * authWaitMs for someone to tap "Allow" on the screen (pass 0 to fail fast instead).
     */
    public Adb(String host, int port, KeyPair key, String keyName, int authWaitMs)
            throws IOException, GeneralSecurityException {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, port), 5000);
        sock.setSoTimeout(10000);
        in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
        out = new BufferedOutputStream(sock.getOutputStream());
        send(CNXN, VERSION, MAXDATA, "host::\0".getBytes(StandardCharsets.US_ASCII));
        boolean sentSignature = false, sentPublicKey = false;
        while (true) {
            Msg m = recv();
            if (m.cmd == CNXN) break;
            if (m.cmd != AUTH || m.a0 != AUTH_TOKEN) throw new IOException("unexpected adb message " + Integer.toHexString(m.cmd));
            if (!sentSignature) {
                send(AUTH, AUTH_SIGNATURE, 0, sign(key.getPrivate(), m.data));
                sentSignature = true;
            } else if (!sentPublicKey && authWaitMs > 0) {
                send(AUTH, AUTH_RSAPUBLICKEY, 0, (publicKeyString((RSAPublicKey) key.getPublic()) + " " + keyName + "\0")
                        .getBytes(StandardCharsets.US_ASCII));
                sentPublicKey = true;
                sock.setSoTimeout(authWaitMs); // waiting on a human
            } else {
                throw new IOException("adb key not authorised on this device");
            }
        }
        sock.setSoTimeout(60000);
    }

    /** Runs one command through the "shell:" service and returns its combined output. */
    public String shell(String command) throws IOException {
        int local = nextLocalId++, remote = 0;
        send(OPEN, local, 0, ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        while (true) {
            Msg m = recv();
            if (m.a1 != local) continue; // not our stream
            if (m.cmd == OKAY) {
                remote = m.a0;
            } else if (m.cmd == WRTE) {
                result.write(m.data);
                send(OKAY, local, m.a0, null);
            } else if (m.cmd == CLSE) {
                if (remote != 0) send(CLSE, local, remote, null);
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    @Override public void close() {
        try { sock.close(); } catch (IOException ignored) { }
    }

    private void send(int cmd, int a0, int a1, byte[] data) throws IOException {
        if (data == null) data = new byte[0];
        int sum = 0;
        for (byte b : data) sum += b & 0xff;
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(a0).putInt(a1).putInt(data.length).putInt(sum).putInt(~cmd);
        out.write(h.array());
        out.write(data);
        out.flush();
    }

    private Msg recv() throws IOException {
        byte[] hb = new byte[24];
        in.readFully(hb);
        ByteBuffer h = ByteBuffer.wrap(hb).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt(); m.a0 = h.getInt(); m.a1 = h.getInt();
        int len = h.getInt();
        h.getInt(); // checksum: not checked, adbd >= 0x01000001 doesn't require it
        if (h.getInt() != ~m.cmd) throw new IOException("bad adb header magic");
        if (len < 0 || len > 1024 * 1024) throw new IOException("bad adb payload length " + len);
        m.data = new byte[len];
        in.readFully(m.data);
        return m;
    }

    /** PKCS#1 v1.5 signature of the token treated as a SHA-1 digest (what adbd's RSA_verify expects). */
    static byte[] sign(PrivateKey key, byte[] token) throws GeneralSecurityException {
        int k = 256; // 2048-bit key
        if (token.length != 20) throw new GeneralSecurityException("adb token must be 20 bytes, got " + token.length);
        byte[] block = new byte[k];
        Arrays.fill(block, (byte) 0xff);
        block[0] = 0x00;
        block[1] = 0x01;
        int t = k - SHA1_PREFIX.length - token.length;
        block[t - 1] = 0x00;
        System.arraycopy(SHA1_PREFIX, 0, block, t, SHA1_PREFIX.length);
        System.arraycopy(token, 0, block, t + SHA1_PREFIX.length, token.length);
        Cipher c = Cipher.getInstance("RSA/ECB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        return c.doFinal(block);
    }

    /** adb's public key format: base64 of the mincrypt RSAPublicKey struct (little-endian words). */
    static String publicKeyString(RSAPublicKey pk) {
        BigInteger n = pk.getModulus();
        int words = n.bitLength() / 32;
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + words * 8 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words).putInt(n0inv.intValue());
        for (int i = 0; i < words; i++) b.putInt(n.shiftRight(32 * i).intValue());
        for (int i = 0; i < words; i++) b.putInt(rr.shiftRight(32 * i).intValue());
        b.putInt(pk.getPublicExponent().intValue());
        return Base64.getEncoder().encodeToString(b.array());
    }
}
