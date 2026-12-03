/*
 * PulseDeck Companion - Lightweight Linux Vulkan FPS & 1% Low Implicit Layer
 * Zero external Vulkan header dependencies; uses Khronos Loader-Layer Interface v2.
 */

#define _POSIX_C_SOURCE 200809L

#include <ctype.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define VK_SUCCESS 0
#define VK_ERROR_INITIALIZATION_FAILED (-3)
#define VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO 47
#define VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO 48
#define VK_LAYER_LINK_INFO 0
#define LAYER_NEGOTIATE_INTERFACE_STRUCT 1

#define MAX_DISPATCH_ENTRIES 64
#define FRAMETIME_CAP 512
#define HISTORY_LEN 120
#define WRITE_INTERVAL_NS 200000000LL

typedef int32_t VkResult;
typedef void (*PFN_vkVoidFunction)(void);
typedef PFN_vkVoidFunction (*PFN_vkGetInstanceProcAddr)(void *instance, const char *pName);
typedef PFN_vkVoidFunction (*PFN_vkGetDeviceProcAddr)(void *device, const char *pName);
typedef PFN_vkVoidFunction (*PFN_GetPhysicalDeviceProcAddr)(void *instance, const char *pName);

typedef struct VkBaseStruct {
    int32_t sType;
    const void *pNext;
} VkBaseStruct;

typedef struct VkInstanceCreateInfo {
    int32_t sType;
    const void *pNext;
    uint32_t flags;
    const void *pApplicationInfo;
    uint32_t enabledLayerCount;
    const char *const *ppEnabledLayerNames;
    uint32_t enabledExtensionCount;
    const char *const *ppEnabledExtensionNames;
} VkInstanceCreateInfo;

typedef struct VkDeviceCreateInfo {
    int32_t sType;
    const void *pNext;
    uint32_t flags;
    uint32_t queueCreateInfoCount;
    const void *pQueueCreateInfos;
    uint32_t enabledLayerCount;
    const char *const *ppEnabledLayerNames;
    uint32_t enabledExtensionCount;
    const char *const *ppEnabledExtensionNames;
    const void *pEnabledFeatures;
} VkDeviceCreateInfo;

typedef struct VkLayerInstanceLink {
    struct VkLayerInstanceLink *pNext;
    PFN_vkGetInstanceProcAddr pfnNextGetInstanceProcAddr;
    PFN_GetPhysicalDeviceProcAddr pfnNextGetPhysicalDeviceProcAddr;
} VkLayerInstanceLink;

typedef struct VkLayerInstanceCreateInfo {
    int32_t sType;
    const void *pNext;
    int32_t function;
    union {
        VkLayerInstanceLink *pLayerInfo;
        void *pfnSetInstanceLoaderData;
        struct {
            void *pfnLayerCreateDevice;
            void *pfnLayerDestroyDevice;
        } layerDevice;
        uint32_t loaderFeatures;
    } u;
} VkLayerInstanceCreateInfo;

typedef struct VkLayerDeviceLink {
    struct VkLayerDeviceLink *pNext;
    PFN_vkGetInstanceProcAddr pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr pfnNextGetDeviceProcAddr;
} VkLayerDeviceLink;

typedef struct VkLayerDeviceCreateInfo {
    int32_t sType;
    const void *pNext;
    int32_t function;
    union {
        VkLayerDeviceLink *pLayerInfo;
        void *pfnSetDeviceLoaderData;
    } u;
} VkLayerDeviceCreateInfo;

typedef struct VkNegotiateLayerInterface {
    int32_t sType;
    void *pNext;
    uint32_t loaderLayerInterfaceVersion;
    PFN_vkGetInstanceProcAddr pfnGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr pfnGetDeviceProcAddr;
    PFN_GetPhysicalDeviceProcAddr pfnGetPhysicalDeviceProcAddr;
} VkNegotiateLayerInterface;

typedef VkResult (*PFN_vkCreateInstance)(const VkInstanceCreateInfo *, const void *, void **);
typedef void (*PFN_vkDestroyInstance)(void *, const void *);
typedef VkResult (*PFN_vkCreateDevice)(void *, const VkDeviceCreateInfo *, const void *, void **);
typedef void (*PFN_vkDestroyDevice)(void *, const void *);
typedef VkResult (*PFN_vkQueuePresentKHR)(void *, const void *);

