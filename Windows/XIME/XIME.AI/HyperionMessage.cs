using System.Text.Json;
using System.Text.Json.Serialization;

namespace XIME.AI
{
    public sealed class HyperionMessage
    {
        [JsonPropertyName("hyperionProtocolVersion")] public int HyperionProtocolVersion { get; set; } = 1;
        [JsonPropertyName("messageId")] public string MessageId { get; set; } = Guid.NewGuid().ToString();
        [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = "";
        [JsonPropertyName("type")] public MessageType Type { get; set; }
        [JsonPropertyName("intent")] public Intent? Intent { get; set; }
        [JsonPropertyName("params")] public Dictionary<string, object> Params { get; set; } = new();
        [JsonPropertyName("timestamp")] public long Timestamp { get; set; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

        public HyperionMessage() { }

        public static HyperionMessage Command(string deviceId, Intent intent, Dictionary<string, object>? @params = null) => new()
        {
            MessageId = Guid.NewGuid().ToString(), DeviceId = deviceId, Type = MessageType.COMMAND, Intent = intent,
            Params = @params ?? new(), Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };

        public static HyperionMessage PairRequest(string deviceId) => new()
        {
            MessageId = Guid.NewGuid().ToString(), DeviceId = deviceId, Type = MessageType.PAIR_REQUEST,
            Params = new() { ["pairSecret"] = Guid.NewGuid().ToString() }, Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        }; // PHASE1-INSECURE

        public static HyperionMessage PairResponse(string deviceId, string pairedKey) => new()
        {
            MessageId = Guid.NewGuid().ToString(), DeviceId = deviceId, Type = MessageType.PAIR_RESPONSE,
            Params = new() { ["pairedKey"] = pairedKey }, Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };

        public static HyperionMessage Ack(string deviceId, string replyTo) => new()
        {
            MessageId = Guid.NewGuid().ToString(), DeviceId = deviceId, Type = MessageType.ACK,
            Params = new() { ["replyTo"] = replyTo }
        };

        public static HyperionMessage Result(string deviceId, string replyTo, object result) => new()
        {
            MessageId = Guid.NewGuid().ToString(), DeviceId = deviceId, Type = MessageType.RESULT,
            Params = new() { ["replyTo"] = replyTo, ["result"] = result }
        };

        private static readonly JsonSerializerOptions _opts = new() { PropertyNamingPolicy = null, DefaultIgnoreCondition = JsonIgnoreCondition.Never };
        public string ToJson() => JsonSerializer.Serialize(this, _opts);
        public static HyperionMessage? FromJson(string json) => JsonSerializer.Deserialize<HyperionMessage>(json, _opts);
    }
}
