/**
 * @name PulseDeckBridge
 * @description Bridges Discord voice, camera, screen share, and soundboard controls to the local PulseDeck Companion daemon.
 * @version 1.0.0
 * @author PulseDeck
 */

const BRIDGE_URL = "ws://127.0.0.1:4243";
const FLUX_EVENTS = [
    "VOICE_STATE_UPDATES",
    "VOICE_CHANNEL_SELECT",
    "AUDIO_TOGGLE_SELF_MUTE",
    "AUDIO_TOGGLE_SELF_DEAF",
    "MEDIA_ENGINE_SET_VIDEO_ENABLED",
    "STREAM_CREATE",
    "STREAM_DELETE",
    "SOUNDBOARD_SOUNDS_RECEIVED",
];

module.exports = class PulseDeckBridge {
    constructor() {
        this.ws = null;
        this.reconnectTimer = null;
        this.syncTimer = null;
        this.stopped = true;
        this.boundPush = () => this.pushState();
    }

    start() {
        this.stopped = false;
        this.UserStore = BdApi.Webpack.getStore("UserStore");
        this.ChannelStore = BdApi.Webpack.getStore("ChannelStore");
        this.GuildStore = BdApi.Webpack.getStore("GuildStore");
        this.SelectedChannelStore = BdApi.Webpack.getStore("SelectedChannelStore");
        this.VoiceStateStore = BdApi.Webpack.getStore("VoiceStateStore");
        this.MediaEngineStore = BdApi.Webpack.getStore("MediaEngineStore");
        this.ApplicationStreamingStore = BdApi.Webpack.getStore("ApplicationStreamingStore");
        this.SoundboardStore = BdApi.Webpack.getStore("SoundboardStore");
        this.RunningGameStore = BdApi.Webpack.getStore("RunningGameStore");

        this.VoiceActions = BdApi.Webpack.getByKeys("toggleSelfMute", "toggleSelfDeaf");
        this.VideoActions = BdApi.Webpack.getByKeys("setVideoEnabled");
        this.VoiceChannelActions = BdApi.Webpack.getByKeys("selectVoiceChannel");
        this.StreamActions = BdApi.Webpack.getByKeys("stopStream");
        this.startStreamFn = BdApi.Webpack.getByStrings("STREAM_START", { searchExports: true });
        this.stopStreamFn = BdApi.Webpack.getByStrings("STREAM_STOP", { searchExports: true });
        this.RestAPI = BdApi.Webpack.getByKeys("post", "get", "put");
        this.FluxDispatcher = BdApi.Webpack.getByKeys("subscribe", "dispatch");

        this.connectBridge();
        if (this.FluxDispatcher?.subscribe) {
            for (const ev of FLUX_EVENTS) {
                this.FluxDispatcher.subscribe(ev, this.boundPush);
            }
        }
        this.syncTimer = window.setInterval(this.boundPush, 2000);
    }

    stop() {
        this.stopped = true;
        if (this.FluxDispatcher?.unsubscribe) {
            for (const ev of FLUX_EVENTS) {
                this.FluxDispatcher.unsubscribe(ev, this.boundPush);
            }
        }
        if (this.syncTimer !== null) {
            clearInterval(this.syncTimer);
            this.syncTimer = null;
        }
        if (this.reconnectTimer !== null) {
            clearTimeout(this.reconnectTimer);
            this.reconnectTimer = null;
        }
        if (this.ws) {
            this.ws.close();
            this.ws = null;
        }
    }

    collectRawSounds(currentGuildId) {
        const collected = [];
        const pushGroup = (group, fallbackGuildId) => {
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

        const rawMap = this.SoundboardStore?.getSounds?.();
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
            pushGroup(this.SoundboardStore?.getSoundsForGuild?.("0"), "0");
            if (currentGuildId) {
                pushGroup(this.SoundboardStore?.getSoundsForGuild?.(currentGuildId), currentGuildId);
            }
        }
        return collected;
    }

    getSoundboardList(currentGuildId, inVoice) {
        if (!inVoice) return [];
        try {
            const serverSounds = [];
            const defaultSounds = [];
            const seen = new Set();

            for (const { sound: s, guildId } of this.collectRawSounds(currentGuildId)) {
                const isDefault = guildId === "0";
                const isCurrentGuild = currentGuildId != null && guildId === currentGuildId;
                if (!isDefault && !isCurrentGuild) continue;

                const id = String(s?.soundId ?? s?.id ?? "");
                if (!id || seen.has(id)) continue;
                seen.add(id);

                const entry = {
                    id,
                    name: String(s?.name ?? "Sound"),
                    emoji: String(s?.emojiName ?? ""),
                    guild_id: guildId,
                };
                if (isCurrentGuild) serverSounds.push(entry);
                else defaultSounds.push(entry);
            }
            return [...serverSounds, ...defaultSounds].slice(0, 64);
        } catch {
            return [];
        }
    }

    getActiveStream(userId) {
        return this.ApplicationStreamingStore?.getCurrentUserActiveStream?.()
            ?? (userId ? this.ApplicationStreamingStore?.getStreamerActiveStreamMetadata?.(userId) : null);
    }

    encodeStreamKey(activeStream, fallbackUserId) {
        if (!activeStream) return null;
        if (typeof activeStream === "string") return activeStream;
        if (typeof activeStream.streamKey === "string" && activeStream.streamKey) return activeStream.streamKey;
        const guildId = activeStream.guildId ?? null;
        const channelId = activeStream.channelId ?? this.SelectedChannelStore?.getVoiceChannelId?.();
        const ownerId = activeStream.ownerId ?? fallbackUserId;
        if (!channelId || !ownerId) return null;
        return guildId ? `guild:${guildId}:${channelId}:${ownerId}` : `call:${channelId}:${ownerId}`;
    }

    clickStreamButtonInDom(isStop) {
        try {
            const buttons = Array.from(document.querySelectorAll('[class*="actionButtons"] button, button[aria-label]'));
            const target = buttons.find(btn => {
                const label = (btn.getAttribute("aria-label") ?? "").toLowerCase();
                if (isStop) return label.includes("stop streaming") || label.includes("stop screen");
                return label.includes("share your screen") || label.includes("share screen") || label.includes("screen share");
            });
            if (target) {
                target.click();
                return true;
            }
            const actionButtons = Array.from(document.querySelectorAll('[class*="actionButtons"] button'));
            if (!isStop && actionButtons.length >= 2) {
                actionButtons[1].click();
                return true;
            }
        } catch {
            // ignore
        }
        return false;
    }

    buildStatePayload() {
        const userId = this.UserStore?.getCurrentUser?.()?.id;
        const channelId = this.SelectedChannelStore?.getVoiceChannelId?.();
        const channel = channelId ? this.ChannelStore?.getChannel?.(channelId) : null;
        const guildId = channel?.guild_id ?? null;
        const guild = guildId ? this.GuildStore?.getGuild?.(guildId) : null;

        const selfMute = Boolean(
            this.MediaEngineStore?.isSelfMute?.() ??
            (userId ? this.VoiceStateStore?.isSelfMute?.(userId) : false)
        );
        const selfDeaf = Boolean(
            this.MediaEngineStore?.isSelfDeaf?.() ??
            (userId ? this.VoiceStateStore?.isSelfDeaf?.(userId) : false)
        );
        const videoEnabled = Boolean(this.MediaEngineStore?.isVideoEnabled?.());
        const activeStream = this.getActiveStream(userId);

        return {
            type: "discord_state",
            in_voice: Boolean(channelId),
            channel_name: channel?.name ?? "",
            guild_name: guild?.name ?? "",
            self_mute: selfMute,
            self_deaf: selfDeaf,
            video_enabled: videoEnabled,
            streaming: Boolean(activeStream),
            soundboard: this.getSoundboardList(guildId, Boolean(channelId)),
        };
    }

    pushState() {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
        try {
            this.ws.send(JSON.stringify(this.buildStatePayload()));
        } catch {
            // ignore
        }
    }

    async startScreenShare(guildId, channelId) {
        const startFn = typeof this.startStreamFn === "function"
            ? this.startStreamFn
            : (typeof this.StreamActions?.startStream === "function" ? this.StreamActions.startStream : null);

        if (startFn) {
            try {
                const game = this.RunningGameStore?.getVisibleGame?.();
                if (game?.pid) {
                    startFn(guildId, channelId, { pid: game.pid, sourceName: game.name ?? "Game", sound: true });
                    return true;
                }
                const mediaEngine = this.MediaEngineStore?.getMediaEngine?.();
                let sources = [];
                if (typeof mediaEngine?.getDesktopSources === "function") {
                    sources = await Promise.resolve(mediaEngine.getDesktopSources({ types: ["screen"] }));
                } else if (typeof window?.DiscordNative?.desktopCapture?.getDesktopCaptureSources === "function") {
                    sources = await Promise.resolve(window.DiscordNative.desktopCapture.getDesktopCaptureSources({ types: ["screen"] }));
                }
                const primaryScreen = Array.isArray(sources) ? sources[0] : null;
                if (primaryScreen?.id) {
                    startFn(guildId, channelId, { sourceId: primaryScreen.id, sourceName: primaryScreen.name ?? "Screen", sound: true });
                    return true;
                }
            } catch {
                // fall back to UI picker
            }
        }
        return this.clickStreamButtonInDom(false);
    }

    async handleCommand(raw) {
        try {
            const msg = JSON.parse(raw);
            const action = msg?.action;
            const userId = this.UserStore?.getCurrentUser?.()?.id;

            switch (action) {
                case "toggle_mute":
                    this.VoiceActions?.toggleSelfMute?.();
                    break;
                case "toggle_deaf":
                    this.VoiceActions?.toggleSelfDeaf?.();
                    break;
                case "toggle_video": {
                    const currentlyOn = Boolean(this.MediaEngineStore?.isVideoEnabled?.());
                    this.VideoActions?.setVideoEnabled?.(!currentlyOn);
                    break;
                }
                case "toggle_stream": {
                    const activeStream = this.getActiveStream(userId);
                    if (activeStream) {
                        const key = this.encodeStreamKey(activeStream, userId);
                        const stopFn = typeof this.stopStreamFn === "function"
                            ? this.stopStreamFn
                            : (typeof this.StreamActions?.stopStream === "function" ? this.StreamActions.stopStream : null);
                        let stoppedOk = false;
                        if (key && stopFn) {
                            try {
                                stopFn(key);
                                stoppedOk = true;
                            } catch {
                                // ignore
                            }
                        }
                        if (!stoppedOk) this.clickStreamButtonInDom(true);
                    } else {
                        const channelId = this.SelectedChannelStore?.getVoiceChannelId?.();
                        const channel = channelId ? this.ChannelStore?.getChannel?.(channelId) : null;
                        if (channelId) await this.startScreenShare(channel?.guild_id ?? null, channelId);
                    }
                    break;
                }
                case "disconnect":
                    this.VoiceChannelActions?.selectVoiceChannel?.(null);
                    break;
                case "play_sound": {
                    const channelId = this.SelectedChannelStore?.getVoiceChannelId?.();
                    const soundId = msg?.sound_id;
                    const guildId = msg?.guild_id;
                    if (channelId && soundId && this.RestAPI?.post) {
                        const body = { sound_id: String(soundId) };
                        if (guildId && String(guildId) !== "0") body.source_guild_id = String(guildId);
                        await this.RestAPI.post({
                            url: `/channels/${channelId}/send-soundboard-sound`,
                            body,
                        });
                    }
                    break;
                }
            }
            window.setTimeout(this.boundPush, 120);
        } catch {
            // ignore
        }
    }

    connectBridge() {
        if (this.stopped) return;
        if (this.ws && (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING)) return;

        try {
            this.ws = new WebSocket(BRIDGE_URL);
            this.ws.onopen = () => this.pushState();
            this.ws.onmessage = ev => {
                if (typeof ev.data === "string") void this.handleCommand(ev.data);
            };
            this.ws.onclose = () => {
                this.ws = null;
                if (!this.stopped && this.reconnectTimer === null) {
                    this.reconnectTimer = window.setTimeout(() => {
                        this.reconnectTimer = null;
                        this.connectBridge();
                    }, 3000);
                }
            };
            this.ws.onerror = () => this.ws?.close();
        } catch {
            if (!this.stopped && this.reconnectTimer === null) {
                this.reconnectTimer = window.setTimeout(() => {
                    this.reconnectTimer = null;
                    this.connectBridge();
                }, 3000);
            }
        }
    }
};
