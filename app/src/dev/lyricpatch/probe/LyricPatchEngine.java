package dev.lyricpatch.probe;

import android.app.Application;
import android.app.AndroidAppHelper;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import dev.lyricpatch.probe.core.LyricsCodec;
import dev.lyricpatch.probe.core.LyricsDocument;

/**
 * In-process lyric completion engine.
 *
 * Core idea: official LyricData objects are inspected at the points where the
 * app reads local cache (k0), receives the official server result (S), and
 * turns LyricData into the scrollable LyricInfo (v0). Only a resolved official
 * result with weight 0 is eligible for a community lookup.
 */
final class LyricPatchEngine {
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private static volatile LyricDataAdapter sAdapter;
    private static volatile Class<?> sManagerClass;
    private static volatile Class<?> sStateClass;
    private static volatile Class<?> sLyricInfoClass;
    private static volatile Class<?> sCommonLyricLineClass;
    private static volatile Constructor<?> sCommonLyricLineCtor;
    private static volatile boolean sInstalled;

    private static volatile long sCurrentId = -1L;
    private static volatile long sLastInspectedId = Long.MIN_VALUE;
    private static volatile Member sV0Method;
    private static volatile Object sLastState;
    private static volatile long sLastStateId = -1L;
    private static volatile Object sLastOfficialData;
    private static volatile long sLastOfficialDataId = -1L;
    /** Snapshot of LrcLoaderManager.f74319e's listener list, taken before it is removed. */
    private static volatile Object sLastListenerList;
    private static volatile long sLastListenerListId = -1L;

    private static final ConcurrentHashMap<Long, LyricsDocument> sPersisted =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> sPatchToastShown =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Integer> sLocalWeights =
            new ConcurrentHashMap<>();

    private LyricPatchEngine() {
    }

    static void install(ClassLoader loader) {
        if (sInstalled) {
            return;
        }
        sInstalled = true;
        try {
            sAdapter = new LyricDataAdapter(loader);
            sManagerClass = Class.forName(
                    "com.netease.cloudmusic.module.lyric.e", false, loader);
            sStateClass = Class.forName(
                    "com.netease.cloudmusic.module.lyric.e$d", false, loader);
            sLyricInfoClass = Class.forName(
                    "com.netease.cloudmusic.meta.LyricInfo", false, loader);
        } catch (Throwable t) {
            LpLog.error("init lyric classes", t);
            return;
        }
        try {
            sCommonLyricLineClass = Class.forName(
                    "com.netease.cloudmusic.meta.CommonLyricLine", false, loader);
            sCommonLyricLineCtor = sCommonLyricLineClass.getConstructor(
                    String.class, int.class, int.class);
        } catch (Throwable t) {
            LpLog.error("init notice line class", t);
        }

        CommunityRepository.get().setListener(new CommunityRepository.Listener() {
            @Override
            public void onDocumentAvailable(long musicId, LyricsDocument document) {
                refreshIfCurrent(musicId, document);
            }
        });
        ReportClient.get().setListener(new ReportClient.Listener() {
            @Override
            public void onReportSucceeded(long musicId) {
                refreshReportedNotice(musicId);
            }
        });

        hookMediaSession();
        hookManager();
        LpLog.info("engine installed version=" + ModuleSettings.VERSION_NAME);
    }

    private static void hookMediaSession() {
        try {
            XposedHelpers.findAndHookMethod(
                    MediaSession.class, "setMetadata", MediaMetadata.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                onMediaMetadata(param.args.length > 0 ? param.args[0] : null);
                            } catch (Throwable t) {
                                LpLog.error("onMediaMetadata", t);
                            }
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook MediaSession.setMetadata", t);
        }
    }

