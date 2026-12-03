import definePlugin from "@utils/types";
import { findByCodeLazy, findByPropsLazy, findStoreLazy } from "@webpack";
import {
    ChannelStore,
    FluxDispatcher,
    GuildStore,
    RestAPI,
    SelectedChannelStore,
    UserStore
} from "@webpack/common";

const VoiceStateStore = findStoreLazy("VoiceStateStore");
const MediaEngineStore = findStoreLazy("MediaEngineStore");
const ApplicationStreamingStore = findStoreLazy("ApplicationStreamingStore");
const VideoStreamStore = findStoreLazy("VideoStreamStore");
const GuildMemberStore = findStoreLazy("GuildMemberStore");
const SoundboardStore = findStoreLazy("SoundboardStore");
const RunningGameStore = findStoreLazy("RunningGameStore");

const VoiceActions = findByPropsLazy("toggleSelfMute", "toggleSelfDeaf");
const VideoActions = findByPropsLazy("setVideoEnabled");
const VoiceChannelActions = findByPropsLazy("selectVoiceChannel");
const StreamActions = findByPropsLazy("stopStream");
const watchStreamFn = findByCodeLazy("STREAM_WATCH", "allowMultiple", "selectParticipant");
const acquireDirectVideoFn = findByCodeLazy("addDirectVideoOutputSink", "removeDirectVideoOutputSink");
const MediaStreamUtils = findByPropsLazy("getMediaStream");
const startStreamFn = findByCodeLazy("STREAM_START");
const stopStreamFn = findByCodeLazy("STREAM_STOP");

const BRIDGE_URL = "ws://127.0.0.1:4243";
const STREAM_MAX_WIDTH = 1280;
const STREAM_MAX_HEIGHT = 720;
const STREAM_INTERVAL_MS = 50;
const STREAM_MAX_BUFFERED_BYTES = 262144;

let ws: WebSocket | null = null;
let reconnectTimer: number | null = null;
let syncTimer: number | null = null;
let stopped = false;

interface VideoStreamLease {
    stream: MediaStream;
    release: () => void;
}

let captureTimer: number | null = null;
let captureCanvas: HTMLCanvasElement | null = null;
let hiddenStreamVideo: HTMLVideoElement | null = null;
let activeStreamLease: VideoStreamLease | null = null;
let attachedMediaStreamId: string | null = null;
let activeWatchedStreamKey: string | null = null;
let frameInFlight = false;

interface ActiveStreamEntry {
    stream_key: string;
    owner_id: string;
    owner_name: string;
}

interface SoundEntry {
    id: string;
    name: string;
    emoji: string;
    guild_id: string;
}

function collectRawSounds(currentGuildId: string | null): Array<{ sound: any; guildId: string }> {
    const collected: Array<{ sound: any; guildId: string }> = [];

    const pushGroup = (group: any, fallbackGuildId: string) => {
        if (!group) return;
        const items = Array.isArray(group)
            ? group
            : typeof group?.values === "function"
                ? Array.from(group.values())
                : [];
        for (const s of items) {
            const gId = String(s?.guildId ?? fallbackGuildId ?? "0") || "0";
            collected.push({ sound: s, guildId: gId });
        }
    };

    const rawMap = SoundboardStore?.getSounds?.();
    if (rawMap) {
        if (typeof rawMap.entries === "function") {
            for (const [mapKey, group] of rawMap.entries()) {
                pushGroup(group, String(mapKey ?? "0"));
            }
        } else if (typeof rawMap === "object") {
            for (const [mapKey, group] of Object.entries(rawMap)) {
                pushGroup(group, String(mapKey ?? "0"));
            }
        }
    }

    if (collected.length === 0) {
        pushGroup(SoundboardStore?.getSoundsForGuild?.("0"), "0");
        if (currentGuildId) {
            pushGroup(SoundboardStore?.getSoundsForGuild?.(currentGuildId), currentGuildId);
        }
    }

    return collected;
}

