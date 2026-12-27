package local.aygobridge;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * The password exchange behind Android's Wireless debugging pairing code: SPAKE2 over edwards25519,
 * compatible with BoringSSL's spake25519.cc, which adbd uses. Written from that source.
 *
 * BigInteger does not run in constant time. The code is valid once, for as long as Android shows
 * it, and the exchange stays on the phone, so timing is of no use to anyone here.
 */
final class Spake2 {
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    static final BigInteger ORDER = BigInteger.ONE.shiftLeft(252)
        .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger EIGHT = BigInteger.valueOf(8);

    static final Point BASE = decode(hex("5866666666666666666666666666666666666666666666666666666666666666"));
    private static final Point M = decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"));
    private static final Point N = decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"));

    // Both names include the closing zero byte, as in adb's pairing_auth.cpp.
    private static final byte[] CLIENT = "adb pair client\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SERVER = "adb pair server\0".getBytes(StandardCharsets.US_ASCII);

    /** A point in extended coordinates: x = X/Z, y = Y/Z, xy = T/Z. */
    static final class Point {
        final BigInteger x, y, z, t;
        Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) { this.x = x; this.y = y; this.z = z; this.t = t; }

        Point add(Point o) {
            BigInteger a = y.subtract(x).multiply(o.y.subtract(o.x)).mod(P);
            BigInteger b = y.add(x).multiply(o.y.add(o.x)).mod(P);
            BigInteger c = t.multiply(o.t).mod(P).multiply(D).shiftLeft(1).mod(P);
            BigInteger d = z.multiply(o.z).shiftLeft(1).mod(P);
            BigInteger e = b.subtract(a), f = d.subtract(c), g = d.add(c), h = b.add(a);
            return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P));
        }

        Point negate() { return new Point(P.subtract(x).mod(P), y, z, P.subtract(t).mod(P)); }

        Point times(BigInteger n) {
            Point sum = new Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);
            for (int i = n.bitLength() - 1; i >= 0; i--) {
                sum = sum.add(sum);
                if (n.testBit(i)) sum = sum.add(this);
            }
            return sum;
        }

        byte[] encode() {
            BigInteger inverse = z.modInverse(P);
            byte[] out = littleEndian(y.multiply(inverse).mod(P), 32);
            if (x.multiply(inverse).mod(P).testBit(0)) out[31] |= (byte) 0x80;
            return out;
        }
    }

    static Point decode(byte[] encoded) {
        if (encoded.length != 32) throw new IllegalArgumentException("Not a point");
        byte[] copy = encoded.clone();
        boolean odd = (copy[31] & 0x80) != 0;
        copy[31] &= 0x7f;
        BigInteger y = number(copy).mod(P), square = y.multiply(y).mod(P);
        BigInteger u = square.subtract(BigInteger.ONE).mod(P), v = D.multiply(square).add(BigInteger.ONE).mod(P);
        BigInteger want = u.multiply(v.modInverse(P)).mod(P);
        BigInteger x = want.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (!x.multiply(x).mod(P).equals(want))
            x = x.multiply(BigInteger.valueOf(2).modPow(P.shiftRight(2), P)).mod(P);
        if (!x.multiply(x).mod(P).equals(want)) throw new IllegalArgumentException("Not a point on the curve");
        if (x.testBit(0) != odd) x = P.subtract(x).mod(P);
        return new Point(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private final boolean client;
    private final BigInteger secret, password;
    private final byte[] passwordHash, message;

    Spake2(boolean client, byte[] password) throws GeneralSecurityException {
        this.client = client;
        byte[] random = new byte[64];
        new SecureRandom().nextBytes(random);
        // A multiple of eight clears any small-order part of the other side's point.
        secret = number(random).mod(ORDER).multiply(EIGHT);
        passwordHash = MessageDigest.getInstance("SHA-512").digest(password);
        // BoringSSL adds multiples of the order until this is a multiple of eight too.
        BigInteger scalar = number(passwordHash).mod(ORDER);
        for (int bit = 0; bit < 3; bit++) if (scalar.testBit(bit)) scalar = scalar.add(ORDER.shiftLeft(bit));
        this.password = scalar;
        message = BASE.times(secret).add((client ? M : N).times(scalar)).encode();
    }

    byte[] message() { return message.clone(); }

    /** The 64-byte key, which matches the other side's only when both used the same password. */
    byte[] key(byte[] theirs) throws GeneralSecurityException {
        Point masked = decode(theirs);
        byte[] shared = masked.add((client ? N : M).times(password).negate()).times(secret).encode();
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (byte[] part : new byte[][]{CLIENT, SERVER, client ? message : theirs, client ? theirs : message, shared, passwordHash}) {
            byte[] length = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(part.length).array();
            all.write(length, 0, length.length);
            all.write(part, 0, part.length);
        }
        return MessageDigest.getInstance("SHA-512").digest(all.toByteArray());
    }

    /** Unsigned little-endian bytes of a fixed length. */
    static byte[] littleEndian(BigInteger n, int length) {
        byte[] big = n.toByteArray(), out = new byte[length];
        for (int i = 0; i < big.length; i++) {
            int at = big.length - 1 - i;
            if (at < length) out[at] = big[i];
            else if (big[i] != 0) throw new IllegalArgumentException("Number too large");
        }
        return out;
    }

    private static BigInteger number(byte[] littleEndian) {
        byte[] big = new byte[littleEndian.length];
        for (int i = 0; i < big.length; i++) big[i] = littleEndian[big.length - 1 - i];
        return new BigInteger(1, big);
    }

    static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

}
