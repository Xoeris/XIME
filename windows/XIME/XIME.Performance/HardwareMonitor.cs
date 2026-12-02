using System.Diagnostics;
using System.Management;

namespace XIME.Performance;

public class HardwareMonitor : IDisposable
{
    private readonly PerformanceCounter _cpuCounter;

    public HardwareMonitor()
    {
        _cpuCounter = new PerformanceCounter("Processor", "% Processor Time", "_Total");
        // First call always returns 0
        _cpuCounter.NextValue();
    }

    public double GetCpuUsage()
    {
        return _cpuCounter.NextValue();
    }

    public double GetRamUsage()
    {
        try
        {
            using var searcher = new ManagementObjectSearcher("SELECT FreePhysicalMemory, TotalVisibleMemorySize FROM Win32_OperatingSystem");
            foreach (var obj in searcher.Get())
            {
                var total = Convert.ToDouble(obj["TotalVisibleMemorySize"]);
                var free = Convert.ToDouble(obj["FreePhysicalMemory"]);
                return (total - free) / 1024; // MB
            }
        }
        catch
        {
            // Fallback to process working set if Management fails
            return Process.GetCurrentProcess().WorkingSet64 / (1024.0 * 1024.0);
        }
        return 0;
    }

    public void Dispose()
    {
        _cpuCounter.Dispose();
    }
}