    private static void hookManager() {
        try {
            XposedHelpers.findAndHookMethod(
                    sManagerClass, "k0", long.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            handleOfficialDataResult(param, "k0");
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook k0", t);
        }

        try {
            XposedHelpers.findAndHookMethod(
                    sManagerClass, "S", sAdapter.dataClass, boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            handleOfficialDataResult(param, "S");
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook S", t);
        }

        try {
            XposedHelpers.findAndHookMethod(
                    sManagerClass, "v0", sAdapter.dataClass, sStateClass,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            handleLyricInfo(param);
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook v0", t);
        }
    }

    private static void onMediaMetadata(Object raw) {
        if (!(raw instanceof MediaMetadata)) {
            return;
        }
        MediaMetadata metadata = (MediaMetadata) raw;
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        Long parsed = parseMusicId(mediaId);
        if (parsed == null) {
            return;
        }
        long id = parsed;
        sCurrentId = id;
        if (sLastInspectedId == id) {
            return;
        }
        sLastInspectedId = id;

        int localWeight = inspectLocalWeight(id);
        sLocalWeights.put(id, localWeight);
        ModuleSettings settings = ModuleSettings.load();
        LpLog.debug(settings, "metadata id=" + id + " localWeight=" + localWeight);
        if (localWeight == 0) {
            CommunityRepository.get().prefetch(id);
        }
    }

    private static void handleOfficialDataResult(XC_MethodHook.MethodHookParam param,
                                                 String where) {
        try {
            Object result = param.getResult();
            if (result == null || sAdapter == null) {
                return;
            }
            int weight = sAdapter.weightOf(result);
            long id = sAdapter.getMusicId(result);
            if ("k0".equals(where) && id > 0L) {
                sLocalWeights.put(id, weight);
            }
            if (weight != 0 || !sAdapter.isKnownOfficialZero(result)) {
                return;
            }
            if (id <= 0L) {
                return;
            }
            Integer localWeight = sLocalWeights.get(id);
            if (localWeight != null && localWeight >= 1) {
                return;
            }
            ModuleSettings settings = ModuleSettings.load();
            if (!settings.enabled) {
                return;
            }
            long timeout = isMainThread() ? 0L : 2200L;
            LyricsDocument document = CommunityRepository.get().getBlocking(id, timeout);
            if (document == null) {
                CommunityRepository.get().prefetch(id);
                return;
            }
            Object patched = sAdapter.buildPatched(document);
            param.setResult(patched);
            LpLog.debug(settings, "patched " + where + " id=" + id
                    + " officialWeight=0 communityWeight=" + document.getWeight());
            schedulePersist(document);
        } catch (Throwable t) {
            LpLog.error("handleOfficialDataResult " + where, t);
        }
    }

    private static void handleLyricInfo(XC_MethodHook.MethodHookParam param) {
        try {
            if (sAdapter == null || param.args == null || param.args.length < 2) {
                return;
            }
            Object data = param.args[0];
            Object state = param.args[1];
            if (data == null) {
                return;
            }
            long id = sAdapter.getMusicId(data);
            if (id > 0L) {
                sLastState = state;
                sLastStateId = id;
                sV0Method = param.method;
                captureListenerList(param.thisObject, id);
            }
            if (sAdapter.weightOf(data) != 0 || !sAdapter.isKnownOfficialZero(data)) {
                return;
            }
            if (id > 0L) {
                sLastOfficialData = data;
                sLastOfficialDataId = id;
            }
            ModuleSettings settings = ModuleSettings.load();
            if (!settings.enabled) {
                return;
            }
            long timeout = isMainThread() ? 0L : 800L;
            LyricsDocument document = CommunityRepository.get().getBlocking(id, timeout);
            if (document == null) {
                CommunityRepository.get().prefetch(id);
                if (ReportClient.get().wasReported(id)) {
                    showReportedNotice(param, data, state, id, settings);
                }
                return;
            }
            Object patched = sAdapter.buildPatched(document);
            Object info = XposedBridge.invokeOriginalMethod(
                    param.method, param.thisObject, new Object[]{patched, state});
            if (info != null) {
                param.setResult(info);
                LpLog.debug(settings, "patched v0 id=" + id
                        + " communityWeight=" + document.getWeight());
                schedulePersist(document);
            }
        } catch (Throwable t) {
            LpLog.error("handleLyricInfo", t);
        }
    }

    /**
     * Called after an asynchronous prefetch finds a document for the song
     * that is currently loaded. Rebuild LyricInfo and notify the host listener.
     */
    private static void refreshIfCurrent(long musicId, LyricsDocument document) {
        try {
            if (sAdapter == null || musicId != sCurrentId || musicId != sLastStateId) {
                return;
            }
            Object state = sLastState;
            Member v0 = sV0Method;
            if (state == null || v0 == null) {
                return;
            }
            Object manager = getManagerInstance();
            if (manager == null) {
                return;
            }
            Object patched = sAdapter.buildPatched(document);
            Object info = XposedBridge.invokeOriginalMethod(
                    v0, manager, new Object[]{patched, state});
            if (info == null) {
                return;
            }
            publishLyricInfo(manager, info, musicId);
            schedulePersist(document);
            LpLog.info("refresh after async fetch id=" + musicId);
        } catch (Throwable t) {
            LpLog.error("refreshIfCurrent", t);
        }
    }

    /** Adds the "reported, waiting for community" line to a displayed unscrolled lyric. */
    private static void showReportedNotice(XC_MethodHook.MethodHookParam param,
                                            Object data, Object state, long id,
                                            ModuleSettings settings) {
        try {
            Object noticed = sAdapter.buildNoticeCopy(data, LyricsCodec.NOTICE_REPORTED);
            Object info = XposedBridge.invokeOriginalMethod(
                    param.method, param.thisObject, new Object[]{noticed, state});
            if (info != null) {
                boolean adjusted = ensureNoticeLine(info, LyricsCodec.NOTICE_REPORTED);
                param.setResult(info);
                LpLog.info("report notice shown id=" + id
                        + " lines=" + sortLineCount(info)
                        + " adjusted=" + adjusted);
            }
        } catch (Throwable t) {
            LpLog.error("showReportedNotice", t);
        }
    }

    /**
     * ReportClient calls this on a worker thread after the report endpoint
     * accepted the id. Rebuild the current LyricInfo with the notice line.
     */
    private static void refreshReportedNotice(long musicId) {
        try {
            LpLog.info("report notice refresh id=" + musicId
                    + " currentId=" + sCurrentId + " stateId=" + sLastStateId
                    + " officialId=" + sLastOfficialDataId
                    + " hasOfficial=" + (sLastOfficialData != null));
            if (sAdapter == null || musicId != sCurrentId || musicId != sLastStateId) {
                return;
            }
            Object source = sLastOfficialData;
            if (source == null || sLastOfficialDataId != musicId) {
                return;
            }
            if (CommunityRepository.get().cached(musicId) != null) {
                return;
            }
            if (sAdapter.weightOf(source) != 0 || !sAdapter.isKnownOfficialZero(source)) {
                return;
            }
            Object state = sLastState;
            Member v0 = sV0Method;
            if (state == null || v0 == null) {
                return;
            }
            Object manager = getManagerInstance();
            if (manager == null) {
                return;
            }
            Object noticed = sAdapter.buildNoticeCopy(source, LyricsCodec.NOTICE_REPORTED);
            Object info = XposedBridge.invokeOriginalMethod(
                    v0, manager, new Object[]{noticed, state});
            if (info == null) {
                return;
            }
            boolean adjusted = ensureNoticeLine(info, LyricsCodec.NOTICE_REPORTED);
            publishLyricInfo(manager, info, musicId);
            LpLog.info("report notice shown after report id=" + musicId
                    + " lines=" + sortLineCount(info)
                    + " adjusted=" + adjusted);
        } catch (Throwable t) {
            LpLog.error("refreshReportedNotice", t);
        }
    }

    /**
     * Makes the notice the first line of the rendered list. Unscrolling
     * lyrics have every line in the 0..MAX time range, so the lyric view
     * always highlights list index 0: the parser puts its built-in
     * "该歌词不支持自动滚动" line there and a plain notice stays on index 1,
     * invisible in single-line lyric areas (歌词栏). After the normal parse
     * we look for the notice line and move it to index 0; if the parser
     * dropped it we add it as an untimed CommonLyricLine with the same
     * 0..MAX range. All original lines stay in the list untouched.
     */
    private static boolean ensureNoticeLine(Object info, String notice) {
        try {
            if (info == null || sLyricInfoClass == null || sCommonLyricLineCtor == null) {
                return false;
            }
            Method getSortLines = sLyricInfoClass.getMethod("getSortLines");
            Object raw = getSortLines.invoke(info);
            if (!(raw instanceof List)) {
                return false;
            }
            @SuppressWarnings("unchecked")
            List<Object> lines = (List<Object>) raw;
            Method getContent = sCommonLyricLineClass.getMethod("getContent");
            int found = -1;
            for (int i = 0; i < lines.size(); i++) {
                Object line = lines.get(i);
                if (line == null) {
                    continue;
                }
                Object content = getContent.invoke(line);
                if (content != null && content.toString().contains(notice)) {
                    found = i;
                    break;
                }
            }
            if (found == 0) {
                return false;
            }
            if (found > 0) {
                Object line = lines.remove(found);
                lines.add(0, line);
                return true;
            }
            Object line = sCommonLyricLineCtor.newInstance(notice, 0, Integer.MAX_VALUE);
            lines.add(0, line);
            return true;
        } catch (Throwable t) {
            LpLog.error("ensureNoticeLine", t);
            return false;
        }
    }

    private static int sortLineCount(Object info) {
        try {
            Object raw = sLyricInfoClass.getMethod("getSortLines").invoke(info);
            return raw instanceof List ? ((List<?>) raw).size() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void publishLyricInfo(Object manager, Object info, long musicId) {
        try {
            Method i0 = sManagerClass.getMethod("I0", sLyricInfoClass);
            i0.invoke(manager, info);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "refresh I0 failed " + t);
        }
        try {
            reattachListenerList(manager, musicId);
            Method o0 = sManagerClass.getDeclaredMethod(
                    "o0", sLyricInfoClass, boolean.class);
            o0.setAccessible(true);
            o0.invoke(manager, info, true);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "refresh o0 failed " + t);
        }
    }

    /**
     * LrcLoaderManager drops its listener list (f74319e) after the first
     * onLrcLoaded delivery. A late notice update would then be silently
     * ignored by o0(). Keep the list object captured from v0() and put it
     * back before calling o0() again; o0() itself removes it afterwards.
     */
    private static void captureListenerList(Object manager, long musicId) {
        try {
            Field field = sManagerClass.getDeclaredField("f74319e");
            field.setAccessible(true);
            Object mapObject = field.get(manager);
            if (mapObject instanceof Map) {
                Object list = ((Map<?, ?>) mapObject).get(musicId);
                if (list != null) {
                    sLastListenerList = list;
                    sLastListenerListId = musicId;
                }
            }
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "capture listener list failed " + t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void reattachListenerList(Object manager, long musicId) {
        Object list = sLastListenerList;
        if (list == null || sLastListenerListId != musicId) {
            return;
        }
        try {
            Field field = sManagerClass.getDeclaredField("f74319e");
            field.setAccessible(true);
            Object mapObject = field.get(manager);
            if (!(mapObject instanceof Map)) {
                return;
            }
            Map map = (Map) mapObject;
            if (!map.containsKey(musicId)) {
                map.put(musicId, list);
                LpLog.debug(ModuleSettings.load(), "listeners reattached id=" + musicId);
            }
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "reattach listener list failed " + t);
        }
    }

    private static Object getManagerInstance() {
        try {
            Method l = sManagerClass.getMethod("L");
            return l.invoke(null);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "getManagerInstance failed " + t);
            return null;
        }
    }

    private static void schedulePersist(final LyricsDocument document) {
        final long id = document.getMusicId();
        LyricsDocument previous = sPersisted.get(id);
        if (previous == document) {
            return;
        }
        sPersisted.put(id, document);
        ModuleSettings settings = ModuleSettings.load();
        LpLog.info("lyric applied id=" + id + " weight=" + document.getWeight()
                + " lines=" + document.getLineCount());
        if (sPatchToastShown.putIfAbsent(id, Boolean.TRUE) == null) {
            LpToast.show(settings, "LyricPatch：歌词已补全（ID " + id + "）");
        }
        CommunityRepository.get().execute(new Runnable() {
            @Override
            public void run() {
                if (!persistNow(document)) {
                    sPersisted.remove(id, document);
                }
            }
        });
    }

    private static boolean persistNow(LyricsDocument document) {
        ModuleSettings settings = ModuleSettings.load();
        if (!settings.enabled) {
            return false;
        }
        boolean cacheWritten = false;
        try {
            Object patched = sAdapter.buildPatched(document);
            cacheWritten = persistViaB0(patched);
        } catch (Throwable t) {
            LpLog.debug(settings, "persist build failed id=" + document.getMusicId() + " " + t);
        }
        if (!cacheWritten) {
            cacheWritten = writeLrcCacheFallback(document);
        }
        if (cacheWritten) {
            LpLog.info("cache persisted id=" + document.getMusicId()
                    + " weight=" + document.getWeight());
        }
        if (settings.writeLyricon) {
            writeLyriconDownload(document, settings);
        }
        return cacheWritten;
    }

    private static boolean persistViaB0(Object patched) {
        try {
            Method b0 = sManagerClass.getDeclaredMethod(
                    "B0", sAdapter.dataClass, int.class);
            b0.setAccessible(true);
            Object result = b0.invoke(null, patched, 2);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "B0 persist failed " + t);
            return false;
        }
    }

    private static boolean writeLrcCacheFallback(LyricsDocument document) {
        try {
            Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return false;
            }
            File files = application.getExternalFilesDir(null);
            if (files == null) {
                return false;
            }
            File dir = new File(files, "LrcCache");
            String json = LyricsCodec.toLrcCacheJson(document);
            return writeAtomic(new File(dir, Long.toString(document.getMusicId())), json);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "lrc cache fallback failed " + t);
            return false;
        }
    }

