using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;

namespace XIME.Media.Spectrum;

/// <summary>
/// Captures live system audio output (WASAPI Loopback on Windows, the default sink's monitor on Linux) and feeds FFT data into XIME Spectrum.
/// Properly handles COM HRESULT success codes, auto-reconnects on device changes, and supports 16-bit, 24-bit, and 32-bit audio.
/// </summary>
public sealed class SpectrumAudioCapture : IDisposable
{
    private static readonly Lazy<SpectrumAudioCapture> LazyInstance = new(() => new SpectrumAudioCapture(), LazyThreadSafetyMode.ExecutionAndPublication);
    public static SpectrumAudioCapture Instance => LazyInstance.Value;

    private readonly object _stateLock = new();
    private Thread? _captureThread;
    private volatile bool _isRunning;
    private bool _disposed;

    private const int FftSize = 1024;
    private readonly float[] _window = new float[FftSize];
    private readonly float[] _fftReal = new float[FftSize];
    private readonly float[] _fftImag = new float[FftSize];
    private readonly float[] _fftMag = new float[FftSize / 2];

    private SpectrumAudioCapture()
    {
        for (int i = 0; i < FftSize; i++)
        {
            _window[i] = 0.5f * (1.0f - MathF.Cos(2.0f * MathF.PI * i / (FftSize - 1)));
        }
    }

    public void Start()
    {
        if (!OperatingSystem.IsWindows() && !OperatingSystem.IsLinux()) return;

        lock (_stateLock)
        {
            if (_isRunning) return;
            _isRunning = true;
            _captureThread = new Thread(OperatingSystem.IsWindows() ? CaptureWorkerProc : LinuxCaptureWorkerProc)
            {
                Name = "XIME_SpectrumAudioCapture",
                IsBackground = true
            };
            if (OperatingSystem.IsWindows()) _captureThread.SetApartmentState(ApartmentState.MTA);
            _captureThread.Start();
        }
    }

    public void Stop()
    {
        lock (_stateLock)
        {
            if (!_isRunning) return;
            _isRunning = false;
        }
        Spectrum.Instance.Reset();
    }

