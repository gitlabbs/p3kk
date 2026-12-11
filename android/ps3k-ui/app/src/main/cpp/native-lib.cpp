#include <EGL/egl.h>
#include <cstdint>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <algorithm>
#include <android/api-level.h>
#include <android/dlext.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <optional>
#include <string>
#include <string_view>
#include <sys/resource.h>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>
#include <vector>

#if defined(__aarch64__)
#endif

struct CoreApi {
  bool (*overlayPadData)(int port, int digital1, int digital2, int leftStickX,
                         int leftStickY, int rightStickX, int rightStickY);
  bool (*overlayPadPressure)(int port, const int *values, int count);
  bool (*keyboardKey)(int androidKeyCode, int unicode, bool pressed, bool repeat);
  bool (*initialize)(std::string_view rootDir, std::string_view user);
  void (*setSocInfo)(std::string_view socInfo);
  void (*setPrivateCacheDir)(std::string_view dir);
  void (*logPreviousExit)(std::string_view line);
  bool (*processCompilationQueue)(JNIEnv *env);
  bool (*startMainThreadProcessor)(JNIEnv *env);
  bool (*collectGameInfo)(JNIEnv *env, std::string_view rootDir,
                          long progressId);
  void (*shutdown)();
  int (*boot)(std::string_view path_);
  int (*getState)();
  void (*kill)();
  void (*resume)();
  void (*pause)();
  void (*setAppBackgrounded)(bool);
  void (*openHomeMenu)();
  void (*captureFrame)();
  bool (*dumpFrame)(int mode);
  bool (*saveScreenshot)(const char *path);
  std::string (*getTitleId)();
  std::string (*getTitle)();
  unsigned long long (*getFramePeriodNs)();
  unsigned long long (*getFrameWorkNs)();
  int (*getRsxThreadTid)();
  std::string (*getCurrentTrophyName)();
  bool (*surfaceEvent)(JNIEnv *env, jobject surface, jint event);
  void (*surfaceSizeChanged)(int width, int height);
  void (*setPadSensor)(int port, int x, int y, int z, int g);
  int (*getPadRumble)(int port);
  void (*setThermals)(float cpu, float gpu, float battery, bool show);
  void (*setRenderPosition)(bool portraitTop, int topInset);
  void (*setCardboardVr)(bool on, int size, int spacing, int vertical);
  void (*setPadDeviceClasses)(const int *classes, int count);
  bool (*usbDeviceEvent)(int fd, int vendorId, int productId, int event);
  bool (*installFw)(JNIEnv *env, int fd, long progressId);
  // Optional: background PPU cache build for an installed game, and the runtime compile-worker limit.
  bool (*compileGame)(JNIEnv *env, const char *path, long progressId);
  void (*setCompileWorkers)(int allowed, bool paused);
  bool (*isInstallableFile)(jint fd);
  jstring (*getDirInstallPath)(JNIEnv *env, jint fd);
  jstring (*probePkgInfo)(JNIEnv *env, jint fd);
  bool (*isRestartPending)();
  bool (*install)(JNIEnv *env, int fd, long progressId);
  bool (*extractPkgTo)(JNIEnv *env, int fd, long progressId, const char *dest);
  void (*installStorageBridge)(JNIEnv *env);
  void (*installSoundBridge)(JNIEnv *env);
  bool (*installKey)(JNIEnv *env, int fd, long progressId,
                     std::string_view gamePath);
  std::string (*systemInfo)();
  void (*loginUser)(std::string_view userId);
  void (*logAndroid)(const char *message);
  std::string (*getUser)();
  std::string (*settingsGet)(std::string_view path);
  bool (*settingsSet)(std::string_view path, std::string_view valueString);
  int (*getPlayCompileState)();
  int (*getBootFrames)();
  const char *(*rpcnGetConfig)();
  void (*rpcnSetConfig)(std::string_view host, std::string_view npid,
                        std::string_view password, std::string_view token);
  const char *(*rpcnAddFriend)(std::string_view npid);
  const char *(*rpcnRemoveFriend)(std::string_view npid);
  const char *(*rpcnGetFriends)();
  const char *(*rpcnFriendsSession)(bool open);
  const char *(*rpcnGetInvites)();
  const char *(*rpcnAcceptInvite)(uint64_t id);
  const char *(*rpcnDeclineInvite)(uint64_t id);
  const char *(*rpcnCreateAccount)(std::string_view npid, std::string_view password,
                                   std::string_view onlineName, std::string_view email);
  const char *(*rpcnResendToken)(std::string_view npid, std::string_view password);
  const char *(*rpcnSendResetToken)(std::string_view npid, std::string_view email);
  const char *(*rpcnResetPassword)(std::string_view npid, std::string_view token,
                                   std::string_view password);
  const char *(*rpcnTestLogin)();
  const char *(*rpcnSignIn)(std::string_view host, std::string_view npid,
                            std::string_view password, std::string_view token);
  const char *(*rpcnDeleteTrophies)();
  const char *(*rpcnAddHost)(std::string_view desc, std::string_view host);
  const char *(*rpcnDelHost)(std::string_view desc, std::string_view host);
  void (*rpcnResetHosts)();
  void (*rpcnSetIpv6)(bool enabled);
  const char *(*rpcnStatus)();
  bool (*rpcnSignedIn)();
  void (*setMicDevices)(std::string_view list);
  bool (*micTestStart)(std::string_view device);
  float (*micTestLevel)();
  void (*micTestStop)();
  const char *(*avatarList)();
  const char *(*avatarCurrent)();
  bool (*avatarImage)(std::string_view path, const uint8_t **data, size_t *size);
  bool (*avatarSelect)(std::string_view path);
  bool (*avatarUseImage)(const uint8_t *data, size_t size);
  const char *(*takeGameError)();
  void (*settingsBeginBatch)();
  void (*settingsEndBatch)();
  bool (*installSplitPkg)(JNIEnv *env, const int *fds, int count, long progressId);
  bool (*uninstallGame)(std::string_view path);
  std::string (*getVersion)();
  bool (*saveState)();
  bool (*loadState)(unsigned int index);
  bool (*hasState)(unsigned int index);
  // Numbered slots, distinct from the three above: those address RPCS3's rolling
  // history by age, these address a fixed slot. Resolved separately so an older
  // core without them degrades to the history rather than failing to load.
  bool (*saveStateToSlot)(unsigned int slot);
  bool (*loadStateFromSlot)(unsigned int slot);
  bool (*hasStateInSlot)(unsigned int slot);
  bool (*isStateSlotReadable)(unsigned int slot);
  bool (*deleteStateFromSlot)(unsigned int slot);
  std::string (*patchEngineVersion)();
  int (*patchesImport)(std::string_view content);
  int (*patchesWrite)(std::string_view file, std::string_view content);
  std::string (*patchesList)(std::string_view serial);
  std::string (*probeDiscInfo)(std::string_view isoPath, std::string_view iconOut);
  int (*changeDisc)(std::string_view path);
  int (*discSwapState)();
  std::string (*getDiscPlaylist)();
  std::string (*gameContentId)(std::string_view gamePath);
  bool (*patchSetEnabled)(std::string_view hash, std::string_view description,
                          std::string_view serial, std::string_view appVersion,
                          bool enabled);
};