typedef struct {
    void *key;
    void *instance;
    PFN_vkGetInstanceProcAddr next_gipa;
    PFN_vkDestroyInstance destroy;
} InstanceEntry;

typedef struct {
    void *key;
    PFN_vkGetDeviceProcAddr next_gdpa;
    PFN_vkQueuePresentKHR queue_present;
    PFN_vkDestroyDevice destroy;
} DeviceEntry;

static pthread_mutex_t g_table_mutex = PTHREAD_MUTEX_INITIALIZER;
static InstanceEntry g_instances[MAX_DISPATCH_ENTRIES];
static DeviceEntry g_devices[MAX_DISPATCH_ENTRIES];

static pthread_once_t g_proc_once = PTHREAD_ONCE_INIT;
static int g_blacklisted = 0;
static char g_process_name[64] = "GAME";
static char g_shm_path[128] = "";
static char g_shm_tmp_path[144] = "";

static pthread_mutex_t g_fps_mutex = PTHREAD_MUTEX_INITIALIZER;
static double g_frametimes[FRAMETIME_CAP];
static int g_ft_head = 0;
static int g_ft_count = 0;
static int64_t g_last_present_ns = 0;
static int64_t g_last_write_ns = 0;

static void *dispatch_key(void *handle) {
    return handle ? *(void **)handle : NULL;
}

static int64_t monotonic_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + (int64_t)ts.tv_nsec;
}

static void cleanup_shm_file(void) {
    if (g_shm_path[0] != '\0') {
        unlink(g_shm_path);
    }
    if (g_shm_tmp_path[0] != '\0') {
        unlink(g_shm_tmp_path);
    }
}

static int str_contains_ci(const char *haystack, const char *needle) {
    if (!haystack || !needle || !*needle) return 0;
    size_t nlen = strlen(needle);
    for (const char *p = haystack; *p; ++p) {
        size_t i = 0;
        while (i < nlen && p[i] && tolower((unsigned char)p[i]) == tolower((unsigned char)needle[i])) {
            ++i;
        }
        if (i == nlen) return 1;
    }
    return 0;
}

static void set_upper_name(const char *src) {
    size_t j = 0;
    for (size_t i = 0; src[i] != '\0' && j < sizeof(g_process_name) - 1; ++i) {
        unsigned char c = (unsigned char)src[i];
        if (c == '\n' || c == '\r' || c == '=') continue;
        g_process_name[j++] = (char)toupper(c);
    }
    g_process_name[j] = '\0';
    if (j == 0) {
        snprintf(g_process_name, sizeof(g_process_name), "GAME");
    }
}

static int is_wrapper_comm(const char *comm) {
    return str_contains_ci(comm, "wine")
        || str_contains_ci(comm, "proton")
        || str_contains_ci(comm, "reaper")
        || str_contains_ci(comm, "pressure-vessel");
}

static void extract_exe_name_from_cmdline(char *out_buf, size_t out_sz) {
    out_buf[0] = '\0';
    FILE *f = fopen("/proc/self/cmdline", "rb");
    if (!f) return;

    char buf[4096];
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0) return;
    buf[n] = '\0';

    size_t pos = 0;
    while (pos < n) {
        const char *arg = buf + pos;
        size_t alen = strlen(arg);
        if (alen > 4 && str_contains_ci(arg, ".exe")) {
            const char *last_sep = arg;
            for (const char *p = arg; *p; ++p) {
                if (*p == '/' || *p == '\\') {
                    last_sep = p + 1;
                }
            }
            size_t copy_len = strlen(last_sep);
            if (copy_len > 4) {
                /* Strip trailing .exe if present at the end */
                const char *ext = last_sep + copy_len - 4;
                if (tolower((unsigned char)ext[0]) == '.' &&
                    tolower((unsigned char)ext[1]) == 'e' &&
                    tolower((unsigned char)ext[2]) == 'x' &&
                    tolower((unsigned char)ext[3]) == 'e') {
                    copy_len -= 4;
                }
            }
            if (copy_len >= out_sz) copy_len = out_sz - 1;
            memcpy(out_buf, last_sep, copy_len);
            out_buf[copy_len] = '\0';
            if (out_buf[0] != '\0') return;
        }
        pos += alen + 1;
    }
}

