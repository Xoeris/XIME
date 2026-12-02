namespace XIME.AI
{
    public sealed class DeviceRecord
    {
        public string DeviceId { get; }
        public DeviceType DeviceType { get; }
        public HashSet<Intent> Capabilities { get; }
        public string PairedKey { get; } // PHASE1-INSECURE: plaintext
        public long PairedAt { get; }

        public DeviceRecord(string deviceId, DeviceType deviceType, IEnumerable<Intent> capabilities, string pairedKey, long pairedAt)
        {
            DeviceId = deviceId; DeviceType = deviceType;
            Capabilities = new HashSet<Intent>(capabilities ?? Array.Empty<Intent>());
            PairedKey = pairedKey; PairedAt = pairedAt;
        }
    }
}
