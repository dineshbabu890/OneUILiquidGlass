package io.github.igorcv88.oneuiliquidglass.live;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import io.github.igorcv88.oneuiliquidglass.MainActivity;
import io.github.igorcv88.oneuiliquidglass.R;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Quick Settings tile for checking the optional Dynamic Lens state after a reboot and jumping
 * straight to the confirmed Dynamic Lens sheet in the app.
 *
 * <p>Read-only: it never requests root silently and never restarts SurfaceFlinger by itself.</p>
 */
public final class DynamicLensTileService extends TileService {
    public static final String DESTINATION_LENS = "lens";
    private static final String OPTICS_PROP = "debug.oulg.sf.optics";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        if (!SfLive.bundled(this)) {
            applyState(tile, Tile.STATE_UNAVAILABLE, getString(R.string.lens_tile_unavailable));
            return;
        }
        worker.execute(() -> {
            String optics = readOpticsProperty();
            Tile current = getQsTile();
            if (current == null) return;
            if (!optics.isEmpty()) {
                applyState(current, Tile.STATE_ACTIVE,
                        getString(R.string.lens_tile_active, optics));
            } else {
                applyState(current, Tile.STATE_INACTIVE, getString(R.string.lens_tile_restore));
            }
        });
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Override public void onClick() {
        super.onClick();
        Intent intent = new Intent(this, MainActivity.class)
                .putExtra("destination", DESTINATION_LENS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PendingIntent pending = PendingIntent.getActivity(
                    this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pending);
        } else {
            startActivityAndCollapse(intent);
        }
    }

    @Override public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void applyState(Tile tile, int state, String subtitle) {
        tile.setState(state);
        tile.setLabel(getString(R.string.lens_tile_label));
        tile.setSubtitle(subtitle);
        tile.setIcon(Icon.createWithResource(this, R.drawable.oulg_notification));
        tile.updateTile();
    }

    /** Formats a raw {@code debug.oulg.sf.optics} value; empty means not announced in this boot. */
    static String sanitizeOpticsVersion(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 16) return "";
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return "";
        }
        return trimmed;
    }

    private static String readOpticsProperty() {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/getprop", OPTICS_PROP)
                    .redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                return sanitizeOpticsVersion(line);
            }
        } catch (IOException e) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }
}
