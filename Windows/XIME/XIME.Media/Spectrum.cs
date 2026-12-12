using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Threading;
using System.Threading.Tasks;

namespace XIME.Media.Spectrum;

/// <summary>
/// Interface matching Android's OnSpectrumChangeListener.
/// </summary>
public interface IOnSpectrumChangeListener
{
    void OnSpectrumUpdate();
}

/// <summary>
/// High-performance audio spectrum analyzer and interpolator for Windows XIME,
/// ported with 1:1 mathematical fidelity from Android's Spectrum.java.
/// </summary>
public class Spectrum : IDisposable
{
    private const float BandDistributionCurve = 2.0f;
    private const int BandCount = 64;

    private static readonly Lazy<Spectrum> LazyInstance = new(() => new Spectrum(), LazyThreadSafetyMode.ExecutionAndPublication);

    private readonly float[] _rawFrequencies = new float[BandCount];
    private readonly float[] _smoothedFrequencies = new float[BandCount];
    private readonly float[] _spectrumBuffer = new float[BandCount];
    private float _systemVolumeRatio = 1.0f;

    private readonly ConcurrentDictionary<object, Action> _listeners = new();
    private readonly object _lock = new();

    private long _lastUpdateTime;
    private long _lastFrameTicks;
    private long _frameRevision;
    private volatile bool _isSilent = true;
    private readonly PeriodicTimer _timer;
    private readonly CancellationTokenSource _cts;
    private readonly Task _heartbeatTask;
    private bool _disposed;

    /// <summary>Monotonically increasing revision bumped only when smoothed bar values actually change.</summary>
    public long FrameRevision => Volatile.Read(ref _frameRevision);

    /// <summary>True while playback is active or bars are still decaying toward silence.</summary>
    public bool HasVisibleEnergy => !Volatile.Read(ref _isSilent) || IsPlaybackActive;

    /// <summary>True while real audio is being captured, so silence stays silent instead of being filled with a made-up beat.</summary>
    internal volatile bool HasLiveCapture;

    /// <summary>
    /// Event fired on every heartbeat frame when the spectrum updates.
    /// </summary>
    public event Action? SpectrumUpdated;

    public static Spectrum Instance => LazyInstance.Value;

    public static Spectrum GetInstance() => Instance;

    protected Spectrum()
    {
        _cts = new CancellationTokenSource();
        // ~50 Hz heartbeat; skips work and listener notifications when paused and decayed to silence.
        _timer = new PeriodicTimer(TimeSpan.FromMilliseconds(8));   // 20 ms beat against 60/165 Hz screens and stuttered
        _lastFrameTicks = Stopwatch.GetTimestamp();
        _heartbeatTask = Task.Run(HeartbeatLoopAsync);
    }

    /// <summary>
    /// Adds a listener implementing <see cref="IOnSpectrumChangeListener"/>.
    /// </summary>
    public void AddListener(IOnSpectrumChangeListener listener)
    {
        if (listener == null) return;
        _listeners[listener] = listener.OnSpectrumUpdate;
    }

    /// <summary>
    /// Removes a listener implementing <see cref="IOnSpectrumChangeListener"/>.
    /// </summary>
    public void RemoveListener(IOnSpectrumChangeListener listener)
    {
        if (listener == null) return;
        _listeners.TryRemove(listener, out _);
    }

    /// <summary>
    /// Adds an Action callback listener.
    /// </summary>
    public void AddListener(Action listener)
    {
        if (listener == null) return;
        _listeners[listener] = listener;
    }

    /// <summary>
    /// Removes an Action callback listener.
    /// </summary>
    public void RemoveListener(Action listener)
    {
        if (listener == null) return;
        _listeners.TryRemove(listener, out _);
    }

    /// <summary>
    /// Resets all frequency bands to 0 immediately.
    /// </summary>
    public void Reset()
    {
        lock (_lock)
        {
            Array.Clear(_rawFrequencies, 0, _rawFrequencies.Length);
            _lastUpdateTime = 0;
        }
        Interlocked.Increment(ref _frameRevision);
    }

