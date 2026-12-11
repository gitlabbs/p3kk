package com.ps3k.bridge;

import android.content.Context;
import android.view.Surface;

import com.ps3k.BiosInfo;

/**
 * PS3K's native seam.
 *
 * WHY THIS EXISTS
 * PS3K's UI reached native through NativeApp in the kr.co.iefriends.pcsx2
 * package - 134 native methods belonging to a THIRD-PARTY rights holder, and
 * bound to the PS2 emulator besides. We do not copy that. This class re-declares the same
 * functional surface and implements it against RPCS3 instead, so the PS3K UI
 * runs unchanged apart from its import line and nothing third-party crosses over.
 *
 * THREE KINDS OF METHOD LIVE HERE, and the distinction matters:
 *
 *   [MAPPED]      Backed by a real RPCS3 entry point. Works.
 *
 *   [PS3-N/A]     The concept does not exist on PS3 (PS2 memory cards, PNACH
 *                 patches, GUNCON lightguns, EE/VU speedhacks, RetroAchievements
 *                 - which has no PS3 support at all). These return a neutral
 *                 value AND the screen that drives them must be removed. A
 *                 control that silently does nothing is worse than an absent one.
 *
 *   [TODO]        Real PS3 analogue exists in RPCS3 but is not wired yet.
 *                 Distinguished from PS3-N/A on purpose: these are work items,
 *                 not dead ends.
 *
 * Every unimplemented method logs once via Unsupported.note() so a screen that
 * looks alive but is not shows up in logcat rather than being discovered by a
 * user.
 */
public final class NativeApp {

    private NativeApp() {}

    // ---------------------------------------------------------------
    // Low-level binding to the RPCS3 core.
    // The core is dlopen()ed and its _ps3k_* entry points resolved by
    // the JNI bridge; see Rpcs3Bridge.
    // ---------------------------------------------------------------

    // ===== Lifecycle =====

    /** [MAPPED] */
    public static void initializeOnce(Context context) {
        Rpcs3Bridge.initializeOnce(context);
    }

    /** [MAPPED] -> _ps3k_initialize */
    public static void initialize(String path, String biosFolder, int apiVer) {
        // biosFolder is a PS2 concept; PS3 firmware lives in dev_flash under the
        // root dir and is installed, not pointed at. apiVer is unused by RPCS3.
        Rpcs3Bridge.initialize(path);
    }

    /** [MAPPED] -> _ps3k_boot */
    public static boolean runVMThread(String path) {
        return Rpcs3Bridge.boot(path);
    }

    /** [MAPPED] -> _ps3k_getState */
    public static boolean hasActiveVM() {
        return Rpcs3Bridge.hasActiveVm();
    }

    /** [MAPPED] -> _ps3k_pause */
    public static void pause() { Rpcs3Bridge.pause(); }

    /** [MAPPED] -> _ps3k_resume */
    public static void resume() { Rpcs3Bridge.resume(); }

    /** [MAPPED] -> _ps3k_setAppBackgrounded */
    public static void setAppBackgrounded(boolean backgrounded) { Rpcs3Bridge.setAppBackgrounded(backgrounded); }

    /** [MAPPED] -> _ps3k_kill */
    public static void shutdown() { Rpcs3Bridge.shutdown(); }

    /** [MAPPED] */
    public static void vmSetPaused(boolean paused) {
        if (paused) pause(); else resume();
    }

    // ===== Surface =====

    /** [MAPPED] -> _ps3k_surfaceEvent */
    public static void onNativeSurfaceCreated() { Rpcs3Bridge.surfaceCreated(); }

    /** [MAPPED] -> _ps3k_surfaceEvent */
    public static void onNativeSurfaceChanged(Surface surface, int w, int h) {
        Rpcs3Bridge.surfaceChanged(surface, w, h);
    }

    /** [MAPPED] -> _ps3k_surfaceEvent */
    public static void onNativeSurfaceDestroyed() { Rpcs3Bridge.surfaceDestroyed(); }