static void init_process_info(void) {
    char comm[64] = "";
    FILE *f = fopen("/proc/self/comm", "r");
    if (f) {
        if (fgets(comm, sizeof(comm), f)) {
            size_t len = strlen(comm);
            while (len > 0 && (comm[len - 1] == '\n' || comm[len - 1] == '\r')) {
                comm[--len] = '\0';
            }
        }
        fclose(f);
    }

    char exe_name[64] = "";
    extract_exe_name_from_cmdline(exe_name, sizeof(exe_name));

    if ((comm[0] == '\0' || is_wrapper_comm(comm)) && exe_name[0] != '\0') {
        set_upper_name(exe_name);
    } else if (exe_name[0] != '\0' && !is_wrapper_comm(exe_name)) {
        set_upper_name(exe_name);
    } else if (comm[0] != '\0') {
        set_upper_name(comm);
    }

    static const char *const kBlacklist[] = {
        "chrome", "chromium", "brave", "firefox", "zen", "vivaldi", "opera", "edge",
        "discord", "vesktop", "electron", "code", "steamwebhelper", "gnome-shell",
        "mutter", "kwin", "plasmashell", "sway", "hyprland", "waybar", "xdg-desktop",
        "antigravity", "goverlay", "vulkaninfo", "gst-plugin", "ffmpeg", "obs",
        "mpv", "vlc", "kitty", "alacritty", "wezterm", "ghostty", "ptyxis"
    };
    const size_t n_blk = sizeof(kBlacklist) / sizeof(kBlacklist[0]);
    for (size_t i = 0; i < n_blk; ++i) {
        if (str_contains_ci(comm, kBlacklist[i]) || str_contains_ci(g_process_name, kBlacklist[i])) {
            g_blacklisted = 1;
            break;
        }
    }

    pid_t pid = getpid();
    snprintf(g_shm_path, sizeof(g_shm_path), "/dev/shm/pulsedeck_fps_%d.txt", (int)pid);
    snprintf(g_shm_tmp_path, sizeof(g_shm_tmp_path), "/dev/shm/pulsedeck_fps_%d.txt.tmp", (int)pid);
    atexit(cleanup_shm_file);
}

static int cmp_double(const void *a, const void *b) {
    double da = *(const double *)a;
    double db = *(const double *)b;
    if (da < db) return -1;
    if (da > db) return 1;
    return 0;
}

static void record_frame_and_maybe_write(void) {
    int64_t now_ns = monotonic_ns();

    double fps = 0.0;
    double fps_1pct = 0.0;
    double current_ft = 0.0;
    double hist_copy[HISTORY_LEN];
    int hist_n = 0;
    int should_write = 0;

    pthread_mutex_lock(&g_fps_mutex);
    if (g_last_present_ns != 0) {
        double dt_ms = (double)(now_ns - g_last_present_ns) / 1000000.0;
        if (dt_ms >= 1.0 && dt_ms < 2000.0) {
            g_frametimes[g_ft_head] = dt_ms;
            g_ft_head = (g_ft_head + 1) % FRAMETIME_CAP;
            if (g_ft_count < FRAMETIME_CAP) {
                g_ft_count++;
            }
        }
    }
    g_last_present_ns = now_ns;

    if (g_ft_count > 0 && (g_last_write_ns == 0 || (now_ns - g_last_write_ns) >= WRITE_INTERVAL_NS)) {
        g_last_write_ns = now_ns;
        should_write = 1;

        int newest_idx = (g_ft_head - 1 + FRAMETIME_CAP) % FRAMETIME_CAP;
        current_ft = g_frametimes[newest_idx];

        /* Average FPS over the last ~500 ms */
        double sum_ms = 0.0;
        int win_frames = 0;
        for (int i = 0; i < g_ft_count; ++i) {
            int idx = (g_ft_head - 1 - i + FRAMETIME_CAP) % FRAMETIME_CAP;
            sum_ms += g_frametimes[idx];
            win_frames++;
            if (sum_ms >= 500.0) break;
        }
        if (sum_ms > 0.0) {
            fps = (double)win_frames * 1000.0 / sum_ms;
        }

        /* 1% low via 99th-percentile frametime across ring buffer */
        double sorted[FRAMETIME_CAP];
        for (int i = 0; i < g_ft_count; ++i) {
            int idx = (g_ft_head - g_ft_count + i + FRAMETIME_CAP) % FRAMETIME_CAP;
            sorted[i] = g_frametimes[idx];
        }
        qsort(sorted, (size_t)g_ft_count, sizeof(double), cmp_double);
        int p99_idx = ((g_ft_count - 1) * 99) / 100;
        double p99_ft = sorted[p99_idx];
        fps_1pct = (p99_ft > 0.0) ? (1000.0 / p99_ft) : (fps * 0.85);

        /* Recent frametime history in chronological order */
        hist_n = g_ft_count < HISTORY_LEN ? g_ft_count : HISTORY_LEN;
        for (int i = 0; i < hist_n; ++i) {
            int idx = (g_ft_head - hist_n + i + FRAMETIME_CAP) % FRAMETIME_CAP;
            hist_copy[i] = g_frametimes[idx];
        }
    }
    pthread_mutex_unlock(&g_fps_mutex);

    if (!should_write || fps <= 1.0 || fps > 1000.0) return;
    if (fps_1pct <= 0.5 || fps_1pct > 1000.0) {
        fps_1pct = fps * 0.85;
    }

    FILE *f = fopen(g_shm_tmp_path, "w");
    if (!f) return;

    fprintf(f, "pid=%d\nprocess=%s\nfps=%.1f\nfps_1pct=%.1f\nframetime_ms=%.2f\nhistory=",
            (int)getpid(), g_process_name, fps, fps_1pct, current_ft);
    for (int i = 0; i < hist_n; ++i) {
        fprintf(f, i == 0 ? "%.2f" : ",%.2f", hist_copy[i]);
    }
    fputc('\n', f);
    fclose(f);
    rename(g_shm_tmp_path, g_shm_path);
}

