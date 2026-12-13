package local.seransate;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class PrivacyLaunch {
    private static final String INSTRUMENTATION = "local.seransate.RootPrivacyInstrumentation";
    final PrivacyBackend.Kind backend;
    final String ownerPackage;
    final int user;
    final String token;

    PrivacyLaunch(PrivacyBackend.Kind backend, String ownerPackage, int user, String token) {
        if (backend == null || user < 0
                || ownerPackage == null || !ownerPackage.matches("local\\.seransate(?:\\.[a-z][a-z0-9]*)?")
                || token == null || !token.matches("[0-9a-f]{32}")) {
            throw new IllegalArgumentException("Invalid local privacy session request");
        }
        this.backend = backend;
        this.ownerPackage = ownerPackage;
        this.user = user;
        this.token = token;
    }

    List<String> arguments() {
        return Collections.unmodifiableList(Arrays.asList("/system/bin/am", "instrument", "--user",
                Integer.toString(user), "--no-hidden-api-checks", "-e", "seransPrivacyRequest", token,
                ownerPackage + "/" + INSTRUMENTATION));
    }

    String command() {
        return String.join(" ", arguments());
    }
}