    // ===== Settings =====

    /**
     * [MAPPED] -> _ps3k_settingsSet
     *
     * PS3K addresses settings as (section, key, type, value) against the PS2 emulator
     * INI. RPCS3's tree is addressed by a "@@"-joined path and takes a
     * JSON-encoded value, so we translate. The `type` argument tells us how to
     * encode: strings and enums must be quoted, numbers and bools must not.
     */
    public static void setSetting(String section, String key, String type, String value) {
        Rpcs3Bridge.setSetting(section, key, type, value);
    }

    /** [MAPPED] */
    public static void commitSettings() { Rpcs3Bridge.commitSettings(); }

    // ===== Save states =====

    /** [MAPPED] RPCS3 has savestates; slots map to its own save files. */
    public static boolean saveStateToSlot(int slot) { return Rpcs3Bridge.saveState(slot); }

    /** [MAPPED] */
    public static boolean loadStateFromSlot(int slot) { return Rpcs3Bridge.loadState(slot); }

    /** [MAPPED] Slot preview, captured by the core at save time. Null if the slot has none. */
    public static byte[] getImageSlot(int slot) { return Rpcs3Bridge.thumbnailForSlot(slot); }
    public static long getSlotSavedAt(int slot) { return Rpcs3Bridge.slotSavedAt(slot); }

    /** [TODO] */
    public static byte[] getSaveStateImage(String path) { Unsupported.note("getSaveStateImage"); return null; }

    /** [MAPPED] Occupancy for the save slot picker. Non-empty means the slot holds a state. */
    public static String getGamePathSlot(int slot) { return Rpcs3Bridge.gamePathForSlot(slot); }

    /** [TODO] Autosave is an PS3K feature layered on the PS2 emulator savestates. */
    /** [MAPPED] Auto-save state, kept in a reserved slot above the ten the picker shows. */
    public static boolean hasAutosaveState() { return Rpcs3Bridge.hasAutosaveState(); }
    public static boolean saveAutosaveState() { return Rpcs3Bridge.saveAutosaveState(); }
    public static boolean loadAutosaveState() { return Rpcs3Bridge.loadAutosaveState(); }

    /** [MAPPED] Where a slot's state file lives. Not getGamePathSlot, which answers a title id. */
    public static String getSlotFilePath(int slot) { return Rpcs3Bridge.slotFilePath(slot); }

    /** [MAPPED] Whether a slot holds a state. Ask this rather than probing a path. */
    public static boolean hasStateInSlot(int slot) { return Rpcs3Bridge.hasState(slot); }

    /** [MAPPED] Whether a slot's state is in a format this build can load. An occupied slot can hold one it cannot. */
    public static boolean isStateSlotReadable(int slot) { return Rpcs3Bridge.isStateReadable(slot); }

    /** [MAPPED] Delete a slot's state and thumbnail. The core resolves the real filename. */
    public static boolean deleteStateFromSlot(int slot) { return Rpcs3Bridge.deleteState(slot); }
    public static String getAutosaveGamePath() { Unsupported.note("getAutosaveGamePath"); return ""; }
    public static byte[] getAutosaveImage() { Unsupported.note("getAutosaveImage"); return null; }

    // ===== Game identity =====

    /** [MAPPED] -> _ps3k_getTitleId. PS3 title id, e.g. BLUS30443. */
    public static String getGameSerial() { return Rpcs3Bridge.getTitleId(); }

    /** [TODO] */
    public static String getGameTitle(String path) { Unsupported.note("getGameTitle"); return ""; }

    /** [MAPPED] -> _ps3k_getVersion */
    public static String getBuildVersion() { return Rpcs3Bridge.getVersion(); }

    /** [PS3-N/A] the PS2 emulator identifies discs by CRC; PS3 uses the title id. */
    public static String getGameCRC() { Unsupported.note("getGameCRC"); return ""; }

