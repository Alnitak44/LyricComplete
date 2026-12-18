package dev.lyricpatch.probe.core;

/**
 * A validated, NetEase-ready lyrics document produced from a community payload.
 */
public final class LyricsDocument {
    private final long musicId;
    private final int weight;
    private final String lrc;
    private final String yrc;
    private final String lrcTranslation;
    private final String yrcTranslation;
    private final String lrcRomanization;
    private final String yrcRomanization;
    private final String source;
    private final int version;
    private final int lineCount;

    public LyricsDocument(long musicId,
                          int weight,
                          String lrc,
                          String yrc,
                          String lrcTranslation,
                          String yrcTranslation,
                          String lrcRomanization,
                          String yrcRomanization,
                          String source,
                          int version,
                          int lineCount) {
        this.musicId = musicId;
        this.weight = weight;
        this.lrc = nonNull(lrc);
        this.yrc = nonNull(yrc);
        this.lrcTranslation = nonNull(lrcTranslation);
        this.yrcTranslation = nonNull(yrcTranslation);
        this.lrcRomanization = nonNull(lrcRomanization);
        this.yrcRomanization = nonNull(yrcRomanization);
        this.source = nonNull(source);
        this.version = version;
        this.lineCount = lineCount;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    public long getMusicId() {
        return musicId;
    }

    public int getWeight() {
        return weight;
    }

    public String getLrc() {
        return lrc;
    }

    public String getYrc() {
        return yrc;
    }

    public String getLrcTranslation() {
        return lrcTranslation;
    }

    public String getYrcTranslation() {
        return yrcTranslation;
    }

    public String getLrcRomanization() {
        return lrcRomanization;
    }

    public String getYrcRomanization() {
        return yrcRomanization;
    }

    public String getSource() {
        return source;
    }

    public int getVersion() {
        return version;
    }

    public int getLineCount() {
        return lineCount;
    }

    public LyricsDocument withoutYrc() {
        if (yrc.isEmpty() && yrcTranslation.isEmpty() && yrcRomanization.isEmpty()) {
            return this;
        }
        return new LyricsDocument(musicId, 1, lrc, "",
                lrcTranslation, "", lrcRomanization, "",
                source, version, lineCount);
    }
}