    /// <summary>
    /// Feeds processed audio frequency data into the spectrum analyzer.
    /// Automatically applies noise-gating and maps data to the 64 frequency bands.
    /// </summary>
    public void UpdateFromAudio(float[]? data)
    {
        if (data == null || data.Length == 0) return;
        UpdateFromAudio(data.AsSpan());
    }

    /// <summary>
    /// Feeds processed audio frequency data from a ReadOnlySpan into the spectrum analyzer.
    /// </summary>
    public void UpdateFromAudio(ReadOnlySpan<float> data)
    {
        if (data.IsEmpty) return;

        // Noise Gate: Ignore extremely low level signals to prevent jitter/glitching
        bool hasSignal = false;
        for (int i = 0; i < data.Length; i++)
        {
            if (data[i] > 0.01f)
            {
                hasSignal = true;
                break;
            }
        }
        if (!hasSignal) return;

        lock (_lock)
        {
            int bands = _rawFrequencies.Length;
            int srcLen = data.Length;

            if (srcLen == bands)
            {
                for (int i = 0; i < bands; i++)
                {
                    _rawFrequencies[i] = data[i] * _systemVolumeRatio;
                }
            }
            else
            {
                for (int b = 0; b < bands; b++)
                {
                    float startRatio = (float)b / bands;
                    float endRatio = (float)(b + 1) / bands;
                    int start = Math.Max(0, (int)(startRatio * srcLen));
                    int end = Math.Min(srcLen, Math.Max(start + 1, (int)(endRatio * srcLen)));

                    float peak = 0f;
                    for (int i = start; i < end; i++)
                    {
                        if (data[i] > peak) peak = data[i];
                    }
                    _rawFrequencies[b] = peak * _systemVolumeRatio;
                }
            }
            _lastUpdateTime = Environment.TickCount64;
        }
    }

    /// <summary>
    /// Processes complex FFT data (Re, Im pairs) into 64 musical-weighted frequency bands
    /// using identical tuning from XIME Media (Bass, Low-Mids, High-Mids, Treble, Treble Lift, Compressive Reaction).
    /// </summary>
    public void ProcessFftData(byte[]? fft, float sampleRate = 44100)
    {
        if (fft == null || fft.Length < 4) return;

        int n = fft.Length / 2;
        float actualSampleRate = sampleRate > 0 ? sampleRate : 44100;

        lock (_lock)
        {
            for (int i = 0; i < BandCount; i++)
            {
                float fraction = (float)i / BandCount;
                float freq;

                // Musical-Weighted Frequency Distribution
                // Region 1: 0..25% -> Bass (20Hz - 250Hz)
                // Region 2: 25..50% -> Low-Mids (250Hz - 1.2kHz)
                // Region 3: 50..75% -> High-Mids (1.2kHz - 5kHz)
                // Region 4: 75..100% -> Treble (5kHz - 12kHz)
                if (fraction < 0.25f)
                {
                    float f = fraction / 0.25f;
                    freq = 20f + f * (250f - 20f);
                }
                else if (fraction < 0.5f)
                {
                    float f = (fraction - 0.25f) / 0.25f;
                    freq = 250f + f * (1200f - 250f);
                }
                else if (fraction < 0.75f)
                {
                    float f = (fraction - 0.5f) / 0.25f;
                    freq = 1200f + f * (5000f - 1200f);
                }
                else
                {
                    float f = (fraction - 0.75f) / 0.25f;
                    freq = 5000f + f * (12000f - 5000f);
                }

                int binIdx = (int)(freq * fft.Length / actualSampleRate);
                if (binIdx < 1) binIdx = 1;
                if (binIdx >= n) binIdx = n - 1;

                // Window around the target frequency for stability
                int windowSize = Math.Max(1, (int)(2 * (float)i / BandCount));
                float max = 0;
                for (int k = binIdx; k < binIdx + windowSize && k < n; k++)
                {
                    float r = (sbyte)fft[k * 2];
                    float j = (sbyte)fft[k * 2 + 1];
                    float mag = MathF.Sqrt(r * r + j * j);
                    if (mag > max) max = mag;
                }

                // Normalize with sensitivity for highs
                float sensitivity = 28f;
                float magnitude = max / sensitivity;

                // Dynamic Treble Lift: exponentially increase gain for higher frequencies
                float trebleLift = 1.0f + MathF.Pow(fraction, 2.0f) * 8.0f;

                // Bass normalization: keep low end from clipping
                if (i < 10) trebleLift *= 0.7f;

                float val = magnitude * trebleLift;

                // Compressive reaction curve
                val = MathF.Sqrt(val);

                // Visual continuity clamping
                _spectrumBuffer[i] = Math.Max(0.02f, Math.Min(1.0f, val));
            }

            UpdateFromAudio(_spectrumBuffer);
        }
    }

