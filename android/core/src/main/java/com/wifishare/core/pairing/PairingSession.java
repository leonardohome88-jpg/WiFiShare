package com.wifishare.core.pairing;

/** Estado visible de una vinculación (entrante o saliente). */
public final class PairingSession {
    public enum State { CONNECTING, AWAITING_REVEAL, PENDING, ACCEPTED, PAIRED, REJECTED, EXPIRED, FAILED, CANCELLED }

    public final String id;          // pairingId (en las salientes, el que asignó el otro extremo)
    public final boolean incoming;
    public volatile State state;
    public volatile String peerDeviceId, peerName, peerPlatform, peerModel, peerPubKey, peerFingerprint, peerHost;
    public volatile int peerPort;
    public volatile String sas;           // código de 6 dígitos a comparar
    public volatile boolean viaQr;        // la huella se verificó con el QR: no hace falta comparar
    public volatile boolean localConfirmed;
    public volatile String error;
    public final long createdAt = System.currentTimeMillis();

    // Material interno
    byte[] z, nonceA, nonceB, commit, masterKey;

    PairingSession(String id, boolean incoming) {
        this.id = id;
        this.incoming = incoming;
        this.state = State.CONNECTING;
    }

    public boolean finished() {
        return state == State.PAIRED || state == State.REJECTED || state == State.EXPIRED
                || state == State.FAILED || state == State.CANCELLED;
    }

    /** "123 456" para mostrar. */
    public String sasDisplay() { return sas == null ? "" : sas.substring(0, 3) + " " + sas.substring(3); }
}
