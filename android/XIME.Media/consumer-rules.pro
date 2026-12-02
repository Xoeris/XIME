
# xime.media.Queue is implemented in native code; JNI finds methods by these names.
-keepclasseswithmembernames class xime.media.Queue { native <methods>; }
-keepclasseswithmembernames class xime.media.music.lyrics.** { native <methods>; }
-keepclasseswithmembernames class xime.media.music.service.TrackMatcher { native <methods>; }
-keepclasseswithmembernames class xime.media.ui.PlayerSwipePolicy** { native <methods>; }
-keepclasseswithmembernames class xime.media.music.lyrics.LyricsMatching { native <methods>; }
-keepclasseswithmembernames class xime.media.music.lyrics.EmbeddedLyrics { native <methods>; }
-keepclasseswithmembernames class xime.media.music.NativePlayer { native <methods>; }
