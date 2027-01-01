// The Vulkan backend of pntvk (driver/vulkan) inside the process that runs the Windows program:
// the kernel hosts it, so there is no daemon process and no socket. The driver (Turnip, or the
// one POCKETNT_VK_DRIVER names) is loaded in that process; commands recorded in the shared ring
// run in the thread that asks, right before its query is answered.
#pragma once

#include <vector>

#include "../common/vk_protocol.hpp"

namespace pntvk {

class Embedded {
public:
    Embedded();
    ~Embedded();
    Embedded(const Embedded&) = delete;
    Embedded& operator=(const Embedded&) = delete;

    // Loads the driver and creates the instance; fills `header` (version, api_version, ready).
    bool start(Header* header);
    // Why the last start() failed.
    const char* error() const;
    // "turnip", "system", or the name of the library that POCKETNT_VK_DRIVER named.
    const char* driver() const;
    // Runs the commands recorded in the ring (the ICD wrote them before its query).
    void drain(Header* header);
    // Answers one synchronous query; `out` gets the reply.
    i32 query(Header* header, Op op, const u8* in, u32 in_size, std::vector<u8>& out);
    // Allocates the memory of a Vulkan allocation and returns its fd (mapped into the program by the kernel).
    bool map_memory(u32 flags, u64 size, u32& out_id, int& out_fd);

private:
    struct Impl;
    Impl* impl_;
};

}  // namespace pntvk
