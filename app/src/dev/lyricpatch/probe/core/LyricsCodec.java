package dev.lyricpatch.probe.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts community lyric payloads into the formats expected by NetEase Cloud Music
 * and Lyricon, and inspects NetEase's cached LyricData JSON.
 */
public final class LyricsCodec {
    public static final int MAX_INPUT_CHARS = 2 * 1024 * 1024;
    public static final int MAX_LINES = 5000;
    public static final String NOTICE_FIXED = "Fixed by LyricComplete";
    public static final String NOTICE_REPORTED = "已上报无轴音乐，等待社区补充";
    private static final int MAX_WORDS_PER_LINE = 2000;

    private static final Pattern LRC_TIME_LINE = Pattern.compile(
            "^\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\](.*)$");
    private static final Pattern LRC_TAG = Pattern.compile(
            "\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern LRC_JSON_TIME_LINE = Pattern.compile(
            "^\\s*\\{\\s*\"t\"\\s*:\\s*-?\\d+.*\"c\"\\s*:");
    private static final Pattern LRC_METADATA = Pattern.compile(
            "^\\[[A-Za-z#]+:[^\\]]*\\]$");
    private static final Pattern LRC_JSON_TIME_ZERO = Pattern.compile(
            "(?m)^(\\s*\\{\\s*\"t\"\\s*:\\s*)0(\\s*[,}])");
    private static final Pattern YRC_TIME_LINE = Pattern.compile(
            "^\\[(\\d+),(\\d+)\\](.*)$");
    private static final Pattern YRC_WORD_TAG = Pattern.compile(
            "\\(([0-9,，]+)\\)");
    private static final Pattern YRC_WORD_SEGMENT = Pattern.compile(
            "\\(([0-9,，]+)\\)([^\\(]+)");

    private LyricsCodec() {
    }

    public static final class FormatException extends Exception {
        private static final long serialVersionUID = 1L;

        public FormatException(String message) {
            super(message);
        }

        public FormatException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Parses a community payload. The canonical community format is a plain
     * LRC text file ({@code [mm:ss.xxx]text} lines). The legacy structured
     * JSON payload is still accepted as a compatibility fallback.
     *
     * Legacy schema:
     *   {"musicId":123,"lines":[{"start":0,"end":1800,"text":"...","words":[
     *      {"start":0,"end":600,"text":"..."}]}],
     *    "translation":[{"start":0,"text":"..."}],"romanization":[...]}
     *
     * Raw NetEase-style {@code lrc}/{@code yrc} strings are accepted as a compatibility fallback.
     */
    public static LyricsDocument parseCommunity(long requestedId, String json)
            throws FormatException {
        if (json == null) {
            throw new FormatException("community payload is null");
        }
        if (json.length() > MAX_INPUT_CHARS) {
            throw new FormatException("community payload is too large: " + json.length());
        }
        String cleaned = stripBom(json).trim();
        if (cleaned.isEmpty()) {
            throw new FormatException("community payload is empty");
        }
        if (cleaned.charAt(0) == '[') {
            return parsePlainLrc(requestedId, cleaned);
        }
        if (cleaned.charAt(0) != '{') {
            throw new FormatException("community payload is not LRC text");
        }

        final JSONObject obj;
        try {
            obj = new JSONObject(cleaned);
        } catch (JSONException e) {
            throw new FormatException("community payload is not valid JSON", e);
        }

        if (obj.has("musicId") && !obj.isNull("musicId")) {
            long musicId = readLong(obj, "musicId", Long.MIN_VALUE);
            if (musicId == Long.MIN_VALUE) {
                throw new FormatException("musicId is not a number");
            }
            if (musicId != requestedId) {
                throw new FormatException("musicId mismatch: expected " + requestedId
                        + " but was " + musicId);
            }
        }
        if (obj.optBoolean("pureMusic", false)) {
            throw new FormatException("community payload is marked pureMusic");
        }

        String source = textOrEmpty(obj, "source");
        if (source.isEmpty()) {
            source = "community";
        }
        int version = (int) readLong(obj, "version", 1L);

        JSONArray lines = obj.optJSONArray("lines");
        if (lines != null) {
            return parseStructuredLines(requestedId, obj, lines, source, version);
        }
        return parseRawStrings(requestedId, obj, source, version);
    }

