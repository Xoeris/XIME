using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Media;

internal static unsafe partial class NativeMethods
{
    private const string Library = "xime_media_c";

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_create(uint abiVersion, long seed, out QueueHandle queue);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_queue_destroy(IntPtr queue);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_set_items(QueueHandle queue, ulong* items, nuint count);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_set_shuffle(QueueHandle queue, int enabled, int reorder);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_set_repeat(QueueHandle queue, int mode);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_jump_to(QueueHandle queue, int index);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_current_index(QueueHandle queue, out int index);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_current(QueueHandle queue, out ulong item);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_next(QueueHandle queue, out ulong item);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_previous(QueueHandle queue, out ulong item);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_peek_next(QueueHandle queue, out ulong item);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_peek_previous(QueueHandle queue, out ulong item);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_remove(QueueHandle queue, int position);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_move(QueueHandle queue, int from, int to);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_queue_items(QueueHandle queue, ulong* items, nuint capacity, out nuint count);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_create(uint abiVersion, uint sampleRate, out PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_player_destroy(IntPtr player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_load(PlayerHandle player, byte* path, nuint length, ulong id);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_next(PlayerHandle player, byte* path, nuint length, ulong id);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_clear_next(PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_play(PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_pause(PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_stop(PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_seek(PlayerHandle player, long positionMs);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_fade(PlayerHandle player, long milliseconds);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_crossfade(PlayerHandle player, long milliseconds);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_crossfade_to_next(PlayerHandle player, out int started);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_normalization(PlayerHandle player, int enabled, float target);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_resonance(PlayerHandle player, int enabled, int level);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_snapshot(PlayerHandle player, out PlayerState state);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_start_output(PlayerHandle player, int silent, [MarshalAs(UnmanagedType.LPUTF8Str)] string? appName);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_stop_output(PlayerHandle player);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_player_set_volume(PlayerHandle player, float volume);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_create(PlayerHandle player, ulong seed, out TransportHandle transport);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_transport_destroy(IntPtr transport);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_set_crossfade(TransportHandle transport, long milliseconds);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_set_modes(TransportHandle transport, int shuffle, int repeat);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_reset(TransportHandle transport, int index);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_cue(TransportHandle transport, int index);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_change(TransportHandle transport, int count, int index, long now);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_next(TransportHandle transport, int count, int manual, long now);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_previous(TransportHandle transport, int count, long now);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_pause(TransportHandle transport);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_resume(TransportHandle transport, long now);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_stop(TransportHandle transport);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_tick(TransportHandle transport, int count, long now, out int load);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_loaded(TransportHandle transport, int ok, long now);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_transport_snapshot(TransportHandle transport, long now, out TransportState state);

    // Lyrics (ABI 0.2)
    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lyrics_parse(char* text, nuint length, out IntPtr lyrics);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_lyrics_destroy(IntPtr lyrics);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lyrics_info(IntPtr lyrics, out int synced, out nuint lineCount);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lyrics_line(IntPtr lyrics, nuint line, out NativeLyricLine info);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lyrics_word(IntPtr lyrics, nuint line, nuint word, out NativeLyricWord info);

    // TTML & xime_text (ABI 0.2)
    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_ttml_parse(char* xml, nuint length, out IntPtr ttml);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_ttml_destroy(IntPtr ttml);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_ttml_line_count(IntPtr ttml, out nuint count);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_ttml_get_line(IntPtr ttml, nuint line, out NativeTtmlLine info);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_ttml_get_unit(IntPtr ttml, nuint line, nuint unit, out NativeTtmlUnit info);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_ttml_format(NativeTtmlSourceLine* lines, nuint lineCount, int format, out IntPtr text);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial char* xime_text_data(IntPtr text, out nuint length);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_text_destroy(IntPtr text);

    // Track matching (ABI 0.3)
    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_find_best_track(NativeTrack* target, long excludeId, NativeTrack* candidates, nuint count, out long index);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_normalize_track_text(char* lowercased, nuint length, out IntPtr text);

    // Lyrics search ranking (ABI 0.5)
    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_clean_song_title(char* title, nuint length, out IntPtr text);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_clean_artist_name(char* artist, nuint length, out IntPtr text);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_normalize_lyrics_text(char* lowercased, nuint length, out IntPtr text);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_is_single_track(NativeString albumLower, NativeString titleLower, out int single);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lyrics_match_score(NativeLyricsSong* target, NativeLyricsSong* candidate, out int score);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lrc_duration_reasonable(char* lrc, nuint length, int durationSec);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_lrc_is_word_timed(char* lrc, nuint length);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_qq_credit_lines(NativeString* linesLower, nuint count, NativeString artistsLower);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_format_lrc_time(double seconds, out IntPtr text);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_netease_to_lrc(char* klyric, nuint length, out IntPtr text);

    // Embedded ID3 lyrics (ABI 0.6)
    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_id3_lyrics(byte* path, nuint pathLength, out IntPtr text);
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeString
{
    public char* Data;
    public nuint Length;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeLyricLine
{
    public long Time;
    public long Duration;
    public char* Text;
    public nuint TextLength;
    public nuint WordCount;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeLyricWord
{
    public char* Text;
    public nuint TextLength;
    public long Start;
    public long Duration;
    public int CharStart;
    public int CharEnd;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeTtmlUnit
{
    public char* Text;
    public nuint TextLength;
    public long Start;
    public long End;
    public int Background;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeTtmlLine
{
    public long Start;
    public long End;
    public char* Singer;
    public nuint SingerLength;
    public char* Section;
    public nuint SectionLength;
    public char* FullText;
    public nuint FullTextLength;
    public nuint UnitCount;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeTtmlSourceLine
{
    public long Start;
    public char* Section;
    public nuint SectionLength;
    public NativeTtmlUnit* Units;
    public nuint UnitCount;
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeTrack
{
    public long Id;
    public char* Title;
    public nuint TitleLength;
    public char* Artist;
    public nuint ArtistLength;
    public char* TitleLower;
    public nuint TitleLowerLength;
    public char* ArtistLower;
    public nuint ArtistLowerLength;
}

[StructLayout(LayoutKind.Sequential)]
internal struct NativeLyricsSong
{
    public NativeString TitleLower;
    public NativeString CleanTitleLower;
    public NativeString ArtistLower;
    public NativeString CleanArtistLower;
    public NativeString AlbumLower;
    public int DurationSec;
}