function getSoundboardList(currentGuildId: string | null, inVoice: boolean): SoundEntry[] {
    if (!inVoice) return [];

    try {
        const serverSounds: SoundEntry[] = [];
        const defaultSounds: SoundEntry[] = [];
        const seen = new Set<string>();

        for (const { sound: s, guildId } of collectRawSounds(currentGuildId)) {
            const isDefault = guildId === "0";
            const isCurrentGuild = currentGuildId != null && guildId === currentGuildId;
            if (!isDefault && !isCurrentGuild) continue;

            const id = String(s?.soundId ?? s?.id ?? "");
            if (!id || seen.has(id)) continue;
            seen.add(id);

            const entry: SoundEntry = {
                id,
                name: String(s?.name ?? "Sound"),
                emoji: String(s?.emojiName ?? ""),
                guild_id: guildId
            };

            if (isCurrentGuild) {
                serverSounds.push(entry);
            } else {
                defaultSounds.push(entry);
            }
        }

        return [...serverSounds, ...defaultSounds].slice(0, 64);
    } catch {
        return [];
    }
}

function getActiveStream(userId?: string): any {
    return ApplicationStreamingStore?.getCurrentUserActiveStream?.()
        ?? (userId ? ApplicationStreamingStore?.getStreamerActiveStreamMetadata?.(userId) : null);
}

function encodeStreamKey(activeStream: any, fallbackUserId?: string): string | null {
    if (!activeStream) return null;
    if (typeof activeStream === "string") return activeStream;
    if (typeof activeStream.streamKey === "string" && activeStream.streamKey) {
        return activeStream.streamKey;
    }
    const guildId = activeStream.guildId ?? null;
    const channelId = activeStream.channelId ?? SelectedChannelStore?.getVoiceChannelId?.();
    const ownerId = activeStream.ownerId ?? fallbackUserId;
    if (!channelId || !ownerId) return null;
    return guildId ? `guild:${guildId}:${channelId}:${ownerId}` : `call:${channelId}:${ownerId}`;
}

function clickStreamButtonInDom(isStop: boolean): boolean {
    try {
        const buttons = Array.from(
            document.querySelectorAll<HTMLButtonElement>('[class*="actionButtons"] button, button[aria-label]')
        );
        const target = buttons.find(btn => {
            const label = (btn.getAttribute("aria-label") ?? "").toLowerCase();
            if (isStop) {
                return label.includes("stop streaming") || label.includes("stop screen");
            }
            return label.includes("share your screen") || label.includes("share screen") || label.includes("screen share");
        });
        if (target) {
            target.click();
            return true;
        }
        const actionButtons = Array.from(document.querySelectorAll<HTMLButtonElement>('[class*="actionButtons"] button'));
        if (!isStop && actionButtons.length >= 2) {
            actionButtons[1].click();
            return true;
        }
    } catch {
        // Ignore DOM fallback errors
    }
    return false;
}

function getRawActiveStreams(channelId: string | null, guildId: string | null): any[] {
    if (!channelId) return [];

    const byOwner = new Map<string, any>();
    const pushItem = (s: any) => {
        const ownerId = String(s?.ownerId ?? s?.userId ?? "");
        if (!ownerId) return;
        const ch = String(s?.channelId ?? channelId);
        if (ch !== String(channelId)) return;
        if (!byOwner.has(ownerId)) {
            byOwner.set(ownerId, s);
        }
    };

    try {
        const forChannel = ApplicationStreamingStore?.getAllApplicationStreamsForChannel?.(channelId)
            ?? ApplicationStreamingStore?.getAllActiveStreamsForChannel?.(channelId);
        if (Array.isArray(forChannel)) {
            for (const s of forChannel) pushItem(s);
        } else if (forChannel && typeof forChannel.values === "function") {
            for (const s of forChannel.values()) pushItem(s);
        }
    } catch {
        // Ignore store access errors
    }

    try {
        const all = ApplicationStreamingStore?.getAllActiveStreams?.();
        if (Array.isArray(all)) {
            for (const s of all) pushItem(s);
        } else if (all && typeof all.values === "function") {
            for (const s of all.values()) pushItem(s);
        }
    } catch {
        // Ignore store access errors
    }

    try {
        const voiceStates = VoiceStateStore?.getVoiceStatesForChannel?.(channelId);
        const entries: any[] = voiceStates
            ? (typeof voiceStates.values === "function"
                ? Array.from(voiceStates.values())
                : Object.values(voiceStates))
            : [];

        for (const vs of entries) {
            if (!vs?.selfStream) continue;
            const uid = String(vs?.userId ?? "");
            if (!uid || byOwner.has(uid)) continue;

            let streamObj: any = null;
            try {
                streamObj = ApplicationStreamingStore?.getStreamForUser?.(uid, guildId ?? undefined)
                    ?? ApplicationStreamingStore?.getStreamerActiveStreamMetadata?.(uid);
            } catch {
                streamObj = null;
            }
            if (streamObj) {
                pushItem({
                    ...streamObj,
                    ownerId: streamObj.ownerId ?? uid,
                    channelId: streamObj.channelId ?? channelId,
                    guildId: streamObj.guildId ?? guildId ?? null
                });
            } else {
                pushItem({
                    streamType: guildId ? "guild" : "call",
                    guildId: guildId ?? null,
                    channelId,
                    ownerId: uid
                });
            }
        }
    } catch {
        // Ignore voice state access errors
    }

    return Array.from(byOwner.values());
}

