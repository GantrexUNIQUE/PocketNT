#include "host_loader.hpp"

#ifdef __ANDROID__
#include "../common/vk_loader.hpp"  // this fork's loader: Turnip from the APK, the phone's own driver otherwise
#else
#include <vulkan/vulkan.h>  // the computer's own libvulkan, linked
#endif

#include <algorithm>
#include <cstdio>

static VkInstance g_instance = VK_NULL_HANDLE;

static bool make() {
    uint32_t version = VK_API_VERSION_1_0;
#ifdef __ANDROID__
    if (vkEnumerateInstanceVersion) vkEnumerateInstanceVersion(&version);
#else
    vkEnumerateInstanceVersion(&version);
#endif
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "PocketNT";
    app.apiVersion = std::min<uint32_t>(version, VK_API_VERSION_1_3);
    VkInstanceCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ci.pApplicationInfo = &app;
#ifdef __ANDROID__
    if (!vkCreateInstance) return false;
#endif
    if (vkCreateInstance(&ci, nullptr, &g_instance) != VK_SUCCESS || !g_instance) return false;
#ifdef __ANDROID__
    if (!pnt_vk_load_instance(g_instance)) return false;
    if (!vkEnumeratePhysicalDevices) return false;
#endif
    uint32_t n = 0;
    return vkEnumeratePhysicalDevices(g_instance, &n, nullptr) == VK_SUCCESS && n;
}

bool host_start() {
#ifdef __ANDROID__
    if (!pnt_vk_load()) {
        std::fprintf(stderr, "[pntvk] no Vulkan driver: %s\n", pnt_vk_error());
        return false;
    }
    if (!make()) {
        std::fprintf(stderr, "[pntvk] the driver %s makes no instance with a GPU\n", pnt_vk_driver_name());
        return false;
    }
    return true;
#else
    return make();
#endif
}

HostCall host_call(const char* name) {
#ifdef __ANDROID__
    return reinterpret_cast<HostCall>(pnt_vk_gipa(g_instance, name));
#else
    return reinterpret_cast<HostCall>(vkGetInstanceProcAddr(g_instance, name));
#endif
}

void* host_instance() { return g_instance; }

void host_describe() {
    uint32_t n = 1;
    VkPhysicalDevice d = VK_NULL_HANDLE;
    vkEnumeratePhysicalDevices(g_instance, &n, &d);
    VkPhysicalDeviceProperties p{};
    vkGetPhysicalDeviceProperties(d, &p);
    std::printf("gpu %s\nvulkan %u.%u.%u\n", p.deviceName, VK_API_VERSION_MAJOR(p.apiVersion), VK_API_VERSION_MINOR(p.apiVersion),
                VK_API_VERSION_PATCH(p.apiVersion));
}
