package local.seransate;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class ReleaseIdentity {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private ReleaseIdentity() {}

    static String fingerprints(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            return fingerprints(info);
        } catch (PackageManager.NameNotFoundException unavailable) {
            return "";
        }
    }

    static String fingerprints(PackageInfo info) {
        if (info == null || info.signingInfo == null) return "";
        try {
            Signature[] signers = info.signingInfo.getApkContentsSigners();
            if (signers == null || signers.length == 0) return "";
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            String[] fingerprints = new String[signers.length];
            for (int i = 0; i < signers.length; i++) {
                byte[] digest = sha256.digest(signers[i].toByteArray());
                char[] result = new char[digest.length * 2];
                for (int offset = 0; offset < digest.length; offset++) {
                    int value = digest[offset] & 0xff;
                    result[offset * 2] = HEX[value >>> 4];
                    result[offset * 2 + 1] = HEX[value & 0xf];
                }
                fingerprints[i] = new String(result);
            }
            Arrays.sort(fingerprints);
            return String.join("\n", fingerprints);
        } catch (NoSuchAlgorithmException unavailable) {
            return "";
        }
    }
}