function getOtherActiveStreams(
    channelId: string | null,
    guildId: string | null,
    currentUserId?: string
): ActiveStreamEntry[] {
    if (!channelId) return [];

    const results: ActiveStreamEntry[] = [];
    const seen = new Set<string>();

    for (const s of getRawActiveStreams(channelId, guildId)) {
        const ownerId = String(s?.ownerId ?? "");
        if (!ownerId || (currentUserId && ownerId === String(currentUserId))) continue;

        const streamKey = encodeStreamKey(s, ownerId);
        if (!streamKey || seen.has(streamKey)) continue;
        seen.add(streamKey);

        let ownerName = "";
        try {
            const member = guildId ? GuildMemberStore?.getMember?.(guildId, ownerId) : null;
            const user = UserStore?.getUser?.(ownerId);
            ownerName = String(member?.nick || user?.globalName || user?.username || "").trim();
        } catch {
            ownerName = "";
        }

        results.push({
            stream_key: streamKey,
            owner_id: ownerId,
            owner_name: ownerName || "User"
        });
    }

    results.sort((a, b) =>
        a.owner_name.localeCompare(b.owner_name, undefined, { sensitivity: "base" })
    );
    return results;
}

function stopStreamCapture() {
    if (captureTimer !== null) {
        clearInterval(captureTimer);
        captureTimer = null;
    }
    frameInFlight = false;
    activeWatchedStreamKey = null;
    attachedMediaStreamId = null;

    if (activeStreamLease) {
        try {
            activeStreamLease.release();
        } catch {
            // Ignore lease release errors
        }
        activeStreamLease = null;
    }

    if (hiddenStreamVideo) {
        try {
            hiddenStreamVideo.pause();
            hiddenStreamVideo.srcObject = null;
            hiddenStreamVideo.remove();
        } catch {
            // Ignore cleanup errors
        }
        hiddenStreamVideo = null;
    }
    captureCanvas = null;
}

function getMediaStreamForId(streamId: string): MediaStream | null {
    try {
        const engine = MediaEngineStore?.getMediaEngine?.();
        const fromEngine = engine?.getVideoStream?.(streamId);
        if (fromEngine instanceof MediaStream) return fromEngine;
    } catch {
        // Ignore
    }
    try {
        const fromUtils = MediaStreamUtils?.getMediaStream?.(streamId);
        if (fromUtils instanceof MediaStream) return fromUtils;
    } catch {
        // Ignore
    }
    return null;
}

function parseStreamKey(streamKey: string): {
    streamType: string;
    streamKey: string;
    guildId: string | null;
    channelId: string;
    ownerId: string;
} | null {
    const parts = streamKey.split(":");
    if (parts[0] === "guild" && parts.length >= 4) {
        return {
            streamType: "guild",
            streamKey,
            guildId: parts[1],
            channelId: parts[2],
            ownerId: parts[3]
        };
    }
    if (parts[0] === "call" && parts.length >= 3) {
        return {
            streamType: "call",
            streamKey,
            guildId: null,
            channelId: parts[1],
            ownerId: parts[2]
        };
    }
    return null;
}