struct CoreLibrary : CoreApi {
  void *handle = nullptr;

  CoreLibrary() = default;
  CoreLibrary(const CoreLibrary &) = delete;
  CoreLibrary(CoreLibrary &&other) { swap(other); }
  CoreLibrary &operator=(CoreLibrary &&other) {
    swap(other);
    return *this;
  }
  ~CoreLibrary() {
    if (handle) {
      ::dlclose(handle);
    }
  }

  void swap(CoreLibrary &other) noexcept {
    std::swap(handle, other.handle);
    std::swap(static_cast<CoreApi &>(*this), static_cast<CoreApi &>(other));
  }

  static std::optional<CoreLibrary> Open(const char *path) {
    void *handle = ::dlopen(path, RTLD_LOCAL | RTLD_NOW);
    if (handle == nullptr) {
      __android_log_print(ANDROID_LOG_ERROR, "PS3K-UI",
                          "Failed to open the core library at %s, error %s", path,
                          ::dlerror());
      return {};
    }

    CoreLibrary result;
    result.handle = handle;

    // clang-format off
    result.overlayPadData = reinterpret_cast<decltype(overlayPadData)>(dlsym(handle, "_ps3k_overlayPadData"));
    result.overlayPadPressure = reinterpret_cast<decltype(overlayPadPressure)>(dlsym(handle, "_ps3k_overlayPadPressure"));
    result.keyboardKey = reinterpret_cast<decltype(keyboardKey)>(dlsym(handle, "_ps3k_keyboardKey"));
    result.initialize = reinterpret_cast<decltype(initialize)>(dlsym(handle, "_ps3k_initialize"));
    result.setSocInfo = reinterpret_cast<decltype(setSocInfo)>(dlsym(handle, "_ps3k_setSocInfo"));
    result.setPrivateCacheDir = reinterpret_cast<decltype(setPrivateCacheDir)>(dlsym(handle, "_ps3k_setPrivateCacheDir"));
    result.logPreviousExit = reinterpret_cast<decltype(logPreviousExit)>(dlsym(handle, "_ps3k_logPreviousExit"));
    result.processCompilationQueue = reinterpret_cast<decltype(processCompilationQueue)>(dlsym(handle, "_ps3k_processCompilationQueue"));
    result.startMainThreadProcessor = reinterpret_cast<decltype(startMainThreadProcessor)>(dlsym(handle, "_ps3k_startMainThreadProcessor"));
    result.collectGameInfo = reinterpret_cast<decltype(collectGameInfo)>(dlsym(handle, "_ps3k_collectGameInfo"));
    result.shutdown = reinterpret_cast<decltype(shutdown)>(dlsym(handle, "_ps3k_shutdown"));
    result.boot = reinterpret_cast<decltype(boot)>(dlsym(handle, "_ps3k_boot"));
    result.getState = reinterpret_cast<decltype(getState)>(dlsym(handle, "_ps3k_getState"));
    result.kill = reinterpret_cast<decltype(kill)>(dlsym(handle, "_ps3k_kill"));
    result.resume = reinterpret_cast<decltype(resume)>(dlsym(handle, "_ps3k_resume"));
    result.pause = reinterpret_cast<decltype(pause)>(dlsym(handle, "_ps3k_pause"));
    result.setAppBackgrounded = reinterpret_cast<decltype(setAppBackgrounded)>(dlsym(handle, "_ps3k_setAppBackgrounded"));
    result.captureFrame = reinterpret_cast<decltype(captureFrame)>(dlsym(handle, "_ps3k_captureFrame"));
    result.dumpFrame = reinterpret_cast<decltype(dumpFrame)>(dlsym(handle, "_ps3k_dumpFrame"));
    result.saveScreenshot = reinterpret_cast<decltype(saveScreenshot)>(dlsym(handle, "_ps3k_saveScreenshot"));
    result.openHomeMenu = reinterpret_cast<decltype(openHomeMenu)>(dlsym(handle, "_ps3k_openHomeMenu"));
    result.getTitleId = reinterpret_cast<decltype(getTitleId)>(dlsym(handle, "_ps3k_getTitleId"));
    result.getTitle = reinterpret_cast<decltype(getTitle)>(dlsym(handle, "_ps3k_getTitle"));
    result.getFramePeriodNs = reinterpret_cast<decltype(getFramePeriodNs)>(dlsym(handle, "_ps3k_getFramePeriodNs"));
    result.getFrameWorkNs = reinterpret_cast<decltype(getFrameWorkNs)>(dlsym(handle, "_ps3k_getFrameWorkNs"));
    result.getRsxThreadTid = reinterpret_cast<decltype(getRsxThreadTid)>(dlsym(handle, "_ps3k_getRsxThreadTid"));
    result.getCurrentTrophyName = reinterpret_cast<decltype(getCurrentTrophyName)>(dlsym(handle, "_ps3k_getCurrentTrophyName"));
    result.surfaceEvent = reinterpret_cast<decltype(surfaceEvent)>(dlsym(handle, "_ps3k_surfaceEvent"));
    result.surfaceSizeChanged = reinterpret_cast<decltype(surfaceSizeChanged)>(dlsym(handle, "_ps3k_surfaceSizeChanged"));
    result.setPadSensor = reinterpret_cast<decltype(setPadSensor)>(dlsym(handle, "_ps3k_setPadSensor"));
    result.getPadRumble = reinterpret_cast<decltype(getPadRumble)>(dlsym(handle, "_ps3k_getPadRumble"));
    result.setThermals = reinterpret_cast<decltype(setThermals)>(dlsym(handle, "_ps3k_setThermals"));
    // Optional: a core built before this simply centres the image, as it always did.
    result.setRenderPosition = reinterpret_cast<decltype(setRenderPosition)>(dlsym(handle, "_ps3k_setRenderPosition"));
    result.setCardboardVr = reinterpret_cast<decltype(setCardboardVr)>(dlsym(handle, "_ps3k_setCardboardVr"));
    // Optional: a core without it reports every port as a standard pad, as it always did.
    result.setPadDeviceClasses = reinterpret_cast<decltype(setPadDeviceClasses)>(dlsym(handle, "_ps3k_setPadDeviceClasses"));
    result.usbDeviceEvent = reinterpret_cast<decltype(usbDeviceEvent)>(dlsym(handle, "_ps3k_usbDeviceEvent"));
    result.installFw = reinterpret_cast<decltype(installFw)>(dlsym(handle, "_ps3k_installFw"));
    result.compileGame = reinterpret_cast<decltype(compileGame)>(dlsym(handle, "_ps3k_compileGame"));
    result.setCompileWorkers = reinterpret_cast<decltype(setCompileWorkers)>(dlsym(handle, "_ps3k_setCompileWorkers"));
    result.isInstallableFile = reinterpret_cast<decltype(isInstallableFile)>(dlsym(handle, "_ps3k_isInstallableFile"));
    result.getDirInstallPath = reinterpret_cast<decltype(getDirInstallPath)>(dlsym(handle, "_ps3k_getDirInstallPath"));
    // Optional: a core predating the library listing uninstalled packages has no such
    // symbol, and the scan then skips .pkg files exactly as it always did.
    result.probePkgInfo = reinterpret_cast<decltype(probePkgInfo)>(dlsym(handle, "_ps3k_probePkgInfo"));
    // Optional: a core without it simply never reports a pending restart, which is
    // the behaviour the run loop had before this existed.
    result.isRestartPending = reinterpret_cast<decltype(isRestartPending)>(dlsym(handle, "_ps3k_isRestartPending"));
    result.install = reinterpret_cast<decltype(install)>(dlsym(handle, "_ps3k_install"));
    result.extractPkgTo = reinterpret_cast<decltype(extractPkgTo)>(dlsym(handle, "_ps3k_extractPkgTo"));
    // Optional: a core built before the storage bridge simply has no such symbol, and
    // the Kotlin side then keeps resolving picked folders to filesystem paths.
    result.installStorageBridge = reinterpret_cast<decltype(installStorageBridge)>(dlsym(handle, "_ps3k_installStorageBridge"));
    // Optional: a core without it simply stays silent, as it always has.
    result.installSoundBridge = reinterpret_cast<decltype(installSoundBridge)>(dlsym(handle, "_ps3k_installSoundBridge"));
    result.installKey = reinterpret_cast<decltype(installKey)>(dlsym(handle, "_ps3k_installKey"));
    result.systemInfo = reinterpret_cast<decltype(systemInfo)>(dlsym(handle, "_ps3k_systemInfo"));
    result.loginUser = reinterpret_cast<decltype(loginUser)>(dlsym(handle, "_ps3k_loginUser"));
    result.logAndroid = reinterpret_cast<decltype(logAndroid)>(dlsym(handle, "_ps3k_logAndroid"));
    result.getUser = reinterpret_cast<decltype(getUser)>(dlsym(handle, "_ps3k_getUser"));
    result.settingsGet = reinterpret_cast<decltype(settingsGet)>(dlsym(handle, "_ps3k_settingsGet"));
    // Optional like the frame-gen group above: a core predating RPCN support simply has no
    // such symbols, and the Kotlin side treats a null as "this build cannot do RPCN".
    result.rpcnGetConfig = reinterpret_cast<decltype(rpcnGetConfig)>(dlsym(handle, "_ps3k_rpcnGetConfig"));
    result.rpcnSetConfig = reinterpret_cast<decltype(rpcnSetConfig)>(dlsym(handle, "_ps3k_rpcnSetConfig"));
    result.rpcnAddFriend = reinterpret_cast<decltype(rpcnAddFriend)>(dlsym(handle, "_ps3k_rpcnAddFriend"));
    result.rpcnRemoveFriend = reinterpret_cast<decltype(rpcnRemoveFriend)>(dlsym(handle, "_ps3k_rpcnRemoveFriend"));
    result.rpcnGetFriends = reinterpret_cast<decltype(rpcnGetFriends)>(dlsym(handle, "_ps3k_rpcnGetFriends"));
    result.rpcnFriendsSession = reinterpret_cast<decltype(rpcnFriendsSession)>(dlsym(handle, "_ps3k_rpcnFriendsSession"));
    result.rpcnGetInvites = reinterpret_cast<decltype(rpcnGetInvites)>(dlsym(handle, "_ps3k_rpcnGetInvites"));
    result.rpcnAcceptInvite = reinterpret_cast<decltype(rpcnAcceptInvite)>(dlsym(handle, "_ps3k_rpcnAcceptInvite"));
    result.rpcnDeclineInvite = reinterpret_cast<decltype(rpcnDeclineInvite)>(dlsym(handle, "_ps3k_rpcnDeclineInvite"));
    result.rpcnCreateAccount = reinterpret_cast<decltype(rpcnCreateAccount)>(dlsym(handle, "_ps3k_rpcnCreateAccount"));
    result.rpcnResendToken = reinterpret_cast<decltype(rpcnResendToken)>(dlsym(handle, "_ps3k_rpcnResendToken"));
    result.rpcnSendResetToken = reinterpret_cast<decltype(rpcnSendResetToken)>(dlsym(handle, "_ps3k_rpcnSendResetToken"));
    result.rpcnResetPassword = reinterpret_cast<decltype(rpcnResetPassword)>(dlsym(handle, "_ps3k_rpcnResetPassword"));
    result.rpcnTestLogin = reinterpret_cast<decltype(rpcnTestLogin)>(dlsym(handle, "_ps3k_rpcnTestLogin"));
    result.rpcnSignIn = reinterpret_cast<decltype(rpcnSignIn)>(dlsym(handle, "_ps3k_rpcnSignIn"));
    result.rpcnDeleteTrophies = reinterpret_cast<decltype(rpcnDeleteTrophies)>(dlsym(handle, "_ps3k_rpcnDeleteTrophies"));
    result.rpcnAddHost = reinterpret_cast<decltype(rpcnAddHost)>(dlsym(handle, "_ps3k_rpcnAddHost"));
    result.rpcnDelHost = reinterpret_cast<decltype(rpcnDelHost)>(dlsym(handle, "_ps3k_rpcnDelHost"));
    result.rpcnResetHosts = reinterpret_cast<decltype(rpcnResetHosts)>(dlsym(handle, "_ps3k_rpcnResetHosts"));
    result.rpcnSetIpv6 = reinterpret_cast<decltype(rpcnSetIpv6)>(dlsym(handle, "_ps3k_rpcnSetIpv6"));
    result.rpcnStatus = reinterpret_cast<decltype(rpcnStatus)>(dlsym(handle, "_ps3k_rpcnStatus"));
    result.rpcnSignedIn = reinterpret_cast<decltype(rpcnSignedIn)>(dlsym(handle, "_ps3k_rpcnSignedIn"));
    result.setMicDevices = reinterpret_cast<decltype(setMicDevices)>(dlsym(handle, "_ps3k_setMicDevices"));
    result.micTestStart = reinterpret_cast<decltype(micTestStart)>(dlsym(handle, "_ps3k_micTestStart"));
    result.micTestLevel = reinterpret_cast<decltype(micTestLevel)>(dlsym(handle, "_ps3k_micTestLevel"));
    result.micTestStop = reinterpret_cast<decltype(micTestStop)>(dlsym(handle, "_ps3k_micTestStop"));
    result.avatarList = reinterpret_cast<decltype(avatarList)>(dlsym(handle, "_ps3k_avatarList"));
    result.avatarCurrent = reinterpret_cast<decltype(avatarCurrent)>(dlsym(handle, "_ps3k_avatarCurrent"));
    result.avatarImage = reinterpret_cast<decltype(avatarImage)>(dlsym(handle, "_ps3k_avatarImage"));
    result.avatarSelect = reinterpret_cast<decltype(avatarSelect)>(dlsym(handle, "_ps3k_avatarSelect"));
    result.avatarUseImage = reinterpret_cast<decltype(avatarUseImage)>(dlsym(handle, "_ps3k_avatarUseImage"));
    result.takeGameError = reinterpret_cast<decltype(takeGameError)>(dlsym(handle, "_ps3k_takeGameError"));
    result.settingsSet = reinterpret_cast<decltype(settingsSet)>(dlsym(handle, "_ps3k_settingsSet"));
    // Resolved without ensure(): a core built before frame generation existed simply has no such
    // symbol, and refusing to load it over a missing optional feature would be worse than the
    // feature being absent. The Kotlin side treats a null here as "unsupported".
    result.getPlayCompileState = reinterpret_cast<decltype(getPlayCompileState)>(dlsym(handle, "_ps3k_getPlayCompileState"));
    result.getBootFrames = reinterpret_cast<decltype(getBootFrames)>(dlsym(handle, "_ps3k_getBootFrames"));
    result.settingsBeginBatch = reinterpret_cast<decltype(settingsBeginBatch)>(dlsym(handle, "_ps3k_settingsBeginBatch"));
    result.settingsEndBatch = reinterpret_cast<decltype(settingsEndBatch)>(dlsym(handle, "_ps3k_settingsEndBatch"));
    result.installSplitPkg = reinterpret_cast<decltype(installSplitPkg)>(dlsym(handle, "_ps3k_installSplitPkg"));
    result.uninstallGame = reinterpret_cast<decltype(uninstallGame)>(dlsym(handle, "_ps3k_uninstallGame"));
    result.getVersion = reinterpret_cast<decltype(getVersion)>(dlsym(handle, "_ps3k_getVersion"));
    result.saveState = reinterpret_cast<decltype(saveState)>(dlsym(handle, "_ps3k_saveState"));
    result.loadState = reinterpret_cast<decltype(loadState)>(dlsym(handle, "_ps3k_loadState"));
    result.hasState = reinterpret_cast<decltype(hasState)>(dlsym(handle, "_ps3k_hasState"));
    result.saveStateToSlot = reinterpret_cast<decltype(saveStateToSlot)>(dlsym(handle, "_ps3k_saveStateToSlot"));
    result.loadStateFromSlot = reinterpret_cast<decltype(loadStateFromSlot)>(dlsym(handle, "_ps3k_loadStateFromSlot"));
    result.hasStateInSlot = reinterpret_cast<decltype(hasStateInSlot)>(dlsym(handle, "_ps3k_hasStateInSlot"));
    result.isStateSlotReadable = reinterpret_cast<decltype(isStateSlotReadable)>(dlsym(handle, "_ps3k_isStateSlotReadable"));
    result.deleteStateFromSlot = reinterpret_cast<decltype(deleteStateFromSlot)>(dlsym(handle, "_ps3k_deleteStateFromSlot"));
    result.patchEngineVersion = reinterpret_cast<decltype(patchEngineVersion)>(dlsym(handle, "_ps3k_patchEngineVersion"));
    result.patchesImport = reinterpret_cast<decltype(patchesImport)>(dlsym(handle, "_ps3k_patchesImport"));
    result.patchesWrite = reinterpret_cast<decltype(patchesWrite)>(dlsym(handle, "_ps3k_patchesWrite"));
    result.patchesList = reinterpret_cast<decltype(patchesList)>(dlsym(handle, "_ps3k_patchesList"));
    result.probeDiscInfo = reinterpret_cast<decltype(probeDiscInfo)>(dlsym(handle, "_ps3k_probeDiscInfo"));
    result.changeDisc = reinterpret_cast<decltype(changeDisc)>(dlsym(handle, "_ps3k_changeDisc"));
    result.discSwapState = reinterpret_cast<decltype(discSwapState)>(dlsym(handle, "_ps3k_discSwapState"));
    result.getDiscPlaylist = reinterpret_cast<decltype(getDiscPlaylist)>(dlsym(handle, "_ps3k_getDiscPlaylist"));
    result.gameContentId = reinterpret_cast<decltype(gameContentId)>(dlsym(handle, "_ps3k_gameContentId"));
    result.patchSetEnabled = reinterpret_cast<decltype(patchSetEnabled)>(dlsym(handle, "_ps3k_patchSetEnabled"));
    // clang-format on

    return result;
  }
};

