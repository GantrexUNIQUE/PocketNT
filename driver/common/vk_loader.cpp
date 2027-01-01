#include "vk_loader.hpp"

#include <dlfcn.h>
#include <unistd.h>

#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#define PNT_VK_DEFINE(name) PFN_##name name = nullptr;
PNT_VK_COMMANDS(PNT_VK_DEFINE)
#undef PNT_VK_DEFINE

namespace {

using PFN_negotiate = VkResult (*)(uint32_t*);

// Android's Vulkan HAL layout, as in hardware/libhardware and hardware/hwvulkan.h (not in the NDK).
// A Turnip driver built as a HAL module (as AdrenoTools and Winlator packs are) exports only `HMI`.
constexpr uint32_t kHwModuleTag = (uint32_t('H') << 24) | (uint32_t('W') << 16) | (uint32_t('M') << 8) | uint32_t('T');
constexpr uint32_t kHwDeviceTag = (uint32_t('H') << 24) | (uint32_t('W') << 16) | (uint32_t('D') << 8) | uint32_t('T');
constexpr uint32_t kHwvulkanDeviceApiVersion01 = 0x00010000;
constexpr uint32_t kHwApiVersion2MajMinMask = 0xffff0000;
constexpr const char* kHwvulkanModuleId = "vulkan";
constexpr const char* kHwvulkanDevice0 = "vk0";

struct HwDevice;
struct HwModule;
struct HwModuleMethods {
    int (*open)(const HwModule* module, const char* id, HwDevice** device);
};
struct HwModule {
    uint32_t tag;
    uint16_t module_api_version;
    uint16_t hal_api_version;
    const char* id;
    const char* name;
    const char* author;
    HwModuleMethods* methods;
    void* dso;
    uint64_t reserved[32 - 7];
};
struct HwDevice {
    uint32_t tag;
    uint32_t version;
    HwModule* module;
    uint64_t reserved[12];
    int (*close)(HwDevice* device);
};
struct HwvulkanDevice {
    HwDevice common;
    PFN_vkEnumerateInstanceExtensionProperties EnumerateInstanceExtensionProperties;
    PFN_vkCreateInstance CreateInstance;
    PFN_vkGetInstanceProcAddr GetInstanceProcAddr;
};
static_assert(sizeof(HwModule) == 248 && offsetof(HwModule, methods) == 32 && offsetof(HwModule, dso) == 40,
              "hw_module_t layout");
static_assert(sizeof(HwDevice) == 120 && offsetof(HwDevice, close) == 112, "hw_device_t layout");
static_assert(sizeof(HwvulkanDevice) == 144 && offsetof(HwvulkanDevice, GetInstanceProcAddr) == 136,
              "hwvulkan_device_t layout");

PFN_vkGetInstanceProcAddr g_gipa = nullptr;
VkInstance g_instance = VK_NULL_HANDLE;
VkDevice g_device = VK_NULL_HANDLE;
void* g_library = nullptr;
HwvulkanDevice* g_hal = nullptr;
std::string g_name = "none";
std::string g_error = "no Vulkan driver loaded";

std::string program_dir() {
    char path[4096];
    ssize_t n = readlink("/proc/self/exe", path, sizeof(path) - 1);
    if (n <= 0) return {};
    path[n] = '\0';
    std::string s(path);
    size_t slash = s.rfind('/');
    return slash == std::string::npos ? std::string() : s.substr(0, slash + 1);
}

std::string driver_name(const std::string& path) {
    std::string lower = path;
    for (char& c : lower) c = (c >= 'A' && c <= 'Z') ? char(c - 'A' + 'a') : c;
    if (lower.find("turnip") != std::string::npos || lower.find("freedreno") != std::string::npos) return "turnip";
    size_t slash = path.rfind('/');
    return slash == std::string::npos ? path : path.substr(slash + 1);
}

/** A HAL module has no instance-less calls of its own (except the two below); answer them from its device. */
PFN_vkVoidFunction VKAPI_CALL hal_get_instance_proc_addr(VkInstance instance, const char* name) {
    if (!g_hal || !name) return nullptr;
    PFN_vkVoidFunction fn = g_hal->GetInstanceProcAddr(instance, name);
    if (fn || instance) return fn;
    if (!std::strcmp(name, "vkEnumerateInstanceExtensionProperties"))
        return reinterpret_cast<PFN_vkVoidFunction>(g_hal->EnumerateInstanceExtensionProperties);
    if (!std::strcmp(name, "vkCreateInstance"))
        return reinterpret_cast<PFN_vkVoidFunction>(g_hal->CreateInstance);
    return nullptr;
}

bool open_hal(void* hmi, const std::string& path, void* library) {
    auto* module = static_cast<HwModule*>(hmi);
    if (module->tag != kHwModuleTag) {
        g_error = path + ": HMI is not an Android Vulkan HAL module";
        return false;
    }
    if (!module->id || std::strcmp(module->id, kHwvulkanModuleId) != 0) {
        g_error = std::string("HMI is module \"") + (module->id ? module->id : "(null)") + "\", not \"vulkan\"";
        return false;
    }
    if (!module->methods || !module->methods->open) {
        g_error = path + ": the HAL module has no open method";
        return false;
    }
    HwDevice* device = nullptr;
    int status = module->methods->open(module, kHwvulkanDevice0, &device);
    if (status != 0 || !device) {
        g_error = path + ": opening the HAL device failed (" + std::to_string(status) + ")";
        return false;
    }
    auto* vk_device = reinterpret_cast<HwvulkanDevice*>(device);
    if (device->tag != kHwDeviceTag || (device->version & kHwApiVersion2MajMinMask) != kHwvulkanDeviceApiVersion01 ||
        !vk_device->GetInstanceProcAddr) {
        g_error = path + ": the HAL device has no Vulkan GetInstanceProcAddr";
        if (device->close) device->close(device);
        return false;
    }
    g_hal = vk_device;
    g_gipa = &hal_get_instance_proc_addr;
    g_library = library;
    g_name = driver_name(path);
    return true;
}

/** A driver library: a direct Vulkan ICD, or an Android Vulkan HAL module (HMI), as Turnip packs often are. */
bool open_driver(const std::string& path) {
    void* library = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        const char* why = dlerror();
        g_error = std::string("cannot open ") + path + ": " + (why ? why : "unknown error");
        return false;
    }
    auto icd_gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(library, "vk_icdGetInstanceProcAddr"));
    if (icd_gipa) {
        if (auto negotiate = reinterpret_cast<PFN_negotiate>(dlsym(library, "vk_icdNegotiateLoaderICDInterfaceVersion"))) {
            uint32_t version = 5;
            negotiate(&version);
        }
        g_library = library;
        g_gipa = icd_gipa;
        g_name = driver_name(path);
        return true;
    }
    if (auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(library, "vkGetInstanceProcAddr"))) {
        g_library = library;
        g_gipa = gipa;
        g_name = driver_name(path);
        return true;
    }
    if (void* hmi = dlsym(library, "HMI")) {
        bool ok = open_hal(hmi, path, library);
        if (!ok) dlclose(library);
        return ok;
    }
    dlclose(library);
    g_error = path + " is not a Vulkan driver (no vk_icdGetInstanceProcAddr, vkGetInstanceProcAddr or HMI)";
    return false;
}