function acquireStreamLease(videoStreamId: string): VideoStreamLease | null {
    const createDiscordStream = (window as any)?.createDiscordStream;
    if (typeof createDiscordStream === "function") {
        try {
            const lease = acquireDirectVideoFn?.(videoStreamId);
            if (lease?.stream instanceof MediaStream) {
                return {
                    stream: lease.stream,
                    release: () => {
                        try {
                            lease.release?.();
                        } catch {
                            // Ignore
                        }
                    }
                };
            }
        } catch {
            // Fall back to direct DiscordNative call
        }

        try {
            const voiceModule = (window as any)?.DiscordNative?.nativeModules?.requireModule?.("discord_voice");
            const stream = createDiscordStream(videoStreamId);
            if (stream instanceof MediaStream) {
                voiceModule?.addDirectVideoOutputSink?.(videoStreamId);
                return {
                    stream,
                    release: () => {
                        try {
                            voiceModule?.removeDirectVideoOutputSink?.(videoStreamId);
                        } catch {
                            // Ignore
                        }
                    }
                };
            }
        } catch {
            // Ignore
        }
    }

    const mediaStream = getMediaStreamForId(videoStreamId);
    if (mediaStream) {
        return { stream: mediaStream, release: () => {} };
    }

    return null;
}

function isMirroredSelfVideo(video: HTMLVideoElement): boolean {
    try {
        const cls = (video.className || "").toLowerCase();
        if (cls.includes("mirror")) return true;
        const transform = window.getComputedStyle(video).transform || "";
        if (transform.startsWith("matrix(-1")) return true;
    } catch {
        // Ignore style lookup errors
    }
    return false;
}

function resolveStreamVideoElement(streamKey: string): HTMLVideoElement | null {
    try {
        const parsed = parseStreamKey(streamKey) ?? findStreamObject(streamKey);
        const ownerId = parsed?.ownerId ? String(parsed.ownerId) : "";
        const guildId = parsed?.guildId ? String(parsed.guildId) : null;
        const rawStreamId = ownerId
            ? (VideoStreamStore?.getStreamId?.(ownerId, guildId, "stream")
                ?? VideoStreamStore?.getStreamId?.(ownerId, null, "stream"))
            : null;
        const videoStreamId = rawStreamId != null ? String(rawStreamId) : null;

        if (videoStreamId) {
            if (attachedMediaStreamId !== videoStreamId || !hiddenStreamVideo || !hiddenStreamVideo.srcObject) {
                if (activeStreamLease) {
                    try {
                        activeStreamLease.release();
                    } catch {
                        // Ignore
                    }
                    activeStreamLease = null;
                }

                const lease = acquireStreamLease(videoStreamId);
                if (lease) {
                    if (!hiddenStreamVideo) {
                        hiddenStreamVideo = document.createElement("video");
                        hiddenStreamVideo.muted = true;
                        hiddenStreamVideo.autoplay = true;
                        hiddenStreamVideo.playsInline = true;
                        hiddenStreamVideo.style.cssText =
                            "position: fixed; left: 0; top: 0; width: 2px; height: 2px; opacity: 0.001; pointer-events: none; z-index: -1;";
                        hiddenStreamVideo.addEventListener("pause", () => {
                            if (activeWatchedStreamKey && hiddenStreamVideo) {
                                void hiddenStreamVideo.play().catch(() => {});
                            }
                        });
                        document.body?.appendChild(hiddenStreamVideo);
                    }

                    activeStreamLease = lease;
                    attachedMediaStreamId = videoStreamId;
                    hiddenStreamVideo.srcObject = lease.stream;
                    void hiddenStreamVideo.play().catch(() => {});

                    try {
                        FluxDispatcher.dispatch({
                            type: "VIDEO_SIZE_UPDATE",
                            streamId: videoStreamId,
                            dimensions: { width: STREAM_MAX_WIDTH, height: STREAM_MAX_HEIGHT },
                            zoom: 1
                        });
                    } catch {
                        // Ignore dispatch errors
                    }
                }
            }

            if (hiddenStreamVideo && hiddenStreamVideo.readyState >= 2 && hiddenStreamVideo.videoWidth >= 64 && hiddenStreamVideo.videoHeight >= 36) {
                return hiddenStreamVideo;
            }
        }
    } catch {
        // Fall through to DOM scan
    }

    try {
        const videos = Array.from(document.querySelectorAll<HTMLVideoElement>("video"));
        let best: HTMLVideoElement | null = null;
        let bestArea = 0;

        for (const v of videos) {
            if (v === hiddenStreamVideo) continue;
            if (v.readyState < 2 || v.videoWidth < 160 || v.videoHeight < 90) continue;
            if (isMirroredSelfVideo(v)) continue;

            const area = v.videoWidth * v.videoHeight;
            if (area > bestArea) {
                bestArea = area;
                best = v;
            }
        }
        return best;
    } catch {
        return null;
    }
}