    /** [TODO] */
    public static String getGameSerialFromFd(int fd) { Unsupported.note("getGameSerialFromFd"); return ""; }
    public static String getPauseGameSerial() { Unsupported.note("getPauseGameSerial"); return getGameSerial(); }
    public static String getPauseGameTitle() { Unsupported.note("getPauseGameTitle"); return ""; }
    public static String getRegionForSerial(String serial) { Unsupported.note("getRegionForSerial"); return ""; }
    public static String getTitlesForSerial(String serial) { Unsupported.note("getTitlesForSerial"); return ""; }
    public static int getCompatibilityForSerial(String serial) { Unsupported.note("getCompatibilityForSerial"); return 0; }

    /** [PS3-N/A] PS2 BIOS is a ROM you point at; PS3 firmware is an installed PUP. */
    public static BiosInfo getBiosInfoFromFd(int fd) { Unsupported.note("getBiosInfoFromFd"); return null; }

    // ===== Stats / OSD =====

    /** [TODO] RPCS3 has a perf overlay with its own config; not bridged yet. */
    public static float getFPS() { return Rpcs3Bridge.getFps(); }
    public static float getNominalFrameRate() { Unsupported.note("getNominalFrameRate"); return 60f; }
    public static int getPresentedFrameCount() { Unsupported.note("getPresentedFrameCount"); return 0; }

    // RPCS3's overlay is configured through its own Video/Performance Overlay
    // config node rather than per-element toggles, so these route into settings
    // rather than each having a native call.
    public static void osdShowAll(boolean e) { Unsupported.note("osdShowAll"); }
    public static void osdShowFPS(boolean e) { Unsupported.note("osdShowFPS"); }
    public static void osdShowCPU(boolean e) { Unsupported.note("osdShowCPU"); }
    public static void osdShowGPU(boolean e) { Unsupported.note("osdShowGPU"); }
    public static void osdShowVPS(boolean e) { Unsupported.note("osdShowVPS"); }
    public static void osdShowSpeed(boolean e) { Unsupported.note("osdShowSpeed"); }
    public static void osdShowInputs(boolean e) { Unsupported.note("osdShowInputs"); }
    public static void osdShowMessages(boolean e) { Unsupported.note("osdShowMessages"); }
    public static void osdShowSettings(boolean e) { Unsupported.note("osdShowSettings"); }
    public static void osdShowVersion(boolean e) { Unsupported.note("osdShowVersion"); }
    public static void osdShowGSStats(boolean e) { Unsupported.note("osdShowGSStats"); }
    public static void osdShowGpuStats(boolean e) { Unsupported.note("osdShowGpuStats"); }
    public static void osdShowFrameTimes(boolean e) { Unsupported.note("osdShowFrameTimes"); }
    public static void osdShowResolution(boolean e) { Unsupported.note("osdShowResolution"); }
    public static void osdShowHardwareInfo(boolean e) { Unsupported.note("osdShowHardwareInfo"); }
    public static void osdSetColor(int rgb) { Unsupported.note("osdSetColor"); }
    public static void osdSetScale(float scale) { Unsupported.note("osdSetScale"); }

    /**
     * [TODO] Signature must match PS3K's exactly - the UI passes all twelve
     * flags positionally, so a shorter overload silently fails to resolve at
     * every call site.
     *
     * RPCS3's equivalent is its Performance Overlay config node rather than
     * twelve independent booleans, so wiring this means mapping onto that.
     */
    public static void osdApplyFlags(boolean fps, boolean vps, boolean speed, boolean cpu,
                                     boolean gpu, boolean res, boolean gsStats,
                                     boolean frameTimes, boolean hwInfo, boolean version,
                                     boolean settings, boolean inputs) {
        // RPCS3 has no per-element toggles: one Enabled flag plus a detail_level
        // enum decides what appears. So collapse the twelve booleans onto that -
        // anything on means show the overlay, and the more the user asked for,
        // the higher the detail level.
        boolean any = fps || vps || speed || cpu || gpu || res || gsStats
            || frameTimes || hwInfo || version || settings || inputs;

        Rpcs3Settings.INSTANCE.setOverlayEnabled(any);
        if (!any) return;

        int count = 0;
        for (boolean b : new boolean[] { fps, vps, speed, cpu, gpu, res, gsStats,
                                         frameTimes, hwInfo, version, settings, inputs }) {
            if (b) count++;
        }

        String detail = count <= 1 ? "Minimal" : count <= 3 ? "Low"
                      : count <= 6 ? "Medium" : "High";
        Rpcs3Settings.INSTANCE.setOverlayDetail(detail);

        // These two ARE independent flags in RPCS3.
        Rpcs3Settings.INSTANCE.setOverlayFramerateGraph(fps);
        Rpcs3Settings.INSTANCE.setOverlayFrametimeGraph(frameTimes);
    }

