namespace XIME.AI
{
    public sealed class ParsedCommand
    {
        public Intent Intent { get; }
        public Dictionary<string, object> Params { get; }
        public string RawText { get; }
        public ParsedCommand(Intent intent, Dictionary<string, object>? @params, string rawText)
        {
            Intent = intent; Params = @params ?? new Dictionary<string, object>(); RawText = rawText ?? "";
        }
        public override string ToString() => $"{Intent} {string.Join(",", Params)} raw='{RawText}'";
    }
}
