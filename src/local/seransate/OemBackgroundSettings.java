package local.seransate;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.util.Locale;

final class OemBackgroundSettings {
    private OemBackgroundSettings() {}

    static String family() {
        return family(Build.MANUFACTURER, Build.BRAND);
    }

    static String family(String manufacturer, String brand) {
        String device = (manufacturer + " " + brand).toLowerCase(Locale.ROOT);
        if (device.contains("xiaomi") || device.contains("redmi") || device.contains("poco")) return "xiaomi";
        if (device.contains("huawei") || device.contains("honor")) return "huawei";
        if (device.contains("samsung")) return "samsung";
        if (device.contains("vivo") || device.contains("iqoo")) return "vivo";
        if (device.contains("oppo") || device.contains("realme") || device.contains("oneplus")) return "oppo";
        return "android";
    }

    static boolean open(Activity activity, boolean startup) {
        String app = activity.getPackageName();
        for (Intent intent : candidates(family(), app, startup)) {
            if (launch(activity, intent)) return true;
        }
        return launch(activity, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app, null)));
    }

    private static Intent[] candidates(String manufacturer, String app, boolean startup) {
        switch (manufacturer) {
            case "xiaomi": {
                Intent permissions = new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setPackage("com.miui.securitycenter").putExtra("extra_pkgname", app);
                Intent launch = new Intent("miui.intent.action.OP_AUTO_START")
                        .setPackage("com.miui.securitycenter");
                return startup ? new Intent[] { launch, permissions } : new Intent[] { permissions, launch };
            }
            case "huawei":
                return new Intent[] { component("com.huawei.systemmanager",
                        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity") };
            case "samsung":
                return new Intent[] { new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) };
            case "vivo":
                return new Intent[] {
                    component("com.vivo.permissionmanager",
                            "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
                };
            case "oppo":
                return new Intent[] {
                    component("com.coloros.safecenter",
                            "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                    component("com.oplus.safecenter",
                            "com.oplus.safecenter.startupapp.StartupAppListActivity")
                };
            default:
                return new Intent[0];
        }
    }

    private static Intent component(String packageName, String className) {
        return new Intent().setClassName(packageName, className);
    }

    private static boolean launch(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // Manufacturer entry points vary by version and may not be exported.
            return false;
        }
    }
}