function findStreamObject(streamKey: string): any {
    const channelId = SelectedChannelStore?.getVoiceChannelId?.();
    const channel = channelId ? ChannelStore?.getChannel?.(channelId) : null;
    const guildId = channel?.guild_id ?? null;
    const parsed = parseStreamKey(streamKey);

    const normalize = (obj: any) => {
        if (!obj) return null;
        const gId = obj.guildId ?? parsed?.guildId ?? guildId ?? null;
        const chId = obj.channelId ?? parsed?.channelId ?? channelId ?? null;
        const owId = obj.ownerId ?? parsed?.ownerId ?? null;
        const sType = obj.streamType ?? (gId ? "guild" : "call");
        if (!chId || !owId) return null;
        return {
            ...obj,
            streamType: sType,
            guildId: gId,
            channelId: chId,
            ownerId: owId
        };
    };

    const candidates = getRawActiveStreams(channelId ?? null, guildId);
    for (const s of candidates) {
        if (encodeStreamKey(s, s?.ownerId) === streamKey) {
            return normalize(s);
        }
    }

    if (parsed) {
        try {
            const found = parsed.guildId
                ? ApplicationStreamingStore?.getStreamForUser?.(parsed.ownerId, parsed.guildId)
                : ApplicationStreamingStore?.getStreamForUser?.(parsed.ownerId);
            if (found) return normalize(found);
        } catch {
            // Ignore
        }
        return parsed;
    }
    return null;
}

function startStreamCapture(streamKey: string) {
    stopStreamCapture();
    if (!streamKey) return;

    activeWatchedStreamKey = streamKey;

    try {
        const existing = ApplicationStreamingStore?.getActiveStreamForStreamKey?.(streamKey);
        const needsWatch = !existing || existing.state === "ENDED" || existing.state === "FAILED";
        if (needsWatch) {
            const streamObj = findStreamObject(streamKey);
            let watched = false;
            if (streamObj) {
                try {
                    watchStreamFn(streamObj, { forceMultiple: true, noFocus: true });
                    watched = true;
                } catch (err) {
                    console.warn("[PulseDeckBridge] watchStreamFn failed, falling back to FluxDispatcher:", err);
                }
            }
            if (!watched) {
                FluxDispatcher.dispatch({
                    type: "STREAM_WATCH",
                    streamKey,
                    allowMultiple: true
                });
            }
        }
    } catch (err) {
        console.warn("[PulseDeckBridge] watchStream failed:", err);
    }

    captureCanvas = document.createElement("canvas");
    const ctx = captureCanvas.getContext("2d");
    if (!ctx) {
        stopStreamCapture();
        return;
    }

    captureTimer = window.setInterval(() => {
        if (stopped || !activeWatchedStreamKey) return;
        if (!ws || ws.readyState !== WebSocket.OPEN) return;
        if (frameInFlight || ws.bufferedAmount >= STREAM_MAX_BUFFERED_BYTES) return;

        const videoEl = resolveStreamVideoElement(activeWatchedStreamKey);
        if (!videoEl || videoEl.videoWidth <= 0 || videoEl.videoHeight <= 0 || !captureCanvas) return;

        const srcW = videoEl.videoWidth;
        const srcH = videoEl.videoHeight;
        const scale = Math.min(1, STREAM_MAX_WIDTH / srcW, STREAM_MAX_HEIGHT / srcH);
        const dstW = Math.max(2, Math.round(srcW * scale));
        const dstH = Math.max(2, Math.round(srcH * scale));

        if (captureCanvas.width !== dstW || captureCanvas.height !== dstH) {
            captureCanvas.width = dstW;
            captureCanvas.height = dstH;
        }

        try {
            ctx.drawImage(videoEl, 0, 0, dstW, dstH);
            frameInFlight = true;
            captureCanvas.toBlob(
                blob => {
                    if (!blob || !ws || ws.readyState !== WebSocket.OPEN || !activeWatchedStreamKey) {
                        frameInFlight = false;
                        return;
                    }
                    blob.arrayBuffer()
                        .then(buf => {
                            if (ws && ws.readyState === WebSocket.OPEN && activeWatchedStreamKey && ws.bufferedAmount < STREAM_MAX_BUFFERED_BYTES) {
                                ws.send(buf);
                            }
                        })
                        .catch(() => {})
                        .finally(() => {
                            frameInFlight = false;
                        });
                },
                "image/jpeg",
                0.72
            );
        } catch {
            frameInFlight = false;
        }
    }, STREAM_INTERVAL_MS);
}