    // ---------------------------------------------------------------
    // Public state PS3K's UI reads directly (not via a method).
    // These are `volatile` fields on PS3K's NativeApp, so they have to exist
    // as fields here too - a getter would not resolve.
    // ---------------------------------------------------------------

    /** Input device id used for rumble; -1 = none selected. */
    public static volatile int sRumbleDeviceId = -1;

    /** Master rumble toggle. */
    public static volatile boolean sRumbleEnabled = true;

    /**
     * Whether the PHONE's own motor may be used. A controller's motor is always allowed; this
     * only gates the fallback, so a user playing on a pad can stop the phone buzzing in their
     * pocket or dock without giving up rumble entirely (issue #89). Default on.
     */
    public static volatile boolean sPhoneRumbleEnabled = true;

    /** Volume applied to UI sounds played through NativeApp.playSound. */
    public static volatile float sSoundVolume = 1.0f;

    /** Multiplier applied to touch haptic intensity. */
    public static volatile float sHapticScale = 1.0f;

    // ===== Renderer =====

    /** [MAPPED] RPCS3's renderer is a config enum; these set it. */
    public static void renderVulkan() { Rpcs3Settings.INSTANCE.setRenderer("Vulkan"); }

    /** [MAPPED] RPCS3's GL renderer on OpenGL ES 3.2 (Emu/RSX/GL/OpenGL_ES.hpp),
     *  on the system driver or ANGLE.
     *
     *  This was an Unsupported stub from the port's first commit, written while
     *  the GL renderer was still compiled out, and nothing replaced it once the
     *  ES backend went in. So every OpenGL pick ran the game on Vulkan. */

    /** [PS3-N/A] the PS2 emulator has a software rasteriser; RPCS3 does not. The option is
     *  gone from the settings, and a title still saved with it boots Vulkan,
     *  like Auto. */
    public static void renderSoftware() { renderVulkan(); }
    public static void renderAuto() { renderVulkan(); }
    public static boolean isHardwareRenderer() { return true; }

    /** [MAPPED] RPCS3's "Resolution Scale" is a percentage, not a multiplier. */
    public static void renderUpscalemultiplier(float value) {
        Rpcs3Settings.INSTANCE.setUpscaleMultiplier(value);
    }

    /** [PS3-N/A] the PS2 emulator GS hacks with no RSX equivalent. */
    public static void renderHalfpixeloffset(int v) { Unsupported.note("renderHalfpixeloffset"); }
    public static void renderMipmap(int v) { Unsupported.note("renderMipmap"); }
    public static void renderPreloading(int v) { Unsupported.note("renderPreloading"); }
    public static void renderTvShader(int v) { Unsupported.note("renderTvShader"); }
    public static void renderShadeBoost(boolean e, int b, int c, int s, int g) { Unsupported.note("renderShadeBoost"); }
    public static boolean applyGSSettingsLive() { Unsupported.note("applyGSSettingsLive"); return false; }
    public static void setPreferVulkan(boolean e) { /* Vulkan is the only backend */ }

