#pragma once
// Force-included for Android NDK host builds: provides ftruncate + API 29 memfd_create.
#include <unistd.h>

#if defined(__ANDROID__) && __ANDROID_API__ < 30
#include <sys/syscall.h>
inline int memfd_create(const char* name, unsigned int flags) {
    return static_cast<int>(syscall(__NR_memfd_create, name, flags));
}
#endif
