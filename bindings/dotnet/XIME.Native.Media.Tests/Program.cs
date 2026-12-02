using XIME.Interop.PInvoke;
using XIME.Interop.PInvoke.Media;

static void Check(bool ok, string what)
{
    if (!ok) throw new Exception("FAIL: " + what);
}

using var queue = new PlaybackQueue(42);
Check(queue.CurrentIndex == -1 && queue.Next() == 0 && queue.Items().Length == 0, "empty");
queue.SetItems([10, 20, 30]);
Check(queue.Current == 10 && queue.Next() == 20 && queue.PeekNext() == 30 && queue.PeekPrevious() == 10, "walk");
queue.SetRepeat(RepeatMode.All);
Check(queue.Next() == 30 && queue.Next() == 10 && queue.Previous() == 30, "repeat all");
Check(queue.Move(0, 2) && !queue.Move(0, 3) && !queue.Remove(-1), "bounds");
Check(queue.Items().SequenceEqual(new ulong[] { 20, 30, 10 }), "order");
queue.JumpTo(1);
Check(queue.Remove(0) && queue.CurrentIndex == 0 && queue.Current == 30, "remove");
queue.SetShuffle(true);
Check(queue.Items().Order().SequenceEqual(new ulong[] { 10, 20, 30 }) && queue.Current == 30, "shuffle keeps current");

using var twin = new PlaybackQueue(42);
using var same = new PlaybackQueue(42);
foreach (var q in new[] { twin, same }) { q.SetShuffle(true); q.SetItems(Enumerable.Range(1, 40).Select(i => (ulong)i).ToArray()); }
Check(twin.Items().SequenceEqual(same.Items()), "same seed, same order");

queue.Dispose();
try { _ = queue.Current; Check(false, "use after dispose"); }
catch (ObjectDisposedException) { }
// The player, on the discarding output: two short tracks played back to back. Non-ASCII name checks UTF-8.
var folder = Directory.CreateTempSubdirectory("xime-player-").FullName;
try
{
    var first = Path.Combine(folder, "one é 音.wav");
    var second = Path.Combine(folder, "two.wav");
    WriteWav(first, 300);
    WriteWav(second, 400);

    using (var follows = new Player(0))
        try { follows.StartOutput(silent: true); Check(false, "output needs a fixed rate"); }
        catch (XimeException e) { Check(e.Status == XimeStatus.InvalidArgument, "rate status"); }

    var player = new Player();
    Check(player.Snapshot().State == PlaybackState.Idle, "idle");
    Check(!player.SetNext(second, 2) && !player.Load(Path.Combine(folder, "missing.wav"), 9), "refused");
    Check(player.Load(first, 1) && player.SetNext(second, 2), "load");
    Check(player.Snapshot() is { State: PlaybackState.Paused, Id: 1, DurationMs: >= 290 and <= 310 }, "loaded");
    player.SetFade(0);
    player.SetCrossfade(0);
    player.SetNormalization(true, 1f);
    player.SetResonance(true, 50);
    player.Seek(100);
    player.StartOutput(silent: true);
    player.StartOutput(silent: true); // already running
    player.Play();
    Wait(() => player.Snapshot().Id == 2, "moves to the next track");
    player.Pause();
    Check(player.Snapshot().State == PlaybackState.Paused && !player.CrossfadeToNext(), "pause");
    player.Play();
    Wait(() => player.Snapshot().State == PlaybackState.Ended, "ends");
    player.StopOutput();
    player.StartOutput(silent: true);
    player.ClearNext();
    player.Stop();
    Check(player.Snapshot().State == PlaybackState.Idle, "stopped");
    player.SetVolume(0.5f);

    // The transport keeps the player alive, and asks for tracks by position.
    var tracks = new[] { first, second };
    using (var transport = new Transport(player, 1))
    {
        transport.SetCrossfade(100);
        transport.SetModes(false, RepeatMode.None);
        transport.Change(tracks.Length, 0, Environment.TickCount64);
        var loads = new List<int>();
        Wait(() =>
        {
            var now = Environment.TickCount64;
            var load = transport.Tick(tracks.Length, now);
            if (load >= 0)
            {
                loads.Add(load);
                transport.Loaded(player.Load(tracks[load], (ulong)load + 1), now);
            }
            return loads.Count == 2 && !transport.Snapshot(now).Playing;
        }, "the transport plays the list and stops");
        Check(loads.SequenceEqual([0, 1]) && transport.Snapshot(0).Index == 1, "order");
        transport.Reset(-1);
        transport.Next(tracks.Length, true, 0);
        transport.Previous(tracks.Length, 0);
        transport.Pause();
        transport.Resume(0);
        transport.Cue(0);
        transport.Stop();
    }
    player.Dispose(); // with the output still running
    try { player.Play(); Check(false, "player use after dispose"); }
    catch (ObjectDisposedException) { }
}
finally { Directory.Delete(folder, recursive: true); }

// Lyrics reading, TTML conversion, lyrics search matching, and track matching.
var lrc = NativeLyrics.ParseLrc("[00:01.00]<00:01.00>Hello <00:01.50>world<00:02.00>\n[00:03.00]Second line");
Check(lrc.Synced && lrc.Lines.Count == 2 && lrc.Lines[0].Words.Count == 2 && lrc.Lines[0].Words[0].Text.Trim() == "Hello", "lrc parse");
var ttmlXml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div><p begin=\"00:01.000\" end=\"00:02.500\"><span begin=\"00:01.000\" end=\"00:01.500\">Hi </span><span begin=\"00:01.500\" end=\"00:02.500\">there</span></p></div></body></tt>";
var elrc = NativeLyrics.ConvertTtml(ttmlXml, LyricsOutputFormat.EnhancedLrc);
Check(elrc != null && elrc.Contains("Hi") && LyricsMatching.IsWordTimed(elrc), "ttml convert");
Check(LyricsMatching.CleanSongTitle("Song (Official Video)") == "Song", "clean title");
Check(LyricsMatching.CleanArtistName("Artist feat. Guest") == "Artist", "clean artist");
Check(LyricsMatching.MatchScore("Hello", "Adele", "25", 295, "Hello", "Adele", "25", 295) >= 90, "lyrics match score");
Check(LyricsMatching.NeteaseToLrc("[1000,2000](1000,500,0)Hi (1500,500,0)there") is { Length: > 0 } n && LyricsMatching.IsWordTimed(n), "netease yrc");
var matchedIdx = TrackMatcher.FindBestTrack("Midnight City (Remastered)", "M83", -1,
[
    new TrackEntry(1, "Other Song", "M83"),
    new TrackEntry(2, "Midnight City", "M83"),
]);
Check(matchedIdx == 1, "track match");

Console.WriteLine("P/Invoke media binding ok");

static void Wait(Func<bool> done, string what)
{
    var clock = System.Diagnostics.Stopwatch.StartNew();
    while (!done())
    {
        Check(clock.ElapsedMilliseconds < 5000, what);
        Thread.Sleep(10);
    }
}

// 16-bit mono 48 kHz.
static void WriteWav(string path, int milliseconds)
{
    var bytes = 48 * milliseconds * 2;
    using var w = new BinaryWriter(File.Create(path));
    w.Write("RIFF"u8); w.Write(36 + bytes); w.Write("WAVEfmt "u8);
    w.Write(16); w.Write((short)1); w.Write((short)1); w.Write(48000); w.Write(96000); w.Write((short)2); w.Write((short)16);
    w.Write("data"u8); w.Write(bytes);
    w.Write(new byte[bytes]);
}
