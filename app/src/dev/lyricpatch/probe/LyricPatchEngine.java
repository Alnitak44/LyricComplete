package dev.lyricpatch.probe;

import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.lyricpatch.probe.core.LyricsCodec;
import dev.lyricpatch.probe.core.LyricsDocument;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import org.json.JSONObject;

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
    private static volatile Class<?> sListenerClass;
    private static volatile Class<?> sMusicInfoClass;
    private static volatile Class<?> sStateClass;
    private static volatile Class<?> sLyricInfoClass;
    private static volatile Method sParseLyricMethod;
    private static volatile Class<?> sCommonLyricLineClass;
    private static volatile Constructor<?> sCommonLyricLineCtor;
    private static volatile boolean sInstalled;

    private static volatile long sLastInspectedId = Long.MIN_VALUE;
    private static volatile long sCurrentPlaybackId = -1L;
    /** Fallback only when MediaSession metadata has not been observed yet. */
    private static volatile long sLastStateId = -1L;
    /** Runtime listener map field; its obfuscated name changes between host builds. */
    private static volatile Field sListenerMapField;

    /**
     * Per-song parse state and listener snapshot. Preloading song B must never
     * overwrite the state needed to refresh the currently playing song A.
     */
    private static final class PlaybackSnapshot {
        final long musicId;
        volatile Object state;
        volatile Method v0Method;
        volatile Object officialData;
        volatile Object listenerList;

        PlaybackSnapshot(long musicId) {
            this.musicId = musicId;
        }
    }

    private static final ConcurrentHashMap<Long, PlaybackSnapshot> sPlaybackById =
            new ConcurrentHashMap<>();
    private static final int MAX_PLAYBACK_SNAPSHOTS = 8;

    private static final ConcurrentHashMap<Long, LyricsDocument> sPersisted =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Boolean> sPatchToastShown =
            new ConcurrentHashMap<>();
    /**
     * Last community LyricInfo known to contain a usable timeline. The host
     * may finish an older official request after the community refresh and
     * publish that stale unscrolling result again; this map lets o0() guard
     * against the rollback.
     */
    private static final ConcurrentHashMap<Long, Object> sCommunityInfoById =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, Object> sOfficialScrollableById =
            new ConcurrentHashMap<>();
    private static final int MAX_COMMUNITY_INFO_IDS = 8;
    /**
     * Mirrors the host's weak listener lifecycle. Entries are rebuilt only when
     * a late result needs to notify listeners that the host already removed.
     */
    private static final ConcurrentHashMap<Long, CopyOnWriteArrayList<WeakReference<Object>>>
            sRegisteredListeners =
            new ConcurrentHashMap<>();
    private static final int MAX_REGISTERED_LISTENER_IDS = 8;
    private static final ThreadLocal<SInputSnapshot> sSInputSnapshot = new ThreadLocal<>();

    private static final class SInputSnapshot {
        final Object input;
        final long id;
        final int weight;

        SInputSnapshot(Object input, long id, int weight) {
            this.input = input;
            this.id = id;
            this.weight = weight;
        }
    }

    private static final class RepairResult {
        final Object info;
        final LyricsDocument document;

        RepairResult(Object info, LyricsDocument document) {
            this.info = info;
            this.document = document;
        }
    }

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
            sListenerClass = Class.forName(
                    "com.netease.cloudmusic.module.lyric.e$f", false, loader);
            sMusicInfoClass = Class.forName(
                    "com.netease.cloudmusic.meta.MusicInfo", false, loader);
        } catch (Throwable t) {
            LpLog.error("init lyric classes", t);
            return;
        }
        try {
            Class<?> parserClass = Class.forName(
                    "com.netease.cloudmusic.module.lyric.y", false, loader);
            Method parser = parserClass.getDeclaredMethod(
                    "G", String.class, long.class, boolean.class, boolean.class);
            parser.setAccessible(true);
            sParseLyricMethod = parser;
        } catch (Throwable t) {
            LpLog.error("init lyric parser", t);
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
        hookPublishGuard();
        hookLruWriteGuard();
        hookCopyRightNotice();
        LpLog.info("engine installed version=" + ModuleSettings.VERSION_NAME);
    }

    private interface HookAction {
        void run(HookContext context) throws Throwable;
    }

    private static final class HookContext {
        final Method method;
        final Object thisObject;
        final Object[] args;
        Object result;
        Throwable throwable;

        HookContext(Method method, Object thisObject, List<Object> args) {
            this.method = method;
            this.thisObject = thisObject;
            this.args = args == null ? new Object[0] : args.toArray(new Object[0]);
        }

        Object getResult() {
            return result;
        }

        void setResult(Object value) {
            result = value;
            throwable = null;
        }

        Throwable getThrowable() {
            return throwable;
        }
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... params)
            throws NoSuchMethodException {
        Method method = type.getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    /**
     * Adapts the modern interceptor API to the before/after style used by the
     * engine. Hook failures are logged and never allowed to crash the host.
     */
    private static void hookMethod(Method method, HookAction before, HookAction after) {
        XposedModule module = LyricPatchEntry.module();
        if (module == null || method == null) {
            return;
        }
        module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    HookContext context = new HookContext(
                            method, chain.getThisObject(), chain.getArgs());
                    if (before != null) {
                        try {
                            before.run(context);
                        } catch (Throwable t) {
                            LpLog.error("before " + method.getName(), t);
                        }
                    }
                    try {
                        context.result = chain.proceed(context.args);
                    } catch (Throwable t) {
                        context.throwable = t;
                    }
                    if (after != null) {
                        try {
                            after.run(context);
                        } catch (Throwable t) {
                            LpLog.error("after " + method.getName(), t);
                        }
                    }
                    if (context.throwable != null) {
                        throw context.throwable;
                    }
                    return context.result;
                });
    }

    private static Object invokeOriginal(Method method, Object thisObject, Object... args)
            throws Throwable {
        XposedModule module = LyricPatchEntry.module();
        if (module == null || method == null) {
            return null;
        }
        try {
            return module.getInvoker(method)
                    .setType(XposedInterface.Invoker.Type.ORIGIN)
                    .invoke(thisObject, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause != null) {
                throw cause;
            }
            throw e;
        }
    }

    private static void hookMediaSession() {
        try {
            hookMethod(findMethod(MediaSession.class, "setMetadata", MediaMetadata.class),
                    null, context -> onMediaMetadata(
                            context.args.length > 0 ? context.args[0] : null));
        } catch (Throwable t) {
            LpLog.error("hook MediaSession.setMetadata", t);
        }
    }

    private static void hookManager() {
        try {
            hookMethod(findMethod(sManagerClass, "k0", long.class),
                    null, context -> handleOfficialDataResult(context, "k0"));
        } catch (Throwable t) {
            LpLog.error("hook k0", t);
        }

        try {
            hookMethod(findMethod(sManagerClass, "S", sAdapter.dataClass, boolean.class),
                    context -> {
                        sSInputSnapshot.remove();
                        try {
                            if (sAdapter != null && context.args.length > 0
                                    && context.args[0] != null) {
                                Object input = context.args[0];
                                sSInputSnapshot.set(new SInputSnapshot(
                                        input,
                                        sAdapter.getMusicId(input),
                                        sAdapter.weightOf(input)));
                            }
                        } catch (Throwable ignored) {
                            sSInputSnapshot.remove();
                        }
                    },
                    context -> handleOfficialDataResult(context, "S"));
        } catch (Throwable t) {
            LpLog.error("hook S", t);
        }

        try {
            hookMethod(findMethod(sManagerClass, "v0", sAdapter.dataClass, sStateClass),
                    null, LyricPatchEngine::handleLyricInfo);
        } catch (Throwable t) {
            LpLog.error("hook v0", t);
        }

        hookListenerRegistration();
        hookCacheWriteGuard();
    }

    private static void hookPublishGuard() {
        try {
            Method o0 = findMethod(sManagerClass, "o0",
                    sLyricInfoClass, boolean.class);
            hookMethod(o0, LyricPatchEngine::beforePublishLyricInfo, null);
        } catch (Throwable t) {
            LpLog.error("hook o0", t);
        }
    }

    /**
     * AsyncTaskC1126e writes a newly parsed LyricInfo straight into the LRU
     * before o0() notifies views. Hook every inner-class method with that
     * exact (LyricInfo, e$d) signature so a late official unscrolling result
     * cannot overwrite a community / newer official result in the cache.
     * The method name is obfuscated, so match by parameter types only.
     */
    private static void hookLruWriteGuard() {
        int hooked = 0;
        try {
            for (Class<?> inner : sManagerClass.getDeclaredClasses()) {
                for (Method method : inner.getDeclaredMethods()) {
                    if (Modifier.isAbstract(method.getModifiers())
                            || Modifier.isStatic(method.getModifiers())
                            || method.getParameterCount() != 2
                            || method.getParameterTypes()[0] != sLyricInfoClass
                            || method.getParameterTypes()[1] != sStateClass) {
                        continue;
                    }
                    try {
                        method.setAccessible(true);
                        hookMethod(method, LyricPatchEngine::beforeLruWrite, null);
                        hooked++;
                    } catch (Throwable t) {
                        LpLog.error("hook LRU write method " + method.getName(), t);
                    }
                }
            }
            LpLog.info("LRU write guard hooks=" + hooked);
        } catch (Throwable t) {
            LpLog.error("hook LRU write guard", t);
        }
    }

    private static void beforeLruWrite(HookContext context) {
        try {
            if (context.args.length < 1 || context.args[0] == null) {
                return;
            }
            Object incoming = context.args[0];
            long id = getLyricInfoId(incoming);
            if (id <= 0L) {
                return;
            }
            Object preferred = preferredLyricInfo(id, incoming);
            if (preferred == null || preferred == incoming) {
                return;
            }
            context.args[0] = preferred;
            LpLog.info("blocked stale LRU write id=" + id
                    + " incoming=" + describeLyricInfo(incoming)
                    + " replacement=" + describeLyricInfo(preferred));
        } catch (Throwable t) {
            LpLog.error("beforeLruWrite", t);
        }
    }

    /**
     * A community refresh and the host's original async load can race. If
     * the original load finishes later with the official unscrolling object,
     * replace it before o0() fans it out to every lyric view/listener.
     */
    private static void beforePublishLyricInfo(HookContext context) {
        try {
            if (context.args.length < 1 || context.args[0] == null) {
                return;
            }
            Object incoming = context.args[0];
            long id = getLyricInfoId(incoming);
            if (id <= 0L) {
                return;
            }
            Object preferred = preferredLyricInfo(id, incoming);
            if (preferred == null || preferred == incoming) {
                return;
            }
            context.args[0] = preferred;
            rewriteLyricCache(context.thisObject, preferred, id);
            LpLog.info("blocked stale lyric publish id=" + id
                    + " incoming=" + describeLyricInfo(incoming)
                    + " replacement=" + describeLyricInfo(preferred));
        } catch (Throwable t) {
            LpLog.error("beforePublishLyricInfo", t);
        }
    }

    /**
     * Official line-timed / word-timed lyrics win over community lyrics.
     * Otherwise a usable community result wins over an official unscrolling
     * result. The returned object is always safe to deliver and cache.
     */
    private static Object preferredLyricInfo(long id, Object incoming) {
        Object official = sOfficialScrollableById.get(id);
        if (!isCommunityInfo(incoming) && isScrollableInfo(incoming)) {
            sCommunityInfoById.remove(id);
            rememberOfficialScrollable(id, incoming);
            return incoming;
        }
        if (official != null) {
            return official;
        }
        if (isUsableCommunityInfo(incoming)) {
            rememberCommunityInfo(id, incoming);
            return incoming;
        }
        Object community = sCommunityInfoById.get(id);
        if (isUsableCommunityInfo(community)) {
            return community;
        }
        return incoming;
    }

    private static PlaybackSnapshot snapshotFor(long musicId) {
        PlaybackSnapshot created = new PlaybackSnapshot(musicId);
        PlaybackSnapshot existing = sPlaybackById.putIfAbsent(musicId, created);
        PlaybackSnapshot snapshot = existing != null ? existing : created;
        prunePlaybackSnapshots(musicId);
        return snapshot;
    }

    private static void prunePlaybackSnapshots(long currentId) {
        int overflow = sPlaybackById.size() - MAX_PLAYBACK_SNAPSHOTS;
        if (overflow <= 0) {
            return;
        }
        for (Long id : sPlaybackById.keySet()) {
            if (id != currentId && id != sCurrentPlaybackId) {
                sPlaybackById.remove(id);
                if (--overflow <= 0) {
                    return;
                }
            }
        }
    }

    private static boolean isCurrentPlayback(long musicId) {
        long current = sCurrentPlaybackId;
        if (current > 0L) {
            return current == musicId;
        }
        return sLastStateId == musicId;
    }

    private static void hookListenerRegistration() {
        if (sListenerClass == null || sMusicInfoClass == null) {
            return;
        }
        try {
            hookMethod(findMethod(sManagerClass, "F0", sListenerClass, sMusicInfoClass),
                    null, context -> {
                        try {
                            if (context.args.length < 2
                                    || context.args[0] == null || context.args[1] == null) {
                                return;
                            }
                            Object listener = context.args[0];
                            long id = getMusicIdFromMusicInfo(context.args[1]);
                            if (id <= 0L) {
                                return;
                            }
                            addRegisteredListener(id, listener);
                            captureListenerList(
                                    context.thisObject, id, snapshotFor(id));
                            LpLog.debug(ModuleSettings.load(),
                                    "registered listener id=" + id
                                            + " class=" + listener.getClass().getName());
                        } catch (Throwable t) {
                            LpLog.error("hook F0", t);
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook F0", t);
        }

        try {
            hookMethod(findMethod(sManagerClass, "x0", sListenerClass),
                    null, context -> {
                        try {
                            if (context.args.length > 0 && context.args[0] != null) {
                                removeRegisteredListener(context.args[0]);
                            }
                        } catch (Throwable t) {
                            LpLog.error("hook x0", t);
                        }
                    });
        } catch (Throwable t) {
            LpLog.error("hook x0", t);
        }
    }

    private static void hookCacheWriteGuard() {
        if (sAdapter == null) {
            return;
        }
        try {
            hookMethod(findMethod(sManagerClass, "B0", sAdapter.dataClass, int.class),
                    context -> {
                        try {
                            if (context.args.length < 1 || context.args[0] == null) {
                                return;
                            }
                            Object data = context.args[0];
                            if (!sAdapter.isKnownOfficialZero(data)) {
                                return;
                            }
                            if (!ModuleSettings.load().enabled) {
                                return;
                            }
                            long id = sAdapter.getMusicId(data);
                            LyricsDocument document =
                                    CommunityRepository.get().cached(id);
                            if (document == null) {
                                return;
                            }
                            context.args[0] = sAdapter.buildPatched(document);
                            LpLog.info("protected B0 write id=" + id);
                        } catch (Throwable t) {
                            LpLog.error("B0 write guard", t);
                        }
                    }, null);
        } catch (Throwable t) {
            LpLog.error("hook B0", t);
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
            if (mediaId != null && !mediaId.isEmpty()) {
                sCurrentPlaybackId = -1L;
            }
            return;
        }
        long id = parsed;
        sCurrentPlaybackId = id;
        if (sLastInspectedId == id) {
            return;
        }
        sLastInspectedId = id;

        int localWeight = inspectLocalWeight(id);
        ModuleSettings settings = ModuleSettings.load();
        LpLog.debug(settings, "metadata id=" + id + " localWeight=" + localWeight);
        if (localWeight == 0) {
            CommunityRepository.get().prefetch(id);
        }
    }

    private static void handleOfficialDataResult(HookContext param,
                                                 String where) {
        SInputSnapshot snapshot = null;
        if ("S".equals(where)) {
            snapshot = sSInputSnapshot.get();
            sSInputSnapshot.remove();
        }
        Object sInput = snapshot != null ? snapshot.input
                : ("S".equals(where) && param.args != null && param.args.length > 0
                        ? param.args[0] : null);
        int inputWeight = snapshot != null ? snapshot.weight
                : (sAdapter != null && sInput != null ? sAdapter.weightOf(sInput) : -1);
        long inputId = snapshot != null ? snapshot.id
                : (sAdapter != null && sInput != null ? sAdapter.getMusicId(sInput) : -1L);
        if (snapshot == null && "S".equals(where) && sInput != null) {
            // No before hook ran (or it failed); derive a usable snapshot from the argument.
            snapshot = new SInputSnapshot(sInput, inputId, inputWeight);
        }
        try {
            Object result = param.getResult();
            if (sAdapter == null) {
                return;
            }
            if (result == null) {
                Throwable failure = param.getThrowable();
                if (failure != null) {
                    LpLog.error("official lyric request failed " + where + " id=" + inputId, failure);
                }
                if ("S".equals(where) && sInput != null) {
                    if (inputWeight >= 1 || inputWeight == -2) {
                        param.setResult(sInput);
                        reattachListenerList(getManagerInstance(), inputId);
                        LpLog.info("preserved S after empty response id=" + inputId
                                + " inputWeight=" + inputWeight);
                        return;
                    }
                    // An empty response is a transport failure, not evidence of
                    // official weight 0. Only reuse a document already fetched
                    // by the metadata/v0 path; never start a new lookup/report.
                    LyricsDocument cached = CommunityRepository.get().cached(inputId);
                    if (cached != null && ModuleSettings.load().enabled) {
                        param.setResult(sAdapter.buildPatched(cached));
                        reattachListenerList(getManagerInstance(), inputId);
                        LpLog.info("patched S from cached document after empty response id="
                                + inputId + " communityWeight=" + cached.getWeight());
                        schedulePersist(cached);
                    }
                }
                return;
            }
            int weight = sAdapter.weightOf(result);
            long id = sAdapter.getMusicId(result);
            if (weight >= 1 || weight == -2) {
                return;
            }
            if (id <= 0L) {
                return;
            }
            ModuleSettings settings = ModuleSettings.load();
            if (!settings.enabled) {
                return;
            }
            if ("S".equals(where) && sInput != null && inputId == id
                    && (inputWeight >= 1 || inputWeight == -2)) {
                // Keep an existing local rolling / word-timed lyric (including a
                // LyricPatch file from an earlier launch) when the server returns
                // an unscrolling or unreadable result.
                param.setResult(sInput);
                reattachListenerList(getManagerInstance(), id);
                LpLog.info("preserved S id=" + id
                        + " inputWeight=" + inputWeight + " resultWeight=" + weight);
                return;
            }
            if (weight != 0 || !sAdapter.isKnownOfficialZero(result)) {
                return;
            }
            if (id > 0L) {
                // Remember the official zero-weight result as soon as the
                // server/local read produces it. On a first load v0() may not
                // have run again yet when a fast report callback arrives.
                snapshotFor(id).officialData = result;
            }
            long timeout = isMainThread() ? 0L : 2200L;
            LyricsDocument document = CommunityRepository.get().getBlocking(id, timeout);
            if (document == null) {
                CommunityRepository.get().prefetch(id);
                return;
            }
            Object patched = sAdapter.buildPatched(document);
            param.setResult(patched);
            reattachListenerList(getManagerInstance(), id);
            LpLog.info("patched " + where + " id=" + id
                    + " officialWeight=0 communityWeight=" + document.getWeight());
            schedulePersist(document);
        } catch (Throwable t) {
            LpLog.error("handleOfficialDataResult " + where, t);
        }
    }

    private static void handleLyricInfo(HookContext param) {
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
            PlaybackSnapshot snapshot = null;
            if (id > 0L) {
                snapshot = snapshotFor(id);
                snapshot.state = state;
                snapshot.v0Method = param.method;
                sLastStateId = id;
                captureListenerList(param.thisObject, id, snapshot);
            }
            if (id > 0L && sAdapter.isCommunityData(data)) {
                Object official = sOfficialScrollableById.get(id);
                if (official != null) {
                    param.setResult(official);
                    LpLog.info("kept official scrollable lyric in v0 id=" + id
                            + " " + describeLyricInfo(official));
                    return;
                }
                Object info = param.getResult();
                RepairResult repaired = repairCommunityInfo(
                        param.thisObject, param.method, state, data, info, id, null);
                info = repaired.info;
                if (info != null) {
                    param.setResult(info);
                }
                if (isUsableCommunityInfo(info)) {
                    rememberCommunityInfo(id, info);
                    if (repaired.document != null) {
                        schedulePersist(repaired.document);
                    }
                }
                LpLog.info("community v0 id=" + id
                        + " weight=" + sAdapter.weightOf(data)
                        + " " + describeLyricInfo(info));
                return;
            }
            Object parsedInfo = param.getResult();
            int officialWeight = sAdapter.weightOf(data);
            if (id > 0L && !sAdapter.isCommunityData(data)
                    && officialWeight >= 1) {
                if (isScrollableInfo(parsedInfo)) {
                    rememberOfficialScrollable(id, parsedInfo);
                } else {
                    // A bad official YRC can make v0 return an unscrolling
                    // object even though the same LyricData has a valid LRC.
                    // Keep official priority and repair the parser result
                    // from that LRC instead of querying community.
                    String officialLrc = stripLegacyNotices(
                            sAdapter.getLrcText(data));
                    if (forceHostParse(parsedInfo, officialLrc, id)) {
                        rememberOfficialScrollable(id, parsedInfo);
                        LpLog.info("repaired official parser id=" + id
                                + " " + describeLyricInfo(parsedInfo));
                    }
                }
            }
            if (officialWeight != 0 || !sAdapter.isKnownOfficialZero(data)) {
                return;
            }
            if (id > 0L) {
                snapshotFor(id).officialData = data;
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
                    String type = sAdapter.getLyricInfoTypeName(data);
                    if ("Lyric_Version_Not_Update".equals(type)) {
                        // The host skips setLyric/addCopyRightAndIndex for this
                        // state. Rebuild the same lyric as Loaded so the header
                        // hook can add the reported notice without touching
                        // the lyric body.
                        Object loaded = sAdapter.buildLoadedCopy(data);
                        Object info = invokeOriginal(param.method, param.thisObject, loaded, state);
                        if (info != null) {
                            param.setResult(info);
                            reattachListenerList(getManagerInstance(), id);
                            LpLog.info("report notice via header id=" + id);
                        }
                    } else if (!supportsHeaderNotice(data)) {
                        showReportedNotice(param, data, state, id, settings);
                    }
                }
                return;
            }
            Object fallbackInfo = param.getResult();
            Object patched = sAdapter.buildPatched(document);
            Object info = invokeOriginal(param.method, param.thisObject, patched, state);
            RepairResult repaired = repairCommunityInfo(
                    param.thisObject, param.method, state, patched, info, id, document);
            info = repaired.info;
            if (isUsableCommunityInfo(info)) {
                param.setResult(info);
                rememberCommunityInfo(id, info);
                schedulePersist(repaired.document == null
                        ? document : repaired.document);
                reattachListenerList(getManagerInstance(), id);
                LpLog.info("patched v0 id=" + id
                        + " communityWeight=" + document.getWeight()
                        + " " + describeLyricInfo(info));
            } else {
                param.setResult(fallbackInfo);
                reattachListenerList(getManagerInstance(), id);
                LpLog.info("community v0 rejected; kept official id=" + id
                        + " " + describeLyricInfo(fallbackInfo));
            }
        } catch (Throwable t) {
            LpLog.error("handleLyricInfo", t);
        }
    }

    /**
     * The host parser is authoritative for what the lyric views can render.
     * A community payload can still arrive with a bad YRC sidecar or an old
     * cache row whose contributor is ours while the parsed list is empty.
     * In that case retry from the plain LRC, then fall back to the host's own
     * LRC parser so the view receives a real timeline.
     */
    private static RepairResult repairCommunityInfo(Object manager, Method v0,
                                                    Object state, Object data,
                                                    Object info, long id,
                                                    LyricsDocument knownDocument) {
        if (info == null) {
            LpLog.info("community v0 returned null id=" + id);
            return new RepairResult(null, knownDocument);
        }
        LyricsDocument document = knownDocument != null
                ? knownDocument : CommunityRepository.get().cached(id);
        if (isUsableCommunityInfo(info)) {
            return new RepairResult(info, document);
        }
        removeLegacyNoticeLines(info, id);
        LpLog.info("community v0 needs repair id=" + id
                + " " + describeLyricInfo(info));
        Object candidate = info;
        LyricsDocument effectiveDocument = document;
        String cleanLrc = document == null ? "" : document.getLrc();
        if (!cleanLrc.isEmpty()) {
            try {
                Object lrcOnly = sAdapter.buildPatchedLrcOnly(document);
                Object retry = invokeOriginal(v0, manager, lrcOnly, state);
                if (retry != null) {
                    candidate = retry;
                }
                if (isUsableCommunityInfo(candidate)) {
                    effectiveDocument = document.withoutYrc();
                    LpLog.info("community v0 repaired via lrc-only id=" + id
                            + " " + describeLyricInfo(candidate));
                    return new RepairResult(candidate, effectiveDocument);
                }
                LpLog.info("community v0 lrc-only still unusable id=" + id
                        + " " + describeLyricInfo(candidate));
            } catch (Throwable t) {
                LpLog.error("repair community v0", t);
            }
        }
        String rawLrc = sAdapter.getLrcText(data);
        String sanitizedRaw = stripLegacyNotices(rawLrc);
        if (!sanitizedRaw.equals(rawLrc)) {
            cleanupLegacyFixedNotice(info, id, LyricsCodec.NOTICE_FIXED);
            cleanupLegacyFixedNotice(info, id, LyricsCodec.NOTICE_REPORTED);
        }
        if (cleanLrc.isEmpty() && !sanitizedRaw.isEmpty()) {
            cleanLrc = sanitizedRaw;
        }
        if (!cleanLrc.isEmpty() && forceHostParse(candidate, cleanLrc, id)) {
            effectiveDocument = cleanedDocumentForRaw(
                    id, cleanLrc, effectiveDocument);
            applyDocumentToRawData(candidate, effectiveDocument);
            LpLog.info("community v0 repaired via host parser id=" + id
                    + " " + describeLyricInfo(candidate));
            return new RepairResult(candidate, effectiveDocument);
        }
        if (!sanitizedRaw.isEmpty() && !sanitizedRaw.equals(cleanLrc)
                && forceHostParse(candidate, sanitizedRaw, id)) {
            effectiveDocument = cleanedDocumentForRaw(
                    id, sanitizedRaw, effectiveDocument);
            applyDocumentToRawData(candidate, effectiveDocument);
            LpLog.info("community v0 repaired via raw host parser id=" + id
                    + " " + describeLyricInfo(candidate));
            return new RepairResult(candidate, effectiveDocument);
        }
        LpLog.info("community v0 repair failed id=" + id
                + " " + describeLyricInfo(candidate));
        CommunityRepository.get().prefetch(id);
        return new RepairResult(candidate, effectiveDocument);
    }

    private static LyricsDocument cleanedDocumentForRaw(long id, String rawLrc,
                                                        LyricsDocument fallback) {
        if (fallback != null && !fallback.getLrc().isEmpty()) {
            return fallback.withoutYrc();
        }
        try {
            return LyricsCodec.parseLrcText(id, rawLrc).withoutYrc();
        } catch (Throwable t) {
            int lines = LyricsCodec.countRenderableLrcLines(rawLrc);
            if (lines <= 0) {
                return null;
            }
            return new LyricsDocument(id, 1, rawLrc, "",
                    "", "", "", "", "community", 1, lines);
        }
    }

    private static void applyDocumentToRawData(Object info, LyricsDocument document) {
        if (info == null || document == null) {
            return;
        }
        try {
            Object patched = sAdapter.buildPatchedLrcOnly(document);
            sLyricInfoClass.getMethod("setRawData", sAdapter.dataClass)
                    .invoke(info, patched);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(),
                    "apply repaired raw data failed id=" + document.getMusicId()
                            + " " + t);
        }
    }

    private static boolean forceHostParse(Object info, String lrc, long musicId) {
        if (info == null || lrc == null || lrc.isEmpty()
                || sParseLyricMethod == null) {
            return false;
        }
        try {
            Object raw = sParseLyricMethod.invoke(
                    null, lrc, musicId, Boolean.TRUE, Boolean.FALSE);
            if (!(raw instanceof Map)) {
                return false;
            }
            Map<?, ?> parsed = (Map<?, ?>) raw;
            Object sentences = parsed.get("sentences");
            Object unscroll = parsed.get("isUnscroll");
            if (!(sentences instanceof List)
                    || Boolean.TRUE.equals(unscroll)
                    || scrollableLineCount(sentences) <= 0) {
                return false;
            }
            Object offset = parsed.get("offset");
            if (offset instanceof Number) {
                sLyricInfoClass.getMethod("setOffsetTime", long.class)
                        .invoke(info, ((Number) offset).longValue());
            }
            sLyricInfoClass.getMethod("setSortLines", List.class)
                    .invoke(info, sentences);
            sLyricInfoClass.getMethod("setUnScrolling", boolean.class)
                    .invoke(info, false);
            try {
                sLyricInfoClass.getMethod("setHasYrc", boolean.class)
                        .invoke(info, false);
            } catch (Throwable ignored) {
            }
            return true;
        } catch (Throwable t) {
            LpLog.error("forceHostParse", t);
            return false;
        }
    }

    private static String stripLegacyNotices(String lrc) {
        if (lrc == null || lrc.isEmpty()) {
            return "";
        }
        String clean = LyricsCodec.stripNoticeLines(lrc, LyricsCodec.NOTICE_FIXED);
        return LyricsCodec.stripNoticeLines(clean, LyricsCodec.NOTICE_REPORTED);
    }

    private static void removeLegacyNoticeLines(Object info, long id) {
        if (info == null || sCommonLyricLineClass == null) {
            return;
        }
        try {
            Object rawLines = sLyricInfoClass.getMethod("getSortLines").invoke(info);
            if (!(rawLines instanceof List)) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<Object> lines = (List<Object>) rawLines;
            Method getContent = sCommonLyricLineClass.getMethod("getContent");
            boolean fixed = false;
            boolean reported = false;
            for (int i = lines.size() - 1; i >= 0; i--) {
                Object line = lines.get(i);
                if (line == null) {
                    continue;
                }
                Object content = getContent.invoke(line);
                String text = content == null ? "" : content.toString();
                if (text.contains(LyricsCodec.NOTICE_FIXED)) {
                    lines.remove(i);
                    fixed = true;
                } else if (text.contains(LyricsCodec.NOTICE_REPORTED)) {
                    lines.remove(i);
                    reported = true;
                }
            }
            if (!fixed && !reported) {
                return;
            }
            Method setIndex = sCommonLyricLineClass.getMethod("setIndex", int.class);
            for (int i = 0; i < lines.size(); i++) {
                Object line = lines.get(i);
                if (line != null) {
                    setIndex.invoke(line, i);
                }
            }
            if (fixed) {
                cleanupLegacyFixedNotice(info, id, LyricsCodec.NOTICE_FIXED);
            }
            if (reported) {
                cleanupLegacyFixedNotice(info, id, LyricsCodec.NOTICE_REPORTED);
            }
            LpLog.info("removed legacy notice lines id=" + id
                    + " fixed=" + fixed + " reported=" + reported);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(),
                    "remove legacy notice lines failed id=" + id + " " + t);
        }
    }

    private static boolean isCommunityInfo(Object info) {
        if (info == null || sLyricInfoClass == null) {
            return false;
        }
        try {
            Object value = sLyricInfoClass.getMethod("getLyricContributor").invoke(info);
            return value != null && value.toString().contains("LyricPatch 社区");
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isUsableCommunityInfo(Object info) {
        return isCommunityInfo(info) && isScrollableInfo(info);
    }

    private static boolean isScrollableInfo(Object info) {
        if (info == null || sLyricInfoClass == null) {
            return false;
        }
        try {
            Object unscrolling = sLyricInfoClass.getMethod("isUnScrolling").invoke(info);
            Object lines = sLyricInfoClass.getMethod("getSortLines").invoke(info);
            return Boolean.FALSE.equals(unscrolling)
                    && lines instanceof List
                    && scrollableLineCount(lines) > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int scrollableLineCount(Object rawLines) {
        if (!(rawLines instanceof List) || sCommonLyricLineClass == null) {
            return 0;
        }
        try {
            Method getStart = sCommonLyricLineClass.getMethod("getStartTime");
            Method getEnd = sCommonLyricLineClass.getMethod("getEndTime");
            Method getContent = sCommonLyricLineClass.getMethod("getContent");
            int count = 0;
            for (Object line : (List<?>) rawLines) {
                if (line == null) {
                    continue;
                }
                Object content = getContent.invoke(line);
                if (content == null) {
                    continue;
                }
                String text = content.toString().trim();
                if (text.isEmpty()
                        || text.contains(LyricsCodec.NOTICE_FIXED)
                        || text.contains(LyricsCodec.NOTICE_REPORTED)
                        || text.contains("暂不支持滚动")
                        || text.contains("不支持自动滚动")) {
                    continue;
                }
                Object start = getStart.invoke(line);
                Object end = getEnd.invoke(line);
                if (!(start instanceof Number) || !(end instanceof Number)) {
                    continue;
                }
                long startMs = ((Number) start).longValue();
                long endMs = ((Number) end).longValue();
                if (startMs >= 0L && endMs >= startMs) {
                    count++;
                }
            }
            return count;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void rememberCommunityInfo(long id, Object info) {
        if (id <= 0L || !isUsableCommunityInfo(info)) {
            return;
        }
        sCommunityInfoById.put(id, info);
        if (sCommunityInfoById.size() <= MAX_COMMUNITY_INFO_IDS) {
            return;
        }
        for (Long key : sCommunityInfoById.keySet()) {
            if (key != id) {
                sCommunityInfoById.remove(key);
                break;
            }
        }
    }

    private static void rememberOfficialScrollable(long id, Object info) {
        if (id <= 0L) {
            return;
        }
        sOfficialScrollableById.put(id, info);
        if (sOfficialScrollableById.size() <= MAX_COMMUNITY_INFO_IDS) {
            return;
        }
        for (Long key : sOfficialScrollableById.keySet()) {
            if (key != id) {
                sOfficialScrollableById.remove(key);
                break;
            }
        }
    }

    /**
     * Called after an asynchronous prefetch finds a document for the song
     * that is currently loaded. Rebuild LyricInfo and notify the host listener.
     */
    private static void refreshIfCurrent(long musicId, LyricsDocument document) {
        try {
            if (sAdapter == null || musicId <= 0L) {
                return;
            }
            if (sOfficialScrollableById.get(musicId) != null) {
                LpLog.info("skip community refresh; official lyric already scrollable id="
                        + musicId);
                return;
            }
            PlaybackSnapshot snapshot = sPlaybackById.get(musicId);
            if (snapshot == null) {
                return;
            }
            Object state = snapshot.state;
            Method v0 = snapshot.v0Method;
            if (state == null || v0 == null) {
                return;
            }
            Object manager = getManagerInstance();
            if (manager == null) {
                return;
            }
            Object patched = sAdapter.buildPatched(document);
            Object info = invokeOriginal(v0, manager, patched, state);
            RepairResult repaired = repairCommunityInfo(manager, v0, state,
                    patched, info, musicId, document);
            info = repaired.info;
            if (info == null) {
                return;
            }
            if (!isUsableCommunityInfo(info)) {
                LpLog.info("async community still unusable id=" + musicId
                        + " " + describeLyricInfo(info));
                return;
            }
            rememberCommunityInfo(musicId, info);
            boolean current = isCurrentPlayback(musicId);
            if (current) {
                publishLyricInfo(manager, info, musicId);
            } else {
                // Preloading B must not notify the lyric views showing A, but
                // B's cache still needs the community object so switching to
                // B cannot hit a stale unscrolling LRU entry.
                rewriteLyricCache(manager, info, musicId);
            }
            schedulePersist(repaired.document == null
                    ? document : repaired.document, current);
            LpLog.info("refresh after async fetch id=" + musicId
                    + " current=" + current
                    + " " + describeLyricInfo(info));
        } catch (Throwable t) {
            LpLog.error("refreshIfCurrent", t);
        }
    }

    /**
     * ReportClient calls this on a worker thread after the report endpoint
     * accepted the id. Rebuild the current LyricInfo from the untouched
     * official data so the lyric view re-reads it; the notice line itself is
     * added by the addCopyRightAndIndex hook.
     */
    private static void refreshReportedNotice(long musicId) {
        try {
            PlaybackSnapshot snapshot = sPlaybackById.get(musicId);
            LpLog.info("report notice refresh id=" + musicId
                    + " currentId=" + sCurrentPlaybackId
                    + " stateId=" + sLastStateId
                    + " hasSnapshot=" + (snapshot != null)
                    + " hasOfficial="
                    + (snapshot != null && snapshot.officialData != null));
            if (sAdapter == null || musicId <= 0L
                    || !isCurrentPlayback(musicId)
                    || snapshot == null) {
                return;
            }
            Object source = snapshot.officialData;
            if (source == null) {
                return;
            }
            if (CommunityRepository.get().cached(musicId) != null) {
                return;
            }
            if (sAdapter.weightOf(source) != 0 || !sAdapter.isKnownOfficialZero(source)) {
                return;
            }
            Object state = snapshot.state;
            Method v0 = snapshot.v0Method;
            if (state == null || v0 == null) {
                return;
            }
            Object manager = getManagerInstance();
            if (manager == null) {
                return;
            }
            Object info;
            String type = sAdapter.getLyricInfoTypeName(source);
            if (supportsHeaderNotice(source)) {
                info = invokeOriginal(v0, manager, source, state);
            } else if ("Lyric_Version_Not_Update".equals(type)) {
                Object loaded = sAdapter.buildLoadedCopy(source);
                info = invokeOriginal(v0, manager, loaded, state);
            } else {
                Object noticed = sAdapter.buildNoticeCopy(source, LyricsCodec.NOTICE_REPORTED);
                info = invokeOriginal(v0, manager, noticed, state);
                if (info != null) {
                    ensureNoticeLine(info, LyricsCodec.NOTICE_REPORTED);
                }
            }
            if (info == null) {
                return;
            }
            publishLyricInfo(manager, info, musicId);
            LpLog.info("report notice refresh after report id=" + musicId
                    + " lines=" + sortLineCount(info));
        } catch (Throwable t) {
            LpLog.error("refreshReportedNotice", t);
        }
    }

    /**
     * The host draws its own reminder above the lyrics ("歌曲来自我的音乐网盘")
     * by inserting an untimed CommonLyricLine at index 0 from
     * LyricInfo.addCopyRightAndIndex(MusicInfo). Reuse that slot for our
     * notices instead of writing them into the lyric text: after the original
     * call add one more untimed line for the current song and renumber.
     */
    private static void hookCopyRightNotice() {
        try {
            hookMethod(findMethod(sLyricInfoClass, "addCopyRightAndIndex", sMusicInfoClass),
                    null, LyricPatchEngine::afterAddCopyRight);
        } catch (Throwable t) {
            LpLog.error("hook addCopyRightAndIndex", t);
        }
    }

    private static void afterAddCopyRight(HookContext context) {
        try {
            Object info = context.thisObject;
            if (info == null || sCommonLyricLineClass == null || sCommonLyricLineCtor == null) {
                return;
            }
            if (!ModuleSettings.load().enabled) {
                return;
            }
            long id = getLyricInfoId(info);
            if (id <= 0L) {
                return;
            }
            String notice = noticeFor(info, id);
            if (notice == null) {
                return;
            }
            Object raw = context.getResult();
            if (!(raw instanceof List)) {
                raw = sLyricInfoClass.getMethod("getSortLines").invoke(info);
            }
            if (!(raw instanceof List)) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<Object> lines = (List<Object>) raw;
            Method getStart = sCommonLyricLineClass.getMethod("getStartTime");
            Method getEnd = sCommonLyricLineClass.getMethod("getEndTime");
            Method getContent = sCommonLyricLineClass.getMethod("getContent");
            int existingHeader = -1;
            int existingTextNotice = -1;
            List<Integer> legacyFixedLines = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                Object line = lines.get(i);
                if (line == null) {
                    continue;
                }
                Object content = getContent.invoke(line);
                if (content == null || !content.toString().contains(notice)) {
                    continue;
                }
                Object start = getStart.invoke(line);
                Object end = getEnd.invoke(line);
                if (start instanceof Number && end instanceof Number
                        && ((Number) start).intValue() == 0
                        && ((Number) end).intValue() < 0) {
                    existingHeader = i;
                    break;
                }
                if (LyricsCodec.NOTICE_FIXED.equals(notice)) {
                    legacyFixedLines.add(i);
                } else {
                    existingTextNotice = i;
                }
            }
            if (existingHeader >= 0) {
                LpLog.debug(ModuleSettings.load(),
                        "notice header already present id=" + id + " text=" + notice);
                return;
            }
            if (existingTextNotice >= 0) {
                // Fallback notice (no-lyrics/not-collected states) is already
                // rendered as text; adding a second header would duplicate it.
                LpLog.debug(ModuleSettings.load(),
                        "notice text fallback already present id=" + id + " text=" + notice);
                return;
            }
            for (int i = legacyFixedLines.size() - 1; i >= 0; i--) {
                lines.remove((int) legacyFixedLines.get(i));
            }
            if (!legacyFixedLines.isEmpty()) {
                LpLog.info("notice header removed legacy lyric lines id=" + id
                        + " count=" + legacyFixedLines.size());
                cleanupLegacyFixedNotice(info, id, notice);
            }
            int at = 0;
            for (int i = 0; i < lines.size(); i++) {
                Object line = lines.get(i);
                if (line == null) {
                    break;
                }
                Object start = getStart.invoke(line);
                Object end = getEnd.invoke(line);
                if (start instanceof Number && end instanceof Number
                        && ((Number) start).intValue() == 0
                        && ((Number) end).intValue() < 0) {
                    at = i + 1;
                } else {
                    break;
                }
            }
            StringBuilder head = new StringBuilder();
            for (int i = 0; i < Math.min(4, lines.size()); i++) {
                Object line = lines.get(i);
                if (line == null) {
                    head.append("null; ");
                    continue;
                }
                head.append('[').append(getStart.invoke(line)).append(',')
                        .append(getEnd.invoke(line)).append("]")
                        .append(getContent.invoke(line)).append("; ");
            }
            LpLog.debug(ModuleSettings.load(),
                    "notice header head id=" + id + " at=" + at + " lines=" + head);
            lines.add(at, sCommonLyricLineCtor.newInstance(notice, 0, -1));
            Method setIndex = sCommonLyricLineClass.getMethod("setIndex", int.class);
            for (int i = 0; i < lines.size(); i++) {
                Object line = lines.get(i);
                if (line != null) {
                    setIndex.invoke(line, i);
                }
            }
            LpLog.info("notice header shown id=" + id + " text=" + notice + " at=" + at);
        } catch (Throwable t) {
            LpLog.error("afterAddCopyRight", t);
        }
    }

    /**
     * Earlier versions wrote "[00:00.00]Fixed by LyricComplete" into the
     * cached lyric text. Remove that legacy line from the in-memory raw data
     * and from LrcCache / optional LyriconDownload files so third-party lyric
     * readers no longer see it.
     */
    private static void cleanupLegacyFixedNotice(Object info, long id, String notice) {
        try {
            Object rawData = sLyricInfoClass.getMethod("getRawData").invoke(info);
            if (rawData != null) {
                String lrc = sAdapter.getLrcText(rawData);
                String yrc = sAdapter.getYrcText(rawData);
                String cleanLrc = LyricsCodec.stripNoticeLines(lrc, notice);
                String cleanYrc = LyricsCodec.stripNoticeLines(yrc, notice);
                if (!cleanLrc.equals(lrc) || !cleanYrc.equals(yrc)) {
                    sAdapter.setLrcYrcText(rawData, cleanLrc, cleanYrc);
                }
            }
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(),
                    "cleanup legacy memory failed id=" + id + " " + t);
        }
        CommunityRepository.get().execute(new Runnable() {
            @Override
            public void run() {
                cleanupLegacyNoticeJsonFile(id, "LrcCache", notice);
                cleanupLegacyNoticeJsonFile(id, "LyriconDownload", notice);
            }
        });
    }

    private static void cleanupLegacyNoticeJsonFile(long id, String dirName, String notice) {
        try {
            File files = AppContext.externalFilesDir();
            if (files == null) {
                return;
            }
            File file = new File(new File(files, dirName), Long.toString(id));
            if (!file.isFile()) {
                return;
            }
            String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            boolean changed = false;
            String lrc = obj.optString("lrc", "");
            String cleanLrc = LyricsCodec.stripNoticeLines(lrc, notice);
            if (!cleanLrc.equals(lrc)) {
                obj.put("lrc", cleanLrc);
                changed = true;
            }
            String yrc = obj.optString("yrc", "");
            String cleanYrc = LyricsCodec.stripNoticeLines(yrc, notice);
            if (!cleanYrc.equals(yrc)) {
                obj.put("yrc", cleanYrc);
                changed = true;
            }
            if (changed && writeAtomic(file, obj.toString())) {
                LpLog.info("legacy notice cleaned from " + dirName + " id=" + id);
            }
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(),
                    "cleanup legacy " + dirName + " failed id=" + id + " " + t);
        }
    }

    private static long getLyricInfoId(Object info) {
        try {
            Object value = sLyricInfoClass.getMethod("getMusicId").invoke(info);
            return value instanceof Number ? ((Number) value).longValue() : -1L;
        } catch (Throwable t) {
            return -1L;
        }
    }

    /**
     * A community-patched LyricData carries the contributor name
     * "LyricPatch 社区"; v0() passes it to setLyricContributor(), which
     * prepends the host's localized label ("滚动歌词贡献者：" / "Lyrics
     * provider："), and the value survives in the LrcCache JSON. Match by
     * substring so any locale/prefix still works. A reported id lives in
     * ReportClient's reported.txt.
     */
    private static String noticeFor(Object info, long id) {
        String contributor = null;
        try {
            Object value = sLyricInfoClass.getMethod("getLyricContributor").invoke(info);
            if (value != null) {
                contributor = value.toString();
            }
            if (contributor != null && contributor.contains("LyricPatch 社区")) {
                if (isUsableCommunityInfo(info)) {
                    return LyricsCodec.NOTICE_FIXED;
                }
                LpLog.info("community notice suppressed id=" + id
                        + " " + describeLyricInfo(info));
            }
        } catch (Throwable ignored) {
        }
        if (ReportClient.get().wasReported(id)) {
            try {
                Object unscrolling = sLyricInfoClass.getMethod("isUnScrolling").invoke(info);
                if (Boolean.TRUE.equals(unscrolling)) {
                    return LyricsCodec.NOTICE_REPORTED;
                }
            } catch (Throwable ignored) {
            }
        }
        LpLog.debug(ModuleSettings.load(), "notice none id=" + id
                + " contributor=" + contributor);
        return null;
    }

    /**
     * Only Lyric_Loaded_Or_Update and Lyric_In_Local reach
     * LyricView.setLyric() and therefore LyricInfo.addCopyRightAndIndex().
     * Version_Not_Update is promoted to Loaded before v0 by the caller; the
     * remaining weight-0 states (no lyrics, not collected) still need the
     * display-only text notice.
     */
    private static boolean supportsHeaderNotice(Object data) {
        String type = sAdapter.getLyricInfoTypeName(data);
        boolean supported = "Lyric_Loaded_Or_Update".equals(type) || "Lyric_In_Local".equals(type);
        LpLog.debug(ModuleSettings.load(), "header notice support id="
                + sAdapter.getMusicId(data) + " type=" + type + " supported=" + supported);
        return supported;
    }

    /** Fallback: adds the "reported, waiting for community" line to a displayed lyric. */
    private static void showReportedNotice(HookContext param,
                                            Object data, Object state, long id,
                                            ModuleSettings settings) {
        try {
            Object noticed = sAdapter.buildNoticeCopy(data, LyricsCodec.NOTICE_REPORTED);
            Object info = invokeOriginal(param.method, param.thisObject, noticed, state);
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
     * Makes a text notice the first line of the rendered list for the states
     * that cannot use the addCopyRightAndIndex header slot. Unscrolling lyrics
     * have every line in the 0..MAX time range, so the lyric view always
     * highlights list index 0: the parser puts its built-in
     * "该歌词不支持自动滚动" line there and a plain notice stays on index 1.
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
        rewriteLyricCache(manager, info, musicId);
        try {
            reattachListenerList(manager, musicId);
            Method o0 = sManagerClass.getDeclaredMethod(
                    "o0", sLyricInfoClass, boolean.class);
            o0.setAccessible(true);
            o0.invoke(manager, info, true);
            LpLog.info("published lyric info id=" + musicId
                    + " " + describeLyricInfo(info));
        } catch (Throwable t) {
            LpLog.error("refresh o0", t);
        }
    }

    private static void rewriteLyricCache(Object manager, Object info, long musicId) {
        if (manager == null || info == null) {
            return;
        }
        int finalMode = 11;
        try {
            Object value = sLyricInfoClass.getMethod("getMode").invoke(info);
            if (value instanceof Number && ((Number) value).intValue() > 0) {
                finalMode = ((Number) value).intValue();
            }
        } catch (Throwable ignored) {
        }
        try {
            Method i0 = sManagerClass.getMethod("I0", sLyricInfoClass);
            Method setMode = sLyricInfoClass.getMethod("setMode", int.class);
            // I0() keys the LRU cache by (musicId, info.getMode()). The lyric
            // views look entries up with modes 9, 11, 13 and 15. A freshly
            // built LyricInfo still has mode 0, so store it under every view
            // key; otherwise one component keeps hitting the stale
            // unscrolling entry that was cached before the community lyric.
            int[] modes = {9, 11, 13, 15};
            for (int mode : modes) {
                setMode.invoke(info, mode);
                i0.invoke(manager, info);
            }
            setMode.invoke(info, finalMode);
            LpLog.debug(ModuleSettings.load(), "publish lru modes id=" + musicId);
        } catch (Throwable t) {
            LpLog.error("refresh I0", t);
        }
    }

    /**
     * LrcLoaderManager drops its listener map entry after the first
     * onLrcLoaded delivery. A late refresh would then be ignored by o0().
     * Rebuild a fresh list from the strong listener refs captured at F0()
     * before notifying; the host removes the temporary map entry afterwards.
     */
    private static void captureListenerList(Object manager, long musicId,
                                            PlaybackSnapshot snapshot) {
        try {
            Field field = findListenerMapField(manager, musicId);
            if (field == null) {
                throw new NoSuchFieldException("listener map field");
            }
            Object mapObject = field.get(manager);
            if (mapObject instanceof Map) {
                Object list = ((Map<?, ?>) mapObject).get(musicId);
                if (list != null && snapshot != null) {
                    snapshot.listenerList = list;
                    LpLog.debug(ModuleSettings.load(),
                            "captured listeners id=" + musicId
                                    + " field=" + field.getName()
                                    + " " + describeListenerList(list));
                }
            }
        } catch (Throwable t) {
            LpLog.error("capture listener list", t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void reattachListenerList(Object manager, long musicId) {
        PlaybackSnapshot snapshot = sPlaybackById.get(musicId);
        Object list = snapshot == null ? null : snapshot.listenerList;
        if (manager == null) {
            return;
        }
        try {
            Field field = findListenerMapField(manager, musicId);
            if (field == null) {
                return;
            }
            Object mapObject = field.get(manager);
            if (!(mapObject instanceof Map)) {
                return;
            }
            Map map = (Map) mapObject;
            CopyOnWriteArrayList<WeakReference<Object>> registered =
                    sRegisteredListeners.get(musicId);
            CopyOnWriteArrayList<WeakReference<Object>> fresh =
                    new CopyOnWriteArrayList<>();
            if (registered != null) {
                for (WeakReference<Object> reference : registered) {
                    Object listener = reference == null ? null : reference.get();
                    if (listener != null && !containsListener(fresh, listener)) {
                        fresh.add(new WeakReference<>(listener));
                    }
                }
            }
            Object existing = map.get(musicId);
            if (existing instanceof Collection) {
                for (Object item : (Collection<?>) existing) {
                    Object listener = item instanceof WeakReference
                            ? ((WeakReference<?>) item).get() : item;
                    if (listener != null && !containsListener(fresh, listener)) {
                        fresh.add(new WeakReference<>(listener));
                    }
                }
            }
            if (!fresh.isEmpty()) {
                map.put(musicId, fresh);
                LpLog.info("listeners reattached id=" + musicId
                        + " registered=" + fresh.size());
                return;
            }
            if (list == null) {
                return;
            }
            if (!map.containsKey(musicId)) {
                map.put(musicId, list);
                LpLog.info("listeners reattached id=" + musicId);
            }
        } catch (Throwable t) {
            LpLog.error("reattach listener list", t);
        }
    }

    /**
     * The host obfuscates field names between releases, so locate the listener
     * map by type and contents instead of hard-coding a decompiler name.
     */
    private static Field findListenerMapField(Object manager, long musicId) throws Exception {
        Field cached = sListenerMapField;
        if (cached != null && isListenerMapField(cached, manager, musicId)) {
            return cached;
        }
        Field preferredByGenericType = null;
        Field preferredByContent = null;
        Field fallback = null;
        for (Field field : sManagerClass.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())
                    || !Map.class.isAssignableFrom(field.getType())) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(manager);
            if (!(value instanceof Map)) {
                continue;
            }
            Map<?, ?> map = (Map<?, ?>) value;
            if (musicId > 0L && map.containsKey(musicId)) {
                sListenerMapField = field;
                return field;
            }
            if (preferredByGenericType == null
                    && field.getGenericType().getTypeName().contains("CopyOnWriteArrayList")) {
                preferredByGenericType = field;
            }
            if (preferredByContent == null && hasCollectionValues(map)) {
                preferredByContent = field;
            }
            if (fallback == null) {
                fallback = field;
            }
        }
        Field chosen = preferredByGenericType != null
                ? preferredByGenericType
                : (preferredByContent != null ? preferredByContent : fallback);
        if (preferredByGenericType != null || preferredByContent != null) {
            sListenerMapField = chosen;
        }
        return chosen;
    }

    private static boolean isListenerMapField(Field field, Object manager, long musicId)
            throws Exception {
        field.setAccessible(true);
        Object value = field.get(manager);
        if (!(value instanceof Map)) {
            return false;
        }
        Map<?, ?> map = (Map<?, ?>) value;
        return (musicId > 0L && map.containsKey(musicId))
                || hasCollectionValues(map)
                || field.getGenericType().getTypeName().contains("CopyOnWriteArrayList");
    }

    private static boolean hasCollectionValues(Map<?, ?> map) {
        for (Object value : map.values()) {
            if (value instanceof Collection) {
                return true;
            }
        }
        return false;
    }

    private static void addRegisteredListener(long musicId, Object listener) {
        CopyOnWriteArrayList<WeakReference<Object>> listeners =
                sRegisteredListeners.get(musicId);
        if (listeners == null) {
            CopyOnWriteArrayList<WeakReference<Object>> created =
                    new CopyOnWriteArrayList<>();
            CopyOnWriteArrayList<WeakReference<Object>> previous =
                    sRegisteredListeners.putIfAbsent(musicId, created);
            listeners = previous != null ? previous : created;
        }
        for (WeakReference<Object> reference : listeners) {
            Object current = reference == null ? null : reference.get();
            if (current == null) {
                listeners.remove(reference);
            } else if (current == listener) {
                return;
            }
        }
        listeners.add(new WeakReference<>(listener));
        pruneRegisteredListenerIds(musicId);
    }

    private static void removeRegisteredListener(Object listener) {
        for (Map.Entry<Long, CopyOnWriteArrayList<WeakReference<Object>>> entry
                : sRegisteredListeners.entrySet()) {
            CopyOnWriteArrayList<WeakReference<Object>> listeners = entry.getValue();
            for (WeakReference<Object> reference : listeners) {
                Object current = reference == null ? null : reference.get();
                if (current == null || current == listener) {
                    listeners.remove(reference);
                }
            }
            if (listeners.isEmpty()) {
                sRegisteredListeners.remove(entry.getKey(), listeners);
            }
        }
    }

    private static boolean containsListener(
            CopyOnWriteArrayList<WeakReference<Object>> listeners, Object listener) {
        for (WeakReference<Object> reference : listeners) {
            Object current = reference == null ? null : reference.get();
            if (current == null) {
                listeners.remove(reference);
            } else if (current == listener) {
                return true;
            }
        }
        return false;
    }

    private static void pruneRegisteredListenerIds(long currentId) {
        for (Map.Entry<Long, CopyOnWriteArrayList<WeakReference<Object>>> entry
                : sRegisteredListeners.entrySet()) {
            CopyOnWriteArrayList<WeakReference<Object>> listeners = entry.getValue();
            for (WeakReference<Object> reference : listeners) {
                if (reference == null || reference.get() == null) {
                    listeners.remove(reference);
                }
            }
            if (listeners.isEmpty()) {
                sRegisteredListeners.remove(entry.getKey(), listeners);
            }
        }
        int overflow = sRegisteredListeners.size() - MAX_REGISTERED_LISTENER_IDS;
        if (overflow <= 0) {
            return;
        }
        for (Long id : sRegisteredListeners.keySet()) {
            if (id != currentId) {
                sRegisteredListeners.remove(id);
                if (--overflow <= 0) {
                    break;
                }
            }
        }
    }

    private static long getMusicIdFromMusicInfo(Object musicInfo) {
        if (musicInfo == null || sMusicInfoClass == null) {
            return -1L;
        }
        try {
            Object value = sMusicInfoClass.getMethod("getFilterMusicId").invoke(musicInfo);
            if (value instanceof Number && ((Number) value).longValue() > 0L) {
                return ((Number) value).longValue();
            }
        } catch (Throwable ignored) {
        }
        try {
            Object value = sMusicInfoClass.getMethod("getId").invoke(musicInfo);
            return value instanceof Number ? ((Number) value).longValue() : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static String describeListenerList(Object rawList) {
        if (!(rawList instanceof Collection)) {
            return "listeners=unknown";
        }
        int total = 0;
        int live = 0;
        StringBuilder classes = new StringBuilder();
        for (Object item : (Collection<?>) rawList) {
            total++;
            Object target = item instanceof WeakReference
                    ? ((WeakReference<?>) item).get() : item;
            if (target != null) {
                live++;
                if (classes.length() > 0) {
                    classes.append(',');
                }
                classes.append(target.getClass().getName());
            }
        }
        return "listeners=" + total + "/" + live + (classes.length() > 0 ? " [" + classes + "]" : "");
    }

    private static String describeLyricInfo(Object info) {
        try {
            Object type = sLyricInfoClass.getMethod("getLyricInfoType").invoke(info);
            Object unscrolling = sLyricInfoClass.getMethod("isUnScrolling").invoke(info);
            Object rawLines = sLyricInfoClass.getMethod("getSortLines").invoke(info);
            Object mode = sLyricInfoClass.getMethod("getMode").invoke(info);
            Object contributor = sLyricInfoClass.getMethod("getLyricContributor").invoke(info);
            int lines = rawLines instanceof List ? ((List<?>) rawLines).size() : -1;
            return "type=" + type
                    + " unscrolling=" + unscrolling
                    + " lines=" + lines
                    + " scrollable=" + scrollableLineCount(rawLines)
                    + " mode=" + mode
                    + " contributor=" + (contributor == null ? "" : contributor);
        } catch (Throwable t) {
            return "state=unreadable(" + t.getClass().getSimpleName() + ")";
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
        schedulePersist(document, true);
    }

    private static void schedulePersist(final LyricsDocument document,
                                        final boolean showToast) {
        final long id = document.getMusicId();
        LyricsDocument previous = sPersisted.get(id);
        if (sameDocument(previous, document)) {
            return;
        }
        sPersisted.put(id, document);
        ModuleSettings settings = ModuleSettings.load();
        LpLog.info("lyric applied id=" + id + " weight=" + document.getWeight()
                + " lines=" + document.getLineCount());
        CommunityRepository.get().execute(new Runnable() {
            @Override
            public void run() {
                if (persistNow(document)) {
                    if (showToast
                            && sPatchToastShown.putIfAbsent(id, Boolean.TRUE) == null) {
                        LpToast.show(ModuleSettings.load(),
                                "LyricPatch：歌词已补全（ID " + id + "）");
                    }
                } else {
                    sPersisted.remove(id, document);
                }
            }
        });
    }

    private static boolean sameDocument(LyricsDocument left, LyricsDocument right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null) {
            return false;
        }
        return left.getMusicId() == right.getMusicId()
                && left.getWeight() == right.getWeight()
                && left.getVersion() == right.getVersion()
                && left.getLrc().equals(right.getLrc())
                && left.getYrc().equals(right.getYrc())
                && left.getLrcTranslation().equals(right.getLrcTranslation())
                && left.getYrcTranslation().equals(right.getYrcTranslation())
                && left.getLrcRomanization().equals(right.getLrcRomanization())
                && left.getYrcRomanization().equals(right.getYrcRomanization());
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
            Object result = invokeOriginal(b0, null, patched, 2);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            LpLog.debug(ModuleSettings.load(), "B0 persist failed " + t);
            return false;
        }
    }

    private static boolean writeLrcCacheFallback(LyricsDocument document) {
        try {
            File files = AppContext.externalFilesDir();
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
            File files = AppContext.externalFilesDir();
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
            File files = AppContext.externalFilesDir();
            if (files == null) {
                return -1;
            }
            int result = -1;
            String[] directories = new String[]{"LrcDownload", "LrcCache"};
            for (String directory : directories) {
                File file = new File(new File(files, directory), Long.toString(musicId));
                if (!file.isFile() || file.length() <= 0L
                        || file.length() > LyricsCodec.MAX_INPUT_CHARS) {
                    continue;
                }
                byte[] bytes = Files.readAllBytes(file.toPath());
                int weight = LyricsCodec.inspectOfficialWeight(
                        new String(bytes, StandardCharsets.UTF_8));
                if (weight != -1) {
                    return weight;
                }
                result = weight;
            }
            return result;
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
