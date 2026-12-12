package xime.media.equalizer;

import android.content.Context;
import android.content.SharedPreferences;

/** The resonance setting. The filter itself runs in the C++ playback engine. */
public class EqualizerResonance {
    private static final String PREF_NAME = "XoerisResonancePrefs";
    private static final String KEY_RESONANCE_LEVEL = "resonance_level";
    private static final String KEY_RESONANCE_ENABLED = "resonance_enabled";

    private static EqualizerResonance instance;
    private final Context context;
    private int level = 0;
    private boolean enabled = false;

    private EqualizerResonance(Context context) {
        this.context = context.getApplicationContext();
        SharedPreferences prefs = this.context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.level = prefs.getInt(KEY_RESONANCE_LEVEL, 0);
        this.enabled = prefs.getBoolean(KEY_RESONANCE_ENABLED, false);
    }

    public static synchronized EqualizerResonance getInstance(Context context) {
        if (instance == null) {
            instance = new EqualizerResonance(context);
        }
        return instance;
    }

    public synchronized void setEnabled(boolean enabled) {
        this.enabled = enabled;
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_RESONANCE_ENABLED, enabled).apply();
    }

    public synchronized boolean isEnabled() {
        return enabled;
    }

    public synchronized void setLevel(int level) {
        this.level = Math.max(0, Math.min(100, level));
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_RESONANCE_LEVEL, this.level).apply();
    }

    public synchronized int getLevel() {
        return level;
    }
}