    private void CaptureWorkerProc()
    {
        while (_isRunning)
        {
            try
            {
                RunCaptureSession();
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] Session error: {ex.Message}");
            }

            if (_isRunning)
            {
                Thread.Sleep(250);
            }
        }
    }

    // --- Linux: record the default sink's monitor through PulseAudio / pipewire-pulse ---

    [StructLayout(LayoutKind.Sequential)]
    private struct PaSampleSpec { public int Format; public uint Rate; public byte Channels; }

    [StructLayout(LayoutKind.Sequential)]
    private struct PaBufferAttr { public uint MaxLength, TLength, PreBuf, MinReq, FragSize; }

    [DllImport("libpulse-simple.so.0")]
    private static extern IntPtr pa_simple_new(string? server, string name, int direction, string device, string streamName,
        ref PaSampleSpec spec, IntPtr channelMap, ref PaBufferAttr attr, out int error);

    [DllImport("libpulse-simple.so.0")]
    private static extern int pa_simple_read(IntPtr stream, float[] data, nuint bytes, out int error);

    [DllImport("libpulse-simple.so.0")]
    private static extern void pa_simple_free(IntPtr stream);

    private void LinuxCaptureWorkerProc()
    {
        const int rate = 48000, chunk = FftSize / 2;
        // A Stop followed by a quick Start leaves the old thread blocked in a read; it ends when it sees it was replaced.
        bool Current() => _isRunning && _captureThread == Thread.CurrentThread;
        while (Current())
        {
            var stream = IntPtr.Zero;
            try
            {
                var spec = new PaSampleSpec { Format = 5 /* float32 LE */, Rate = rate, Channels = 1 };
                var attr = new PaBufferAttr { MaxLength = uint.MaxValue, TLength = uint.MaxValue, PreBuf = uint.MaxValue, MinReq = uint.MaxValue, FragSize = chunk * sizeof(float) };
                stream = pa_simple_new(null, "XIME Spectrum", 2 /* record */, "@DEFAULT_MONITOR@", "visualizer", ref spec, IntPtr.Zero, ref attr, out _);
                if (stream != IntPtr.Zero)
                {
                    Spectrum.Instance.HasLiveCapture = true;
                    var samples = new float[chunk];
                    var accumulator = new float[FftSize];
                    int accumulated = 0;
                    float level = 0f;
                    while (Current() && pa_simple_read(stream, samples, chunk * sizeof(float), out _) >= 0)
                    {
                        // The monitor follows the volume slider, so level it: the bars should follow the music, not the volume.
                        float peak = 0f;
                        foreach (var v in samples) peak = MathF.Max(peak, MathF.Abs(v));
                        level = MathF.Max(peak, level * 0.998f);
                        float gain = Math.Clamp(0.7f / MathF.Max(level, 0.0001f), 1f, 40f);
                        for (int i = 0; i < chunk; i++) samples[i] *= gain;
                        AccumulateMono(samples, chunk, 1, accumulator, ref accumulated, rate);
                    }
                }
            }
            catch (DllNotFoundException) { return; } // no PulseAudio client library
            catch (Exception ex)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] Session error: {ex.Message}");
            }
            finally
            {
                if (stream != IntPtr.Zero) pa_simple_free(stream);
            }

            if (Current())
            {
                Spectrum.Instance.HasLiveCapture = false;
                Thread.Sleep(1000);
            }
        }
    }

    private void RunCaptureSession()
    {
        IMMDeviceEnumerator? enumerator = null;
        IMMDevice? device = null;
        IAudioClient? audioClient = null;
        IAudioCaptureClient? captureClient = null;
        IntPtr waveFormatPtr = IntPtr.Zero;

        try
        {
            var clsid = new Guid("BCDE0395-E52F-467C-8E3D-C4579291692E");
            var enumType = Type.GetTypeFromCLSID(clsid);
            if (enumType == null) return;

            enumerator = (IMMDeviceEnumerator?)Activator.CreateInstance(enumType);
            if (enumerator == null) return;

            // eRender = 0, eConsole = 0 (primary default playback endpoint)
            int hr = enumerator.GetDefaultAudioEndpoint(0, 0, out device);
            if (hr < 0 || device == null)
            {
                // Fallback to eMultimedia = 1
                hr = enumerator.GetDefaultAudioEndpoint(0, 1, out device);
                if (hr < 0 || device == null)
                {
                    Debug.WriteLine($"[SpectrumAudioCapture] GetDefaultAudioEndpoint failed: 0x{hr:X8}");
                    return;
                }
            }

            var audioClientGuid = typeof(IAudioClient).GUID;
            hr = device.Activate(ref audioClientGuid, 7 /* CLSCTX_ALL */, IntPtr.Zero, out var audioClientObj);
            if (hr < 0 || audioClientObj == null)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] Activate IAudioClient failed: 0x{hr:X8}");
                return;
            }

            audioClient = (IAudioClient)audioClientObj;
            hr = audioClient.GetMixFormat(out waveFormatPtr);
            if (hr < 0 || waveFormatPtr == IntPtr.Zero)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] GetMixFormat failed: 0x{hr:X8}");
                return;
            }

            var waveFormat = Marshal.PtrToStructure<WAVEFORMATEX>(waveFormatPtr);
            int sampleRate = (int)waveFormat.nSamplesPerSec;
            int channels = waveFormat.nChannels;
            short bitsPerSample = waveFormat.wBitsPerSample;

            audioClient.GetDevicePeriod(out long defPeriod, out _);
            long bufferDuration = Math.Max(defPeriod, 1000000); // 100ms
            const uint AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000;

            hr = audioClient.Initialize(0 /* AUDCLNT_SHAREMODE_SHARED */, AUDCLNT_STREAMFLAGS_LOOPBACK, bufferDuration, 0, waveFormatPtr, IntPtr.Zero);
            if (hr < 0)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] audioClient.Initialize failed: 0x{hr:X8}");
                return;
            }

            var captureClientGuid = typeof(IAudioCaptureClient).GUID;
            hr = audioClient.GetService(ref captureClientGuid, out var captureClientObj);
            if (hr < 0 || captureClientObj == null)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] GetService IAudioCaptureClient failed: 0x{hr:X8}");
                return;
            }

            captureClient = (IAudioCaptureClient)captureClientObj;
            hr = audioClient.Start();
            if (hr < 0)
            {
                Debug.WriteLine($"[SpectrumAudioCapture] audioClient.Start failed: 0x{hr:X8}");
                return;
            }
            Debug.WriteLine($"[SpectrumAudioCapture] Capture started: {sampleRate}Hz, {channels}ch, {bitsPerSample}bit");

            var monoAccumulator = new float[FftSize];
            int samplesAccumulated = 0;

            while (_isRunning)
            {
                hr = captureClient.GetNextPacketSize(out uint packetLength);
                if (hr < 0) break; // Device invalidated or fatal error

                if (packetLength == 0)
                {
                    Thread.Sleep(5);
                    continue;
                }

                while (packetLength > 0 && _isRunning)
                {
                    hr = captureClient.GetBuffer(out IntPtr pData, out uint numFramesRead, out uint flags, out _, out _);
                    if (hr < 0) break;

                    if (hr >= 0 && numFramesRead > 0)
                    {
                        bool isSilent = (flags & 1 /* AUDCLNT_BUFFERFLAGS_SILENT */) != 0;
                        if (isSilent)
                        {
                            // Feed zeros so the FFT sees silence and bars decay naturally.
                            ReadZeroSamples(numFramesRead, channels, monoAccumulator, ref samplesAccumulated, sampleRate);
                        }
                        else if (pData != IntPtr.Zero)
                        {
                            ReadSamples(pData, numFramesRead, channels, bitsPerSample, monoAccumulator, ref samplesAccumulated, sampleRate);
                        }
                    }

                    captureClient.ReleaseBuffer(numFramesRead);
                    hr = captureClient.GetNextPacketSize(out packetLength);
                    if (hr < 0) break;
                }
            }
        }
        finally
        {
            try { audioClient?.Stop(); } catch { }
            if (waveFormatPtr != IntPtr.Zero) Marshal.FreeCoTaskMem(waveFormatPtr);
            if (captureClient != null && Marshal.IsComObject(captureClient)) Marshal.ReleaseComObject(captureClient);
            if (audioClient != null && Marshal.IsComObject(audioClient)) Marshal.ReleaseComObject(audioClient);
            if (device != null && Marshal.IsComObject(device)) Marshal.ReleaseComObject(device);
            if (enumerator != null && Marshal.IsComObject(enumerator)) Marshal.ReleaseComObject(enumerator);
        }
    }

    private void ReadSamples(IntPtr pData, uint frames, int channels, int bitsPerSample, float[] accumulator, ref int accumulated, int sampleRate)
    {
        int totalSamples = (int)frames * channels;
        if (totalSamples <= 0 || channels <= 0) return;

        // --- fast path for the common 32-bit IEEE float mix format ---
        if (bitsPerSample == 32)
        {
            var sampleBuf = new float[totalSamples];
            Marshal.Copy(pData, sampleBuf, 0, totalSamples);
            AccumulateMono(sampleBuf, frames, channels, accumulator, ref accumulated, sampleRate);
        }
        else if (bitsPerSample == 16)
        {
            var sampleBuf = new short[totalSamples];
            Marshal.Copy(pData, sampleBuf, 0, totalSamples);
            var floatBuf = new float[totalSamples];
            for (int k = 0; k < totalSamples; k++) floatBuf[k] = sampleBuf[k] / 32768.0f;
            AccumulateMono(floatBuf, frames, channels, accumulator, ref accumulated, sampleRate);
        }
        else if (bitsPerSample == 24)
        {
            var byteBuf = new byte[totalSamples * 3];
            Marshal.Copy(pData, byteBuf, 0, byteBuf.Length);
            var floatBuf = new float[totalSamples];
            for (int k = 0; k < totalSamples; k++)
            {
                int s = k * 3;
                int val24 = byteBuf[s] | (byteBuf[s + 1] << 8) | ((sbyte)byteBuf[s + 2] << 16);
                floatBuf[k] = val24 / 8388608.0f;
            }
            AccumulateMono(floatBuf, frames, channels, accumulator, ref accumulated, sampleRate);
        }
    }

    private void ReadZeroSamples(uint frames, int channels, float[] accumulator, ref int accumulated, int sampleRate)
    {
        // Inject silence samples so the FFT accumulates zeros — bars will decay toward 0.
        for (uint f = 0; f < frames; f++)
        {
            accumulator[accumulated++] = 0f;
            if (accumulated >= FftSize)
            {
                ProcessBlock(accumulator, sampleRate);
                Array.Copy(accumulator, FftSize / 2, accumulator, 0, FftSize / 2);
                accumulated = FftSize / 2;
            }
        }
    }

    private void AccumulateMono(float[] sampleBuf, uint frames, int channels, float[] accumulator, ref int accumulated, int sampleRate)
    {
        for (uint f = 0; f < frames; f++)
        {
            float mono = 0f;
            int baseIdx = (int)f * channels;
            for (int c = 0; c < channels; c++)
            {
                mono += sampleBuf[baseIdx + c];
            }
            mono /= channels;

            accumulator[accumulated++] = mono;
            if (accumulated >= FftSize)
            {
                ProcessBlock(accumulator, sampleRate);
                Array.Copy(accumulator, FftSize / 2, accumulator, 0, FftSize / 2);
                accumulated = FftSize / 2;
            }
        }
    }

    private void ProcessBlock(float[] samples, int sampleRate)
    {
        for (int i = 0; i < FftSize; i++)
        {
            _fftReal[i] = samples[i] * _window[i];
            _fftImag[i] = 0.0f;
        }

        ComputeFft(_fftReal, _fftImag);

        int half = FftSize / 2;
        for (int i = 0; i < half; i++)
        {
            float r = _fftReal[i];
            float im = _fftImag[i];
            _fftMag[i] = MathF.Sqrt(r * r + im * im) / half;
        }

        Spectrum.Instance.ProcessFftData(_fftMag, sampleRate);
    }

    private static void ComputeFft(float[] real, float[] imag)
    {
        int n = real.Length;
        int j = 0;
        for (int i = 0; i < n - 1; i++)
        {
            if (i < j)
            {
                (real[i], real[j]) = (real[j], real[i]);
                (imag[i], imag[j]) = (imag[j], imag[i]);
            }
            int k = n / 2;
            while (k <= j)
            {
                j -= k;
                k /= 2;
            }
            j += k;
        }

        for (int len = 2; len <= n; len <<= 1)
        {
            float angle = -2.0f * MathF.PI / len;
            float wstepR = MathF.Cos(angle);
            float wstepI = MathF.Sin(angle);

            for (int i = 0; i < n; i += len)
            {
                float wR = 1.0f;
                float wI = 0.0f;
                int halfLen = len >> 1;

                for (int m = 0; m < halfLen; m++)
                {
                    int u = i + m;
                    int v = i + m + halfLen;

                    float tr = wR * real[v] - wI * imag[v];
                    float ti = wR * imag[v] + wI * real[v];

                    real[v] = real[u] - tr;
                    imag[v] = imag[u] - ti;
                    real[u] += tr;
                    imag[u] += ti;

                    float nextWR = wR * wstepR - wI * wstepI;
                    wI = wR * wstepI + wI * wstepR;
                    wR = nextWR;
                }
            }
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        Stop();
    }
}

