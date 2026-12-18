package dev.lyricpatch.probe;

import java.lang.reflect.Method;
import java.util.regex.Pattern;

import dev.lyricpatch.probe.core.LyricsCodec;
import dev.lyricpatch.probe.core.LyricsDocument;

/**
 * Reflective bridge to the host app's LyricData model. Keeping this reflective
 * limits the amount of host code that has to match a specific app version.
 */
final class LyricDataAdapter {
    private static final Pattern PURE_PLACEHOLDER_LINE =
            Pattern.compile("(?m)^\\[\\d{1,2}:\\d{1,2}(?:[.:]\\d{1,3})?\\](.*)$");

    final Class<?> dataClass;
    final Class<?> infoTypeClass;

    private final Method getLrc;
    private final Method getYrc;
    private final Method getLrcVersion;
    private final Method getYrcVersion;
    private final Method isPureMusic;
    private final Method getLyricInfoType;
    private final Method getMusicId;
    private final Method getLyricUserName;

    private final Method setLrc;
    private final Method setYrc;
    private final Method setLrcVersion;
    private final Method setYrcVersion;
    private final Method setLrcTranslateLyric;
    private final Method setLrcTranslateVersion;
    private final Method setYrcTranslateLyric;
    private final Method setYrcTranslateVersion;
    private final Method setLrcRomeLyric;
    private final Method setLrcRomeVersion;
    private final Method setYrcRomeLyric;
    private final Method setYrcRomeVersion;
    private final Method setPureMusic;
    private final Method setQfy;
    private final Method setLyricInfoType;
    private final Method setLyricUserName;
    private final Method setLyricUserId;
    private final Method setLyricUserOffset;
    private final Method setLyricUserTime;
    private final Method setTransUserName;
    private final Method setTransUserId;
    private final Method setTransUserTime;
    private final Method setMusicId;

    private final Enum<?> loadedOrUpdate;

    LyricDataAdapter(ClassLoader loader) throws Exception {
        dataClass = Class.forName("com.netease.cloudmusic.meta.LyricData", false, loader);
        infoTypeClass = dataClass.getMethod("getLyricInfoType").getReturnType();

        getLrc = dataClass.getMethod("getLrc");
        getYrc = dataClass.getMethod("getYrc");
        getLrcVersion = dataClass.getMethod("getLrcVersion");
        getYrcVersion = dataClass.getMethod("getYrcVersion");
        isPureMusic = dataClass.getMethod("isPureMusic");
        getLyricInfoType = dataClass.getMethod("getLyricInfoType");
        getMusicId = dataClass.getMethod("getMusicId");
        getLyricUserName = dataClass.getMethod("getLyricUserName");

        setLrc = dataClass.getMethod("setLrc", String.class);
        setYrc = dataClass.getMethod("setYrc", String.class);
        setLrcVersion = dataClass.getMethod("setLrcVersion", int.class);
        setYrcVersion = dataClass.getMethod("setYrcVersion", int.class);
        setLrcTranslateLyric = dataClass.getMethod("setLrcTranslateLyric", String.class);
        setLrcTranslateVersion = dataClass.getMethod("setLrcTranslateVersion", int.class);
        setYrcTranslateLyric = dataClass.getMethod("setYrcTranslateLyric", String.class);
        setYrcTranslateVersion = dataClass.getMethod("setYrcTranslateVersion", int.class);
        setLrcRomeLyric = dataClass.getMethod("setLrcRomeLyric", String.class);
        setLrcRomeVersion = dataClass.getMethod("setLrcRomeVersion", int.class);
        setYrcRomeLyric = dataClass.getMethod("setYrcRomeLyric", String.class);
        setYrcRomeVersion = dataClass.getMethod("setYrcRomeVersion", int.class);
        setPureMusic = dataClass.getMethod("setPureMusic", boolean.class);
        setQfy = dataClass.getMethod("setQfy", boolean.class);
        setLyricInfoType = dataClass.getMethod("setLyricInfoType", infoTypeClass);
        setLyricUserName = dataClass.getMethod("setLyricUserName", String.class);
        setLyricUserId = dataClass.getMethod("setLyricUserId", long.class);
        setLyricUserOffset = dataClass.getMethod("setLyricUserOffset", long.class);
        setLyricUserTime = dataClass.getMethod("setLyricUserTime", long.class);
        setTransUserName = dataClass.getMethod("setTransUserName", String.class);
        setTransUserId = dataClass.getMethod("setTransUserId", long.class);
        setTransUserTime = dataClass.getMethod("setTransUserTime", long.class);
        setMusicId = dataClass.getMethod("setMusicId", long.class);

        @SuppressWarnings({"unchecked", "rawtypes"})
        Enum<?> enumValue = Enum.valueOf((Class<? extends Enum>) infoTypeClass,
                "Lyric_Loaded_Or_Update");
        loadedOrUpdate = enumValue;
    }