static InstanceEntry *find_instance_locked(void *key) {
    for (int i = 0; i < MAX_DISPATCH_ENTRIES; ++i) {
        if (g_instances[i].key == key && key != NULL) return &g_instances[i];
    }
    return NULL;
}

static DeviceEntry *find_device_locked(void *key) {
    for (int i = 0; i < MAX_DISPATCH_ENTRIES; ++i) {
        if (g_devices[i].key == key && key != NULL) return &g_devices[i];
    }
    return NULL;
}

static int device_count_locked(void) {
    int n = 0;
    for (int i = 0; i < MAX_DISPATCH_ENTRIES; ++i) {
        if (g_devices[i].key != NULL) n++;
    }
    return n;
}

static VkLayerInstanceCreateInfo *find_instance_link_info(const VkInstanceCreateInfo *pCreateInfo) {
    const VkBaseStruct *cur = (const VkBaseStruct *)pCreateInfo->pNext;
    while (cur) {
        if (cur->sType == VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO) {
            const VkLayerInstanceCreateInfo *info = (const VkLayerInstanceCreateInfo *)cur;
            if (info->function == VK_LAYER_LINK_INFO) {
                return (VkLayerInstanceCreateInfo *)info;
            }
        }
        cur = (const VkBaseStruct *)cur->pNext;
    }
    return NULL;
}

static VkLayerDeviceCreateInfo *find_device_link_info(const VkDeviceCreateInfo *pCreateInfo) {
    const VkBaseStruct *cur = (const VkBaseStruct *)pCreateInfo->pNext;
    while (cur) {
        if (cur->sType == VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO) {
            const VkLayerDeviceCreateInfo *info = (const VkLayerDeviceCreateInfo *)cur;
            if (info->function == VK_LAYER_LINK_INFO) {
                return (VkLayerDeviceCreateInfo *)info;
            }
        }
        cur = (const VkBaseStruct *)cur->pNext;
    }
    return NULL;
}

static VkResult pulsedeck_CreateInstance(
    const VkInstanceCreateInfo *pCreateInfo,
    const void *pAllocator,
    void **pInstance
) {
    pthread_once(&g_proc_once, init_process_info);

    VkLayerInstanceCreateInfo *chain_info = find_instance_link_info(pCreateInfo);
    if (!chain_info || !chain_info->u.pLayerInfo) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    PFN_vkGetInstanceProcAddr next_gipa = chain_info->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    chain_info->u.pLayerInfo = chain_info->u.pLayerInfo->pNext;

    PFN_vkCreateInstance next_create = (PFN_vkCreateInstance)next_gipa(NULL, "vkCreateInstance");
    if (!next_create) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    VkResult res = next_create(pCreateInfo, pAllocator, pInstance);
    if (res == VK_SUCCESS && pInstance && *pInstance) {
        void *key = dispatch_key(*pInstance);
        PFN_vkDestroyInstance next_destroy = (PFN_vkDestroyInstance)next_gipa(*pInstance, "vkDestroyInstance");
        pthread_mutex_lock(&g_table_mutex);
        InstanceEntry *slot = find_instance_locked(key);
        if (!slot) {
            for (int i = 0; i < MAX_DISPATCH_ENTRIES; ++i) {
                if (g_instances[i].key == NULL) {
                    slot = &g_instances[i];
                    break;
                }
            }
        }
        if (slot) {
            slot->key = key;
            slot->instance = *pInstance;
            slot->next_gipa = next_gipa;
            slot->destroy = next_destroy;
        }
        pthread_mutex_unlock(&g_table_mutex);
    }
    return res;
}