    /**
     * Parses a plain LRC payload that may also contain NetEase JSON credit
     * lines. Used when repairing a legacy LrcCache row directly from its raw
     * lyric text.
     */
    public static LyricsDocument parseLrcText(long requestedId, String text)
            throws FormatException {
        if (text == null) {
            throw new FormatException("LRC payload is null");
        }
        if (text.length() > MAX_INPUT_CHARS) {
            throw new FormatException("LRC payload is too large: " + text.length());
        }
        String cleaned = stripBom(text).trim();
        if (cleaned.isEmpty()) {
            throw new FormatException("LRC payload is empty");
        }
        return parsePlainLrc(requestedId, cleaned);
    }

    public static int countRenderableLrcLines(String text) {
        return countLrcLines(text);
    }

    public static int countHostCompatibleYrcLines(String text) {
        return countYrcLines(text);
    }

    /**
     * Adds the community-repair notice as the first (00:00.00) lyric line.
     * Any existing zero-time line is moved one millisecond later so the
     * notice stays first and the original line is not lost.
     */
    public static LyricsDocument withFixedNotice(LyricsDocument doc) {
        if (doc == null) {
            return null;
        }
        String lrc = prependNotice(doc.getLrc(), NOTICE_FIXED);
        String yrc = doc.getYrc();
        if (yrc != null && !yrc.isEmpty()) {
            yrc = prependYrcNotice(yrc, NOTICE_FIXED);
        }
        return new LyricsDocument(doc.getMusicId(), doc.getWeight(), lrc, yrc,
                doc.getLrcTranslation(), doc.getYrcTranslation(),
                doc.getLrcRomanization(), doc.getYrcRomanization(),
                doc.getSource(), doc.getVersion(), doc.getLineCount() + 1);
    }

    /**
     * Prefixes a plain LRC text with "[00:00.00]notice". Existing timestamps
     * equal to zero are shifted to one millisecond (both standard LRC tags
     * and the JSON credit lines used by NetEase).
     */
    public static String prependNotice(String lrc, String notice) {
        String body = lrc == null ? "" : lrc;
        body = shiftZeroStartTimes(body);
        String marker = "[00:00.00]" + (notice == null ? "" : notice);
        if (body.isEmpty()) {
            return marker;
        }
        return marker + "\n" + body;
    }

    /**
     * Adds the notice as an ordinary (untimed) text line to unscrolling
     * lyrics. Unscrolling lyric text carries no time tags at all: adding a
     * timestamped line would flip the host parser into scrolling mode and
     * drop every untimed line. So the notice becomes another plain line and
     * the original text stays intact.
     */
    public static String prependPlainNotice(String lrc, String notice) {
        String body = lrc == null ? "" : lrc;
        String line = notice == null ? "" : notice;
        if (line.isEmpty()) {
            return body;
        }
        if (body.isEmpty()) {
            return line;
        }
        return line + "\n" + body;
    }

    /**
     * Removes legacy notice lines that older LyricPatch versions wrote into
     * the lyric text. Used only when migrating existing LrcCache/Lyricon files
     * to the header-notice mechanism.
     */
    public static String stripNoticeLines(String text, String notice) {
        if (text == null || text.isEmpty() || notice == null || notice.isEmpty()) {
            return text == null ? "" : text;
        }
        String[] lines = text.split("\\r?\\n", -1);
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (String line : lines) {
            if (line.contains(notice)) {
                continue;
            }
            if (!first) {
                out.append('\n');
            }
            out.append(line);
            first = false;
        }
        return out.toString();
    }

    private static String shiftZeroStartTimes(String text) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        Matcher json = LRC_JSON_TIME_ZERO.matcher(text);
        StringBuffer jsonOut = new StringBuffer();
        while (json.find()) {
            json.appendReplacement(jsonOut, Matcher.quoteReplacement(
                    json.group(1) + "1" + json.group(2)));
        }
        json.appendTail(jsonOut);

