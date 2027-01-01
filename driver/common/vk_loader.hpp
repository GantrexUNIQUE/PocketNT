// Minimal in-process Vulkan entry-point loader for the Android-side daemons (pntgpu, pntvk).
//
// Android's system libvulkan.so only loads the phone's vendor driver: it ignores VK_ICD_FILENAMES
// and VK_DRIVER_FILES. To run on a bundled open-source driver (Mesa Turnip, a direct ICD that
// exports vk_icdGetInstanceProcAddr), the daemons open the driver library themselves and call
// Vulkan through these function pointers, with VK_NO_PROTOTYPES.
//
// Driver choice:
//   POCKETNT_VK_DRIVER=system        the phone's own system loader and driver
//   POCKETNT_VK_DRIVER=/path/x.so    that library (a direct ICD, a Vulkan loader, or an Android Vulkan HAL
//                                    module such as the Turnip packs for Winlator and AdrenoTools)
//   unset                            a bundled Turnip next to the program (libvk_turnip.so or
//                                    libvulkan_freedreno.so), else the system loader
#pragma once

#ifndef VK_NO_PROTOTYPES
#define VK_NO_PROTOTYPES
#endif
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>

// Commands that need no instance.
#define PNT_VK_GLOBAL(X)               \
    X(vkCreateInstance)                \
    X(vkEnumerateInstanceExtensionProperties) \
    X(vkEnumerateInstanceVersion)

// Commands that need an instance (or a physical device from one).
#define PNT_VK_INSTANCE(X)             \
    X(vkCreateDevice)                  \
    X(vkDestroyInstance)               \
    X(vkEnumerateDeviceExtensionProperties) \
    X(vkEnumeratePhysicalDevices)      \
    X(vkGetDeviceProcAddr)             \
    X(vkGetPhysicalDeviceExternalBufferProperties) \
    X(vkGetPhysicalDeviceFeatures)     \
    X(vkGetPhysicalDeviceFeatures2)    \
    X(vkGetPhysicalDeviceFormatProperties) \
    X(vkGetPhysicalDeviceImageFormatProperties) \
    X(vkGetPhysicalDeviceMemoryProperties) \
    X(vkGetPhysicalDeviceMemoryProperties2) \
    X(vkGetPhysicalDeviceProperties)   \
    X(vkGetPhysicalDeviceProperties2)  \
    X(vkGetPhysicalDeviceQueueFamilyProperties)