static CoreLibrary coreLib;

static std::string unwrap(JNIEnv *env, jstring string) {
  auto resultBuffer = env->GetStringUTFChars(string, nullptr);
  std::string result(resultBuffer);
  env->ReleaseStringUTFChars(string, resultBuffer);
  return result;
}
static jstring wrap(JNIEnv *env, const std::string &string) {
  return env->NewStringUTF(string.c_str());
}
static jstring wrap(JNIEnv *env, const char *string) {
  return env->NewStringUTF(string);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_openLibrary(JNIEnv *env, jobject, jstring path) {
  if (auto library = CoreLibrary::Open(unwrap(env, path).c_str())) {
    coreLib = std::move(*library);
    return true;
  }

  return false;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getLibraryVersion(JNIEnv *env, jobject, jstring path) {
  if (auto library = CoreLibrary::Open(unwrap(env, path).c_str())) {
    if (auto getVersion = library->getVersion) {
      return wrap(env, getVersion());
    }
  }

  return {};
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_overlayPadData(
    JNIEnv *, jobject, jint port, jint digital1, jint digital2, jint leftStickX,
    jint leftStickY, jint rightStickX, jint rightStickY) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.overlayPadData == nullptr) {
      return false;
  }

  return coreLib.overlayPadData(port, digital1, digital2, leftStickX,
                                 leftStickY, rightStickX, rightStickY);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_overlayPadPressure(
    JNIEnv *env, jobject, jint port, jintArray values) {
  // Absent on a core older than this export: the pad still works, every button
  // is just digital, which is the behaviour that shipped before it existed.
  if (coreLib.overlayPadPressure == nullptr || values == nullptr) {
    return false;
  }

  const jsize count = env->GetArrayLength(values);
  if (count <= 0) {
    return false;
  }

  // Critical rather than a copy: this runs on every input event that moves a
  // trigger, and the callee only reads the values before returning.
  auto *elems = static_cast<jint *>(env->GetPrimitiveArrayCritical(values, nullptr));
  if (elems == nullptr) {
    return false;
  }

  static_assert(sizeof(jint) == sizeof(int),
                "jint and int must match for the pressure array to be passed through");
  const bool ok = coreLib.overlayPadPressure(
      port, reinterpret_cast<const int *>(elems), static_cast<int>(count));

  env->ReleasePrimitiveArrayCritical(values, elems, JNI_ABORT);
  return ok;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_keyboardKey(
    JNIEnv *, jobject, jint androidKeyCode, jint unicode, jboolean pressed,
    jboolean repeat) {
  // Absent on a core older than this export. Returning false is right either
  // way: it means "nothing consumed this key", which is also what an emulator
  // with no keyboard attached reports.
  if (coreLib.keyboardKey == nullptr) {
    return false;
  }

  return coreLib.keyboardKey(androidKeyCode, unicode, pressed == JNI_TRUE,
                              repeat == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_initialize(
    JNIEnv *env, jobject, jstring rootDir, jstring user, jstring socInfo) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.initialize == nullptr) {
      return false;
  }

  // Before initialize(), which is where the core assembles its startup log.
  // Null on cores older than this export; the SoC line then reads "unknown".
  if (coreLib.setSocInfo != nullptr) {
      coreLib.setSocInfo(unwrap(env, socInfo));
  }

  return coreLib.initialize(unwrap(env, rootDir), unwrap(env, user));
}

// Before initialize(): the app's private cache folder, where the SPU object cache lives. Null on
// cores older than this export, which keep that cache beside the game's other caches.
extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_setPrivateCacheDir(JNIEnv *env, jobject, jstring dir) {
  if (coreLib.setPrivateCacheDir != nullptr) {
    coreLib.setPrivateCacheDir(unwrap(env, dir));
  }
}

// After initialize(), once the core's log file is open. Null on cores older than this export.
extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_logPreviousExit(JNIEnv *env, jobject, jstring line) {
  if (coreLib.logPreviousExit != nullptr) {
    coreLib.logPreviousExit(unwrap(env, line));
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_processCompilationQueue(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.processCompilationQueue == nullptr) {
      return false;
  }

  return coreLib.processCompilationQueue(env);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_startMainThreadProcessor(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.startMainThreadProcessor == nullptr) {
      return false;
  }

  return coreLib.startMainThreadProcessor(env);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_collectGameInfo(
    JNIEnv *env, jobject, jstring jrootDir, jlong progressId) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.collectGameInfo == nullptr) {
      return false;
  }

  return coreLib.collectGameInfo(env, unwrap(env, jrootDir), progressId);
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_shutdown(JNIEnv *env,
                                                                jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.shutdown == nullptr) {
      return;
  }

  return coreLib.shutdown();
}

extern "C" JNIEXPORT jint JNICALL Java_com_ps3k_bridge_core_PS3K_boot(JNIEnv *env,
                                                            jobject,
                                                            jstring jpath) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.boot == nullptr) {
      return 0;
  }

  return coreLib.boot(unwrap(env, jpath));
}

extern "C" JNIEXPORT jint JNICALL Java_com_ps3k_bridge_core_PS3K_getState(JNIEnv *env,
                                                                jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.getState == nullptr) {
      return 0;
  }

  return coreLib.getState();
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_kill(JNIEnv *env,
                                                            jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.kill == nullptr) {
      return;
  }

  return coreLib.kill();
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_resume(JNIEnv *env,
                                                              jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.resume == nullptr) {
      return;
  }

  return coreLib.resume();
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_pause(JNIEnv *env,
                                                             jobject) {
  // Same null guard as resume: the core is dlopen()ed separately and may not be
  // up yet. A missing symbol also means an older core, so an app built against
  // this cannot assume the export is there.
  if (coreLib.pause == nullptr) {
      return;
  }

  return coreLib.pause();
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setAppBackgrounded(JNIEnv *env,
                                                                          jobject,
                                                                          jboolean backgrounded) {
  // Same null guard as pause: the core may not be loaded yet, and an older core lacks the export.
  if (coreLib.setAppBackgrounded == nullptr) {
      return;
  }

  coreLib.setAppBackgrounded(backgrounded == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_openHomeMenu(JNIEnv *env,
                                                                    jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.openHomeMenu == nullptr) {
      return;
  }

  return coreLib.openHomeMenu();
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_captureFrame(JNIEnv *env,
                                                                    jobject) {
  if (coreLib.captureFrame == nullptr) {
      return;
  }

  return coreLib.captureFrame();
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_saveScreenshot(JNIEnv *env,
                                                                    jobject, jstring path) {
  if (coreLib.saveScreenshot == nullptr || path == nullptr) {
      return false;
  }

  return coreLib.saveScreenshot(unwrap(env, path).c_str());
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_dumpFrame(JNIEnv *env,
                                                                    jobject, jint mode) {
  if (coreLib.dumpFrame == nullptr) {
      return false;
  }

  return coreLib.dumpFrame(mode);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getTitleId(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.getTitleId == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.getTitleId());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getTitle(JNIEnv *env, jobject) {
  // Same as getTitleId: the core may not be loaded yet.
  if (coreLib.getTitle == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.getTitle());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getCurrentTrophyName(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  //
  // Also null on an OLDER core that predates this export, since it is resolved
  // by dlsym: the frontend must treat null as "unknown", not as "no trophies".
  if (coreLib.getCurrentTrophyName == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.getCurrentTrophyName());
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_surfaceEvent(
    JNIEnv *env, jobject, jobject surface, jint event) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.surfaceEvent == nullptr) {
      return false;
  }

  return coreLib.surfaceEvent(env, surface, event);
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setPadSensor(
    JNIEnv *, jobject, jint port, jint x, jint y, jint z, jint g) {
  if (coreLib.setPadSensor == nullptr) {
      return;
  }

  coreLib.setPadSensor(port, x, y, z, g);
}

extern "C" JNIEXPORT jint JNICALL Java_com_ps3k_bridge_core_PS3K_getPadRumble(
    JNIEnv *, jobject, jint port) {
  if (coreLib.getPadRumble == nullptr) {
      return 0;
  }

  return coreLib.getPadRumble(port);
}

// Device temperatures for the perf overlay. Discovery is the app's job -- Android exposes no
// supported API for SoC temperatures, so it reads the thermal sysfs, whose zone naming and units
// are vendor-specific -- and this only carries the result across.
extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setThermals(
    JNIEnv *, jobject, jfloat cpu, jfloat gpu, jfloat battery, jboolean show) {
  if (coreLib.setThermals == nullptr) {
    return;
  }

  coreLib.setThermals(cpu, gpu, battery, show == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setRenderPosition(
    JNIEnv *, jobject, jboolean portraitTop, jint topInset) {
  if (coreLib.setRenderPosition == nullptr) {
    return;
  }

  coreLib.setRenderPosition(portraitTop == JNI_TRUE, topInset);
}

// Cardboard VR: the picture twice, side by side (android/src/ps3k-core.cpp, _ps3k_setCardboardVr).
extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setCardboardVr(
    JNIEnv *, jobject, jboolean on, jint size, jint spacing, jint vertical) {
  if (coreLib.setCardboardVr == nullptr) {
    return;
  }

  coreLib.setCardboardVr(on == JNI_TRUE, size, spacing, vertical);
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setPadDeviceClasses(
    JNIEnv *env, jobject, jintArray classes) {
  if (coreLib.setPadDeviceClasses == nullptr || classes == nullptr) {
    return;
  }

  const jsize count = env->GetArrayLength(classes);

  if (count <= 0) {
    return;
  }

  std::vector<int> values(static_cast<size_t>(count));
  env->GetIntArrayRegion(classes, 0, count, values.data());
  coreLib.setPadDeviceClasses(values.data(), static_cast<int>(count));
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_surfaceSizeChanged(
    JNIEnv *, jobject, jint width, jint height) {
  if (coreLib.surfaceSizeChanged == nullptr) {
      return;
  }

  coreLib.surfaceSizeChanged(width, height);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_usbDeviceEvent(
    JNIEnv *env, jobject, jint fd, jint vendorId, jint productId, jint event) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.usbDeviceEvent == nullptr) {
      return false;
  }

  return coreLib.usbDeviceEvent(fd, vendorId, productId, event);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_installFw(
    JNIEnv *env, jobject, jint fd, jlong progressId) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.installFw == nullptr) {
      return false;
  }

  return coreLib.installFw(env, fd, progressId);
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_compileGame(
    JNIEnv *env, jobject, jstring jpath, jlong progressId) {
  if (coreLib.compileGame == nullptr || jpath == nullptr) {
    return false;
  }

  const char *path = env->GetStringUTFChars(jpath, nullptr);
  if (path == nullptr) {
    return false;
  }

  const bool queued = coreLib.compileGame(env, path, progressId);
  env->ReleaseStringUTFChars(jpath, path);
  return queued;
}

extern "C" JNIEXPORT void JNICALL Java_com_ps3k_bridge_core_PS3K_setCompileWorkers(
    JNIEnv *, jobject, jint allowed, jboolean paused) {
  if (coreLib.setCompileWorkers != nullptr) {
    coreLib.setCompileWorkers(allowed, paused == JNI_TRUE);
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_isInstallableFile(JNIEnv *env, jobject, jint fd) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.isInstallableFile == nullptr) {
      return false;
  }

  return coreLib.isInstallableFile(fd);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getDirInstallPath(JNIEnv *env, jobject, jint fd) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.getDirInstallPath == nullptr) {
      return nullptr;
  }

  return coreLib.getDirInstallPath(env, fd);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_install(JNIEnv *env, jobject, jint fd, jlong progressId) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.install == nullptr) {
      return false;
  }

  return coreLib.install(env, fd, progressId);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_isRestartPending(JNIEnv *, jobject) {
  return coreLib.isRestartPending != nullptr && coreLib.isRestartPending();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_probePkgInfo(JNIEnv *env, jobject, jint fd) {
  if (coreLib.probePkgInfo == nullptr) {
    return nullptr;
  }

  return coreLib.probePkgInfo(env, fd);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_installSoundBridge(JNIEnv *env, jobject) {
  if (coreLib.installSoundBridge == nullptr) {
    return false;
  }

  coreLib.installSoundBridge(env);
  return true;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_installStorageBridge(JNIEnv *env, jobject) {
  if (coreLib.installStorageBridge == nullptr) {
    return false;
  }

  coreLib.installStorageBridge(env);
  return true;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_extractPkgTo(JNIEnv *env, jobject, jint fd, jlong progressId,
                                  jstring dest) {
  if (coreLib.extractPkgTo == nullptr || dest == nullptr) {
    return false;
  }

  const char *destChars = env->GetStringUTFChars(dest, nullptr);
  if (destChars == nullptr) {
    return false;
  }

  const bool ok = coreLib.extractPkgTo(env, fd, progressId, destChars);
  env->ReleaseStringUTFChars(dest, destChars);
  return ok;
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_installKey(
    JNIEnv *env, jobject, jint fd, jlong progressId, jstring gamePath) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.installKey == nullptr) {
      return false;
  }

  return coreLib.installKey(env, fd, progressId, unwrap(env, gamePath));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_systemInfo(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.systemInfo == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.systemInfo());
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_logAndroid(JNIEnv *env, jobject, jstring message) {
  // Silent when the core is not open yet, like every other entry point here. A diagnostic that
  // crashed the app for being early would be worse than one that is missing.
  if (coreLib.logAndroid == nullptr || message == nullptr) {
    return;
  }

  coreLib.logAndroid(unwrap(env, message).c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_loginUser(JNIEnv *env, jobject, jstring user_id) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.loginUser == nullptr) {
      return;
  }

  return coreLib.loginUser(unwrap(env, user_id));
}

extern "C" JNIEXPORT jstring JNICALL Java_com_ps3k_bridge_core_PS3K_getUser(JNIEnv *env,
                                                                  jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.getUser == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.getUser());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_settingsGet(JNIEnv *env, jobject, jstring jpath) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.settingsGet == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.settingsGet(unwrap(env, jpath)));
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_settingsSet(
    JNIEnv *env, jobject, jstring jpath, jstring jvalue) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.settingsSet == nullptr) {
      return false;
  }

  return coreLib.settingsSet(unwrap(env, jpath), unwrap(env, jvalue));
}

// Defer the config file write until endBatch. Null-safe like the rest: an older core
// .so simply has no such symbol, and every settingsSet then saves as it always did.
extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_settingsBeginBatch(JNIEnv *, jobject) {
  if (coreLib.settingsBeginBatch != nullptr) {
    coreLib.settingsBeginBatch();
  }
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_settingsEndBatch(JNIEnv *, jobject) {
  if (coreLib.settingsEndBatch != nullptr) {
    coreLib.settingsEndBatch();
  }
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_ps3k_bridge_core_PS3K_installSplitPkg(
    JNIEnv *env, jobject, jintArray jfds, jlong progressId) {
  if (coreLib.installSplitPkg == nullptr || jfds == nullptr) {
    return false;
  }

  const jsize count = env->GetArrayLength(jfds);
  if (count <= 0) {
    return false;
  }

  // Copy out rather than pinning: the install blocks for minutes, and holding a
  // critical/pinned array across that would fight the GC the whole time.
  std::vector<int> fds(static_cast<std::size_t>(count));
  env->GetIntArrayRegion(jfds, 0, count, reinterpret_cast<jint *>(fds.data()));

  return coreLib.installSplitPkg(env, fds.data(), static_cast<int>(count),
                                  static_cast<long>(progressId));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_uninstallGame(JNIEnv *env, jobject, jstring jpath) {
  if (coreLib.uninstallGame == nullptr) {
    return false;
  }

  return coreLib.uninstallGame(unwrap(env, jpath));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getVersion(JNIEnv *env, jobject) {
  // The core is dlopen()ed separately and may not be up yet -- during
  // onboarding, or if it failed to load. Calling through a null pointer
  // is an instant SIGSEGV, so fail the call instead.
  if (coreLib.getVersion == nullptr) {
      return nullptr;
  }

  return wrap(env, coreLib.getVersion());
}

// ---------------------------------------------------------------------------
// Save states
//
// Each is null-checked against the resolved core rather than assumed present,
// so an older core .so degrades to "returns false" instead of jumping through a
// null pointer.
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_saveState(JNIEnv *, jobject) {
  if (coreLib.saveState == nullptr) {
    return false;
  }

  return coreLib.saveState();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_loadState(JNIEnv *, jobject, jint index) {
  if (coreLib.loadState == nullptr || index < 0) {
    return false;
  }

  return coreLib.loadState(static_cast<unsigned int>(index));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_hasState(JNIEnv *, jobject, jint index) {
  if (coreLib.hasState == nullptr || index < 0) {
    return false;
  }

  return coreLib.hasState(static_cast<unsigned int>(index));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_saveStateToSlot(JNIEnv *, jobject, jint slot) {
  if (coreLib.saveStateToSlot == nullptr || slot < 0) {
    return false;
  }

  return coreLib.saveStateToSlot(static_cast<unsigned int>(slot));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_loadStateFromSlot(JNIEnv *, jobject, jint slot) {
  if (coreLib.loadStateFromSlot == nullptr || slot < 0) {
    return false;
  }

  return coreLib.loadStateFromSlot(static_cast<unsigned int>(slot));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_hasStateInSlot(JNIEnv *, jobject, jint slot) {
  if (coreLib.hasStateInSlot == nullptr || slot < 0) {
    return false;
  }

  return coreLib.hasStateInSlot(static_cast<unsigned int>(slot));
}

// Readable unless the core says otherwise: a core too old to answer must not make every
// slot look like it holds a state from another version.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_isStateSlotReadable(JNIEnv *, jobject, jint slot) {
  if (coreLib.isStateSlotReadable == nullptr || slot < 0) {
    return true;
  }

  return coreLib.isStateSlotReadable(static_cast<unsigned int>(slot));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_deleteStateFromSlot(JNIEnv *, jobject, jint slot) {
  if (coreLib.deleteStateFromSlot == nullptr || slot < 0) {
    return false;
  }

  return coreLib.deleteStateFromSlot(static_cast<unsigned int>(slot));
}

// ---------------------------------------------------------------------------
// Patches
// ---------------------------------------------------------------------------

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_patchEngineVersion(JNIEnv *env, jobject) {
  // Empty rather than a guessed version: the caller asks precisely because it
  // must not name a schema version of its own.
  if (coreLib.patchEngineVersion == nullptr) {
    return wrap(env, "");
  }

  return wrap(env, coreLib.patchEngineVersion());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_patchesImport(JNIEnv *env, jobject, jstring jcontent) {
  if (coreLib.patchesImport == nullptr) {
    return -1;
  }

  return coreLib.patchesImport(unwrap(env, jcontent));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_patchesWrite(JNIEnv *env, jobject, jstring jfile,
                                  jstring jcontent) {
  if (coreLib.patchesWrite == nullptr) {
    return -1;
  }

  return coreLib.patchesWrite(unwrap(env, jfile), unwrap(env, jcontent));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_probeDiscInfo(JNIEnv *env, jobject, jstring jpath,
                                   jstring jicon) {
  if (coreLib.probeDiscInfo == nullptr) {
    return wrap(env, "{}");
  }
  return wrap(env, coreLib.probeDiscInfo(unwrap(env, jpath), unwrap(env, jicon)));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_changeDisc(JNIEnv *env, jobject, jstring jpath) {
  if (coreLib.changeDisc == nullptr) {
    return 1;
  }
  return coreLib.changeDisc(unwrap(env, jpath));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_discSwapState(JNIEnv *, jobject) {
  if (coreLib.discSwapState == nullptr) {
    return 0;
  }
  return coreLib.discSwapState();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_gameContentId(JNIEnv *env, jobject, jstring jpath) {
  if (coreLib.gameContentId == nullptr) {
    return wrap(env, "");
  }
  return wrap(env, coreLib.gameContentId(unwrap(env, jpath)));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_getDiscPlaylist(JNIEnv *env, jobject) {
  if (coreLib.getDiscPlaylist == nullptr) {
    return wrap(env, "{}");
  }
  return wrap(env, coreLib.getDiscPlaylist());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_patchesList(JNIEnv *env, jobject, jstring jserial) {
  if (coreLib.patchesList == nullptr) {
    return wrap(env, "[]");
  }

  return wrap(env, coreLib.patchesList(unwrap(env, jserial)));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_patchSetEnabled(JNIEnv *env, jobject, jstring jhash,
                                     jstring jdescription, jstring jserial,
                                     jstring jappVersion, jboolean enabled) {
  if (coreLib.patchSetEnabled == nullptr) {
    return false;
  }

  return coreLib.patchSetEnabled(unwrap(env, jhash), unwrap(env, jdescription),
                                  unwrap(env, jserial),
                                  unwrap(env, jappVersion), enabled);
}

// ADPF telemetry. All three return 0 when unmeasured or on a core too old to export them,
// and the Kotlin side treats 0 as "skip this update" rather than feeding the OS a bogus hint.
extern "C" JNIEXPORT jlong JNICALL
Java_com_ps3k_bridge_core_PS3K_getFramePeriodNs(JNIEnv *, jobject) {
  if (coreLib.getFramePeriodNs == nullptr) {
    return 0;
  }
  return static_cast<jlong>(coreLib.getFramePeriodNs());
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_ps3k_bridge_core_PS3K_getFrameWorkNs(JNIEnv *, jobject) {
  if (coreLib.getFrameWorkNs == nullptr) {
    return 0;
  }
  return static_cast<jlong>(coreLib.getFrameWorkNs());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_getRsxThreadTid(JNIEnv *, jobject) {
  if (coreLib.getRsxThreadTid == nullptr) {
    return 0;
  }
  return static_cast<jint>(coreLib.getRsxThreadTid());
}

// 0 while nothing compiles during play, else 1 + the PPU modules compiled so far in this stretch.
// A core without the symbol reports nothing.
extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_getBootFrames(JNIEnv *, jobject) {
  return coreLib.getBootFrames ? coreLib.getBootFrames() : 1000;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ps3k_bridge_core_PS3K_getPlayCompileState(JNIEnv *, jobject) {
  return coreLib.getPlayCompileState ? coreLib.getPlayCompileState() : 0;
}

// ---- RPCN ----
//
// Every one of these blocks on the network; the Kotlin side calls them off the UI thread.
// A null pointer means the core predates RPCN support, which is reported as a message
// rather than a crash so an old core degrades to "unavailable" instead of taking the app
// down.

static jstring rpcn_unavailable(JNIEnv *env) {
  return env->NewStringUTF("This build of the emulator core has no RPCN support.");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnGetConfig(JNIEnv *env, jobject) {
  if (!coreLib.rpcnGetConfig) return env->NewStringUTF("");
  const char *json = coreLib.rpcnGetConfig();
  return env->NewStringUTF(json ? json : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnStatus(JNIEnv *env, jobject) {
  if (!coreLib.rpcnStatus) return env->NewStringUTF("");
  const char *json = coreLib.rpcnStatus();
  return env->NewStringUTF(json ? json : "");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnSignedIn(JNIEnv *, jobject) {
  if (!coreLib.rpcnSignedIn) return JNI_FALSE;
  return coreLib.rpcnSignedIn() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_setMicDevices(JNIEnv *env, jobject, jstring list) {
  if (!coreLib.setMicDevices) return;

  const char *c = list ? env->GetStringUTFChars(list, nullptr) : nullptr;
  const std::string value = c ? c : "";
  if (c) env->ReleaseStringUTFChars(list, c);

  coreLib.setMicDevices(value);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_micTestStart(JNIEnv *env, jobject, jstring device) {
  if (!coreLib.micTestStart) return JNI_FALSE;

  const char *c = device ? env->GetStringUTFChars(device, nullptr) : nullptr;
  const std::string value = c ? c : "";
  if (c) env->ReleaseStringUTFChars(device, c);

  return coreLib.micTestStart(value) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_ps3k_bridge_core_PS3K_micTestLevel(JNIEnv *, jobject) {
  return coreLib.micTestLevel ? coreLib.micTestLevel() : -1.0f;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_micTestStop(JNIEnv *, jobject) {
  if (coreLib.micTestStop) coreLib.micTestStop();
}

static std::string jstring_to_string(JNIEnv *env, jstring value) {
  const char *c = value ? env->GetStringUTFChars(value, nullptr) : nullptr;
  std::string result = c ? c : "";
  if (c) env->ReleaseStringUTFChars(value, c);
  return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_avatarList(JNIEnv *env, jobject) {
  if (!coreLib.avatarList) return env->NewStringUTF("");
  const char *json = coreLib.avatarList();
  return env->NewStringUTF(json ? json : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_avatarCurrent(JNIEnv *env, jobject) {
  if (!coreLib.avatarCurrent) return env->NewStringUTF("");
  const char *path = coreLib.avatarCurrent();
  return env->NewStringUTF(path ? path : "");
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ps3k_bridge_core_PS3K_avatarImage(JNIEnv *env, jobject, jstring path) {
  const uint8_t *data = nullptr;
  size_t size = 0;
  if (!coreLib.avatarImage || !coreLib.avatarImage(jstring_to_string(env, path), &data, &size)) return nullptr;
  jbyteArray out = env->NewByteArray(static_cast<jsize>(size));
  if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(data));
  return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_avatarSelect(JNIEnv *env, jobject, jstring path) {
  if (!coreLib.avatarSelect) return JNI_FALSE;
  return coreLib.avatarSelect(jstring_to_string(env, path)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ps3k_bridge_core_PS3K_avatarUseImage(JNIEnv *env, jobject, jbyteArray png) {
  if (!coreLib.avatarUseImage || !png) return JNI_FALSE;
  std::vector<uint8_t> bytes(static_cast<size_t>(env->GetArrayLength(png)));
  env->GetByteArrayRegion(png, 0, static_cast<jsize>(bytes.size()), reinterpret_cast<jbyte *>(bytes.data()));
  return coreLib.avatarUseImage(bytes.data(), bytes.size()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_takeGameError(JNIEnv *env, jobject) {
  const char *reason = coreLib.takeGameError ? coreLib.takeGameError() : nullptr;
  return env->NewStringUTF(reason ? reason : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnAddHost(JNIEnv *env, jobject, jstring desc, jstring host) {
  if (!coreLib.rpcnAddHost) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string d = str(desc), h = str(host);
  const char *msg = coreLib.rpcnAddHost(d, h);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnDelHost(JNIEnv *env, jobject, jstring desc, jstring host) {
  if (!coreLib.rpcnDelHost) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string d = str(desc), h = str(host);
  const char *msg = coreLib.rpcnDelHost(d, h);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnResetHosts(JNIEnv *, jobject) {
  if (coreLib.rpcnResetHosts) coreLib.rpcnResetHosts();
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnSetIpv6(JNIEnv *, jobject, jboolean enabled) {
  if (coreLib.rpcnSetIpv6) coreLib.rpcnSetIpv6(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnSetConfig(JNIEnv *env, jobject, jstring host, jstring npid,
                                   jstring password, jstring token) {
  if (!coreLib.rpcnSetConfig) return;

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string h = str(host), n = str(npid), p = str(password), t = str(token);
  coreLib.rpcnSetConfig(h, n, p, t);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnAddFriend(JNIEnv *env, jobject, jstring npid) {
  if (!coreLib.rpcnAddFriend) return rpcn_unavailable(env);

  const char *c = npid ? env->GetStringUTFChars(npid, nullptr) : nullptr;
  const std::string name = c ? c : "";
  if (c) env->ReleaseStringUTFChars(npid, c);

  const char *msg = coreLib.rpcnAddFriend(name);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnRemoveFriend(JNIEnv *env, jobject, jstring npid) {
  if (!coreLib.rpcnRemoveFriend) return rpcn_unavailable(env);

  const char *c = npid ? env->GetStringUTFChars(npid, nullptr) : nullptr;
  const std::string name = c ? c : "";
  if (c) env->ReleaseStringUTFChars(npid, c);

  const char *msg = coreLib.rpcnRemoveFriend(name);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnGetFriends(JNIEnv *env, jobject) {
  if (!coreLib.rpcnGetFriends) return env->NewStringUTF("{}");

  const char *msg = coreLib.rpcnGetFriends();
  return env->NewStringUTF(msg ? msg : "{}");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnGetInvites(JNIEnv *env, jobject) {
  if (!coreLib.rpcnGetInvites) return env->NewStringUTF("[]");

  const char *msg = coreLib.rpcnGetInvites();
  return env->NewStringUTF(msg ? msg : "[]");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnAcceptInvite(JNIEnv *env, jobject, jlong id) {
  if (!coreLib.rpcnAcceptInvite) return rpcn_unavailable(env);

  const char *msg = coreLib.rpcnAcceptInvite(static_cast<uint64_t>(id));
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnDeclineInvite(JNIEnv *env, jobject, jlong id) {
  if (!coreLib.rpcnDeclineInvite) return rpcn_unavailable(env);

  const char *msg = coreLib.rpcnDeclineInvite(static_cast<uint64_t>(id));
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnFriendsSession(JNIEnv *env, jobject, jboolean open) {
  if (!coreLib.rpcnFriendsSession) return rpcn_unavailable(env);

  const char *msg = coreLib.rpcnFriendsSession(open == JNI_TRUE);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnCreateAccount(JNIEnv *env, jobject, jstring npid,
                                       jstring password, jstring onlineName,
                                       jstring email) {
  if (!coreLib.rpcnCreateAccount) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string n = str(npid), p = str(password), o = str(onlineName), e = str(email);
  const char *msg = coreLib.rpcnCreateAccount(n, p, o, e);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnResendToken(JNIEnv *env, jobject, jstring npid,
                                     jstring password) {
  if (!coreLib.rpcnResendToken) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string n = str(npid), p = str(password);
  const char *msg = coreLib.rpcnResendToken(n, p);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnSendResetToken(JNIEnv *env, jobject, jstring npid,
                                        jstring email) {
  if (!coreLib.rpcnSendResetToken) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string n = str(npid), e = str(email);
  const char *msg = coreLib.rpcnSendResetToken(n, e);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnResetPassword(JNIEnv *env, jobject, jstring npid, jstring token,
                                       jstring password) {
  if (!coreLib.rpcnResetPassword) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string n = str(npid), t = str(token), p = str(password);
  const char *msg = coreLib.rpcnResetPassword(n, t, p);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnSignIn(JNIEnv *env, jobject, jstring host, jstring npid, jstring password,
                                jstring token) {
  if (!coreLib.rpcnSignIn) return rpcn_unavailable(env);

  auto str = [&](jstring s) -> std::string {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
  };

  const std::string h = str(host), n = str(npid), p = str(password), t = str(token);
  const char *msg = coreLib.rpcnSignIn(h, n, p, t);
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnTestLogin(JNIEnv *env, jobject) {
  if (!coreLib.rpcnTestLogin) return rpcn_unavailable(env);
  const char *msg = coreLib.rpcnTestLogin();
  return env->NewStringUTF(msg ? msg : "");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ps3k_bridge_core_PS3K_rpcnDeleteTrophies(JNIEnv *env, jobject) {
  if (!coreLib.rpcnDeleteTrophies) return rpcn_unavailable(env);
  const char *msg = coreLib.rpcnDeleteTrophies();
  return env->NewStringUTF(msg ? msg : "");
}