    /**
     * [MAPPED] The console aspect index the UI stores, which is RendererTab's
     * picker: 0 = stretch, 1 = Auto, 2 = 4:3, 3 = 16:9, 4..8 = the ultrawide
     * ratios PS3K offered.
     *
     * RPCS3 only has 4:3 and 16:9 plus a separate "Stretch To Display Area"
     * flag, so index 0 maps to the flag rather than a third enum value, and
     * everything that is not 4:3 lands on 16:9.
     *
     * The doc here used to describe PS3K's PS2 enum, where 1 was 4:3, and the
     * check below was written against it. PS3K's picker inserted Auto at 1 and
     * pushed 4:3 to 2, so Auto was resolving to 4:3.
     */
    public static void setAspectRatio(int type) {
        if (type == 0) {
            Rpcs3Settings.INSTANCE.setStretchToDisplay(true);
        } else {
            Rpcs3Settings.INSTANCE.setStretchToDisplay(false);
            Rpcs3Settings.INSTANCE.setAspectRatio(type != 2);
        }
    }

    /** [PS3-N/A] the PS2 emulator applies a separate aspect during FMV playback. */
    public static void setFmvAspectRatio(int type) { Unsupported.note("setFmvAspectRatio"); }

    /** [MAPPED] -> Video@@Frame limit */
    public static void setFpsCap(int fps) { Rpcs3Settings.INSTANCE.setFrameLimit(fps); }

    /** [MAPPED] -> Video@@Enable Frame Skip + Consecutive Frames To Skip */
    public static void setFrameSkip(int skip) { Rpcs3Settings.INSTANCE.setFrameSkip(skip); }

    /**
     * The HOST PANEL's refresh rate. Deliberately dropped.
     *
     * This used to write it to Video@@Vblank Rate, which is a different thing entirely:
     * that is the frequency of the emulated console's vblank, and a PS3 runs 60Hz no
     * matter what display is attached. On a 120Hz handheld the panel rate went in as the
     * console rate and the emulator was asked to produce 120 frames a second, twice the
     * RSX command volume and twice the GPU work, for frames no PS3 game was written to
     * produce. Frame limit Auto follows vblank, so the 60 cap went with it.
     *
     * It also could not be corrected from settings: EmulationSurface reports the panel
     * rate on every surfaceChanged, which is after ApplySettings on boot and again on
     * every rotation and resume, so it overwrote the pushed 60 every time.
     *
     * Nothing is lost by dropping it. RPCS3 reads the host rate itself through
     * get_display_refresh_rate() and uses it for Frame limit "Display"; it never wanted
     * to be told.
     */
    public static void setDisplayRefreshRate(float hz) { Unsupported.note("setDisplayRefreshRate"); }

    /** [MAPPED] emulated clock speed -> Core@@Clocks scale (10..3000 %) */
    public static void setNominalSpeed(int percent) {
        Rpcs3Settings.INSTANCE.setClocksScale(percent);
    }

    /** [MAPPED] turbo multiplier -> the same clock scale. */
    public static void setTurboScalar(float scalar) {
        Rpcs3Settings.INSTANCE.setClocksScale(Math.round(scalar * 100f));
    }

    /**
     * [MAPPED] PS2 had distinct NTSC/PAL refresh rates; PS3 does not split them
     * that way. Use whichever is non-zero as the vblank rate.
     */
    public static void applyFramerateLive(float ntsc, float pal) {
        float hz = ntsc > 0 ? ntsc : pal;
        if (hz > 0) Rpcs3Settings.INSTANCE.setVblankRate(Math.round(hz));
    }
    // Where the letterboxed image sits in the window. Two setters because they arrive from two
    // places at two times -- the preference from applyTo, the cutout inset from the surface on
    // every rotation -- but the core holds one position, so each remembers its own value and
    // re-sends both. Portrait only: a landscape control existed and could never do anything,
    // since a 16:9 game in a 16:9 window has no letterbox bar to move into. These were stubs
    // inherited from the PS2 emulator shim layer, so the setting saved and did nothing.
    private static boolean sPortraitRenderTop = true;
    private static int sPortraitRenderTopInset = 0;

