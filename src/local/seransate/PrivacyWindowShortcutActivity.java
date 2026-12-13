package local.seransate;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public final class PrivacyWindowShortcutActivity extends Activity {
    static final String ACTION = "local.seransate.action.OPEN_PRIVACY_WINDOW";

    static Intent openIntent(Context context) {
        return new Intent(context, ProbeActivity.class)
                .setAction(ACTION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null && ACTION.equals(getIntent().getAction())) {
            startActivity(openIntent(this));
        }
        finish();
    }
}
