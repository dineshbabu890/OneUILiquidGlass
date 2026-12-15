package io.github.igorcv88.oneuiliquidglass.config;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

import io.github.igorcv88.oneuiliquidglass.Config;

import java.util.*;

/** Desired overrides only: opening the app never installs defaults or adopts external props. */
public final class ConfigRepository {
    public static final int SCHEMA_VERSION = 1;
    public static final Uri SNAPSHOT = Uri.parse("content://" + Config.AUTHORITY + "/v1/snapshot");
    public static final String PREFIX = "desired.", BASELINE = "baseline.";
    private static final String BASELINE_BOOT = "baselineBoot.";
    /** Provenance of an override: the last operation that wrote it and when (one entry per key, not a log). */
    private static final String SOURCE = "src.", SOURCE_AT = "srcAt.";

    /** Which operation wrote an override. */
    public enum Source { EDIT, RESET, UNDO, IMPORT, STYLE, MATERIAL, ADOPT }

    public static final class Provenance {
        public final Source source;
        public final long at;

        Provenance(Source source, long at) {
            this.source = source;
            this.at = at;
        }
    }

    /** What Undo would restore: the saved values before the last operation, and which operation it was. */
    public static final class UndoSnapshot {
        /** The operation Undo takes back; null for a snapshot recorded before operations were named. */
        public final Source label;
        public final long at;
        public final Map<String, String> overrides;
        public final boolean enabled;

        UndoSnapshot(Source label, long at, Map<String, String> overrides, boolean enabled) {
            this.label = label;
            this.at = at;
            this.overrides = Collections.unmodifiableMap(overrides);
            this.enabled = enabled;
        }
    }
    private final Context context;
    private final SharedPreferences prefs;
    private final int bootCount;