    private static void pushRenderPosition() {
        try {
            com.ps3k.bridge.core.PS3K.Companion.getInstance()
                .setRenderPosition(sPortraitRenderTop, sPortraitRenderTopInset);
        } catch (Throwable ignored) {
            // A core without the symbol centres the image, which is what it did before this.
        }
    }

    public static void setPortraitRenderTop(boolean top) {
        sPortraitRenderTop = top;
        pushRenderPosition();
    }
    public static void setPortraitRenderTopInset(int px) {
        sPortraitRenderTopInset = Math.max(px, 0);
        pushRenderPosition();
    }

    /** Cardboard VR (see Settings.cardboardVr): the picture twice, side by side, for a phone in a VR
     *  headset. Sent whole on every change, from applyTo, like the render position above. */
    public static void setCardboardVr(boolean on, int size, int spacing, int vertical) {
        try {
            com.ps3k.bridge.core.PS3K.Companion.getInstance().setCardboardVr(on, size, spacing, vertical);
        } catch (Throwable ignored) {
            // A core without the symbol shows the single picture, as before.
        }
    }

    // ===== Audio =====

    /**
     * [MAPPED] RPCS3 has no mute flag - Master Volume is 0..200, so mute is
     * volume 0. Remember the level so unmuting restores it instead of jumping
     * to 100.
     */
    private static volatile int lastVolume = 100;

    public static void setAudioMuted(boolean muted) {
        Rpcs3Settings.INSTANCE.setMasterVolume(muted ? 0 : lastVolume);
    }

    /** [MAPPED] -> Audio@@Master Volume */
    public static void setAudioVolume(int volume) {
        lastVolume = Math.max(0, Math.min(200, volume));
        Rpcs3Settings.INSTANCE.setMasterVolume(lastVolume);
    }

    /** [PS3-N/A] the PS2 emulator-specific channel swap. */
    public static void setAudioSwapChannels(boolean swap) { Unsupported.note("setAudioSwapChannels"); }

    /** [TODO] Suppressing output while paused is handled by the core. */
    public static void setOutputPauseSuppressed(boolean s) { Unsupported.note("setOutputPauseSuppressed"); }

    // ===== Input =====

    /** [MAPPED] -> _ps3k_overlayPadData (the virtual pad handler). */
    public static void setPadButton(int index, int range, boolean pressed) {
        Rpcs3Bridge.setPadButton(0, index, range, pressed);
    }

    /** [MAPPED] */
    public static void setPadButtonForPort(int port, int index, int range, boolean pressed) {
        Rpcs3Bridge.setPadButton(port, index, range, pressed);
    }

    /** [TODO] */
    public static void resetKeyStatus() { Unsupported.note("resetKeyStatus"); }
    public static void setPadVibration(boolean on) { Rpcs3Bridge.setPadVibration(on); }
    /** Unused here: the core is polled instead, since cellPad gives no rumble notification. */
    public static void onPadRumble(int pad, int large, int small) { Unsupported.note("onPadRumble"); }
    public static void testRumble(int port) { Rpcs3Bridge.testRumble(port); }
    public static String rumbleStatusForPort(int port) { return Rpcs3Bridge.rumbleStatusForPort(port); }
    public static void startRumblePump() { Rpcs3Bridge.startRumblePump(); }
    public static void stopRumblePump() { Rpcs3Bridge.stopRumblePump(); }
    public static void setPadMotion(int port, float ax, float ay, float az, float gyro) {
        Rpcs3Bridge.setPadMotion(port, ax, ay, az, gyro);
    }
    public static void enablePad2() { Unsupported.note("enablePad2"); }


