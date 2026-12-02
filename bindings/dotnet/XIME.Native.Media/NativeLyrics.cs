using System.Text;

namespace XIME.Interop.PInvoke.Media;

public enum LyricsOutputFormat
{
    Plain = 0,
    Lrc = 1,
    EnhancedLrc = 2,
}

public readonly record struct ParsedLyricWord(string Text, long Start, long Duration, int CharStart, int CharEnd);
public readonly record struct ParsedLyricLine(long Time, long Duration, string Text, IReadOnlyList<ParsedLyricWord> Words);
public readonly record struct ParsedLyrics(bool Synced, IReadOnlyList<ParsedLyricLine> Lines);

/// <summary>C# bindings for XIME's native LRC/TTML lyrics parsers and ID3v2 USLT reader.</summary>
public static unsafe class NativeLyrics
{
    public static ParsedLyrics ParseLrc(string? text)
    {
        if (string.IsNullOrEmpty(text))
            return new ParsedLyrics(false, Array.Empty<ParsedLyricLine>());

        IntPtr handle;
        fixed (char* ptr = text)
        {
            Check(NativeMethods.xime_lyrics_parse(ptr, (nuint)text.Length, out handle));
        }

        try
        {
            Check(NativeMethods.xime_lyrics_info(handle, out var synced, out var lineCount));
            var lines = new List<ParsedLyricLine>((int)lineCount);
            for (nuint i = 0; i < lineCount; i++)
            {
                Check(NativeMethods.xime_lyrics_line(handle, i, out var line));
                var lineText = line.Text != null && line.TextLength > 0
                    ? new string(line.Text, 0, (int)line.TextLength)
                    : string.Empty;
                var words = new List<ParsedLyricWord>((int)line.WordCount);
                for (nuint j = 0; j < line.WordCount; j++)
                {
                    Check(NativeMethods.xime_lyrics_word(handle, i, j, out var word));
                    var wordText = word.Text != null && word.TextLength > 0
                        ? new string(word.Text, 0, (int)word.TextLength)
                        : string.Empty;
                    words.Add(new ParsedLyricWord(wordText, word.Start, word.Duration, word.CharStart, word.CharEnd));
                }
                lines.Add(new ParsedLyricLine(line.Time, line.Duration, lineText, words));
            }
            return new ParsedLyrics(synced != 0, lines);
        }
        finally
        {
            NativeMethods.xime_lyrics_destroy(handle);
        }
    }

    /// <summary>Parses TTML XML and formats it to Plain, LRC, or Enhanced LRC. Returns null if empty or no word times for Enhanced LRC.</summary>
    public static string? ConvertTtml(string? xml, LyricsOutputFormat format)
    {
        if (string.IsNullOrEmpty(xml)) return null;

        IntPtr ttml;
        fixed (char* ptr = xml)
        {
            Check(NativeMethods.xime_ttml_parse(ptr, (nuint)xml.Length, out ttml));
        }

        try
        {
            Check(NativeMethods.xime_ttml_line_count(ttml, out var lineCount));
            if (lineCount == 0) return null;

            var sourceLines = new NativeTtmlSourceLine[lineCount];
            var unitArrays = new NativeTtmlUnit[lineCount][];
            var handles = new System.Runtime.InteropServices.GCHandle[lineCount];
            try
            {
                for (nuint i = 0; i < lineCount; i++)
                {
                    Check(NativeMethods.xime_ttml_get_line(ttml, i, out var line));
                    var units = new NativeTtmlUnit[line.UnitCount];
                    for (nuint j = 0; j < line.UnitCount; j++)
                    {
                        Check(NativeMethods.xime_ttml_get_unit(ttml, i, j, out units[j]));
                    }
                    unitArrays[i] = units;
                    handles[i] = System.Runtime.InteropServices.GCHandle.Alloc(units, System.Runtime.InteropServices.GCHandleType.Pinned);
                    sourceLines[i] = new NativeTtmlSourceLine
                    {
                        Start = line.Start,
                        Section = line.Section,
                        SectionLength = line.SectionLength,
                        Units = units.Length > 0 ? (NativeTtmlUnit*)handles[i].AddrOfPinnedObject() : null,
                        UnitCount = (nuint)units.Length,
                    };
                }

                IntPtr outText;
                fixed (NativeTtmlSourceLine* linesPtr = sourceLines)
                {
                    Check(NativeMethods.xime_ttml_format(linesPtr, lineCount, (int)format, out outText));
                }
                return TakeText(outText);
            }
            finally
            {
                for (int i = 0; i < handles.Length; i++)
                {
                    if (handles[i].IsAllocated) handles[i].Free();
                }
            }
        }
        finally
        {
            NativeMethods.xime_ttml_destroy(ttml);
        }
    }

    /// <summary>Reads the first ID3v2 USLT frame from an audio file, or null if none.</summary>
    public static string? ReadId3Lyrics(string? path)
    {
        if (string.IsNullOrEmpty(path)) return null;
        var utf8 = Encoding.UTF8.GetBytes(path);
        IntPtr outText;
        fixed (byte* ptr = utf8)
        {
            Check(NativeMethods.xime_id3_lyrics(ptr, (nuint)utf8.Length, out outText));
        }
        return TakeText(outText);
    }

    internal static string? TakeText(IntPtr handle)
    {
        if (handle == IntPtr.Zero) return null;
        try
        {
            var data = NativeMethods.xime_text_data(handle, out var length);
            return data != null && length > 0 ? new string(data, 0, (int)length) : string.Empty;
        }
        finally
        {
            NativeMethods.xime_text_destroy(handle);
        }
    }

    internal static void Check(int status)
    {
        if (status != 0) throw new XimeException((XimeStatus)status);
    }
}
