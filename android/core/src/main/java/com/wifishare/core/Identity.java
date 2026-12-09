package com.wifishare.core;

import org.json.JSONObject;

import java.io.File;
import java.security.KeyPair;
import java.security.PrivateKey;

/** Identidad criptográfica persistente del dispositivo (EC P-256). */
public final class Identity {
    public final String deviceId;
    public final String pubKeyB64;
    public final byte[] spki;
    public final String fingerprint;
    final PrivateKey privateKey;

    private Identity(byte[] spki, PrivateKey priv) {
        this.spki = spki;
        this.pubKeyB64 = Codec.b64(spki);
        this.deviceId = Crypto.deviceIdOf(spki);
        this.fingerprint = Crypto.fingerprintOf(spki);
        this.privateKey = priv;
    }

    /** Carga la identidad de {@code file} o la crea la primera vez. */
    public static Identity loadOrCreate(File file) throws Exception {
        if (file.exists()) {
            JSONObject o = new JSONObject(FileUtil.readText(file));
            byte[] spki = Codec.unb64(o.getString("pub"));
            PrivateKey priv = Crypto.decodePrivate(Codec.unb64(o.getString("priv")));
            return new Identity(spki, priv);
        }
        KeyPair kp = Crypto.generateKeyPair();
        JSONObject o = new JSONObject();
        o.put("pub", Codec.b64(kp.getPublic().getEncoded()));
        o.put("priv", Codec.b64(kp.getPrivate().getEncoded()));
        FileUtil.writeTextAtomic(file, o.toString());
        return new Identity(kp.getPublic().getEncoded(), kp.getPrivate());
    }

    public byte[] ecdhZ(String theirPubB64) throws Exception {
        return Crypto.ecdhZ(privateKey, Codec.unb64(theirPubB64));
    }
}