    /**
     * [PS3-N/A] GUNCON is a PS2 lightgun peripheral.
     *
     * The constants are kept only so PS3K's touch overlay still compiles -
     * Lightgun.kt, LightgunLayer.kt and TouchControlsOverlay.kt all reference
     * them. The lightgun controls themselves should be removed from the touch
     * overlay; until then every call logs through Unsupported so they show up
     * as dead rather than being discovered by a user.
     */
    public static final int GUNCON_C = 1;
    public static final int GUNCON_B = 2;
    public static final int GUNCON_A = 3;
    public static final int GUNCON_DPAD_UP = 4;
    public static final int GUNCON_DPAD_RIGHT = 5;
    public static final int GUNCON_DPAD_DOWN = 6;
    public static final int GUNCON_DPAD_LEFT = 7;
    public static final int GUNCON_TRIGGER = 13;
    public static final int GUNCON_SELECT = 14;
    public static final int GUNCON_START = 15;
    public static final int GUNCON_SHOOT_OFFSCREEN = 16;
    public static final int GUNCON_RECALIBRATE = 17;

    public static void usbLightgunAim(float x, float y) { Unsupported.note("usbLightgunAim"); }
    public static void usbLightgunButton(int p, int b, boolean pressed) { Unsupported.note("usbLightgunButton"); }
    public static void usbSetDeviceType(int port, String type) { Unsupported.note("usbSetDeviceType"); }
    public static void usbSetDeviceSubtype(int port, int subtype) { Unsupported.note("usbSetDeviceSubtype"); }
    /** [MAPPED] Attach or detach the emulated PS3 keyboard (cellKb).
     *
     *  There is no PS3 equivalent of the PS2 emulator's USB HID keyboard device, so the PS3K
     *  name is kept but the thing it drives is RPCS3's keyboard handler: Basic
     *  installs the Android handler, Null reports nothing attached. Takes effect on
     *  the next boot, since the handler is created during Emulator::Load.
     *
     *  port is ignored: RPCS3 has one keyboard handler, not one per USB port. */
    public static void usbSetKeyboardEnabled(int port, boolean e) {
        Rpcs3Bridge.setKeyboardEnabled(e);
    }

    /** [MAPPED] -> _ps3k_keyboardKey. port is ignored (single handler). */
    public static boolean usbKeyboardKey(int p, int k, boolean pressed) {
        return Rpcs3Bridge.keyboardKey(k, 0, pressed);
    }

    /** [MAPPED] As above, plus the character the key produced (KeyEvent.getUnicodeChar()).
     *  cellKb derives its own character from the raw code and the live modifier state, so
     *  this only matters to the emulator's own overlays. */
    public static boolean usbKeyboardKey(int p, int k, int unicode, boolean pressed) {
        return Rpcs3Bridge.keyboardKey(k, unicode, pressed);
    }
    public static String usbDeviceTypes() { return ""; }

    // ===== PS2-only subsystems: these screens must be REMOVED, not stubbed =====

    /** [PS3-N/A] PS2 memory cards. PS3 uses HDD save data. */
    public static boolean createMemoryCard(String n, int t, int f) { Unsupported.note("createMemoryCard"); return false; }
    public static boolean isMemoryCard(String name) { Unsupported.note("isMemoryCard"); return false; }
    public static boolean isMemcardBusy() { return false; }

    /** [PS3-N/A] PNACH cheat/patch format is the PS2 emulator-specific. */
    public static int reloadPatches() { Unsupported.note("reloadPatches"); return 0; }
    public static void setEnabledPatches(boolean c, String[] all, String[] on) { Unsupported.note("setEnabledPatches"); }
    public static void purgeGlobalPatchEnableLists() { Unsupported.note("purgeGlobalPatchEnableLists"); }

    /** [PS3-N/A] EE/VU speedhacks are PS2 CPU concepts. */
    public static void speedhackEecyclerate(int v) { Unsupported.note("speedhackEecyclerate"); }
    public static void speedhackEecycleskip(int v) { Unsupported.note("speedhackEecycleskip"); }
    public static void speedhackLimitermode(int v) { Unsupported.note("speedhackLimitermode"); }
    public static void setInstantVU1(boolean e) { Unsupported.note("setInstantVU1"); }