function buildStatePayload() {
    const userId = UserStore?.getCurrentUser?.()?.id;
    const channelId = SelectedChannelStore?.getVoiceChannelId?.();
    const channel = channelId ? ChannelStore?.getChannel?.(channelId) : null;
    const guildId = channel?.guild_id ?? null;
    const guild = guildId ? GuildStore?.getGuild?.(guildId) : null;

    const selfMute = Boolean(
        MediaEngineStore?.isSelfMute?.() ??
        (userId ? VoiceStateStore?.isSelfMute?.(userId) : false)
    );
    const selfDeaf = Boolean(
        MediaEngineStore?.isSelfDeaf?.() ??
        (userId ? VoiceStateStore?.isSelfDeaf?.(userId) : false)
    );
    const videoEnabled = Boolean(MediaEngineStore?.isVideoEnabled?.());
    const activeStream = getActiveStream(userId);

    return {
        type: "discord_state",
        in_voice: Boolean(channelId),
        channel_name: channel?.name ?? "",
        guild_name: guild?.name ?? "",
        self_mute: selfMute,
        self_deaf: selfDeaf,
        video_enabled: videoEnabled,
        streaming: Boolean(activeStream),
        soundboard: getSoundboardList(guildId, Boolean(channelId)),
        active_streams: getOtherActiveStreams(channelId ?? null, guildId, userId)
    };
}

function pushState() {
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    try {
        ws.send(JSON.stringify(buildStatePayload()));
    } catch {
        // Ignore transient socket errors
    }
}

async function startScreenShare(guildId: string | null, channelId: string): Promise<boolean> {
    const startFn = typeof startStreamFn === "function"
        ? startStreamFn
        : (typeof StreamActions?.startStream === "function" ? StreamActions.startStream : null);

    if (startFn) {
        try {
            const game = RunningGameStore?.getVisibleGame?.();
            if (game?.pid) {
                startFn(guildId, channelId, {
                    pid: game.pid,
                    sourceName: game.name ?? "Game",
                    sound: true
                });
                return true;
            }

            const mediaEngine = MediaEngineStore?.getMediaEngine?.();
            const discordNative = (window as any)?.DiscordNative;
            let sources: any[] = [];

            if (typeof mediaEngine?.getDesktopSources === "function") {
                sources = await Promise.resolve(mediaEngine.getDesktopSources({ types: ["screen"] }));
            } else if (typeof discordNative?.desktopCapture?.getDesktopCaptureSources === "function") {
                sources = await Promise.resolve(discordNative.desktopCapture.getDesktopCaptureSources({ types: ["screen"] }));
            }

            const primaryScreen = Array.isArray(sources) ? sources[0] : null;
            if (primaryScreen?.id) {
                startFn(guildId, channelId, {
                    sourceId: primaryScreen.id,
                    sourceName: primaryScreen.name ?? "Screen",
                    sound: true
                });
                return true;
            }
        } catch (err) {
            console.warn("[PulseDeckBridge] startStream failed, falling back to UI picker:", err);
        }
    }

    return clickStreamButtonInDom(false);
}