    long getMusicId(Object data) {
        try {
            Object value = getMusicId.invoke(data);
            return value instanceof Number ? ((Number) value).longValue() : -1L;
        } catch (Throwable t) {
            return -1L;
        }
    }

    String getLyricInfoTypeName(Object data) {
        try {
            Object value = getLyricInfoType.invoke(data);
            return value instanceof Enum ? ((Enum<?>) value).name() : String.valueOf(value);
        } catch (Throwable t) {
            return "unknown";
        }
    }

    String getLyricUserName(Object data) {
        try {
            Object value = getLyricUserName.invoke(data);
            return value == null ? "" : String.valueOf(value);
        } catch (Throwable t) {
            return "";
        }
    }

    boolean isCommunityData(Object data) {
        return getLyricUserName(data).contains("LyricPatch 社区");
    }

    /**
     * Returns 2 for word-timed, 1 for scrolling LRC, 0 for no timed lyrics /
     * no lyrics, -2 for pure-music placeholder (skip completely), and -1 when
     * the object cannot be read.
     */
    int weightOf(Object data) {
        if (data == null) {
            return -1;
        }
        try {
            if (Boolean.TRUE.equals(isPureMusic.invoke(data))) {
                return -2;
            }
            String yrc = asString(getYrc.invoke(data));
            int yrcVersion = asInt(getYrcVersion.invoke(data));
            if (yrcVersion > 0
                    && LyricsCodec.countHostCompatibleYrcLines(yrc) > 0) {
                return 2;
            }
            String lrc = asString(getLrc.invoke(data));
            int lrcVersion = asInt(getLrcVersion.invoke(data));
            if (lrcVersion > 0
                    && LyricsCodec.countRenderableLrcLines(lrc) > 0) {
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

    /**
     * True only when the host object is a resolved official result that is
     * known to contain no timed lyrics. Missing/loading/error states are not
     * considered evidence and must never trigger a community request.
     */
    boolean isKnownOfficialZero(Object data) {
        if (weightOf(data) != 0) {
            return false;
        }
        String type = getLyricInfoTypeName(data);
        return "Lyric_Loaded_Or_Update".equals(type)
                || "Lyric_Version_Not_Update".equals(type)
                || "Lyric_In_Local".equals(type)
                || "Lyric_No_Lyrics".equals(type)
                || "Lyric_Not_Collected".equals(type);
    }

    Object buildPatched(LyricsDocument doc) throws Exception {
        return buildPatched(doc, true);
    }

    /**
     * LRC-only variant used as a fallback when the host parser rejects or
     * mis-parses an otherwise valid YRC payload.
     */
    Object buildPatchedLrcOnly(LyricsDocument doc) throws Exception {
        return buildPatched(doc, false);
    }

    private Object buildPatched(LyricsDocument doc, boolean includeYrc) throws Exception {
        Object data = dataClass.getDeclaredConstructor().newInstance();
        String yrc = includeYrc ? doc.getYrc() : "";
        if (!yrc.isEmpty()
                && LyricsCodec.countHostCompatibleYrcLines(yrc) <= 0) {
            yrc = "";
        }
        boolean hasYrc = includeYrc && !yrc.isEmpty();
        int lrcVersion = doc.getLrc().isEmpty() ? 0 : Math.max(1, doc.getVersion());
        int yrcVersion = yrc.isEmpty() ? 0 : Math.max(1, doc.getVersion());
        int lrcTransVersion = doc.getLrcTranslation().isEmpty() ? 0 : 1;
        int yrcTransVersion = hasYrc && !doc.getYrcTranslation().isEmpty() ? 1 : 0;
        int lrcRomeVersion = doc.getLrcRomanization().isEmpty() ? 0 : 1;
        int yrcRomeVersion = hasYrc && !doc.getYrcRomanization().isEmpty() ? 1 : 0;

        setMusicId.invoke(data, doc.getMusicId());
        setLrc.invoke(data, doc.getLrc());
        setYrc.invoke(data, yrc);
        setLrcVersion.invoke(data, lrcVersion);
        setYrcVersion.invoke(data, yrcVersion);
        setLrcTranslateLyric.invoke(data, doc.getLrcTranslation());
        setLrcTranslateVersion.invoke(data, lrcTransVersion);
        setYrcTranslateLyric.invoke(data,
                hasYrc ? doc.getYrcTranslation() : "");
        setYrcTranslateVersion.invoke(data, yrcTransVersion);
        setLrcRomeLyric.invoke(data, doc.getLrcRomanization());
        setLrcRomeVersion.invoke(data, lrcRomeVersion);
        setYrcRomeLyric.invoke(data,
                hasYrc ? doc.getYrcRomanization() : "");
        setYrcRomeVersion.invoke(data, yrcRomeVersion);
        setPureMusic.invoke(data, false);
        setQfy.invoke(data, false);
        setLyricInfoType.invoke(data, loadedOrUpdate);
        setLyricUserName.invoke(data, "LyricPatch 社区");
        setLyricUserId.invoke(data, 0L);
        setLyricUserOffset.invoke(data, -1L);
        setLyricUserTime.invoke(data, 0L);
        setTransUserName.invoke(data, "LyricPatch 社区");
        setTransUserId.invoke(data, 0L);
        setTransUserTime.invoke(data, 0L);
        return data;
    }

    /**
     * Display-only copy of an official weight-0 LyricData with a notice line
     * added to its lrc text. Used only for lyric states whose view path does
     * not call LyricInfo.addCopyRightAndIndex (no lyrics / not collected /
     * version not updated), where the header notice slot is unavailable.
     */
    Object buildNoticeCopy(Object source, String notice) throws Exception {
        Object data = dataClass.getDeclaredConstructor().newInstance();
        copyReadableFields(source, data);
        String originalLrc = asString(getLrc.invoke(source));
        setLrc.invoke(data, LyricsCodec.prependPlainNotice(originalLrc, notice));
        if (asInt(getLrcVersion.invoke(source)) <= 0) {
            setLrcVersion.invoke(data, 1);
        }
        setLyricInfoType.invoke(data, loadedOrUpdate);
        return data;
    }

    /**
     * Copy a LyricData and force it to Lyric_Loaded_Or_Update without touching
     * the lyric text. Used when the host marks an already cached lyric as
     * Lyric_Version_Not_Update: LyricView skips setLyric/addCopyRightAndIndex
     * for that state, so the header slot would never run.
     */
    Object buildLoadedCopy(Object source) throws Exception {
        Object data = dataClass.getDeclaredConstructor().newInstance();
        copyReadableFields(source, data);
        if (asInt(getLrcVersion.invoke(source)) <= 0
                && !asString(getLrc.invoke(source)).isEmpty()) {
            setLrcVersion.invoke(data, 1);
        }
        setLyricInfoType.invoke(data, loadedOrUpdate);
        return data;
    }

    String getLrcText(Object data) {
        try {
            return asString(getLrc.invoke(data));
        } catch (Throwable t) {
            return "";
        }
    }

    String getYrcText(Object data) {
        try {
            return asString(getYrc.invoke(data));
        } catch (Throwable t) {
            return "";
        }
    }

    void setLrcYrcText(Object data, String lrc, String yrc) throws Exception {
        setLrc.invoke(data, lrc == null ? "" : lrc);
        setYrc.invoke(data, yrc == null ? "" : yrc);
    }

    private void copyReadableFields(Object source, Object target) {
        for (Method getter : dataClass.getMethods()) {
            if (getter.getParameterCount() != 0) {
                continue;
            }
            String name = getter.getName();
            String property;
            if (name.startsWith("get") && name.length() > 3) {
                property = name.substring(3);
            } else if (name.startsWith("is") && name.length() > 2) {
                property = name.substring(2);
            } else {
                continue;
            }
            if ("Class".equals(property)) {
                continue;
            }
            Method setter;
            try {
                setter = dataClass.getMethod("set" + property, getter.getReturnType());
            } catch (NoSuchMethodException e) {
                continue;
            }
            try {
                setter.invoke(target, getter.invoke(source));
            } catch (Throwable ignored) {
            }
        }
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int asInt(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static boolean isPurePlaceholder(String lrc) {
        if (lrc == null || lrc.isEmpty()) {
            return false;
        }
        java.util.regex.Matcher matcher = PURE_PLACEHOLDER_LINE.matcher(lrc);
        int timed = 0;
        boolean allPlaceholder = true;
        while (matcher.find()) {
            String text = matcher.group(1).trim();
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
}
