// Between the Vulkan driver in a Windows process (driver/vulkan/guest.cpp) and the program with the host's Vulkan (host.cpp).
#pragma once

#include "../../../driver/vulkan/protocol.hpp"
#include "../nt.hpp"

namespace pn::win32k {

NTSTATUS vulkan_escape(::pntvk::Escape& e);
// A line for the log from any Windows driver (the Vulkan ICD, the OpenGL one): it does not need Vulkan.
NTSTATUS driver_trace(::pntvk::Escape& e);
void vulkan_shutdown();

}  // namespace pn::win32k
