package local.seransate;

import android.app.Application;
import android.content.Context;

public final class CrashReportingApplication extends Application {
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        CrashReports.install(base);
    }
}
