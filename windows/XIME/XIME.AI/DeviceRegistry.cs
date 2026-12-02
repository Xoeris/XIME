using System.Collections.Concurrent;

namespace XIME.AI
{
    public interface IDeviceRegistry
    {
        void Register(DeviceRecord device);
        void Revoke(string deviceId);
        DeviceRecord? Get(string deviceId);
        IReadOnlyList<DeviceRecord> All();
    }

    public sealed class InMemoryDeviceRegistry : IDeviceRegistry
    {
        private readonly ConcurrentDictionary<string, DeviceRecord> _store = new();

        public void Register(DeviceRecord device) => _store[device.DeviceId] = device;
        public void Revoke(string deviceId) => _store.TryRemove(deviceId, out _);
        public DeviceRecord? Get(string deviceId) => _store.TryGetValue(deviceId, out var v) ? v : null;
        public IReadOnlyList<DeviceRecord> All() => _store.Values.ToList();
    }
}