bool open_system() {
    void* library = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        const char* why = dlerror();
        g_error = std::string("cannot open libvulkan.so: ") + (why ? why : "unknown error");
        return false;
    }
    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(library, "vkGetInstanceProcAddr"));
    if (!gipa) {
        dlclose(library);
        g_error = "libvulkan.so has no vkGetInstanceProcAddr";
        return false;
    }
    g_library = library;
    g_gipa = gipa;
    g_name = "system";
    return true;
}

}  // namespace

const char* pnt_vk_driver_name() { return g_name.c_str(); }
const char* pnt_vk_error() { return g_error.c_str(); }

PFN_vkVoidFunction pnt_vk_gipa(VkInstance instance, const char* name) {
    return g_gipa ? g_gipa(instance, name) : nullptr;
}

bool pnt_vk_load() {
    if (g_gipa) return true;

    const char* chosen = getenv("POCKETNT_VK_DRIVER");
    if (chosen && *chosen) {
        if (std::strcmp(chosen, "system") == 0 || std::strcmp(chosen, "vendor") == 0 || std::strcmp(chosen, "android") == 0) {
            if (!open_system()) return false;
        } else if (!open_driver(chosen)) {
            return false;
        }
    } else {
        // A driver bundled in the APK's native library directory, next to this program.
        const std::string dir = program_dir();
        bool opened = false;
        for (const char* name : {"libvk_turnip.so", "libvulkan_freedreno.so"}) {
            const std::string path = dir + name;
            if (access(path.c_str(), R_OK) != 0) continue;
            if (open_driver(path)) {
                opened = true;
                break;
            }
        }
        if (!opened && !open_system()) return false;
    }

#define PNT_VK_LOAD_GLOBAL(name)                                                           \
    name = reinterpret_cast<PFN_##name>(g_gipa(nullptr, #name));
    PNT_VK_GLOBAL(PNT_VK_LOAD_GLOBAL)
#undef PNT_VK_LOAD_GLOBAL
    if (!vkCreateInstance) {
        g_error = "the Vulkan driver has no vkCreateInstance";
        return false;
    }
    return true;
}

bool pnt_vk_load_instance(VkInstance instance) {
    if (!g_gipa || !instance) {
        g_error = "no Vulkan instance";
        return false;
    }
    g_instance = instance;
#define PNT_VK_LOAD_INSTANCE(name)                                                         \
    name = reinterpret_cast<PFN_##name>(g_gipa(instance, #name));
    PNT_VK_INSTANCE(PNT_VK_LOAD_INSTANCE)
#undef PNT_VK_LOAD_INSTANCE
    if (!vkEnumeratePhysicalDevices || !vkGetDeviceProcAddr) {
        g_error = "the Vulkan driver lacks instance commands";
        return false;
    }
    return true;
}

bool pnt_vk_load_device(VkDevice device) {
    if (!g_gipa || !vkGetDeviceProcAddr || !device) {
        g_error = "no Vulkan device";
        return false;
    }
    g_device = device;
#define PNT_VK_LOAD_DEVICE(name)                                                           \
    name = reinterpret_cast<PFN_##name>(vkGetDeviceProcAddr(device, #name));               \
    if (!name) name = reinterpret_cast<PFN_##name>(g_gipa(g_instance, #name));
    PNT_VK_DEVICE(PNT_VK_LOAD_DEVICE)
#undef PNT_VK_LOAD_DEVICE
    return true;
}
