package xime.graphics.perf;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Process-wide description of what the current device can afford.
 *
 * <p>Everything expensive in the render stack (the liquid glass blur, the drifting
 * album gradient, the audio spectrum) asks this class before it starts doing work.
 * The point is that a weak device should quietly do less instead of running the
 * full pipeline at 60 fps until the thermal system throttles it.
 *
 * <p>Three signals decide the budget:
 * <ul>
 *   <li><b>Capability</b> - the RAM class, the low-RAM flag, the core count and the
 *       Android version. API 24 to 28 devices are always capped, they have the
 *       weakest GPUs and the oldest drivers of anything still in the field.</li>
 *   <li><b>Thermal</b> - API 29 and newer use {@link PowerManager}'s thermal
 *       listener. On API 24 to 28 there is no such API, so the battery
 *       temperature is used instead.</li>
 *   <li><b>Power</b> - power saver mode and a low battery.</li>
 * </ul>
 *
 * <p>All state is process wide and safe to read from any thread. The heavy
 * listeners are only registered once, lazily, from the first view that asks.
 */
public final class DeviceProfile {

    /** Coarse capability class, used to scale every expensive knob in the stack. */
    public enum Tier {
        /** Very low end: no live blur, no animated background, no spectrum. */
        LOW,
        /** Mid range: cached blur, slow background, reduced spectrum rate. */
        MID,
        /** Flagship: everything on. */
        HIGH
    }

    /** Listener for capability or thermal changes. */
    public interface Listener {
        void onDeviceProfileChanged();
    }

    private static final int CPU_CORES = Math.max(1, Runtime.getRuntime().availableProcessors());

    // Battery temperature thresholds (degrees C) used when there is no thermal API.
    private static final float BATTERY_WARM_C = 40f;
    private static final float BATTERY_HOT_C = 43f;

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile Tier sTier = null;
    private static volatile boolean sInitialized = false;
    private static volatile int sThermalStatus = 0;
    private static volatile boolean sPowerSave = false;
    private static volatile float sBatteryTemperatureC = -1f;
    private static volatile boolean sWindowVisible = true;

    private static boolean sThermalListenerRegistered = false;
    private static boolean sBatteryReceiverRegistered = false;
    private static BroadcastReceiver sBatteryReceiver;
    private static PowerManager.OnThermalStatusChangedListener sThermalListener;

    private DeviceProfile() {
    }

    // ------------------------------------------------------------------ capability

