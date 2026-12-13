package local.seransate;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class PrivacyWindowTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setContentDescription(tile.getLabel());
            tile.updateTile();
        }
    }

    @Override
    public void onClick() {
        super.onClick();
        if (isLocked()) {
            unlockAndRun(this::openPrivacyWindow);
        } else {
            openPrivacyWindow();
        }
    }

    @SuppressWarnings("deprecation")
    private void openPrivacyWindow() {
        Intent request = PrivacyWindowShortcutActivity.openIntent(this);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent launch = PendingIntent.getActivity(this, 0, request, PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(launch);
        } else {
            startActivityAndCollapse(request);
        }
    }
}