    /// <summary>
    /// Processes float FFT magnitude or complex bins into the 64 musical frequency bands.
    /// </summary>
    public void ProcessFftData(float[]? fftMagnitudes, float sampleRate = 44100)
    {
        if (fftMagnitudes == null || fftMagnitudes.Length < 4) return;

        int n = fftMagnitudes.Length;
        float actualSampleRate = sampleRate > 0 ? sampleRate : 44100;

        lock (_lock)
        {
            for (int i = 0; i < BandCount; i++)
            {
                float fraction = (float)i / BandCount;
                float freq;

                if (fraction < 0.25f)
                {
                    float f = fraction / 0.25f;
                    freq = 20f + f * (250f - 20f);
                }
                else if (fraction < 0.5f)
                {
                    float f = (fraction - 0.25f) / 0.25f;
                    freq = 250f + f * (1200f - 250f);
                }
                else if (fraction < 0.75f)
                {
                    float f = (fraction - 0.5f) / 0.25f;
                    freq = 1200f + f * (5000f - 1200f);
                }
                else
                {
                    float f = (fraction - 0.75f) / 0.25f;
                    freq = 5000f + f * (12000f - 5000f);
                }

                int binIdx = (int)(freq * (n * 2) / actualSampleRate);
                if (binIdx < 0) binIdx = 0;
                if (binIdx >= n) binIdx = n - 1;

                int windowSize = Math.Max(1, (int)(2 * (float)i / BandCount));
                float max = 0;
                for (int k = binIdx; k < binIdx + windowSize && k < n; k++)
                {
                    float mag = fftMagnitudes[k];
                    if (mag > max) max = mag;
                }

                // Float FFT magnitudes from audio typically range from 0.005 to 0.3.
                // Sensitivity of 0.35f gives proper full-scale dynamic response.
                float sensitivity = 0.35f;
                float magnitude = max / sensitivity;
                float trebleLift = 1.0f + MathF.Pow(fraction, 1.8f) * 6.0f;
                if (i < 8) trebleLift *= 0.65f;
                float val = MathF.Sqrt(MathF.Max(0, magnitude * trebleLift));

                // No noise-floor clamp — silence must produce 0 so bars truly decay.
                _spectrumBuffer[i] = Math.Clamp(val, 0.0f, 1.0f);
            }

            UpdateFromAudio(_spectrumBuffer);
        }
    }

    public float SystemVolumeRatio
    {
        get => _systemVolumeRatio;
        set => _systemVolumeRatio = value;
    }

    public void SetSystemVolumeRatio(float ratio)
    {
        _systemVolumeRatio = ratio;
    }

    /// <summary>
    /// High-precision sampling with Catmull-Rom spline interpolation.
    /// <paramref name="position"/> is normalized between 0.0f (bass) and 1.0f (treble).
    /// </summary>
    public float Sample(float position)
    {
        lock (_lock)
        {
            float virtualIdx = Math.Clamp(position, 0.0f, 1.0f) * (_smoothedFrequencies.Length - 1);
            int i1 = (int)virtualIdx;
            int i0 = Math.Max(0, i1 - 1);
            int i2 = Math.Min(_smoothedFrequencies.Length - 1, i1 + 1);
            int i3 = Math.Min(_smoothedFrequencies.Length - 1, i1 + 2);

            float t = virtualIdx - i1;
            float t2 = t * t;
            float t3 = t2 * t;

            // Catmull-Rom weights
            float f0 = -0.5f * t3 + t2 - 0.5f * t;
            float f1 = 1.5f * t3 - 2.5f * t2 + 1.0f;
            float f2 = -1.5f * t3 + 2.0f * t2 + 0.5f * t;
            float f3 = 0.5f * t3 - 0.5f * t2;

            float val = _smoothedFrequencies[i0] * f0 + _smoothedFrequencies[i1] * f1 +
                        _smoothedFrequencies[i2] * f2 + _smoothedFrequencies[i3] * f3;

            return Math.Max(0.0f, val);
        }
    }