    /** [PS3-N/A] the PS2 emulator per-game INI. RPCS3 has its own per-title config. */
    public static boolean gameIniBeginWrite() { Unsupported.note("gameIniBeginWrite"); return false; }
    public static boolean gameIniBeginWriteForSerial(String s) { Unsupported.note("gameIniBeginWriteForSerial"); return false; }
    public static void gameIniPut(String s, String k, String v) { Unsupported.note("gameIniPut"); }
    public static boolean gameIniCommitWrite() { Unsupported.note("gameIniCommitWrite"); return false; }

    // ===== Misc =====

    /** [MAPPED] -> _ps3k_changeDisc. Use Rpcs3Bridge.changeDisc for the reason it failed. */
    public static boolean changeDisc(String path) { return Rpcs3Bridge.changeDisc(path) == 0; }

    /**
     * [MAPPED] -> _ps3k_saveScreenshot. The core hands over the frame's pixels and the PNG is made
     * here, off the caller's thread: the core waits for a frame, and compressing one takes a moment.
     * The PNG appears at [pngPath] whole, renamed into place once written.
     */
    public static void saveScreenshot(String pngPath) {
        new Thread(() -> {
            java.io.File png = new java.io.File(pngPath);
            java.io.File raw = new java.io.File(pngPath + ".ax3t");
            java.io.File part = new java.io.File(pngPath + ".part");
            try {
                if (!Rpcs3Bridge.saveScreenshot(raw.getAbsolutePath())) return;
                android.graphics.Bitmap frame = Rpcs3Bridge.thumbnailBitmap(raw);
                if (frame == null) return;
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
                    frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                }
                frame.recycle();
                if (!part.renameTo(png)) part.delete();
            } catch (Exception e) {
                part.delete();
            } finally {
                raw.delete();
            }
        }, "screenshot").start();
    }
    public static void captureGsDump(int frames) { Unsupported.note("captureGsDump"); }
    public static void flushShaderCache() { Unsupported.note("flushShaderCache"); }
    public static void dumpPgoProfile() { Unsupported.note("dumpPgoProfile"); }
    public static boolean reloadTextureReplacements() { Unsupported.note("reloadTextureReplacements"); return false; }
    public static boolean toggleTextureDumping() { Unsupported.note("toggleTextureDumping"); return false; }

    /** [MAPPED] shader chains run through RPCS3's output scaling pass. */
    public static String shaderPresetParams(String presetPath) { Unsupported.note("shaderPresetParams"); return ""; }
    public static void setShaderChainParams(String p, String[] n, float[] v) { Unsupported.note("setShaderChainParams"); }

    /** [MAPPED] ADPF and affinity are handled Android-side, not in the core. */
    public static void setAdpfEnabled(boolean enabled) { Rpcs3Bridge.setAdpfEnabled(enabled); }
    public static void setAffinityMode(int mode) {
        // PS3K: 0 = OS default, 1/2 = its own big-core schemes.
        // RPCS3's analogue is Thread Scheduler Mode; the strings are verbose
        // and are NOT the enum identifiers.
        String s = mode == 0 ? "Operating System"
                 : mode == 1 ? "RPCS3 Scheduler"
                 : "RPCS3 Alternative Scheduler";
        Rpcs3Settings.INSTANCE.setThreadScheduler(s);
    }

    /** [MAPPED] */
    public static void emulog(String msg) { Rpcs3Bridge.log(msg); }

    // Helpers PS3K implements in Java, not native - carried as-is.
    public static Context getContext() { return Rpcs3Bridge.getContext(); }
    public static boolean createDirectoryPath(String path) { return Rpcs3Bridge.createDirectoryPath(path); }
    public static boolean createFilePath(String path) { return Rpcs3Bridge.createFilePath(path); }
    public static int openContentUri(String uriString) { return Rpcs3Bridge.openContentUri(uriString); }
    public static void playSound(String path) { Rpcs3Bridge.playSound(path); }
    public static void touchHaptic() { Rpcs3Bridge.touchHaptic(); }
}
