package local.aygobridge;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.Files;
import java.security.*;
import java.util.Arrays;
import java.util.Base64;

/** The parts of the on-phone debugging link that can run off the phone. */
final class AdbCheck {
    static void run() throws Exception {
        curve();
        exchange("123456", "123456", true);
        exchange("123456", "123457", false);
        key();
    }

    private static void curve() throws Exception {
        // From the comment in BoringSSL's spake25519.cc.
        Spake2.Point m = Spake2.decode(Spake2.hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"));
        ProtocolCheck.check(m.x.equals(new BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232")));
        ProtocolCheck.check(m.y.equals(new BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")));
        Spake2.Point n = Spake2.decode(Spake2.hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"));
        ProtocolCheck.check(n.x.equals(new BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424")));
        // The order times the base point is the neutral point, y = 1.
        byte[] one = new byte[32];
        one[0] = 1;
        ProtocolCheck.check(Arrays.equals(Spake2.BASE.times(Spake2.ORDER).encode(), one));
    }

    /** Plays adbd's side as in pairing_connection.cpp. */
    private static void exchange(String here, String there, boolean works) throws Exception {
        byte[] line = "test key\0".getBytes("US-ASCII");
        PipedInputStream phone = new PipedInputStream(40000), app = new PipedInputStream(40000);
        PipedOutputStream toPhone = new PipedOutputStream(phone), toApp = new PipedOutputStream(app);
        byte[][] got = new byte[1][];
        Thread adbd = new Thread(() -> {
            try (toApp; DataInputStream in = new DataInputStream(phone)) {
                Spake2 spake = new Spake2(false, there.getBytes("US-ASCII"));
                AdbPairing.send(toApp, AdbPairing.MESSAGE, spake.message());
                byte[] secret = AdbPairing.secret(spake.key(AdbPairing.receive(in, AdbPairing.MESSAGE)));
                got[0] = AdbPairing.crypt(javax.crypto.Cipher.DECRYPT_MODE, secret, AdbPairing.receive(in, AdbPairing.PEER));
                AdbPairing.send(toApp, AdbPairing.PEER, AdbPairing.crypt(javax.crypto.Cipher.ENCRYPT_MODE, secret, new byte[AdbPairing.PEER_SIZE]));
            } catch (IOException | GeneralSecurityException refused) { }
        });
        adbd.start();
        boolean paired = true;
        try {
            AdbPairing.exchange(new DataInputStream(app), toPhone, new Spake2(true, here.getBytes("US-ASCII")), line);
        } catch (AdbPairing.WrongCode wrong) {
            paired = false;
        }
        adbd.join(10000);
        ProtocolCheck.check(paired == works && (got[0] != null) == works);
        if (works) ProtocolCheck.check(got[0].length == AdbPairing.PEER_SIZE && got[0][0] == 0
            && Arrays.equals(Arrays.copyOfRange(got[0], 1, 1 + line.length), line));
    }

    private static void key() throws Exception {
        File file = new File(Files.createTempDirectory("adbkey").toFile(), "key");
        AdbKey key = AdbKey.load(file);
        ProtocolCheck.check(AdbKey.load(file).open.equals(key.open));
        key.certificate().verify(key.open);
        ProtocolCheck.check(key.certificate().getPublicKey().equals(key.open));
        byte[] token = new byte[20];
        new SecureRandom().nextBytes(token);
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initVerify(key.open);
        s.update(Spake2.hex("3021300906052b0e03021a05000414"));
        s.update(token);
        ProtocolCheck.check(s.verify(key.sign(token)));
        String line = new String(key.line(), "US-ASCII");
        ProtocolCheck.check(line.endsWith(" AygoBridge\0") && Base64.getDecoder().decode(line.split(" ")[0]).length == 524);
        Files.delete(file.toPath());
        Files.delete(file.getParentFile().toPath());
    }
}