async function handleCommand(raw: string) {
    try {
        const msg = JSON.parse(raw);
        const action = msg?.action;
        const userId = UserStore?.getCurrentUser?.()?.id;

        switch (action) {
            case "toggle_mute":
                VoiceActions?.toggleSelfMute?.();
                break;

            case "toggle_deaf":
                VoiceActions?.toggleSelfDeaf?.();
                break;

            case "toggle_video": {
                const currentlyOn = Boolean(MediaEngineStore?.isVideoEnabled?.());
                VideoActions?.setVideoEnabled?.(!currentlyOn);
                break;
            }

            case "toggle_stream": {
                const activeStream = getActiveStream(userId);
                if (activeStream) {
                    const key = encodeStreamKey(activeStream, userId);
                    const stopFn = typeof stopStreamFn === "function"
                        ? stopStreamFn
                        : (typeof StreamActions?.stopStream === "function" ? StreamActions.stopStream : null);
                    let stoppedOk = false;
                    if (key && stopFn) {
                        try {
                            stopFn(key);
                            stoppedOk = true;
                        } catch (err) {
                            console.warn("[PulseDeckBridge] stopStream failed:", err);
                        }
                    }
                    if (!stoppedOk) {
                        clickStreamButtonInDom(true);
                    }
                } else {
                    const channelId = SelectedChannelStore?.getVoiceChannelId?.();
                    const channel = channelId ? ChannelStore?.getChannel?.(channelId) : null;
                    if (channelId) {
                        await startScreenShare(channel?.guild_id ?? null, channelId);
                    }
                }
                break;
            }

            case "disconnect":
                VoiceChannelActions?.selectVoiceChannel?.(null);
                break;

            case "play_sound": {
                const channelId = SelectedChannelStore?.getVoiceChannelId?.();
                const soundId = msg?.sound_id;
                const guildId = msg?.guild_id;
                if (channelId && soundId) {
                    try {
                        const body: Record<string, string> = { sound_id: String(soundId) };
                        if (guildId && String(guildId) !== "0") {
                            body.source_guild_id = String(guildId);
                        }
                        await RestAPI.post({
                            url: `/channels/${channelId}/send-soundboard-sound`,
                            body
                        });
                    } catch (err) {
                        console.warn("[PulseDeckBridge] play_sound failed:", err);
                    }
                }
                break;
            }
            case "watch_stream": {
                const streamKey = typeof msg?.stream_key === "string" ? msg.stream_key : "";
                if (streamKey) {
                    startStreamCapture(streamKey);
                }
                break;
            }

            case "stop_watch_stream":
                stopStreamCapture();
                break;
        }

        window.setTimeout(pushState, 120);
    } catch {
        // Ignore malformed payloads
    }
}

function connectBridge() {
    if (stopped) return;
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) return;

    try {
        ws = new WebSocket(BRIDGE_URL);
        ws.onopen = () => {
            pushState();
        };
        ws.onmessage = ev => {
            if (typeof ev.data === "string") {
                void handleCommand(ev.data);
            }
        };
        ws.onclose = () => {
            ws = null;
            stopStreamCapture();
            if (!stopped && reconnectTimer === null) {
                reconnectTimer = window.setTimeout(() => {
                    reconnectTimer = null;
                    connectBridge();
                }, 3000);
            }
        };
        ws.onerror = () => {
            ws?.close();
        };
    } catch {
        if (!stopped && reconnectTimer === null) {
            reconnectTimer = window.setTimeout(() => {
                reconnectTimer = null;
                connectBridge();
            }, 3000);
        }
    }
}

const FLUX_EVENTS = [
    "VOICE_STATE_UPDATES",
    "VOICE_CHANNEL_SELECT",
    "AUDIO_TOGGLE_SELF_MUTE",
    "AUDIO_TOGGLE_SELF_DEAF",
    "MEDIA_ENGINE_SET_VIDEO_ENABLED",
    "STREAM_CREATE",
    "STREAM_UPDATE",
    "STREAM_DELETE",
    "SOUNDBOARD_SOUNDS_RECEIVED"
];

export default definePlugin({
    name: "PulseDeckBridge",
    description: "Bridges Discord voice, camera, screen share, and soundboard controls to the local PulseDeck Companion daemon.",
    authors: [{ name: "PulseDeck", id: 0n }],

    start() {
        stopped = false;
        connectBridge();
        for (const ev of FLUX_EVENTS) {
            FluxDispatcher.subscribe(ev, pushState);
        }
        syncTimer = window.setInterval(pushState, 2000);
    },

    stop() {
        stopped = true;
        stopStreamCapture();
        for (const ev of FLUX_EVENTS) {
            FluxDispatcher.unsubscribe(ev, pushState);
        }
        if (syncTimer !== null) {
            clearInterval(syncTimer);
            syncTimer = null;
        }
        if (reconnectTimer !== null) {
            clearTimeout(reconnectTimer);
            reconnectTimer = null;
        }
        ws?.close();
        ws = null;
    }
});
