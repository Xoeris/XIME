package xime.media.music.lyrics;

import java.util.Locale;

/**
 * Converts parsed TTML node into LRC or ELRC format, mirroring Lyricify's LyricsConverter.
 */
public class OriginalTtmlLyricsConverter {

    private static boolean hasWordSync(OriginalTtmlLyricsParser.TtmlNode node) {
        for (OriginalTtmlLyricsParser.LyricLine line : node.lines) {
            for (OriginalTtmlLyricsParser.LyricUnit unit : line.units) {
                if (unit.isTimed()) return true;
            }
        }
        return false;
    }

    private static boolean hasSingers(OriginalTtmlLyricsParser.TtmlNode node) {
        for (OriginalTtmlLyricsParser.LyricLine line : node.lines) {
            if (line.singerId != null && !line.singerId.isEmpty()) return true;
        }
        return false;
    }

    public static String toPlain(OriginalTtmlLyricsParser.TtmlNode node) {
        if (node.lines.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();

        String lastSection = null;

        for (OriginalTtmlLyricsParser.LyricLine line : node.lines) {
            if (line.sectionName != null && !line.sectionName.equals(lastSection)) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("[").append(line.sectionName).append("]\n");
                lastSection = line.sectionName;
            }

            boolean currentlyInBg = false;
            for (OriginalTtmlLyricsParser.LyricUnit unit : line.units) {
                if (unit.isBg && !currentlyInBg) {
                    sb.append("\n");
                    currentlyInBg = true;
                } else if (!unit.isBg && currentlyInBg) {
                    sb.append("\n");
                    currentlyInBg = false;
                }
                sb.append(unit.text);
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    public static String toLrc(OriginalTtmlLyricsParser.TtmlNode node) {
        if (node.lines.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();

        for (OriginalTtmlLyricsParser.LyricLine line : node.lines) {
            sb.append(formatTimeBracket(line.startTime));

            boolean currentlyInBg = false;

            for (OriginalTtmlLyricsParser.LyricUnit unit : line.units) {
                if (unit.isBg && !currentlyInBg) {
                    sb.append("\n");
                    long time = (unit.startTime != -1) ? unit.startTime : line.startTime;
                    sb.append(formatTimeBracket(time));
                    currentlyInBg = true;
                } else if (!unit.isBg && currentlyInBg) {
                    sb.append("\n");
                    long time = (unit.startTime != -1) ? unit.startTime : line.startTime;
                    sb.append(formatTimeBracket(time));
                    currentlyInBg = false;
                }
                sb.append(unit.text);
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    public static String toElrc(OriginalTtmlLyricsParser.TtmlNode node) {
        if (!hasWordSync(node)) return null;

        StringBuilder sb = new StringBuilder();

        for (OriginalTtmlLyricsParser.LyricLine line : node.lines) {
            // --- PASS 1: Main Vocals ---
            sb.append(formatTimeBracket(line.startTime));

            for (int i = 0; i < line.units.size(); i++) {
                OriginalTtmlLyricsParser.LyricUnit unit = line.units.get(i);
                if (unit.isBg) continue; // Skip BG in Pass 1

                if (unit.isTimed()) {
                    sb.append(formatTimeAngle(unit.startTime));
                    sb.append(unit.text);
                    appendEndTimeIfNeeded(sb, line, i, false);
                } else {
                    sb.append(unit.text);
                }
            }

            // --- PASS 2: Background Vocals ---
            boolean hasBg = false;
            for (OriginalTtmlLyricsParser.LyricUnit unit : line.units) {
                if (unit.isBg) { hasBg = true; break; }
            }

            if (hasBg) {
                sb.append("\n[bg: ");
                for (int i = 0; i < line.units.size(); i++) {
                    OriginalTtmlLyricsParser.LyricUnit unit = line.units.get(i);
                    if (!unit.isBg) continue; // Skip Main in Pass 2

                    if (unit.isTimed()) {
                        sb.append(formatTimeAngle(unit.startTime));
                        sb.append(unit.text);
                        appendEndTimeIfNeeded(sb, line, i, true);
                    } else {
                        sb.append(unit.text);
                    }
                }
                sb.append("]");
            }
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    private static void appendEndTimeIfNeeded(StringBuilder sb, OriginalTtmlLyricsParser.LyricLine line, int currentIndex, boolean processingBg) {
        OriginalTtmlLyricsParser.LyricUnit currentUnit = line.units.get(currentIndex);
        boolean isLastTimedInGroup = true;

        for (int j = currentIndex + 1; j < line.units.size(); j++) {
            OriginalTtmlLyricsParser.LyricUnit nextUnit = line.units.get(j);
            if (nextUnit.isBg != processingBg) continue;

            if (nextUnit.isTimed()) {
                isLastTimedInGroup = false;
                break;
            }
        }

        if (isLastTimedInGroup) {
            sb.append(formatTimeAngle(currentUnit.endTime));
        }
    }

    private static String formatTimeBracket(long millis) {
        long minutes = (millis / 1000) / 60;
        long seconds = (millis / 1000) % 60;
        long milliseconds = millis % 1000;
        return String.format(Locale.US, "[%02d:%02d.%03d]", minutes, seconds, milliseconds);
    }

    private static String formatTimeAngle(long millis) {
        long minutes = (millis / 1000) / 60;
        long seconds = (millis / 1000) % 60;
        long milliseconds = millis % 1000;
        return String.format(Locale.US, "<%02d:%02d.%03d>", minutes, seconds, milliseconds);
    }
}