    /// <summary>
    /// Samples all bars for a spectrum renderer in a single lock acquisition using Catmull-Rom interpolation.
    /// </summary>
    public void SampleBars(Span<float> destination, bool mirrored)
    {
        int count = destination.Length;
        if (count <= 0) return;
        int denom = Math.Max(1, count - 1);

        lock (_lock)
        {
            var src = _smoothedFrequencies;
            int maxIdx = src.Length - 1;
            for (int i = 0; i < count; i++)
            {
                float position = (float)i / denom;
                float mirroredPos = mirrored
                    ? (position < 0.5f ? position * 2.0f : (1.0f - position) * 2.0f)
                    : position;

                float virtualIdx = Math.Clamp(mirroredPos, 0.0f, 1.0f) * maxIdx;
                int i1 = (int)virtualIdx;
                int i0 = i1 > 0 ? i1 - 1 : 0;
                int i2 = i1 < maxIdx ? i1 + 1 : maxIdx;
                int i3 = i1 + 2 <= maxIdx ? i1 + 2 : maxIdx;

                float t = virtualIdx - i1;
                float t2 = t * t;
                float t3 = t2 * t;

                float f0 = -0.5f * t3 + t2 - 0.5f * t;
                float f1 = 1.5f * t3 - 2.5f * t2 + 1.0f;
                float f2 = -1.5f * t3 + 2.0f * t2 + 0.5f * t;
                float f3 = 0.5f * t3 - 0.5f * t2;

                float val = src[i0] * f0 + src[i1] * f1 + src[i2] * f2 + src[i3] * f3;
                destination[i] = val > 0.0f ? val : 0.0f;
            }
        }
    }

    /// <summary>
    /// Returns a snapshot of the current 64 smoothed frequency bands.
    /// </summary>
    public float[] GetSmoothedFrequencies()
    {
        lock (_lock)
        {
            float[] copy = new float[_smoothedFrequencies.Length];
            Array.Copy(_smoothedFrequencies, copy, copy.Length);
            return copy;
        }
    }

    /// <summary>
    /// Gets or sets whether music playback is currently active.
    /// When true and no hardware audio capture stream is feeding data, a rhythmic musical fallback keeps the spectrum lively.
    /// </summary>
    public bool IsPlaybackActive { get; set; }

    /// <summary>
    /// Returns a snapshot of the current 64 raw frequency bands.
    /// </summary>
    public float[] GetRawFrequencies()
    {
        lock (_lock)
        {
            float[] copy = new float[_rawFrequencies.Length];
            Array.Copy(_rawFrequencies, copy, copy.Length);
            return copy;
        }
    }

    private readonly Stopwatch _animClock = Stopwatch.StartNew();

