using System.Net.WebSockets;
using System.Text;

namespace XIME.AI
{
    // Minimal WebSocket client — mirrors XIME.AI.HyperionNet.HyperionClient (Android)
    // Connection-per-agent, not singleton (spec §1 hub topology)
    public sealed class HyperionClient : IAsyncDisposable
    {
        private ClientWebSocket? _ws;
        private CancellationTokenSource _cts = new();

        public event Action<HyperionMessage>? OnMessage;

        public async Task<bool> ConnectAsync(string hostPort, CancellationToken ct = default)
        {
            var url = hostPort.StartsWith("ws") ? hostPort : $"ws://{hostPort}/";
            _ws = new ClientWebSocket();
            try { await _ws.ConnectAsync(new Uri(url), ct); _ = ReceiveLoop(); return true; }
            catch { return false; }
        }

        public async Task SendAsync(HyperionMessage msg, CancellationToken ct = default)
        {
            if (_ws?.State != WebSocketState.Open) throw new InvalidOperationException("Not connected");
            var json = msg.ToJson();
            var bytes = Encoding.UTF8.GetBytes(json);
            await _ws.SendAsync(bytes, WebSocketMessageType.Text, true, ct);
        }

        private async Task ReceiveLoop()
        {
            var buf = new byte[8192];
            try
            {
                while (_ws != null && _ws.State == WebSocketState.Open && !_cts.IsCancellationRequested)
                {
                    var sb = new StringBuilder();
                    WebSocketReceiveResult r;
                    do
                    {
                        r = await _ws.ReceiveAsync(buf, _cts.Token);
                        if (r.MessageType == WebSocketMessageType.Close) return;
                        sb.Append(Encoding.UTF8.GetString(buf, 0, r.Count));
                    } while (!r.EndOfMessage);
                    var m = HyperionMessage.FromJson(sb.ToString());
                    if (m != null) OnMessage?.Invoke(m);
                }
            }
            catch (OperationCanceledException) { }
        }

        public async ValueTask DisposeAsync()
        {
            _cts.Cancel();
            if (_ws != null)
            {
                try { if (_ws.State == WebSocketState.Open) await _ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "bye", CancellationToken.None); } catch { }
                _ws.Dispose();
            }
            _cts.Dispose();
        }
    }
}