static void pulsedeck_DestroyInstance(void *instance, const void *pAllocator) {
    void *key = dispatch_key(instance);
    PFN_vkDestroyInstance next_destroy = NULL;

    pthread_mutex_lock(&g_table_mutex);
    InstanceEntry *entry = find_instance_locked(key);
    if (entry) {
        next_destroy = entry->destroy;
        memset(entry, 0, sizeof(*entry));
    }
    pthread_mutex_unlock(&g_table_mutex);

    if (next_destroy) {
        next_destroy(instance, pAllocator);
    }
}

static VkResult pulsedeck_CreateDevice(
    void *physicalDevice,
    const VkDeviceCreateInfo *pCreateInfo,
    const void *pAllocator,
    void **pDevice
) {
    pthread_once(&g_proc_once, init_process_info);

    VkLayerDeviceCreateInfo *chain_info = find_device_link_info(pCreateInfo);
    if (!chain_info || !chain_info->u.pLayerInfo) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    PFN_vkGetInstanceProcAddr next_gipa = chain_info->u.pLayerInfo->pfnNextGetInstanceProcAddr;
    PFN_vkGetDeviceProcAddr next_gdpa = chain_info->u.pLayerInfo->pfnNextGetDeviceProcAddr;
    chain_info->u.pLayerInfo = chain_info->u.pLayerInfo->pNext;

    void *inst_handle = NULL;
    void *phys_key = dispatch_key(physicalDevice);
    pthread_mutex_lock(&g_table_mutex);
    InstanceEntry *inst_entry = find_instance_locked(phys_key);
    if (inst_entry) {
        inst_handle = inst_entry->instance;
    }
    pthread_mutex_unlock(&g_table_mutex);

    PFN_vkCreateDevice next_create = (PFN_vkCreateDevice)next_gipa(inst_handle, "vkCreateDevice");
    if (!next_create && inst_handle != NULL) {
        next_create = (PFN_vkCreateDevice)next_gipa(NULL, "vkCreateDevice");
    }
    if (!next_create) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    VkResult res = next_create(physicalDevice, pCreateInfo, pAllocator, pDevice);
    if (res == VK_SUCCESS && pDevice && *pDevice) {
        void *key = dispatch_key(*pDevice);
        PFN_vkQueuePresentKHR next_present = (PFN_vkQueuePresentKHR)next_gdpa(*pDevice, "vkQueuePresentKHR");
        PFN_vkDestroyDevice next_destroy = (PFN_vkDestroyDevice)next_gdpa(*pDevice, "vkDestroyDevice");

        pthread_mutex_lock(&g_table_mutex);
        DeviceEntry *slot = find_device_locked(key);
        if (!slot) {
            for (int i = 0; i < MAX_DISPATCH_ENTRIES; ++i) {
                if (g_devices[i].key == NULL) {
                    slot = &g_devices[i];
                    break;
                }
            }
        }
        if (slot) {
            slot->key = key;
            slot->next_gdpa = next_gdpa;
            slot->queue_present = next_present;
            slot->destroy = next_destroy;
        }
        pthread_mutex_unlock(&g_table_mutex);
    }
    return res;
}

static void pulsedeck_DestroyDevice(void *device, const void *pAllocator) {
    void *key = dispatch_key(device);
    PFN_vkDestroyDevice next_destroy = NULL;
    int remaining = 0;

    pthread_mutex_lock(&g_table_mutex);
    DeviceEntry *entry = find_device_locked(key);
    if (entry) {
        next_destroy = entry->destroy;
        memset(entry, 0, sizeof(*entry));
    }
    remaining = device_count_locked();
    pthread_mutex_unlock(&g_table_mutex);

    if (remaining == 0) {
        cleanup_shm_file();
    }

    if (next_destroy) {
        next_destroy(device, pAllocator);
    }
}

