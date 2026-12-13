package local.seransate;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Hands off the Android launch screen to the main interface. */
public final class SplashActivity extends Activity {
    static final String EXTRA_SHOW_LAUNCH_MARK = "local.seransate.SHOW_LAUNCH_MARK";
    static final String EXTRA_UI_TREE_DEMO = "uitree_demo";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent(this, ProbeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SHOW_LAUNCH_MARK, true));
        finish();
    }
}
