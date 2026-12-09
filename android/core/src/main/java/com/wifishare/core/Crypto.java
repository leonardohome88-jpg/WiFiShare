package com.wifishare.core;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Primitivas criptográficas del protocolo WSP/1 (ver docs/PROTOCOL.md §2, §5, §6, §7). */
public final class Crypto {
    private Crypto() {}

    private static final SecureRandom RNG = new SecureRandom();

    public static byte[] random(int n) {
        byte[] b = new byte[n];
        synchronized (RNG) { RNG.nextBytes(b); }
        return b;
    }

    public static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    public static byte[] sha256(byte[] data) { return sha256().digest(data); }

    public static String sha256Hex(byte[] data) { return Codec.hex(sha256(data)); }

    public static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    /** HKDF-SHA256 (RFC 5869). Una sal vacía equivale a 32 ceros. */
    public static byte[] hkdf(byte[] ikm, byte[] salt, String info, int len) {
        if (salt == null || salt.length == 0) salt = new byte[32];
        byte[] prk = hmac(salt, ikm);
        byte[] infoB = Codec.utf8(info);
        byte[] out = new byte[len];
        byte[] t = new byte[0];
        int pos = 0;
        for (int i = 1; pos < len; i++) {
            byte[] in = new byte[t.length + infoB.length + 1];
            System.arraycopy(t, 0, in, 0, t.length);
            System.arraycopy(infoB, 0, in, t.length, infoB.length);
            in[in.length - 1] = (byte) i;
            t = hmac(prk, in);
            int n = Math.min(t.length, len - pos);
            System.arraycopy(t, 0, out, pos, n);
            pos += n;
        }
        return out;
    }

    /** Comparación en tiempo constante. */
    public static boolean equal(byte[] a, byte[] b) { return MessageDigest.isEqual(a, b); }

    // ---------- Claves EC P-256 ----------

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"), RNG);
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    public static PublicKey decodePublic(byte[] spki) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
    }

    public static PrivateKey decodePrivate(byte[] pkcs8) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    /** Z = SHA-256(coordenada X del secreto ECDH). */
    public static byte[] ecdhZ(PrivateKey mine, byte[] theirSpki) throws GeneralSecurityException {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(mine);
        ka.doPhase(decodePublic(theirSpki), true);
        return sha256(ka.generateSecret());
    }

    public static String deviceIdOf(byte[] spki) { return Codec.hex(sha256(spki), 0, 16); }

    public static String fingerprintOf(byte[] spki) {
        String h = Codec.hex(sha256(spki), 0, 8).toUpperCase(java.util.Locale.ROOT);
        return h.substring(0, 4) + "-" + h.substring(4, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16);
    }

    // ---------- Derivación de claves del vínculo ----------

    public static byte[] masterKey(byte[] z, String idA, String idB) {
        String lo = idA.compareTo(idB) <= 0 ? idA : idB;
        String hi = lo.equals(idA) ? idB : idA;
        return hkdf(z, Codec.utf8(lo + "|" + hi), "WS1 master", 32);
    }

    public static byte[] authKey(byte[] masterKey) { return hkdf(masterKey, null, "WS1 auth", 32); }

    public static byte[] fileKey(byte[] masterKey, byte[] salt, String transferId, String fileId) {
        return hkdf(masterKey, salt, "WS1 file|" + transferId + "|" + fileId, 32);
    }

    public static String sas(byte[] z, byte[] nonceA, byte[] nonceB) {
        byte[] h = hkdf(z, Codec.concat(nonceA, nonceB), "WS1 sas", 4);
        long v = ((long) (h[0] & 0xff) << 24) | ((h[1] & 0xff) << 16) | ((h[2] & 0xff) << 8) | (h[3] & 0xff);
        String s = String.valueOf(v % 1000000L);
        while (s.length() < 6) s = "0" + s;
        return s;
    }

    public static String passwordProof(String password, String pubKeyA, String pubKeyB) {
        byte[] k = sha256(Codec.utf8(password));
        return Codec.b64(hmac(k, Codec.utf8("WS1-PW\n" + pubKeyA + "\n" + pubKeyB)));
    }

    // ---------- AES-256-GCM por bloques ----------

    public static byte[] chunkNonce(long index) {
        byte[] n = new byte[12];
        System.arraycopy(Codec.u64be(index), 0, n, 4, 8);
        return n;
    }

    public static byte[] chunkAad(String transferId, String fileId, long index) {
        return Codec.utf8(transferId + "|" + fileId + "|" + index);
    }

    /** Cifrador reutilizable por archivo para no crear objetos por bloque. */
    public static final class ChunkCipher {
        private final SecretKeySpec key;
        private final String transferId, fileId;
        private final Cipher cipher;

        public ChunkCipher(byte[] fileKey, String transferId, String fileId) {
            this.key = new SecretKeySpec(fileKey, "AES");
            this.transferId = transferId;
            this.fileId = fileId;
            try { this.cipher = Cipher.getInstance("AES/GCM/NoPadding"); }
            catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        }

        /** Cifra {@code len} bytes de {@code in} en {@code out}; devuelve len + 16. */
        public int seal(long index, byte[] in, int len, byte[] out) throws GeneralSecurityException {
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, chunkNonce(index)));
            cipher.updateAAD(chunkAad(transferId, fileId, index));
            return cipher.doFinal(in, 0, len, out, 0);
        }

        /** Descifra y autentica; lanza excepción si el bloque fue alterado. */
        public int open(long index, byte[] in, int len, byte[] out) throws GeneralSecurityException {
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, chunkNonce(index)));
            cipher.updateAAD(chunkAad(transferId, fileId, index));
            return cipher.doFinal(in, 0, len, out, 0);
        }
    }
}