    /**
     * Calibrates the profile. Safe to call more than once; the heavy listeners are
     * only registered the first time.
     */
    public static void init(@Nullable Context context) {
        if (sInitialized) {
            registerThermal(context);
            return;
        }
        try {
            Context app = (context != null) ? context.getApplicationContext() : null;
            int memoryClass = 128;
            boolean lowRam = false;
            if (app != null) {
                ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    lowRam = am.isLowRamDevice();
                    memoryClass = am.getMemoryClass();
                }
            }
            sTier = detectTier(memoryClass, lowRam);
            registerThermal(context);
            registerBattery(app);
            updatePowerSave(app);
        } catch (Throwable t) {
            // Telemetry must never break rendering - fall back to the core heuristic.
            if (sTier == null) sTier = coreOnlyTier();
        } finally {
            sInitialized = true;
            notifyListeners();
        }
    }

    private static Tier detectTier(int memoryClass, boolean lowRam) {
        // API 24 to 28 devices are capped to MID: their GPUs and drivers are the
        // weakest of anything still supported, even when the CPU looks capable.
        Tier apiCap = (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) ? Tier.MID : Tier.HIGH;

        Tier tier;
        if (lowRam || memoryClass <= 96 || CPU_CORES <= 4) {
            tier = Tier.LOW;
        } else if (memoryClass <= 192 || CPU_CORES <= 6) {
            tier = Tier.MID;
        } else {
            tier = Tier.HIGH;
        }
        if (tier == Tier.HIGH && apiCap == Tier.MID) {
            tier = Tier.MID;
        }
        return tier;
    }

    private static Tier coreOnlyTier() {
        if (CPU_CORES <= 4) return Tier.LOW;
        if (CPU_CORES <= 6) return Tier.MID;
        return Tier.HIGH;
    }

    /** The capability tier of this device. */
    @NonNull
    public static Tier getTier() {
        Tier t = sTier;
        if (t == null) {
            t = coreOnlyTier();
            sTier = t;
        }
        return t;
    }

    /** True when the device should not run live blur. */
    public static boolean isLowTier() {
        return getTier() == Tier.LOW;
    }

    // ---------------------------------------------------------------------- thermal

    private static void registerThermal(@Nullable Context context) {
        if (sThermalListenerRegistered || context == null) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return; // API 29+
        try {
            final Context app = context.getApplicationContext();
            final PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            sThermalListener = status -> {
                if (sThermalStatus != status) {
                    sThermalStatus = status;
                    notifyListeners();
                }
            };
            sThermalStatus = pm.getCurrentThermalStatus();
            pm.addThermalStatusListener(app.getMainExecutor(), sThermalListener);
            sThermalListenerRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private static void registerBattery(@Nullable Context app) {
        if (sBatteryReceiverRegistered || app == null) return;
        try {
            sBatteryReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    int tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                    float c = tenths / 10f;
                    if (c > 0f && Math.abs(c - sBatteryTemperatureC) > 0.4f) {
                        sBatteryTemperatureC = c;
                        notifyListeners();
                    }
                }
            };
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            app.registerReceiver(sBatteryReceiver, filter);
            sBatteryReceiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    /** The raw thermal status, or 0 when unknown. */
    public static int getThermalStatus() {
        return sThermalStatus;
    }

    /** The battery temperature in degrees C, or -1 when unknown. */
    public static float getBatteryTemperatureC() {
        return sBatteryTemperatureC;
    }

    /**
     * True when the device is warm enough that the expensive effects should back
     * off. On API 29+ this follows the thermal status; below that it follows the
     * battery temperature, which is the only signal available.
     */
    public static boolean isThermalPressure() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int s = sThermalStatus;
            if (s >= PowerManager.THERMAL_STATUS_SEVERE) return true;
            if (s >= PowerManager.THERMAL_STATUS_MODERATE) return true;
        }
        float t = sBatteryTemperatureC;
        return t >= BATTERY_HOT_C;
    }

    /** True when the device is hot enough that only the cheapest look is allowed. */
    public static boolean isSevereThermalPressure() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int s = sThermalStatus;
            if (s >= PowerManager.THERMAL_STATUS_SEVERE) return true;
        }
        float t = sBatteryTemperatureC;
        return t >= BATTERY_HOT_C;
    }

    // ------------------------------------------------------------------------ power

    private static void updatePowerSave(@Nullable Context app) {
        if (app == null) return;
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            sPowerSave = pm != null && pm.isPowerSaveMode();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Refreshes the power saver state. Call this from the app when the power saver
     * broadcast arrives; the profile also refreshes it whenever it is initialised.
     */
    public static void refreshPowerSave(@Nullable Context context) {
        if (context == null) return;
        updatePowerSave(context.getApplicationContext());
        notifyListeners();
    }

    /** True when the device is in power saver mode. */
    public static boolean isPowerSave() {
        return sPowerSave;
    }

    /** True when the device is in power saver mode or thermally pressured. */
    public static boolean shouldConserve() {
        return sPowerSave || isThermalPressure();
    }

    // -------------------------------------------------------------------- listeners

    /** Registers a listener for capability and thermal changes. */
    public static void addListener(@NonNull Listener listener) {
        LISTENERS.addIfAbsent(listener);
    }

    /** Removes a previously registered listener. */
    public static void removeListener(@NonNull Listener listener) {
        LISTENERS.remove(listener);
    }

    private static void notifyListeners() {
        for (Listener l : LISTENERS) {
            try {
                l.onDeviceProfileChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    // -------------------------------------------------------------------- decisions

    /**
     * True when the drifting album gradient is allowed to animate. It is a purely
     * decorative effect, so it is the first thing to give up: a low end device, a
     * thermally pressured device and power saver all switch it off.
     */
    public static boolean shouldAnimateBackground() {
        if (getTier() == Tier.LOW) return false;
        if (shouldConserve()) return false;
        return true;
    }

    /**
     * The frame interval the decorative background should use, in milliseconds.
     * The gradient drifts slowly, so halving the rate is invisible but halves the
     * GPU cost.
     */
    public static int getBackgroundFrameIntervalMs() {
        switch (getTier()) {
            case LOW:
                return 1000; // Effectively static.
            case MID:
                return 33;   // ~30 fps.
            default:
                return 16;   // ~60 fps.
        }
    }

    /**
     * The maximum tier the blur is allowed to use. Live blur is the most
     * expensive effect in the stack, so thermal pressure and power saver both
     * force the cheaper cached look.
     */
    public static Tier getBlurTierCap() {
        if (isSevereThermalPressure()) return Tier.LOW;
        if (shouldConserve()) return Tier.LOW;
        return getTier();
    }

    /** True when the audio spectrum may animate at full rate. */
    public static boolean shouldAnimateSpectrum() {
        return getTier() != Tier.LOW && !isSevereThermalPressure();
    }
}
