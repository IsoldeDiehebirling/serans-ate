// SPDX-License-Identifier: Apache-2.0
// Java adaptation of Shizuku's PairingContext from AdbPairingClient.kt.
package moe.shizuku.manager.adb;

import java.io.Closeable;
import java.io.IOException;

public final class PairingContext implements Closeable {
    static {
        System.loadLibrary("adb");
    }

    private long context;

    public PairingContext(byte[] password) throws IOException {
        context = nativeConstructor(true, password);
        if (context == 0) {
            throw new IOException("Unable to initialize local pairing");
        }
    }

    public byte[] message() {
        return nativeMsg(context);
    }

    public boolean initializeCipher(byte[] message) {
        return nativeInitCipher(context, message);
    }

    public byte[] encrypt(byte[] message) {
        return nativeEncrypt(context, message);
    }

    public byte[] decrypt(byte[] message) {
        return nativeDecrypt(context, message);
    }

    @Override
    public void close() {
        if (context != 0) {
            nativeDestroy(context);
            context = 0;
        }
    }

    private static native long nativeConstructor(boolean client, byte[] password);
    private native byte[] nativeMsg(long pointer);
    private native boolean nativeInitCipher(long pointer, byte[] message);
    private native byte[] nativeEncrypt(long pointer, byte[] message);
    private native byte[] nativeDecrypt(long pointer, byte[] message);
    private native void nativeDestroy(long pointer);
}