// Commands that need a logical device.
#define PNT_VK_DEVICE(X)               \
    X(vkAllocateCommandBuffers)        \
    X(vkAllocateDescriptorSets)        \
    X(vkAllocateMemory)                \
    X(vkBeginCommandBuffer)            \
    X(vkBindBufferMemory)              \
    X(vkBindImageMemory)               \
    X(vkCmdBeginQuery)                 \
    X(vkCmdBeginRenderPass)            \
    X(vkCmdBindDescriptorSets)         \
    X(vkCmdBindIndexBuffer)            \
    X(vkCmdBindPipeline)               \
    X(vkCmdBindVertexBuffers)          \
    X(vkCmdBlitImage)                  \
    X(vkCmdClearAttachments)           \
    X(vkCmdClearColorImage)            \
    X(vkCmdClearDepthStencilImage)     \
    X(vkCmdCopyBuffer)                 \
    X(vkCmdCopyBufferToImage)          \
    X(vkCmdCopyImage)                  \
    X(vkCmdCopyImageToBuffer)          \
    X(vkCmdDispatch)                   \
    X(vkCmdDispatchIndirect)           \
    X(vkCmdDraw)                       \
    X(vkCmdDrawIndexed)                \
    X(vkCmdDrawIndexedIndirect)        \
    X(vkCmdDrawIndirect)               \
    X(vkCmdEndQuery)                   \
    X(vkCmdEndRenderPass)              \
    X(vkCmdExecuteCommands)            \
    X(vkCmdFillBuffer)                 \
    X(vkCmdNextSubpass)                \
    X(vkCmdPipelineBarrier)            \
    X(vkCmdPushConstants)              \
    X(vkCmdResetQueryPool)             \
    X(vkCmdResolveImage)               \
    X(vkCmdSetBlendConstants)          \
    X(vkCmdSetDepthBias)               \
    X(vkCmdSetDepthBounds)             \
    X(vkCmdSetLineWidth)               \
    X(vkCmdSetScissor)                 \
    X(vkCmdSetStencilCompareMask)      \
    X(vkCmdSetStencilReference)        \
    X(vkCmdSetStencilWriteMask)        \
    X(vkCmdSetViewport)                \
    X(vkCmdUpdateBuffer)               \
    X(vkCmdWriteTimestamp)             \
    X(vkCreateBuffer)                  \
    X(vkCreateBufferView)              \
    X(vkCreateCommandPool)             \
    X(vkCreateComputePipelines)        \
    X(vkCreateDescriptorPool)          \
    X(vkCreateDescriptorSetLayout)     \
    X(vkCreateFence)                   \
    X(vkCreateFramebuffer)             \
    X(vkCreateGraphicsPipelines)       \
    X(vkCreateImage)                   \
    X(vkCreateImageView)               \
    X(vkCreatePipelineCache)           \
    X(vkCreatePipelineLayout)          \
    X(vkCreateQueryPool)               \
    X(vkCreateRenderPass)              \
    X(vkCreateSampler)                 \
    X(vkCreateSemaphore)               \
    X(vkCreateShaderModule)            \
    X(vkDestroyBuffer)                 \
    X(vkDestroyBufferView)             \
    X(vkDestroyCommandPool)            \
    X(vkDestroyDescriptorPool)         \
    X(vkDestroyDescriptorSetLayout)    \
    X(vkDestroyDevice)                 \
    X(vkDestroyFence)                  \
    X(vkDestroyFramebuffer)            \
    X(vkDestroyImage)                  \
    X(vkDestroyImageView)              \
    X(vkDestroyPipeline)               \
    X(vkDestroyPipelineLayout)         \
    X(vkDestroyPipelineCache)          \
    X(vkDestroyQueryPool)              \
    X(vkDestroyRenderPass)             \
    X(vkDestroySampler)                \
    X(vkDestroySemaphore)              \
    X(vkDestroyShaderModule)           \
    X(vkDeviceWaitIdle)                \
    X(vkEndCommandBuffer)              \
    X(vkFlushMappedMemoryRanges)       \
    X(vkFreeCommandBuffers)            \
    X(vkFreeDescriptorSets)            \
    X(vkFreeMemory)                    \
    X(vkGetAndroidHardwareBufferPropertiesANDROID) \
    X(vkGetBufferMemoryRequirements)   \
    X(vkGetDeviceQueue)                \
    X(vkGetFenceStatus)                \
    X(vkGetImageMemoryRequirements)    \
    X(vkGetPipelineCacheData)          \
    X(vkGetQueryPoolResults)           \
    X(vkInvalidateMappedMemoryRanges)  \
    X(vkMapMemory)                     \
    X(vkQueueSubmit)                   \
    X(vkQueueWaitIdle)                 \
    X(vkResetCommandBuffer)            \
    X(vkResetCommandPool)              \
    X(vkResetDescriptorPool)           \
    X(vkResetFences)                   \
    X(vkUnmapMemory)                   \
    X(vkUpdateDescriptorSets)          \
    X(vkWaitForFences)

#define PNT_VK_COMMANDS(X) \
    PNT_VK_GLOBAL(X)       \
    PNT_VK_INSTANCE(X)     \
    PNT_VK_DEVICE(X)

#define PNT_VK_DECLARE(name) extern PFN_##name name;
PNT_VK_COMMANDS(PNT_VK_DECLARE)
#undef PNT_VK_DECLARE

// Opens the chosen driver and resolves the global commands. False on failure: error() says why.
bool pnt_vk_load();
// Resolves the instance-level commands. Call after vkCreateInstance.
bool pnt_vk_load_instance(VkInstance instance);
// Resolves the device-level commands. Call after vkCreateDevice.
bool pnt_vk_load_device(VkDevice device);

// "turnip", "system", or the name of the library that POCKETNT_VK_DRIVER named.
const char* pnt_vk_driver_name();
// Why the last pnt_vk_load() failed.
const char* pnt_vk_error();
// The driver's vkGetInstanceProcAddr (null instance asks for global commands).
PFN_vkVoidFunction pnt_vk_gipa(VkInstance instance, const char* name);