static VkResult pulsedeck_QueuePresentKHR(void *queue, const void *pPresentInfo) {
    void *key = dispatch_key(queue);
    PFN_vkQueuePresentKHR next_present = NULL;

    pthread_mutex_lock(&g_table_mutex);
    DeviceEntry *entry = find_device_locked(key);
    if (entry) {
        next_present = entry->queue_present;
    }
    pthread_mutex_unlock(&g_table_mutex);

    if (!next_present) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    VkResult res = next_present(queue, pPresentInfo);
    if (!g_blacklisted) {
        record_frame_and_maybe_write();
    }
    return res;
}

__attribute__((visibility("default")))
PFN_vkVoidFunction pulsedeck_GetDeviceProcAddr(void *device, const char *pName) {
    pthread_once(&g_proc_once, init_process_info);

    if (!pName) return NULL;
    if (strcmp(pName, "vkGetDeviceProcAddr") == 0) return (PFN_vkVoidFunction)pulsedeck_GetDeviceProcAddr;
    if (strcmp(pName, "vkDestroyDevice") == 0) return (PFN_vkVoidFunction)pulsedeck_DestroyDevice;
    if (!g_blacklisted && strcmp(pName, "vkQueuePresentKHR") == 0) {
        return (PFN_vkVoidFunction)pulsedeck_QueuePresentKHR;
    }

    if (!device) return NULL;

    PFN_vkGetDeviceProcAddr next_gdpa = NULL;
    void *key = dispatch_key(device);
    pthread_mutex_lock(&g_table_mutex);
    DeviceEntry *entry = find_device_locked(key);
    if (entry) next_gdpa = entry->next_gdpa;
    pthread_mutex_unlock(&g_table_mutex);

    return next_gdpa ? next_gdpa(device, pName) : NULL;
}

__attribute__((visibility("default")))
PFN_vkVoidFunction pulsedeck_GetInstanceProcAddr(void *instance, const char *pName) {
    pthread_once(&g_proc_once, init_process_info);

    if (!pName) return NULL;
    if (strcmp(pName, "vkGetInstanceProcAddr") == 0) return (PFN_vkVoidFunction)pulsedeck_GetInstanceProcAddr;
    if (strcmp(pName, "vkCreateInstance") == 0) return (PFN_vkVoidFunction)pulsedeck_CreateInstance;
    if (strcmp(pName, "vkDestroyInstance") == 0) return (PFN_vkVoidFunction)pulsedeck_DestroyInstance;
    if (strcmp(pName, "vkCreateDevice") == 0) return (PFN_vkVoidFunction)pulsedeck_CreateDevice;
    if (strcmp(pName, "vkDestroyDevice") == 0) return (PFN_vkVoidFunction)pulsedeck_DestroyDevice;
    if (strcmp(pName, "vkGetDeviceProcAddr") == 0) return (PFN_vkVoidFunction)pulsedeck_GetDeviceProcAddr;
    if (!g_blacklisted && strcmp(pName, "vkQueuePresentKHR") == 0) {
        return (PFN_vkVoidFunction)pulsedeck_QueuePresentKHR;
    }

    if (!instance) return NULL;

    PFN_vkGetInstanceProcAddr next_gipa = NULL;
    void *key = dispatch_key(instance);
    pthread_mutex_lock(&g_table_mutex);
    InstanceEntry *entry = find_instance_locked(key);
    if (entry) next_gipa = entry->next_gipa;
    pthread_mutex_unlock(&g_table_mutex);

    return next_gipa ? next_gipa(instance, pName) : NULL;
}

__attribute__((visibility("default")))
VkResult vkNegotiateLoaderLayerInterfaceVersion(VkNegotiateLayerInterface *pVersionStruct) {
    if (!pVersionStruct || pVersionStruct->sType != LAYER_NEGOTIATE_INTERFACE_STRUCT) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    if (pVersionStruct->loaderLayerInterfaceVersion > 2) {
        pVersionStruct->loaderLayerInterfaceVersion = 2;
    }
    pVersionStruct->pfnGetInstanceProcAddr = pulsedeck_GetInstanceProcAddr;
    pVersionStruct->pfnGetDeviceProcAddr = pulsedeck_GetDeviceProcAddr;
    pVersionStruct->pfnGetPhysicalDeviceProcAddr = NULL;
    return VK_SUCCESS;
}