    private async Task HeartbeatLoopAsync()
    {
        while (!_cts.IsCancellationRequested)
        {
            try
            {
                if (!await _timer.WaitForNextTickAsync(_cts.Token).ConfigureAwait(false))
                    break;

                long nowTicks = Stopwatch.GetTimestamp();
                float dt = _lastFrameTicks == 0 ? 0.016f : (float)(nowTicks - _lastFrameTicks) / Stopwatch.Frequency;
                _lastFrameTicks = nowTicks;

                // Safety clamp for dt
                if (dt > 0.05f) dt = 0.016f;
                if (dt <= 0f) dt = 0.016f;

                long now = Environment.TickCount64;
                float animSec = (float)_animClock.Elapsed.TotalSeconds;
                bool active = IsPlaybackActive;
                bool anyChanged = false;

                lock (_lock)
                {
                    // Real FFT audio packet arrives within 500ms from WASAPI loopback
                    bool hasRecentAudio = (now - _lastUpdateTime < 500);

                    if (!active && !hasRecentAudio && _isSilent)
                    {
                        continue;
                    }

                    // When real audio is playing, use real FFT frequencies.
                    // When music is playing but hardware audio capture is silent or unavailable,
                    // generate dynamic, natural rhythmic musical beats across frequency bands
                    // so the spectrum visualizer moves dynamically with realistic beats rather than freezing.
                    if (active && !hasRecentAudio && HasLiveCapture)
                    {
                        Array.Clear(_rawFrequencies, 0, _rawFrequencies.Length);
                    }
                    else if (active && !hasRecentAudio)
                    {
                        // Simulated musical beat structure:
                        // Bass thump at ~125 BPM (period ~0.48s), syncopated sub-bass, snare/hi-hat shimmer, and mid-frequency movement.
                        float t = animSec;
                        float beat1 = MathF.Pow(MathF.Max(0f, MathF.Sin(t * 13.09f)), 6.0f); // ~125 BPM kick beat
                        float beat2 = MathF.Pow(MathF.Max(0f, MathF.Sin(t * 6.545f + 1.2f)), 4.0f); // half-time groove
                        float hatBeat = MathF.Pow(MathF.Max(0f, MathF.Sin(t * 26.18f)), 8.0f) * 0.45f; // sixteenth notes

                        for (int i = 0; i < BandCount; i++)
                        {
                            float fraction = (float)i / BandCount;
                            float val = 0f;

                            if (fraction < 0.25f) // Bass region: deep kicks, rhythmic pulses
                            {
                                float bassPulse = (beat1 * 0.85f + beat2 * 0.55f) * (1.0f - fraction * 2.0f);
                                val = bassPulse + 0.15f * MathF.Sin(t * 8f + i * 0.4f);
                            }
                            else if (fraction < 0.6f) // Mid-range: vocals, chords, melodic pulses
                            {
                                float midPulse = beat2 * 0.45f + 0.35f * MathF.Sin(t * 9.5f + i * 0.5f);
                                val = midPulse * (0.8f + 0.2f * MathF.Cos(t * 3f + i));
                            }
                            else // Highs/Treble: hi-hats, cymbals, air
                            {
                                float treblePulse = hatBeat * (0.5f + 0.5f * MathF.Sin(t * 15f + i));
                                val = treblePulse + 0.08f * MathF.Sin(t * 18f + i * 0.8f);
                            }

                            // Dynamic shaping and noise variation for organic look
                            val = MathF.Max(0f, val);
                            _rawFrequencies[i] = Math.Clamp(val * _systemVolumeRatio, 0.0f, 0.95f);
                        }
                    }

                    bool anyEnergy = false;
                    float attackFactor = 1.0f - MathF.Exp(-45f * dt);
                    float decayFactor = 1.0f - MathF.Exp(-12f * dt);

                    for (int i = 0; i < _smoothedFrequencies.Length; i++)
                    {
                        float prev = _smoothedFrequencies[i];
                        float target = (hasRecentAudio || active) ? _rawFrequencies[i] : 0.0f;
                        float factor = (target > prev) ? attackFactor : decayFactor;
                        float next = prev + (target - prev) * factor;

                        if (next < 0.001f) next = 0f;
                        else if (next > 1.0f) next = 1.0f;

                        _smoothedFrequencies[i] = next;
                        if (next > 0f) anyEnergy = true;
                        if (MathF.Abs(next - prev) > 0.0005f) anyChanged = true;
                    }

                    _isSilent = !anyEnergy;
                }

                if (!anyChanged) continue;
                Interlocked.Increment(ref _frameRevision);

                // Fire event and notify listeners only when values actually changed
                try
                {
                    SpectrumUpdated?.Invoke();
                }
                catch { }

                foreach (var action in _listeners.Values)
                {
                    try
                    {
                        action();
                    }
                    catch { }
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"[Spectrum] Heartbeat loop warning: {ex.Message}");
            }
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _cts.Cancel();
        _timer.Dispose();
        _listeners.Clear();
        _cts.Dispose();
    }
}
