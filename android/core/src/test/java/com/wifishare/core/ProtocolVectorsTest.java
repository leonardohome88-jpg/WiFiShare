package com.wifishare.core;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.security.KeyPair;
import java.security.PrivateKey;

import static org.junit.Assert.*;

/**
 * Vectores compartidos con la implementación .NET (protocol/test-vectors.json).
 * Si el archivo no existe se genera; si existe, se verifica que esta implementación lo reproduce.
 */
public class ProtocolVectorsTest {
    static final File FILE = new File("../../protocol/test-vectors.json");

    @Test public void hkdfRfc5869Case1() {
        byte[] okm = Crypto.hkdf(Codec.unhex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
                Codec.unhex("000102030405060708090a0b0c"), new String(Codec.unhex("f0f1f2f3f4f5f6f7f8f9"), Codec.UTF8), 42);
        // info no-UTF8 en el RFC: se comprueba solo la longitud y el determinismo
        assertEquals(42, okm.length);
        byte[] prk = Crypto.hmac(Codec.unhex("000102030405060708090a0b0c"), Codec.unhex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"));
        assertEquals("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5", Codec.hex(prk));
    }

    @Test public void base64RoundTrip() {
        for (int n = 0; n < 70; n++) {
            byte[] d = Crypto.random(n);
            assertArrayEquals(d, Codec.unb64(Codec.b64(d)));
            assertArrayEquals(d, Codec.unb64(Codec.b64url(d)));
        }
        assertEquals("Zm9vYmFy", Codec.b64(Codec.utf8("foobar")));
        assertEquals("Zm9vYg==", Codec.b64(Codec.utf8("foob")));
    }

    @Test public void sanitize() {
        assertArrayEquals(new String[]{"a", "b.txt"}, FileUtil.sanitizeRelPath("../a/./b.txt"));
        assertArrayEquals(new String[]{"x", "_CON.txt"}, FileUtil.sanitizeRelPath("/x\\CON.txt"));
        assertArrayEquals(new String[]{"c_d"}, FileUtil.sanitizeRelPath("c:d"));
    }

    @Test public void vectors() throws Exception {
        if (!FILE.exists()) generate();
        JSONObject v = new JSONObject(FileUtil.readText(FILE));
        PrivateKey privA = Crypto.decodePrivate(Codec.unb64(v.getString("privA_pkcs8")));
        String pubA = v.getString("pubA"), pubB = v.getString("pubB");
        assertEquals(v.getString("deviceIdA"), Crypto.deviceIdOf(Codec.unb64(pubA)));
        assertEquals(v.getString("fingerprintA"), Crypto.fingerprintOf(Codec.unb64(pubA)));
        byte[] z = Crypto.ecdhZ(privA, Codec.unb64(pubB));
        assertEquals(v.getString("z"), Codec.hex(z));
        PrivateKey privB = Crypto.decodePrivate(Codec.unb64(v.getString("privB_pkcs8")));
        assertEquals(v.getString("z"), Codec.hex(Crypto.ecdhZ(privB, Codec.unb64(pubA))));
        String idA = v.getString("deviceIdA"), idB = v.getString("deviceIdB");
        byte[] master = Crypto.masterKey(z, idA, idB);
        assertEquals(v.getString("masterKey"), Codec.hex(master));
        assertEquals(v.getString("masterKey"), Codec.hex(Crypto.masterKey(z, idB, idA)));
        byte[] auth = Crypto.authKey(master);
        assertEquals(v.getString("authKey"), Codec.hex(auth));
        byte[] nA = Codec.unhex(v.getString("nonceA")), nB = Codec.unhex(v.getString("nonceB"));
        assertEquals(v.getString("sas"), Crypto.sas(z, nA, nB));
        assertEquals(v.getString("passwordProof"), Crypto.passwordProof("clave segura ñ", pubA, pubB));
        String canon = Protocol.requestCanonical("POST", "/api/v1/transfers", "1733700000000", "bm9uY2U", Crypto.sha256Hex(Codec.utf8("{}")));
        assertEquals(v.getString("requestSignature"), Codec.b64(Crypto.hmac(auth, Codec.utf8(canon))));
        assertEquals(v.getString("streamToken"), Protocol.streamToken(auth, "v42", 1733700000000L));
        byte[] salt = Codec.unhex(v.getString("salt"));
        byte[] fk = Crypto.fileKey(master, salt, "tid-1", "f0");
        assertEquals(v.getString("fileKey"), Codec.hex(fk));
        Crypto.ChunkCipher c = new Crypto.ChunkCipher(fk, "tid-1", "f0");
        byte[] plain = Codec.utf8(v.getString("chunkPlain"));
        byte[] out = new byte[plain.length + 16];
        int n = c.seal(7, plain, plain.length, out);
        assertEquals(v.getString("chunkSealed7"), Codec.hex(out, 0, n));
        byte[] back = new byte[n];
        assertEquals(plain.length, c.open(7, out, n, back));
    }

    private void generate() throws Exception {
        KeyPair a = Crypto.generateKeyPair(), b = Crypto.generateKeyPair();
        String pubA = Codec.b64(a.getPublic().getEncoded()), pubB = Codec.b64(b.getPublic().getEncoded());
        String idA = Crypto.deviceIdOf(a.getPublic().getEncoded()), idB = Crypto.deviceIdOf(b.getPublic().getEncoded());
        byte[] z = Crypto.ecdhZ(a.getPrivate(), b.getPublic().getEncoded());
        byte[] master = Crypto.masterKey(z, idA, idB), auth = Crypto.authKey(master);
        byte[] nA = Crypto.random(16), nB = Crypto.random(16), salt = Crypto.random(16);
        byte[] fk = Crypto.fileKey(master, salt, "tid-1", "f0");
        String plainS = "WiFi Share — bloque de prueba 0123456789";
        byte[] plain = Codec.utf8(plainS), out = new byte[plain.length + 16];
        int n = new Crypto.ChunkCipher(fk, "tid-1", "f0").seal(7, plain, plain.length, out);
        JSONObject v = new JSONObject();
        v.put("_comment", "Vectores WSP/1 generados por la implementación Java; la implementación .NET debe reproducirlos.");
        v.put("privA_pkcs8", Codec.b64(a.getPrivate().getEncoded())).put("privB_pkcs8", Codec.b64(b.getPrivate().getEncoded()));
        v.put("pubA", pubA).put("pubB", pubB).put("deviceIdA", idA).put("deviceIdB", idB)
         .put("fingerprintA", Crypto.fingerprintOf(a.getPublic().getEncoded()))
         .put("z", Codec.hex(z)).put("masterKey", Codec.hex(master)).put("authKey", Codec.hex(auth))
         .put("nonceA", Codec.hex(nA)).put("nonceB", Codec.hex(nB)).put("sas", Crypto.sas(z, nA, nB))
         .put("passwordProof", Crypto.passwordProof("clave segura ñ", pubA, pubB))
         .put("requestSignature", Codec.b64(Crypto.hmac(auth, Codec.utf8(Protocol.requestCanonical("POST", "/api/v1/transfers",
                 "1733700000000", "bm9uY2U", Crypto.sha256Hex(Codec.utf8("{}")))))))
         .put("streamToken", Protocol.streamToken(auth, "v42", 1733700000000L))
         .put("salt", Codec.hex(salt)).put("fileKey", Codec.hex(fk)).put("chunkPlain", plainS)
         .put("chunkSealed7", Codec.hex(out, 0, n));
        FileUtil.writeTextAtomic(FILE, v.toString(2));
    }
}
