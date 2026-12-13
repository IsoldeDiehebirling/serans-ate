// SPDX-License-Identifier: Apache-2.0
// Local ADB identity and Android public-key encoding adapted from Shizuku's AdbKey.kt.
package local.seransate;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.conscrypt.Conscrypt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;
import javax.security.auth.x500.X500Principal;

final class WirelessAdbIdentity {
    private static final String KEY_ALIAS = "serans-wireless-adb-wrap";
    private static final String PREFS = "serans_wireless_adb";
    private static final String KEY = "identity";
    private static final String BOOT = "paired_boot";
    private static final String WAS_PAIRED = "was_paired";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final byte[] AAD = "serans-local-adb-rsa".getBytes(StandardCharsets.US_ASCII);

    private final RSAPrivateCrtKey privateKey;
    private final RSAPublicKey publicKey;
    private final X509Certificate certificate;

    private WirelessAdbIdentity(RSAPrivateCrtKey key) throws GeneralSecurityException {
        privateKey = key;
        publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
        certificate = createCertificate();
    }

    static WirelessAdbIdentity create() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return new WirelessAdbIdentity((RSAPrivateCrtKey) generator.generateKeyPair().getPrivate());
    }

    static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static boolean wasPaired(Context context) {
        return prefs(context).getBoolean(WAS_PAIRED, false);
    }

    static void invalidateCredential(Context context) {
        prefs(context).edit().remove(KEY).remove(BOOT).apply();
    }

    static boolean hasCredential(Context context, int boot) {
        SharedPreferences state = prefs(context);
        if (boot < 0 || state.getInt(BOOT, -1) != boot) {
            if (state.contains(KEY)) {
                state.edit().remove(KEY).remove(BOOT).apply();
            }
            return false;
        }
        return state.contains(KEY);
    }

    static WirelessAdbIdentity load(Context context, int boot) throws GeneralSecurityException, IOException {
        if (!hasCredential(context, boot)) {
            throw new IOException("Pairing is not available for this boot");
        }
        byte[] wrapped = Base64.decode(prefs(context).getString(KEY, ""), Base64.NO_WRAP);
        if (wrapped.length <= 12) {
            throw new IOException("Invalid local pairing credential");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), new GCMParameterSpec(128, wrapped, 0, 12));
        cipher.updateAAD(AAD);
        byte[] encoded = cipher.doFinal(wrapped, 12, wrapped.length - 12);
        try {
            return new WirelessAdbIdentity((RSAPrivateCrtKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(encoded)));
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
    }

    void save(Context context, int boot) throws GeneralSecurityException, IOException {
        if (boot < 0 || bootCount(context) != boot) {
            throw new IOException("Cannot save pairing across a boot boundary");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey());
        cipher.updateAAD(AAD);
        byte[] encoded = privateKey.getEncoded();
        byte[] wrapped;
        try {
            wrapped = concatenate(cipher.getIV(), cipher.doFinal(encoded));
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
        if (!prefs(context).edit().putString(KEY, Base64.encodeToString(wrapped, Base64.NO_WRAP))
                .putBoolean(WAS_PAIRED, true).putInt(BOOT, boot).commit()) {
            throw new IOException("Cannot save local pairing credential");
        }
    }

    byte[] protocolPublicKey() {
        BigInteger modulus = publicKey.getModulus();
        BigInteger word = BigInteger.ONE.shiftLeft(32);
        BigInteger r = BigInteger.ONE.shiftLeft(2048);
        ByteBuffer output = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        output.putInt(64).putInt(modulus.modInverse(word).negate().intValue());
        littleEndian(output, modulus);
        littleEndian(output, r.multiply(r).mod(modulus));
        output.putInt(publicKey.getPublicExponent().intValue());
        return concatenate(Base64.encode(output.array(), Base64.NO_WRAP),
                " serans-ate\0".getBytes(StandardCharsets.US_ASCII));
    }

    SSLContext context() throws GeneralSecurityException {
        SSLContext ssl = SSLContext.getInstance("TLSv1.3", Conscrypt.newProvider());
        ssl.init(new KeyManager[]{new IdentityManager(privateKey, certificate)},
                new TrustManager[]{LOCAL_DEBUGGER_CERTIFICATE}, new SecureRandom());
        return ssl;
    }

    // Android adbd supplies a self-signed certificate. The caller only opens a
    // loopback socket, and the pairing exchange authenticates the code via SPAKE2.
    private static final X509TrustManager LOCAL_DEBUGGER_CERTIFICATE = new X509TrustManager() {
        @Override
        public void checkClientTrusted(X509Certificate[] certificates, String algorithm) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] certificates, String algorithm)
                throws java.security.cert.CertificateException {
            if (certificates == null || certificates.length == 0) {
                throw new java.security.cert.CertificateException("Missing local debugger certificate");
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    };

    private X509Certificate createCertificate() throws GeneralSecurityException {
        byte[] signatureAlgorithm = der(0x30, new byte[]{0x06, 0x09, 0x2a, (byte) 0x86, 0x48,
                (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b, 0x05, 0x00});
        byte[] name = new X500Principal("CN=SERANS-ATE Wireless ADB").getEncoded();
        long now = System.currentTimeMillis();
        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.ROOT);
        dateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
        byte[] validity = der(0x30, der(0x18, dateFormat.format(new Date(now - 86_400_000L))
                        .getBytes(StandardCharsets.US_ASCII)),
                der(0x18, dateFormat.format(new Date(now + 31_536_000_000L))
                        .getBytes(StandardCharsets.US_ASCII)));
        BigInteger serial = new BigInteger(63, new SecureRandom()).add(BigInteger.ONE);
        byte[] tbs = der(0x30, der(0xa0, der(0x02, new byte[]{2})), der(0x02, serial.toByteArray()),
                signatureAlgorithm, name, validity, name, publicKey.getEncoded());
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(privateKey);
        signature.update(tbs);
        byte[] x509 = der(0x30, tbs, signatureAlgorithm, der(0x03, new byte[]{0}, signature.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(x509));
    }

    private static byte[] der(int tag, byte[]... components) {
        byte[] value = concatenate(components);
        ByteArrayOutputStream output = new ByteArrayOutputStream(value.length + 4);
        output.write(tag);
        if (value.length < 128) {
            output.write(value.length);
        } else {
            int lengthBytes = value.length <= 255 ? 1 : 2;
            output.write(0x80 | lengthBytes);
            if (lengthBytes == 2) {
                output.write(value.length >>> 8);
            }
            output.write(value.length & 0xff);
        }
        output.write(value, 0, value.length);
        return output.toByteArray();
    }

    static byte[] concatenate(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.write(part, 0, part.length);
        }
        return output.toByteArray();
    }

    private static void littleEndian(ByteBuffer output, BigInteger value) {
        for (int i = 0; i < 64; i++) {
            output.putInt(value.intValue());
            value = value.shiftRight(32);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized SecretKey wrappingKey() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KEYSTORE);
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (key != null) {
            return key;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    private static final class IdentityManager extends X509ExtendedKeyManager {
        private static final String ALIAS = "local";
        private final PrivateKey key;
        private final X509Certificate certificate;

        IdentityManager(PrivateKey key, X509Certificate certificate) {
            this.key = key;
            this.certificate = certificate;
        }

        @Override
        public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) {
            return chooseAlias(types);
        }

        @Override
        public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine engine) {
            return chooseAlias(types);
        }

        private String chooseAlias(String[] types) {
            for (String type : types) {
                if ("RSA".equals(type)) {
                    return ALIAS;
                }
            }
            return null;
        }

        @Override
        public X509Certificate[] getCertificateChain(String alias) {
            return ALIAS.equals(alias) ? new X509Certificate[]{certificate} : null;
        }

        @Override
        public PrivateKey getPrivateKey(String alias) {
            return ALIAS.equals(alias) ? key : null;
        }

        @Override
        public String[] getClientAliases(String type, Principal[] issuers) {
            return "RSA".equals(type) ? new String[]{ALIAS} : null;
        }

        @Override
        public String[] getServerAliases(String type, Principal[] issuers) {
            return null;
        }

        @Override
        public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
            return null;
        }
    }
}