    public ConfigRepository(Context context) {
        this.context = context.getApplicationContext();
        prefs = Config.open(context);
        int count;
        try {
            count = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT);
        } catch (Settings.SettingNotFoundException | SecurityException e) {
            count = ExternalChanges.UNKNOWN_BOOT;
        }
        bootCount = count;
    }

    public SharedPreferences preferences() {
        return prefs;
    }

    public String desired(SettingSpec s) {
        String saved = s.helperOwned() ? null : prefs.getString(PREFIX + s.key, null);
        if (saved != null) return saved;
        String observed = SystemPropertyReader.read(s.key);
        return observed.isEmpty() ? s.defaultValue : observed;
    }

    public static final class Snapshot {
        public final long generation;
        public final boolean enabled;
        public final Map<String, String> overrides;

        Snapshot(long generation, boolean enabled, Map<String, String> overrides) {
            this.generation = generation;
            this.enabled = enabled;
            this.overrides = Collections.unmodifiableMap(overrides);
        }
    }

    /** SharedPreferences.getAll copies one committed in-memory state, including its generation. */
    public Snapshot snapshotValues() {
        Map<String, ?> all = prefs.getAll();
        Map<String, String> values = new LinkedHashMap<>();
        for (SettingSpec spec : SettingsRegistry.all()) {
            Object raw = all.get(PREFIX + spec.key);
            // Icon edits are held back from the running SystemUI until explicit Apply.
            Object applied = all.get(IconSettings.APPLIED_PREFIX + spec.key);
            if (applied instanceof String) raw = IconSettings.ABSENT.equals(applied) ? null : applied;
            if (raw instanceof String
                    && spec.type != SettingSpec.Type.READONLY
                    && !spec.helperOwned()) {
                try {
                    values.put(spec.key, spec.validate((String) raw));
                } catch (IllegalArgumentException ignored) {
                    /* Corrupt storage never reaches SystemUI. */
                }
            }
        }
        for (Map.Entry<String, ?> entry : all.entrySet())
            if (ProductFlags.known(entry.getKey()) && entry.getValue() instanceof Boolean)
                values.put(entry.getKey(), (Boolean) entry.getValue() ? "1" : "0");
        clockLevels(all, values);
        Object generation = all.get("generation"), enabled = all.get(Config.KEY_ENABLED);
        return new Snapshot(
                generation instanceof Long ? (Long) generation : 0,
                enabled instanceof Boolean && (Boolean) enabled,
                values);
    }

    public Map<String, String> overrides() {
        Map<String, String> desired = new LinkedHashMap<>();
        Map<String, ?> all = prefs.getAll();
        for (SettingSpec spec : SettingsRegistry.all()) {
            Object raw = all.get(PREFIX + spec.key);
            if (raw instanceof String && spec.type != SettingSpec.Type.READONLY && !spec.helperOwned()) {
                try { desired.put(spec.key, spec.validate((String) raw)); }
                catch (IllegalArgumentException ignored) { }
            }
        }
        for (Map.Entry<String, ?> e : all.entrySet())
            if (ProductFlags.known(e.getKey()) && e.getValue() instanceof Boolean)
                desired.put(e.getKey(), (Boolean) e.getValue() ? "1" : "0");
        clockLevels(all, desired);
        return desired;
    }

    /** Clock glass levels (ClockSettings): validated strings, corrupt values dropped. */
    private static void clockLevels(Map<String, ?> all, Map<String, String> out) {
        for (String key : ClockSettings.KEYS) {
            Object raw = all.get(key);
            if (!(raw instanceof String)) continue;
            try { out.put(key, ClockSettings.validate(key, (String) raw)); }
            catch (IllegalArgumentException ignored) { }
        }
    }

    /** Saves one clock glass level (one undo step), like a product flag. */
    public synchronized void clockLevel(String key, String value) {
        String valid = ClockSettings.validate(key, value);
        snapshot(Source.EDIT);
        prefs.edit()
                .putString(key, valid)
                .putLong("generation", generation() + 1)
                .putLong("lastChange", System.currentTimeMillis())
                .apply();
        notifyChanged();
    }

    /**
     * Stored round-6 levels become physical parameters once, with the value SystemUI already used
     * (default × level, on the parameter grid): no visible change, no undo step, one source of truth.
     */
    public synchronized boolean migrateClockLegacy() {
        Map<String, String> folded = ClockSettings.migrateLegacy(k -> prefs.getString(k, null));
        if (folded.isEmpty()) return false;
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, String> e : folded.entrySet()) {
            if (e.getValue() == null) edit.remove(e.getKey());
            else edit.putString(e.getKey(), e.getValue());
        }
        edit.putLong("generation", generation() + 1).apply();
        notifyChanged();
        return true;
    }

    /** A saved ix.dim from before sf.ixundim existed gets its mirror once (no undo step). */
    public synchronized boolean migrateDimMirror() {
        String dim = prefs.getString(PREFIX + DIM, null);
        Map<String, String> m = new LinkedHashMap<>();
        if (dim != null) m.put(DIM, dim);
        mirrorDim(m);
        String want = m.get(UNDIM), have = prefs.getString(PREFIX + UNDIM, null);
        if (want == null ? have == null : want.equals(have)) return false;
        SharedPreferences.Editor edit = prefs.edit();
        if (want == null) edit.remove(PREFIX + UNDIM); else edit.putString(PREFIX + UNDIM, want);
        edit.putLong("generation", generation() + 1).apply();
        notifyChanged();
        return true;
    }

    /** Saves several clock parameters as one undo step (group restore, profile application). */
    public synchronized void clockValues(Map<String, String> values) {
        Map<String, String> valid = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet())
            valid.put(e.getKey(), ClockSettings.validate(e.getKey(), e.getValue()));
        if (valid.isEmpty()) return;
        snapshot(Source.EDIT);
        android.content.SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, String> e : valid.entrySet()) edit.putString(e.getKey(), e.getValue());
        edit.putLong("generation", generation() + 1).putLong("lastChange", System.currentTimeMillis()).apply();
        notifyChanged();
    }

    /**
     * Removes stored clock values: the code default applies, now and after a later default change
     * (writing the default's text froze it; see ClockSettings.FORMER_DEFAULTS).
     */
    public synchronized void clockUnset(java.util.Collection<String> keys) {
        android.content.SharedPreferences.Editor edit = prefs.edit();
        boolean any = false;
        for (String key : keys) {
            if (ClockSettings.param(key) == null || !prefs.contains(key)) continue;
            if (!any) snapshot(Source.EDIT);
            edit.remove(key);
            any = true;
        }
        if (!any) return;
        edit.putLong("generation", generation() + 1).putLong("lastChange", System.currentTimeMillis()).apply();
        notifyChanged();
    }

    /** Pending icon values, including values that reset to the OS/default. */
    public Map<String, String> pendingIcons() {
        Map<String, ?> all = prefs.getAll();
        Map<String, String> pending = new LinkedHashMap<>();
        for (String key : IconSettings.keys()) {
            Object before = all.get(IconSettings.APPLIED_PREFIX + key);
            if (!(before instanceof String)) continue;
            String old = IconSettings.ABSENT.equals(before) ? null : (String) before;
            String desired = (String) all.get(PREFIX + key);
            if (!Objects.equals(old, desired)) pending.put(key, desired);
        }
        return pending;
    }

    /** Returns the effective value currently delivered to SystemUI, for the preview. */
    public String appliedIcon(SettingSpec spec) {
        String staged = prefs.getString(IconSettings.APPLIED_PREFIX + spec.key, null);
        if (staged != null) {
            if (!IconSettings.ABSENT.equals(staged)) return staged;
            String external = SystemPropertyReader.read(spec.key);
            return external.isEmpty() ? spec.defaultValue : external;
        }
        String saved = prefs.getString(PREFIX + spec.key, null);
        return saved == null ? desired(spec) : saved;
    }

    /** Commit staged icon settings atomically; the caller then requests one SystemUI restart. */
    @android.annotation.SuppressLint("ApplySharedPref")
    public synchronized void applyIcons() {
        if (pendingIcons().isEmpty()) return;
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : IconSettings.keys()) edit.remove(IconSettings.APPLIED_PREFIX + key);
        edit.putLong("generation", generation() + 1)
                .putLong("lastChange", System.currentTimeMillis()).commit();
        notifyChanged();
    }

    public boolean conflict(SettingSpec s) {
        // An unreadable system proves nothing about the Terminal (the plan is blocked meanwhile).
        if (!SystemPropertyReader.available()) return false;
        String baseline = prefs.getString(BASELINE + s.key, null);
        return ExternalChanges.conflict(s, baseline, prefs.getString(PREFIX + s.key, null),
                SystemPropertyReader.read(s.key),
                prefs.getInt(BASELINE_BOOT + s.key, ExternalChanges.UNKNOWN_BOOT), bootCount);
    }

    public synchronized void save(SettingSpec s, String value) {
        save(s, value, Source.EDIT);
    }

    public synchronized void save(SettingSpec s, String value, Source source) {
        String normalized = s.validate(value);
        Map<String, String> update = new LinkedHashMap<>();
        update.put(s.key, normalized);
        replace(update, false, null, source);
    }

    /** The last operation that wrote the override of {@code key}, or null when none is recorded. */
    public Provenance provenance(String key) {
        String name = prefs.getString(SOURCE + key, null);
        if (name == null) return null;
        try {
            return new Provenance(Source.valueOf(name), prefs.getLong(SOURCE_AT + key, 0));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public synchronized void flag(String key, boolean value) {
        if (!ProductFlags.known(key) && !key.equals(Config.KEY_ENABLED))
            throw new IllegalArgumentException(key);
        snapshot(Source.EDIT);
        prefs.edit()
                .putBoolean(key, value)
                .putLong("generation", generation() + 1)
                .putLong("lastChange", System.currentTimeMillis())
                .apply();
        notifyChanged();
    }

    /** Code defaults for {@code keys} saved as desired values (one undo snapshot). */
    public synchronized void resetToDefaults(Collection<String> keys) {
        Map<String, String> defaults = new LinkedHashMap<>();
        for (String key : keys) {
            SettingSpec s = SettingsRegistry.get(key);
            if (s != null && s.type != SettingSpec.Type.READONLY && !s.helperOwned())
                defaults.put(key, s.defaultValue);
        }
        if (!defaults.isEmpty()) replace(defaults, false, null, Source.RESET);
    }

    public long lastChange() {
        return prefs.getLong("lastChange", 0);
    }

    public boolean canUndo() {
        return prefs.contains("undo");
    }

    public long generation() {
        return prefs.getLong("generation", 0);
    }

    /** A locally imported icon changed; notify SystemUI without changing the selected settings. */
    public synchronized void iconAssetsChanged() {
        prefs.edit().putLong("generation", generation() + 1)
                .putLong("lastChange", System.currentTimeMillis()).apply();
        notifyChanged();
    }

    public synchronized void replace(Map<String, String> values, boolean clear) {
        replace(values, clear, null);
    }

    /** Values and, when not null, the master switch in one edit with one undo snapshot. */
    public synchronized void replace(Map<String, String> values, boolean clear, Boolean enabled) {
        replace(values, clear, enabled, Source.EDIT);
    }

    /**
     * Saves exactly {@code result} (everything else is dropped) and the master switch in one
     * transaction with one undo snapshot: what an import plan decided, nothing more.
     */
    public synchronized void replaceAll(Map<String, String> result, Boolean enabled, Source source) {
        replace(result, true, enabled, source);
    }

    /** The compositor's dim compensation (sf.ixundim) is never written on its own: it follows ix.dim. */
    static final String DIM = "ix.dim", UNDIM = "sf.ixundim";
    static final double UNDIM_MAX = 0.95;

    static void mirrorDim(Map<String, String> checked) {
        checked.remove(UNDIM);
        String dim = checked.get(DIM);
        if (dim == null) return;
        SettingSpec undim = SettingsRegistry.get(UNDIM);
        if (undim == null) return;
        double v;
        try { v = Double.parseDouble(dim); } catch (NumberFormatException e) { return; }
        checked.put(UNDIM, undim.validate(java.math.BigDecimal.valueOf(Math.min(v, UNDIM_MAX)).toPlainString()));
    }

    /** The transaction behind every write: values, master switch, undo snapshot and provenance. */
    public synchronized void replace(
            Map<String, String> values, boolean clear, Boolean enabled, Source source) {
        Map<String, String> checked = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            SettingSpec s = SettingsRegistry.get(e.getKey());
            if (s != null && !s.helperOwned()) checked.put(s.key, s.validate(e.getValue()));
            else if (s != null && s.helperOwned()) continue;
            else if (ProductFlags.known(e.getKey())
                    && (e.getValue().equals("0") || e.getValue().equals("1")))
                checked.put(e.getKey(), e.getValue());
            else if (ClockSettings.known(e.getKey()))
                checked.put(e.getKey(), ClockSettings.validate(e.getKey(), e.getValue()));
            else throw new IllegalArgumentException("Chave desconhecida: " + e.getKey());
        }
        // Legacy clock levels in an import become their physical values (one source of truth).
        Map<String, String> folded = ClockSettings.migrateLegacy(checked::get);
        for (Map.Entry<String, String> e : folded.entrySet()) {
            if (e.getValue() == null) checked.remove(e.getKey());
            else checked.put(e.getKey(), e.getValue());
        }
        mirrorDim(checked);
        boolean affectsRunningEngine = clear || enabled != null;
        for (String key : checked.keySet())
            if (!IconSettings.contains(key)) affectsRunningEngine = true;
        snapshot(source);
        long now = System.currentTimeMillis();
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : IconSettings.keys()) {
            if (!checked.containsKey(key) && !clear) continue;
            String marker = IconSettings.APPLIED_PREFIX + key;
            if (!prefs.contains(marker)) {
                String before = prefs.getString(PREFIX + key, null);
                edit.putString(marker, before == null ? IconSettings.ABSENT : before);
            }
        }
        for (String legacy : ClockSettings.LEGACY) if (folded.containsKey(legacy)) edit.remove(legacy);
        if (clear)
            for (String key : prefs.getAll().keySet())
                if (key.startsWith(PREFIX) || key.startsWith(BASELINE)
                        || key.startsWith(BASELINE_BOOT) || key.startsWith(SOURCE)
                        || key.startsWith(SOURCE_AT) || ProductFlags.known(key)
                        || ClockSettings.known(key))
                    edit.remove(key);
        for (Map.Entry<String, String> e : checked.entrySet()) {
            if (ProductFlags.known(e.getKey()))
                edit.putBoolean(e.getKey(), e.getValue().equals("1"));
            else if (ClockSettings.known(e.getKey()))
                edit.putString(e.getKey(), e.getValue());
            else
                edit.putString(PREFIX + e.getKey(), e.getValue())
                        .putString(BASELINE + e.getKey(), SystemPropertyReader.read(e.getKey()))
                        .putInt(BASELINE_BOOT + e.getKey(), bootCount)
                        .putString(SOURCE + e.getKey(), source.name())
                        .putLong(SOURCE_AT + e.getKey(), now);
        }
        if (enabled != null) edit.putBoolean(Config.KEY_ENABLED, enabled);
        if (affectsRunningEngine) edit.putLong("generation", generation() + 1)
                .putLong("lastChange", System.currentTimeMillis());
        edit.apply();
        if (affectsRunningEngine) notifyChanged();
    }

    /**
     * The app's own compositor writes, confirmed by the helper, become the new baselines so they
     * are not mistaken for a Terminal change. commit(): a restart follows and kills the process.
     */
    @android.annotation.SuppressLint("ApplySharedPref")
    public synchronized void adoptWritten(Map<String, String> written) {
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, String> e : written.entrySet())
            if (prefs.contains(PREFIX + e.getKey())) edit.putString(BASELINE + e.getKey(), e.getValue())
                    .putInt(BASELINE_BOOT + e.getKey(), bootCount);
        edit.commit();
    }

    /** {@code operation} is what is about to be done: it is what Undo will name. */
    private void snapshot(Source operation) {
        // Undo refers to the visible desired edits, including un-applied icon values.
        org.json.JSONObject json = new org.json.JSONObject(overrides());
        prefs.edit()
                .putString("undo", json.toString())
                .putBoolean("undo.enabled", prefs.getBoolean(Config.KEY_ENABLED, false))
                .putString("undo.label", operation.name())
                .putLong("undo.at", System.currentTimeMillis())
                .apply();
    }

    /** The snapshot Undo would restore, or null; one saved before operations were named has no label. */
    public synchronized UndoSnapshot undoSnapshot() {
        String previous = prefs.getString("undo", null);
        if (previous == null) return null;
        try {
            org.json.JSONObject json = new org.json.JSONObject(previous);
            Map<String, String> map = new LinkedHashMap<>();
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, json.getString(key));
            }
            Source label = null;
            try {
                String name = prefs.getString("undo.label", null);
                if (name != null) label = Source.valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // An unknown label reads as an unnamed snapshot.
            }
            return new UndoSnapshot(label, prefs.getLong("undo.at", 0), map, prefs.getBoolean("undo.enabled", false));
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    public synchronized boolean undo() {
        UndoSnapshot previous = undoSnapshot();
        if (previous == null) return false;
        replace(previous.overrides, true, previous.enabled, Source.UNDO);
        return true;
    }

    public synchronized void releaseToExternal(SettingSpec s) {
        snapshot(Source.EDIT);
        SharedPreferences.Editor edit = prefs.edit();
        if (IconSettings.contains(s.key) && !prefs.contains(IconSettings.APPLIED_PREFIX + s.key)) {
            String before = prefs.getString(PREFIX + s.key, null);
            edit.putString(IconSettings.APPLIED_PREFIX + s.key,
                    before == null ? IconSettings.ABSENT : before);
        }
        edit.remove(PREFIX + s.key).remove(BASELINE + s.key).remove(BASELINE_BOOT + s.key)
                .remove(SOURCE + s.key).remove(SOURCE_AT + s.key);
        if (!IconSettings.contains(s.key)) edit.putLong("generation", generation() + 1);
        edit.apply();
        if (!IconSettings.contains(s.key)) notifyChanged();
    }

    private void notifyChanged() {
        context.getContentResolver().notifyChange(SNAPSHOT, null);
    }
}