#region Windows CoreAudio COM Interop

[ComImport]
[Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
internal class MMDeviceEnumeratorComObject { }

[ComImport]
[Guid("A95664D2-9614-4F35-A746-DE8DB63617E6")]
[InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
internal interface IMMDeviceEnumerator
{
    [PreserveSig]
    int EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr ppDevices);

    [PreserveSig]
    int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice ppEndpoint);
}

[ComImport]
[Guid("D666063F-1587-4E43-81F1-B948E807363F")]
[InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
internal interface IMMDevice
{
    [PreserveSig]
    int Activate(ref Guid iid, int dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
}

[ComImport]
[Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2")]
[InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
internal interface IAudioClient
{
    [PreserveSig]
    int Initialize(int shareMode, uint streamFlags, long hnsBufferDuration, long hnsPeriodicity, IntPtr pFormat, IntPtr audioSessionGuid);

    [PreserveSig]
    int GetBufferSize(out uint pNumBufferFrames);

    [PreserveSig]
    int GetStreamLatency(out long phnsLatency);

    [PreserveSig]
    int GetCurrentPadding(out uint pNumPaddingFrames);

    [PreserveSig]
    int IsFormatSupported(int shareMode, IntPtr pFormat, out IntPtr ppClosestMatch);

    [PreserveSig]
    int GetMixFormat(out IntPtr ppDeviceFormat);

    [PreserveSig]
    int GetDevicePeriod(out long phnsDefaultDevicePeriod, out long phnsMinimumDevicePeriod);

    [PreserveSig]
    int Start();

    [PreserveSig]
    int Stop();

    [PreserveSig]
    int Reset();

    [PreserveSig]
    int SetEventHandle(IntPtr eventHandle);

    [PreserveSig]
    int GetService(ref Guid riid, [MarshalAs(UnmanagedType.IUnknown)] out object ppv);
}

[ComImport]
[Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317")]
[InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
internal interface IAudioCaptureClient
{
    [PreserveSig]
    int GetBuffer(out IntPtr ppData, out uint pNumFramesToRead, out uint pdwFlags, out ulong pu64DevicePosition, out ulong pu64QPCPosition);

    [PreserveSig]
    int ReleaseBuffer(uint numFramesRead);

    [PreserveSig]
    int GetNextPacketSize(out uint pNumFramesInNextPacket);
}

[StructLayout(LayoutKind.Sequential)]
internal struct WAVEFORMATEX
{
    public ushort wFormatTag;
    public ushort nChannels;
    public uint nSamplesPerSec;
    public uint nAvgBytesPerSec;
    public ushort nBlockAlign;
    public short wBitsPerSample;
    public ushort cbSize;
}

#endregion