    private static void writeLyriconDownload(LyricsDocument document, ModuleSettings settings) {
        try {
            Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return;
            }
            File files = application.getExternalFilesDir(null);
            if (files == null) {
                return;
            }
            File dir = new File(files, "LyriconDownload");
            if (!dir.exists() && !dir.mkdirs()) {
                return;
            }
            String json = LyricsCodec.toLyriconDownloadJson(document);
            boolean ok = writeAtomic(new File(dir, Long.toString(document.getMusicId())), json);
            if (ok) {
                LpLog.debug(settings, "lyricon file written id=" + document.getMusicId());
            }
        } catch (Throwable t) {
            LpLog.debug(settings, "lyricon write failed " + t);
        }
    }

    private static boolean writeAtomic(File target, String content) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }
        File temp = new File(parent, target.getName() + ".lyricpatch.tmp");
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            try {
                Files.move(temp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Throwable t) {
            try {
                if (temp.exists()) {
                    temp.delete();
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private static int inspectLocalWeight(long musicId) {
        try {
            Application application = AndroidAppHelper.currentApplication();
            if (application == null) {
                return -1;
            }
            File files = application.getExternalFilesDir(null);
            if (files == null) {
                return -1;
            }
            File file = new File(new File(files, "LrcCache"), Long.toString(musicId));
            if (!file.isFile() || file.length() <= 0L
                    || file.length() > LyricsCodec.MAX_INPUT_CHARS) {
                return -1;
            }
            byte[] bytes = Files.readAllBytes(file.toPath());
            return LyricsCodec.inspectOfficialWeight(
                    new String(bytes, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return -1;
        }
    }

    private static Long parseMusicId(String raw) {
        if (raw == null) {
            return null;
        }
        Matcher matcher = DIGITS.matcher(raw);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Long.parseLong(matcher.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isMainThread() {
        try {
            return Looper.myLooper() == Looper.getMainLooper();
        } catch (Throwable t) {
            return false;
        }
    }
}