        Matcher tags = LRC_TAG.matcher(jsonOut.toString());
        StringBuffer out = new StringBuffer();
        while (tags.find()) {
            if (lrcTagMillis(tags) == 0L) {
                tags.appendReplacement(out, "[00:00.001]");
            } else {
                tags.appendReplacement(out, Matcher.quoteReplacement(tags.group()));
            }
        }
        tags.appendTail(out);
        return out.toString();
    }

    private static long lrcTagMillis(Matcher tag) {
        try {
            long minutes = Long.parseLong(tag.group(1));
            int seconds = Integer.parseInt(tag.group(2));
            String fraction = tag.group(3);
            long millis = 0L;
            if (fraction != null) {
                millis = Long.parseLong((fraction + "000").substring(0, 3));
            }
            return minutes * 60000L + seconds * 1000L + millis;
        } catch (Throwable t) {
            return -1L;
        }
    }

    private static String prependYrcNotice(String yrc, String notice) {
        String[] lines = yrc.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher matcher = YRC_TIME_LINE.matcher(lines[i]);
            if (!matcher.matches()) {
                continue;
            }
            try {
                if (Long.parseLong(matcher.group(1)) != 0L) {
                    continue;
                }
                long duration = Long.parseLong(matcher.group(2));
                String rest = matcher.group(3);
                if (rest.startsWith("(0,")) {
                    rest = "(1," + rest.substring(3);
                }
                lines[i] = "[1," + Math.max(1L, duration - 1L) + "]" + rest;
            } catch (NumberFormatException ignored) {
            }
        }
        String shifted = String.join("\n", lines);
        String marker = "[0,3000](0,3000,0)" + (notice == null ? "" : notice);
        return shifted.isEmpty() ? marker : marker + "\n" + shifted;
    }

    /**
     * Parses ordinary LRC text into a line-timed LyricsDocument (weight 1).
     * Metadata tags such as [ti:...] are ignored. Multiple leading time tags
     * on one line are expanded, entries are sorted and exact duplicates dropped.
     */
    private static LyricsDocument parsePlainLrc(long requestedId, String text)
            throws FormatException {
        List<SimpleLine> entries = new ArrayList<>();
        String[] rawLines = text.split("\\r?\\n", -1);
        for (int i = 0; i < rawLines.length; i++) {
            String line = rawLines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            List<Long> starts = new ArrayList<>();
            int pos = 0;
            while (pos < line.length()) {
                Matcher matcher = LRC_TAG.matcher(line);
                matcher.region(pos, line.length());
                if (!matcher.lookingAt()) {
                    break;
                }
                int seconds = Integer.parseInt(matcher.group(2));
                if (seconds > 59) {
                    throw new FormatException("invalid seconds in LRC line " + (i + 1));
                }
                long minutes = Long.parseLong(matcher.group(1));
                String fraction = matcher.group(3);
                long millis = 0L;
                if (fraction != null) {
                    millis = Long.parseLong((fraction + "000").substring(0, 3));
                }
                starts.add(minutes * 60000L + seconds * 1000L + millis);
                pos = matcher.end();
            }
            if (starts.isEmpty()) {
                if (LRC_METADATA.matcher(line).matches()
                        || LRC_JSON_TIME_LINE.matcher(line).find()) {
                    continue;
                }
                throw new FormatException("not a timed LRC line: " + (i + 1));
            }
            String lyric = sanitizeInlineText(line.substring(pos)).trim();
            if (lyric.isEmpty()) {
                continue;
            }
            for (long start : starts) {
                entries.add(new SimpleLine(start, lyric));
            }
        }
        if (entries.isEmpty()) {
            throw new FormatException("LRC has no usable timed lines");
        }
        if (entries.size() > MAX_LINES) {
            throw new FormatException("too many LRC lines: " + entries.size());
        }
        Collections.sort(entries, new Comparator<SimpleLine>() {
            @Override
            public int compare(SimpleLine left, SimpleLine right) {
                return Long.compare(left.start, right.start);
            }
        });
        List<SimpleLine> unique = new ArrayList<>(entries.size());
        Set<String> seen = new HashSet<>();
        for (SimpleLine entry : entries) {
            if (seen.add(entry.start + "|" + entry.text)) {
                unique.add(entry);
            }
        }
        if (unique.size() > MAX_LINES) {
            throw new FormatException("too many LRC lines: " + unique.size());
        }
        StringBuilder lrc = new StringBuilder();
        for (SimpleLine entry : unique) {
            appendLine(lrc, formatLrcTimestamp(entry.start) + entry.text);
        }
        if (isPurePlaceholder(lrc.toString())) {
            throw new FormatException("community payload is a pure-music placeholder");
        }
        return new LyricsDocument(requestedId, 1, lrc.toString(),
                "", "", "", "", "", "community", 1, unique.size());
    }

    private static LyricsDocument parseStructuredLines(long requestedId, JSONObject obj,
                                                        JSONArray lines, String source,
                                                        int version)
            throws FormatException {
        if (lines.length() == 0) {
            throw new FormatException("lines is empty");
        }
        if (lines.length() > MAX_LINES) {
            throw new FormatException("too many lines: " + lines.length());
        }

        List<Line> parsed = new ArrayList<>(lines.length());
        for (int i = 0; i < lines.length(); i++) {
            Object rawLine = lines.opt(i);
            if (!(rawLine instanceof JSONObject)) {
                throw new FormatException("lines[" + i + "] is not an object");
            }
            JSONObject lineObject = (JSONObject) rawLine;
            Line line = new Line();
            line.start = readLong(lineObject, "start", Long.MIN_VALUE);
            line.end = readLong(lineObject, "end", Long.MIN_VALUE);
            line.text = sanitizeInlineText(textOrEmpty(lineObject, "text")).trim();

            JSONArray wordsArray = lineObject.optJSONArray("words");
            if (wordsArray != null) {
                if (wordsArray.length() > MAX_WORDS_PER_LINE) {
                    throw new FormatException("too many words in line " + i);
                }
                for (int j = 0; j < wordsArray.length(); j++) {
                    Object rawWord = wordsArray.opt(j);
                    if (!(rawWord instanceof JSONObject)) {
                        continue;
                    }
                    JSONObject wordObject = (JSONObject) rawWord;
                    Word word = new Word();
                    word.start = readLong(wordObject, "start", Long.MIN_VALUE);
                    word.end = readLong(wordObject, "end", Long.MIN_VALUE);
                    word.text = sanitizeInlineText(textOrEmpty(wordObject, "text"));
                    if (word.start < 0 || word.text.isEmpty()) {
                        continue;
                    }
                    line.words.add(word);
                }
                Collections.sort(line.words, new Comparator<Word>() {
                    @Override
                    public int compare(Word left, Word right) {
                        return Long.compare(left.start, right.start);
                    }
                });
            }

            if (line.text.isEmpty() && !line.words.isEmpty()) {
                StringBuilder joined = new StringBuilder();
                for (Word word : line.words) {
                    joined.append(word.text);
                }
                line.text = joined.toString().trim();
            }
            if (line.text.isEmpty()) {
                continue;
            }
            if (line.start < 0) {
                long minWordStart = Long.MAX_VALUE;
                for (Word word : line.words) {
                    minWordStart = Math.min(minWordStart, word.start);
                }
                if (minWordStart != Long.MAX_VALUE) {
                    line.start = minWordStart;
                }
            }
            if (line.start < 0) {
                throw new FormatException("lines[" + i + "] has no start time");
            }
            if (line.start >= 100L * 60L * 1000L) {
                throw new FormatException("lines[" + i + "] exceeds the host timestamp limit");
            }
            parsed.add(line);
        }

        if (parsed.isEmpty()) {
            throw new FormatException("lines has no usable timed text");
        }
        Collections.sort(parsed, new Comparator<Line>() {
            @Override
            public int compare(Line left, Line right) {
                return Long.compare(left.start, right.start);
            }
        });

        boolean hasWordTiming = false;
        for (Line line : parsed) {
            if (!line.words.isEmpty()) {
                hasWordTiming = true;
                break;
            }
        }

        for (int i = 0; i < parsed.size(); i++) {
            Line line = parsed.get(i);
            if (line.end < line.start) {
                long maxWordEnd = Long.MIN_VALUE;
                for (Word word : line.words) {
                    if (word.end >= word.start) {
                        maxWordEnd = Math.max(maxWordEnd, word.end);
                    }
                }
                if (maxWordEnd >= line.start) {
                    line.end = maxWordEnd;
                } else if (i + 1 < parsed.size() && parsed.get(i + 1).start > line.start) {
                    line.end = parsed.get(i + 1).start;
                } else {
                    line.end = line.start + 1000L;
                }
            }
            for (int j = 0; j < line.words.size(); j++) {
                Word word = line.words.get(j);
                if (word.end < word.start) {
                    if (j + 1 < line.words.size()
                            && line.words.get(j + 1).start >= word.start) {
                        word.end = line.words.get(j + 1).start;
                    } else {
                        word.end = line.end;
                    }
                }
            }
        }

        StringBuilder lrc = new StringBuilder();
        StringBuilder yrc = new StringBuilder();
        for (Line line : parsed) {
            appendLine(lrc, formatLrcTimestamp(line.start) + line.text);
            if (hasWordTiming) {
                StringBuilder yrcLine = new StringBuilder();
                yrcLine.append('[').append(line.start).append(',')
                        .append(Math.max(0L, line.end - line.start)).append(']');
                if (line.words.isEmpty()) {
                    yrcLine.append('(').append(line.start).append(',')
                            .append(Math.max(0L, line.end - line.start))
                            .append(",0)").append(line.text);
                } else {
                    for (Word word : line.words) {
                        yrcLine.append('(').append(word.start).append(',')
                                .append(Math.max(0L, word.end - word.start))
                                .append(",0)").append(word.text);
                    }
                }
                appendLine(yrc, yrcLine.toString());
            }
        }

        String translation = extractTimedOrString(obj, "translation",
                "lrcTranslateLyric", "yrcTranslateLyric");
        String romanization = extractTimedOrString(obj, "romanization",
                "lrcRomeLyric", "yrcRomeLyric", "roma");
        String lrcTranslation = firstNonEmpty(textOrEmpty(obj, "lrcTranslateLyric"), translation);
        String yrcTranslation = firstNonEmpty(textOrEmpty(obj, "yrcTranslateLyric"), translation);
        String lrcRomanization = firstNonEmpty(textOrEmpty(obj, "lrcRomeLyric"), romanization);
        String yrcRomanization = firstNonEmpty(textOrEmpty(obj, "yrcRomeLyric"), romanization);

        int weight = hasWordTiming ? 2 : 1;
        return new LyricsDocument(requestedId, weight, lrc.toString(),
                hasWordTiming ? yrc.toString() : "",
                lrcTranslation, yrcTranslation,
                lrcRomanization, yrcRomanization,
                source, version, parsed.size());
    }

    private static LyricsDocument parseRawStrings(long requestedId, JSONObject obj,
                                                   String source, int version)
            throws FormatException {
        String lrc = textOrEmpty(obj, "lrc");
        String yrc = textOrEmpty(obj, "yrc");
        int lrcLines = countLrcLines(lrc);
        int yrcLines = countYrcLines(yrc);
        boolean hasYrc = yrcLines > 0;
        boolean hasLrc = lrcLines > 0;
        if (!hasYrc && !hasLrc) {
            throw new FormatException("payload has neither valid lrc nor valid yrc timing");
        }

        if (hasYrc && !hasLrc) {
            lrc = yrcToLrc(yrc);
            lrcLines = countLrcLines(lrc);
        }
        if (!hasYrc) {
            yrc = "";
        } else if (!isHostCompatibleYrc(yrc)) {
            yrc = "";
            hasYrc = false;
        }
        if (isPurePlaceholder(lrc)) {
            throw new FormatException("payload is a pure-music placeholder");
        }

        String lrcTranslation = textOrEmpty(obj, "lrcTranslateLyric");
        String yrcTranslation = textOrEmpty(obj, "yrcTranslateLyric");
        String lrcRomanization = firstNonEmpty(textOrEmpty(obj, "lrcRomeLyric"),
                textOrEmpty(obj, "roma"));
        String yrcRomanization = textOrEmpty(obj, "yrcRomeLyric");

        String translation = extractTimedOrString(obj, "translation",
                "lrcTranslateLyric", "yrcTranslateLyric");
        if (lrcTranslation.isEmpty()) {
            lrcTranslation = translation;
        }
        if (yrcTranslation.isEmpty()) {
            yrcTranslation = translation;
        }
        String romanization = extractTimedOrString(obj, "romanization",
                "lrcRomeLyric", "yrcRomeLyric", "roma");
        if (lrcRomanization.isEmpty()) {
            lrcRomanization = romanization;
        }
        if (yrcRomanization.isEmpty()) {
            yrcRomanization = romanization;
        }

        int weight = hasYrc ? 2 : 1;
        int lineCount = hasYrc ? yrcLines : lrcLines;
        return new LyricsDocument(requestedId, weight, lrc, yrc,
                lrcTranslation, yrcTranslation,
                lrcRomanization, yrcRomanization,
                source, version, lineCount);
    }

    private static String extractTimedOrString(JSONObject obj, String arrayKey,
                                                String... stringKeys)
            throws FormatException {
        for (String key : stringKeys) {
            String value = textOrEmpty(obj, key);
            if (!value.isEmpty()) {
                return value;
            }
        }
        if (obj.has(arrayKey) && !obj.isNull(arrayKey)) {
            Object value = obj.opt(arrayKey);
            if (value instanceof JSONArray) {
                return formatTimedArray((JSONArray) value);
            }
            if (value instanceof String) {
                return (String) value;
            }
        }
        return "";
    }

    private static String formatTimedArray(JSONArray array) throws FormatException {
        if (array == null || array.length() == 0) {
            return "";
        }
        List<SimpleLine> lines = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            Object raw = array.opt(i);
            if (!(raw instanceof JSONObject)) {
                continue;
            }
            JSONObject item = (JSONObject) raw;
            long start = readLong(item, "start", Long.MIN_VALUE);
            String text = sanitizeInlineText(textOrEmpty(item, "text")).trim();
            if (start < 0 || text.isEmpty()) {
                continue;
            }
            if (start >= 100L * 60L * 1000L) {
                throw new FormatException("translation/romanization timestamp exceeds host limit");
            }
            lines.add(new SimpleLine(start, text));
        }
        Collections.sort(lines, new Comparator<SimpleLine>() {
            @Override
            public int compare(SimpleLine left, SimpleLine right) {
                return Long.compare(left.start, right.start);
            }
        });
        StringBuilder out = new StringBuilder();
        for (SimpleLine line : lines) {
            appendLine(out, formatLrcTimestamp(line.start) + line.text);
        }
        return out.toString();
    }

    /**
     * Returns 2 for valid word-timed lyrics, 1 for valid scrolling lyrics,
     * 0 for no lyrics / unscrolling text, -2 for pure music (skip completely),
     * -1 when unreadable.
     */
    public static int inspectOfficialWeight(String rawFileJson) {
        if (rawFileJson == null) {
            return -1;
        }
        String raw = stripBom(rawFileJson).trim();
        if (raw.isEmpty() || raw.length() > MAX_INPUT_CHARS) {
            return -1;
        }
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.optBoolean("pureMusic", false)) {
                return -2;
            }
            String type = textOrEmpty(obj, "lyricInfoType");
            if (type.contains("Lyric_Error") || type.contains("Lyric_Local_Miss")
                    || type.contains("Lyric_Loading")) {
                return -1;
            }
            if (obj.has("lyricValid") && !obj.optBoolean("lyricValid", true)) {
                return 0;
            }
            if (type.contains("Lyric_Not_Collected") || type.contains("Lyric_No_Lyrics")) {
                return 0;
            }
            String yrc = textOrEmpty(obj, "yrc");
            int yrcVersion = (int) readLong(obj, "yrcVersion", 0L);
            if (yrcVersion > 0 && countYrcLines(yrc) > 0) {
                return 2;
            }
            String lrc = textOrEmpty(obj, "lrc");
            int lrcVersion = (int) readLong(obj, "lrcVersion", 0L);
            if (lrcVersion > 0 && countLrcLines(lrc) > 0) {
                if (isPurePlaceholder(lrc)) {
                    return -2;
                }
                return 1;
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    public static String toLyriconDownloadJson(LyricsDocument doc) throws FormatException {
        try {
            JSONObject root = new JSONObject();
            root.put("lrc", doc.getLrc());
            root.put("lrcTranslateLyric", doc.getLrcTranslation());
            root.put("yrc", doc.getYrc());
            root.put("yrcTranslateLyric", doc.getYrcTranslation());
            root.put("pureMusic", false);
            root.put("musicId", doc.getMusicId());
            root.put("roma", firstNonEmpty(doc.getLrcRomanization(), doc.getYrcRomanization()));
            return root.toString();
        } catch (JSONException e) {
            throw new FormatException("failed to serialize LyriconDownload JSON", e);
        }
    }

    public static String toLrcCacheJson(LyricsDocument doc) throws FormatException {
        try {
            JSONObject root = new JSONObject();
            root.put("briefDesc", "");
            root.put("karaokeLyric", "");
            root.put("karaokeVersion", 0);
            root.put("lrc", doc.getLrc());
            root.put("lrcRomeLyric", doc.getLrcRomanization());
            root.put("lrcRomeVersion", doc.getLrcRomanization().isEmpty() ? 0 : 1);
            root.put("lrcTranslateLyric", doc.getLrcTranslation());
            root.put("lrcTranslateVersion", doc.getLrcTranslation().isEmpty() ? 0 : 1);
            root.put("lrcVersion", doc.getLrc().isEmpty() ? 0 : 1);
            root.put("lyricInfoType", "Lyric_Loaded_Or_Update");
            root.put("lyricUserName", "LyricPatch 社区");
            root.put("lyricUserId", 0);
            root.put("lyricUserOffset", -1);
            root.put("lyricUserTime", 0);
            root.put("lyricValid", doc.getWeight() > 0);
            root.put("musicId", doc.getMusicId());
            root.put("pureMusic", false);
            root.put("qfy", false);
            root.put("transUserId", 0);
            root.put("transUserName", "LyricPatch 社区");
            root.put("transUserTime", 0);
            root.put("videoLrc", "");
            root.put("videoLrcVersion", 0);
            root.put("yrc", doc.getYrc());
            root.put("yrcRomeLyric", doc.getYrcRomanization());
            root.put("yrcRomeVersion", doc.getYrcRomanization().isEmpty() ? 0 : 1);
            root.put("yrcTranslateLyric", doc.getYrcTranslation());
            root.put("yrcTranslateVersion", doc.getYrcTranslation().isEmpty() ? 0 : 1);
            root.put("yrcVersion", doc.getYrc().isEmpty() ? 0 : 1);
            return root.toString();
        } catch (JSONException e) {
            throw new FormatException("failed to serialize LrcCache JSON", e);
        }
    }

    private static String yrcToLrc(String yrc) {
        if (yrc == null || yrc.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String rawLine : yrc.split("\\r?\\n", -1)) {
            Matcher matcher = YRC_TIME_LINE.matcher(rawLine);
            if (!matcher.matches()) {
                continue;
            }
            long start;
            try {
                start = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            String rest = matcher.group(3);
            if (!isUsableYrcRest(rest)) {
                continue;
            }
            String text = YRC_WORD_TAG.matcher(rest).replaceAll("").trim();
            if (text.isEmpty()) {
                continue;
            }
            appendLine(out, formatLrcTimestamp(start) + text);
        }
        return out.toString();
    }

    private static int countLrcLines(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String line : text.split("\\r?\\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || LRC_METADATA.matcher(trimmed).matches()
                    || LRC_JSON_TIME_LINE.matcher(trimmed).find()) {
                continue;
            }
            Matcher matcher = LRC_TAG.matcher(trimmed);
            boolean hasTag = false;
            boolean valid = true;
            int end = 0;
            while (matcher.find()) {
                int seconds;
                try {
                    seconds = Integer.parseInt(matcher.group(2));
                } catch (NumberFormatException e) {
                    valid = false;
                    break;
                }
                if (seconds < 0 || seconds > 59) {
                    valid = false;
                    break;
                }
                hasTag = true;
                end = matcher.end();
            }
            if (!valid || !hasTag) {
                continue;
            }
            String lyric = trimmed.substring(end).trim();
            if (lyric.isEmpty()
                    || (lyric.startsWith("[") && lyric.endsWith("]"))) {
                continue;
            }
            count++;
        }
        return count;
    }

    private static boolean isHostCompatibleYrc(String text) {
        return countYrcLines(text) > 0;
    }

    private static int countYrcLines(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String line : text.split("\\r?\\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || (trimmed.startsWith("{") && trimmed.endsWith("}"))) {
                continue;
            }
            if (!hasSafeYrcNumbers(trimmed)) {
                return -1;
            }
            Matcher matcher = YRC_TIME_LINE.matcher(trimmed);
            if (!matcher.matches()) {
                continue;
            }
            try {
                long start = Long.parseLong(matcher.group(1));
                long duration = Long.parseLong(matcher.group(2));
                if (start < 0L || duration < 0L
                        || start > Integer.MAX_VALUE
                        || duration > Integer.MAX_VALUE
                        || start + duration > Integer.MAX_VALUE) {
                    return -1;
                }
            } catch (NumberFormatException e) {
                return -1;
            }
            String rest = matcher.group(3);
            if (!isUsableYrcRest(rest)) {
                continue;
            }
            count++;
        }
        return count;
    }

    /**
     * Matches the host's YRC parser closely enough to reject payloads that
     * would otherwise produce an empty scroll list or throw on huge numbers.
     */
    private static boolean hasSafeYrcNumbers(String text) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        Matcher tags = YRC_WORD_TAG.matcher(text);
        while (tags.find()) {
            String[] values = tags.group(1).split("[,，]", -1);
            for (String value : values) {
                if (!value.matches("\\d+")) {
                    continue;
                }
                try {
                    if (Long.parseLong(value) > Integer.MAX_VALUE) {
                        return false;
                    }
                } catch (NumberFormatException e) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isUsableYrcRest(String rest) {
        if (rest == null || rest.isEmpty()) {
            return false;
        }
        if (!hasSafeYrcNumbers(rest)) {
            return false;
        }
        Matcher segment = YRC_WORD_SEGMENT.matcher(rest);
        while (segment.find()) {
            if (segment.group(1).matches(".*\\d.*")
                    && !segment.group(2).trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPurePlaceholder(String lrc) {
        if (lrc == null || lrc.isEmpty()) {
            return false;
        }
        int timed = 0;
        boolean allPlaceholder = true;
        for (String line : lrc.split("\\r?\\n", -1)) {
            Matcher matcher = LRC_TIME_LINE.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            String text = matcher.group(4).trim();
            if (text.isEmpty()) {
                continue;
            }
            timed++;
            if (!(text.contains("纯音乐") || text.contains("純音樂"))) {
                allPlaceholder = false;
            }
        }
        return timed > 0 && allPlaceholder;
    }

    private static String formatLrcTimestamp(long milliseconds) {
        long safe = Math.max(0L, milliseconds);
        long minutes = safe / 60000L;
        long seconds = (safe % 60000L) / 1000L;
        long millis = safe % 1000L;
        return String.format(Locale.ROOT, "[%02d:%02d.%03d]", minutes, seconds, millis);
    }

    private static void appendLine(StringBuilder builder, String line) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(line);
    }

    private static String sanitizeInlineText(String text) {
        if (text == null) {
            return "";
        }
        return text.replace('\r', ' ').replace('\n', ' ');
    }

    private static String textOrEmpty(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) {
            return "";
        }
        Object value = obj.opt(key);
        if (value == null || value == JSONObject.NULL) {
            return "";
        }
        if (value instanceof String) {
            String string = (String) value;
            return "null".equals(string) ? "" : string;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return "";
    }

    private static long readLong(JSONObject obj, String key, long fallback) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) {
            return fallback;
        }
        Object value = obj.opt(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String firstNonEmpty(String... values) {
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.isEmpty()) {
                    return value;
                }
            }
        }
        return "";
    }

    private static String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }

    private static final class Line {
        long start;
        long end;
        String text;
        final List<Word> words = new ArrayList<>();
    }

    private static final class Word {
        long start;
        long end;
        String text;
    }

    private static final class SimpleLine {
        final long start;
        final String text;

        SimpleLine(long start, String text) {
            this.start = start;
            this.text = text;
        }
    }
}
