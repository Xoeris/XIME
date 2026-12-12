using System.Text.RegularExpressions;

namespace XIME.AI
{
    public sealed class LocalIntentParser
    {
        private sealed class Entry
        {
            public Intent Intent;
            public List<Regex> Patterns = new();
            public Func<Match, string, Dictionary<string, object>> Extractor = (_, __) => new();
        }
        private readonly List<Entry> _table = new();

        public LocalIntentParser()
        {
            Add(Intent.MEDIA_PAUSE, new[] { @"\bpause\b", @"\bstop\b", @"\bhold on\b" }, (_, __) => new());
            Add(Intent.MEDIA_PLAY, new[] { @"\bresume\b", @"\bplay\b", @"\bcontinue\b" }, (_, __) => new());
            Add(Intent.MEDIA_NEXT, new[] { @"\bnext\b", @"\bskip\b", @"\bnext song\b" }, (_, __) => new());
            Add(Intent.MEDIA_VOLUME, new[] { @"volume\s+up", @"louder", @"volume\s+down", @"quieter", @"set\s+volume\s+to\s+(\d+)", @"volume\s+(\d+)" }, (m, n) =>
            {
                var p = new Dictionary<string, object>();
                var t = n.ToLower();
                if (t.Contains("up") || t.Contains("louder")) p["delta"] = "+1";
                else if (t.Contains("down") || t.Contains("quieter")) p["delta"] = "-1";
                else { var mm = Regex.Match(n, @"(\d+)"); if (mm.Success) p["value"] = mm.Groups[1].Value; }
                return p;
            });
            Add(Intent.TV_POWER, new[] { @"turn\s+on.*tv", @"turn\s+off.*tv", @"\btv\s+on\b", @"\btv\s+off\b" }, (_, n) =>
            {
                var p=new Dictionary<string,object>(); p["power"]= n.ToLower().Contains("on") && !n.ToLower().Contains("off") ? "on":"off"; return p;
            });
            Add(Intent.TV_INPUT_SWITCH, new[] { @"switch\s+to\s+hdmi\s*(\d*)", @"change\s+input", @"hdmi\s*(\d+)" }, (m,_)=>{ var p=new Dictionary<string,object>(); p["source"]= m.Groups.Count>1 && !string.IsNullOrEmpty(m.Groups[1].Value) ? "HDMI"+m.Groups[1].Value.Trim() : "HDMI1"; return p; });
            Add(Intent.SYSTEM_SHUTDOWN, new[] { @"\bshut\s*down\b", @"\bshutdown\b", @"\bturn off\b.*\b(computer|laptop|phone|system)?\b", @"\bpower off\b" }, (_, __) => new());
            Add(Intent.SYSTEM_SLEEP, new[] { @"\bgo to sleep\b", @"\bsleep\b" }, (_, __) => new());
            Add(Intent.SYSTEM_LOCK, new[] { @"\block\b" }, (_, __) => new());
            Add(Intent.SYSTEM_STATUS, new[] { @"\bstatus\b", @"\bhow are you\b" }, (_, __) => new());
            Add(Intent.NAVIGATE, new[] { @"open\s+browser\s+on\s+(laptop|phone|tv)", @"navigate\s+to\s+(.+)", @"go\s+to\s+(.+)\s+on\s+(laptop|phone|tv)" }, (m,n)=>{ var p=new Dictionary<string,object>(); ExtractDeviceHint(n,p); if (m.Groups.Count>1) p["action"]=m.Groups[1].Value.Trim(); return p; });
            Add(Intent.APP_LAUNCH, new[] { @"open\s+(.+)", @"launch\s+(.+)", @"start\s+(.+)", @"run\s+(.+)" }, (m, n) =>
            {
                var p = new Dictionary<string, object>(); if (m.Groups.Count>1) p["target"]=m.Groups[1].Value.Trim(); ExtractDeviceHint(n,p); return p;
            });
        }

        private void Add(Intent intent, string[] regexes, Func<Match,string,Dictionary<string,object>> ex)
        {
            var e=new Entry{ Intent=intent, Extractor=ex};
            foreach(var r in regexes) e.Patterns.Add(new Regex(r, RegexOptions.IgnoreCase));
            _table.Add(e);
        }

        private static void ExtractDeviceHint(string normalized, Dictionary<string,object> outDict)
        {
            var t=normalized.ToLower();
            if (t.Contains("laptop")) outDict["deviceHint"]="LAPTOP";
            else if (t.Contains("phone")) outDict["deviceHint"]="PHONE";
            else if (t.Contains(" tv")) outDict["deviceHint"]="TV";
        }

        public ParsedCommand Parse(string? text)
        {
            var raw=text??"";
            var n=Normalize(raw);
            if (string.IsNullOrEmpty(n)) return new ParsedCommand(Intent.QUERY, new Dictionary<string,object>{{"raw",raw}}, raw);
            foreach(var e in _table)
                foreach(var p in e.Patterns)
                {
                    var m=p.Match(n);
                    if (m.Success) { var pr=e.Extractor(m,n); pr.TryAdd("raw", raw); return new ParsedCommand(e.Intent,pr,raw); }
                }
            return new ParsedCommand(Intent.QUERY, new Dictionary<string,object>{{"raw",raw},{"text",n}}, raw);
        }

        private static string Normalize(string s)
        {
            var t=Regex.Replace(s.ToLower().Trim(), @"[^a-z0-9\s]"," ");
            t=Regex.Replace(t, @"\s+"," ").Trim();
            foreach(var f in new[]{"hey sarah","hey","please","could you","would you","can you"})
                t=Regex.Replace(t, @"\b"+Regex.Escape(f)+@"\b"," ");
            return Regex.Replace(t, @"\s+"," ").Trim();
        }
    }
}
