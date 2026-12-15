package io.github.igorcv88.oneuiliquidglass.ui;

import android.app.Activity;

import io.github.igorcv88.oneuiliquidglass.config.Controls;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Theme;

/** What screens and sheets need from the activity shell. */
public interface Host {
    Activity activity();

    Theme theme();

    AppModel model();

    /** A value being dragged: drafts the model and refreshes the visible sample. */
    void preview(String key, String value, Controls.Channel channel);

    /** Drag ended (saved or not): hides the magnifier. */
    void endPreview();

    /** Short, discreet confirmation or problem shown above the navigation bar. */
    void feedback(String message);

    void openControl(String key, Controls.Surface surface);

    void showSurface(Controls.Surface surface);

    /** Publishes the main test notification (permission flow included). */
    void testNotification();

    void openTestOptions();

    void openLens();

    void openSync();

    /** Opens the Central surface page scrolled to its Central de controle section. */
    void showQuickSettings();

    /** Opens Settings scrolled to the Energia section. */
    void showEnergy();

    void openConflicts();

    void requestTest(int count, int delayMs);

    void copy(String text);

    /** Rebuild views after a theme or motion preference change, keeping position. */
    void rebuild();

    /** Change the app language without discarding in-progress settings. */
    void changeLanguage(String language);

    void exportSettings();

    void importSettings();

    /** Launches the Android document picker for one unresolved notification's PNG. */
    void importNotificationIcon(String packageName);
}
