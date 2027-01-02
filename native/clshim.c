/*
 * libOpenCL.so shim for llama.cpp's Snapdragon Android build.
 * Version: OnPhone.SHIM (raise it there with every change here).
 *
 * libggml-opencl.so is linked against the Khronos ICD loader with
 * CL_TARGET_OPENCL_VERSION 300, so it hard-imports clCreateBufferWithProperties
 * (OpenCL 3.0) and clGetKernelSubGroupInfo (OpenCL 2.1). Android's linker binds
 * every import at load time, so on a phone whose vendor libOpenCL.so is older
 * than 3.0 the whole llama-server fails to start, even for CPU or NPU.
 *
 * Buddy ships it as libbuddyopencl.so (native/build.sh) and copies it into the
 * engine's lib folder as libOpenCL.so (OnPhone.shim), first in LD_LIBRARY_PATH. It exports the cl* functions libggml-opencl.so
 * imports, loads the vendor library with dlopen, and forwards each call. A
 * function the vendor library lacks returns an error instead of breaking the
 * load. If no vendor library loads at all, clGetPlatformIDs reports no
 * platform, so llama.cpp simply lists no GPU.
 *
 * Neither missing function matters to llama.cpp b12800:
 *  - clCreateBufferWithProperties is only called when
 *    GGML_OPENCL_ADRENO_USE_LARGE_BUFFER is set, the driver has
 *    cl_qcom_large_buffer and two plain allocations failed.
 *  - clGetKernelSubGroupInfo's error is tolerated (two mamba2 ssm_scan
 *    kernels are dropped); we try clGetKernelSubGroupInfoKHR first.
 *
 * Beside the functions b12800 imports it has the three more that builds up to b13842 (2026-12-30) do, as the user can
 * pick a newer one (EngineVersion).
 *
 * Build (NDK; Termux clang works too but adds a Termux RUNPATH, see build.sh):
 *   $NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang \
 *     -O2 -fPIC -shared -fvisibility=hidden -Wall -Wextra \
 *     -Wl,-soname,libOpenCL.so -Wl,-Bsymbolic -Wl,--no-undefined \
 *     -o libOpenCL.so clshim.c -ldl
 * Check after every llama.cpp update that the shim exports every cl* import:
 *   comm -23 <(llvm-nm -D --undefined-only libggml-opencl.so | awk '$2 ~ /^cl[A-Z]/ {sub("@.*","",$2); print $2}' | sort) \
 *            <(llvm-nm -D --defined-only libOpenCL.so | awk '{print $3}' | sort)     # must print nothing
 *
 * Test-only build flags:
 *   -DCLSHIM_HIDE_NEW   pretend the vendor lacks the 2.1/3.0 functions
 *   -DCLSHIM_REPORT_20  also report "OpenCL 2.0" platform/device/C versions
 *   -DCLSHIM_LOG        print what was resolved to stderr
 *   -DCLSHIM_NO_VENDOR  find no vendor library (a phone without OpenCL)
 *   -DCLSHIM_OMIT_NEW   do not export them at all (reproduces the link error)
 */
#include <dlfcn.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

typedef int32_t cl_int;
typedef uint32_t cl_uint;
typedef uint64_t cl_ulong;
typedef cl_ulong cl_bitfield;
typedef cl_uint cl_bool;
typedef void *cl_platform_id, *cl_device_id, *cl_context, *cl_command_queue,
    *cl_mem, *cl_program, *cl_kernel, *cl_event;
typedef intptr_t cl_context_properties;
typedef cl_ulong cl_mem_properties;

#define CL_SUCCESS 0
#define CL_INVALID_VALUE (-30)
#define CL_INVALID_OPERATION (-59)
#define CL_INVALID_PROPERTY (-64)
#define CL_PLATFORM_NOT_FOUND_KHR (-1001)
#define CL_QUEUE_PROPERTIES 0x1093

#define EXPORT __attribute__((visibility("default")))

static void *g_vendor;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;

#define CL_FUNCS(X)                                                            \
    X(clBuildProgram) X(clCreateBuffer) X(clCreateBufferWithProperties)        \
    X(clCreateCommandQueue) X(clCreateCommandQueueWithProperties)              \
    X(clCreateContext) X(clCreateImage)                                        \
    X(clCreateKernel) X(clCreateProgramWithBinary)                             \
    X(clCreateProgramWithSource) X(clCreateSubBuffer)                          \
    X(clEnqueueBarrierWithWaitList) X(clEnqueueCopyBuffer)                     \
    X(clEnqueueFillBuffer) X(clEnqueueMapBuffer)                               \
    X(clEnqueueMarkerWithWaitList) X(clEnqueueNDRangeKernel)                   \
    X(clEnqueueReadBuffer) X(clEnqueueUnmapMemObject) X(clEnqueueWriteBuffer)  \
    X(clFinish) X(clFlush) X(clGetDeviceIDs) X(clGetDeviceInfo)                \
    X(clGetExtensionFunctionAddressForPlatform)                                \
    X(clGetKernelSubGroupInfo) X(clGetKernelSubGroupInfoKHR)                   \
    X(clGetKernelWorkGroupInfo) X(clGetPlatformIDs) X(clGetPlatformInfo)       \
    X(clGetProgramBuildInfo) X(clGetProgramInfo)                               \
    X(clReleaseCommandQueue) X(clReleaseEvent)                                 \
    X(clReleaseKernel) X(clReleaseMemObject) X(clReleaseProgram)               \
    X(clSetKernelArg) X(clWaitForEvents)

#define DECL_PTR(n) static void *p_##n;
CL_FUNCS(DECL_PTR)

static const char *const k_paths[] = {
#ifdef CLSHIM_NO_VENDOR /* test only: behave like a phone without OpenCL */
    "/nonexistent/libOpenCL.so",
#else
    "/vendor/lib64/libOpenCL.so",
    "/system/vendor/lib64/libOpenCL.so",
    "/system/lib64/libOpenCL.so",
    "/vendor/lib64/egl/libOpenCL.so",
#endif
};

static void *self_handle_addr(void) { return (void *)&self_handle_addr; }

static void resolve(void) {
    Dl_info self;
    int have_self = dladdr(self_handle_addr(), &self);
    for (size_t i = 0; i < sizeof(k_paths) / sizeof(k_paths[0]) && !g_vendor; i++) {
        void *h = dlopen(k_paths[i], RTLD_NOW | RTLD_LOCAL);
        if (!h) continue;
        /* Never forward to ourselves (would recurse forever). */
        void *probe = dlsym(h, "clGetPlatformIDs");
        Dl_info pi;
        if (!probe || (have_self && dladdr(probe, &pi) && pi.dli_fbase == self.dli_fbase)) {
            dlclose(h);
            continue;
        }
        g_vendor = h;
    }
    if (!g_vendor) {
#ifdef CLSHIM_LOG
        fprintf(stderr, "clshim: no vendor libOpenCL.so: %s\n", dlerror());
#endif
        return;
    }
#define LOAD(n) p_##n = dlsym(g_vendor, #n);
    CL_FUNCS(LOAD)
#ifdef CLSHIM_HIDE_NEW
    p_clCreateBufferWithProperties = NULL;
    p_clGetKernelSubGroupInfo = NULL;
#endif
#ifdef CLSHIM_LOG
#define SHOW(n) fprintf(stderr, "clshim: %-30s %s\n", #n, p_##n ? "vendor" : "MISSING");
    CL_FUNCS(SHOW)
#endif
}

#define INIT() pthread_once(&g_once, resolve)

/* Forwarder for functions returning cl_int. */
#define FWD_INT(name, params, args)                                            \
    EXPORT cl_int name params {                                                \
        INIT();                                                                \
        if (!p_##name) return CL_INVALID_OPERATION;                            \
        return ((cl_int(*) params)p_##name) args;                              \
    }

/* Forwarder for functions returning an object and taking cl_int *errcode_ret last. */
#define FWD_OBJ(ret, name, params, args)                                       \
    EXPORT ret name params {                                                   \
        INIT();                                                                \
        if (!p_##name) {                                                       \
            if (errcode_ret) *errcode_ret = CL_INVALID_OPERATION;              \
            return NULL;                                                       \
        }                                                                      \
        return ((ret(*) params)p_##name) args;                                 \
    }

EXPORT cl_int clBuildProgram(cl_program program, cl_uint num_devices, const cl_device_id *device_list,
                             const char *options, void (*pfn_notify)(cl_program, void *), void *user_data) {
    INIT();
    if (!p_clBuildProgram) return CL_INVALID_OPERATION;
#ifdef CLSHIM_LOG
    static int logged;
    if (!logged++) fprintf(stderr, "clshim: first clBuildProgram options: %s\n", options ? options : "");
#endif
    return ((cl_int(*)(cl_program, cl_uint, const cl_device_id *, const char *, void (*)(cl_program, void *), void *))
                p_clBuildProgram)(program, num_devices, device_list, options, pfn_notify, user_data);
}

FWD_OBJ(cl_mem, clCreateBuffer,
        (cl_context context, cl_bitfield flags, size_t size, void *host_ptr, cl_int *errcode_ret),
        (context, flags, size, host_ptr, errcode_ret))

#ifndef CLSHIM_OMIT_NEW
EXPORT cl_mem clCreateBufferWithProperties(cl_context context, const cl_mem_properties *properties,
                                           cl_bitfield flags, size_t size, void *host_ptr,
                                           cl_int *errcode_ret) {
    INIT();
    if (p_clCreateBufferWithProperties)
        return ((cl_mem(*)(cl_context, const cl_mem_properties *, cl_bitfield, size_t, void *, cl_int *))
                    p_clCreateBufferWithProperties)(context, properties, flags, size, host_ptr, errcode_ret);
    /* Pre-3.0 driver: no properties means a plain buffer; anything else is unsupported. */
    if (!properties || properties[0] == 0) return clCreateBuffer(context, flags, size, host_ptr, errcode_ret);
    if (errcode_ret) *errcode_ret = CL_INVALID_PROPERTY;
    return NULL;
}
#endif

FWD_OBJ(cl_command_queue, clCreateCommandQueue,
        (cl_context context, cl_device_id device, cl_bitfield properties, cl_int *errcode_ret),
        (context, device, properties, errcode_ret))

/* OpenCL 2.0's way to make a queue (llama.cpp's builds after b12800 ask for a recordable one with it). */
EXPORT cl_command_queue clCreateCommandQueueWithProperties(cl_context context, cl_device_id device,
                                                           const cl_ulong *properties, cl_int *errcode_ret) {
    INIT();
    if (p_clCreateCommandQueueWithProperties)
        return ((cl_command_queue(*)(cl_context, cl_device_id, const cl_ulong *, cl_int *))
                    p_clCreateCommandQueueWithProperties)(context, device, properties, errcode_ret);
    /* An older driver: the older call takes the plain properties; anything else is unsupported. */
    cl_bitfield plain = 0;
    for (const cl_ulong *p = properties; p && *p; p += 2) {
        if (*p != CL_QUEUE_PROPERTIES) {
            if (errcode_ret) *errcode_ret = CL_INVALID_PROPERTY;
            return NULL;
        }
        plain = p[1];
    }
    return clCreateCommandQueue(context, device, plain, errcode_ret);
}

FWD_OBJ(cl_context, clCreateContext,
        (const cl_context_properties *properties, cl_uint num_devices, const cl_device_id *devices,
         void (*pfn_notify)(const char *, const void *, size_t, void *), void *user_data,
         cl_int *errcode_ret),
        (properties, num_devices, devices, pfn_notify, user_data, errcode_ret))

FWD_OBJ(cl_mem, clCreateImage,
        (cl_context context, cl_bitfield flags, const void *image_format, const void *image_desc,
         void *host_ptr, cl_int *errcode_ret),
        (context, flags, image_format, image_desc, host_ptr, errcode_ret))

FWD_OBJ(cl_kernel, clCreateKernel,
        (cl_program program, const char *kernel_name, cl_int *errcode_ret),
        (program, kernel_name, errcode_ret))

FWD_OBJ(cl_program, clCreateProgramWithBinary,
        (cl_context context, cl_uint num_devices, const cl_device_id *device_list, const size_t *lengths,
         const unsigned char **binaries, cl_int *binary_status, cl_int *errcode_ret),
        (context, num_devices, device_list, lengths, binaries, binary_status, errcode_ret))

FWD_OBJ(cl_program, clCreateProgramWithSource,
        (cl_context context, cl_uint count, const char **strings, const size_t *lengths, cl_int *errcode_ret),
        (context, count, strings, lengths, errcode_ret))

FWD_OBJ(cl_mem, clCreateSubBuffer,
        (cl_mem buffer, cl_bitfield flags, cl_uint buffer_create_type, const void *buffer_create_info,
         cl_int *errcode_ret),
        (buffer, flags, buffer_create_type, buffer_create_info, errcode_ret))

FWD_INT(clEnqueueBarrierWithWaitList,
        (cl_command_queue q, cl_uint n, const cl_event *wl, cl_event *ev), (q, n, wl, ev))

FWD_INT(clEnqueueCopyBuffer,
        (cl_command_queue q, cl_mem src, cl_mem dst, size_t src_off, size_t dst_off, size_t size,
         cl_uint n, const cl_event *wl, cl_event *ev),
        (q, src, dst, src_off, dst_off, size, n, wl, ev))

FWD_INT(clEnqueueFillBuffer,
        (cl_command_queue q, cl_mem buf, const void *pattern, size_t pattern_size, size_t offset,
         size_t size, cl_uint n, const cl_event *wl, cl_event *ev),
        (q, buf, pattern, pattern_size, offset, size, n, wl, ev))

FWD_OBJ(void *, clEnqueueMapBuffer,
        (cl_command_queue q, cl_mem buf, cl_bool blocking, cl_bitfield map_flags, size_t offset,
         size_t size, cl_uint n, const cl_event *wl, cl_event *ev, cl_int *errcode_ret),
        (q, buf, blocking, map_flags, offset, size, n, wl, ev, errcode_ret))

FWD_INT(clEnqueueMarkerWithWaitList,
        (cl_command_queue q, cl_uint n, const cl_event *wl, cl_event *ev), (q, n, wl, ev))

FWD_INT(clEnqueueNDRangeKernel,
        (cl_command_queue q, cl_kernel k, cl_uint work_dim, const size_t *gwo, const size_t *gws,
         const size_t *lws, cl_uint n, const cl_event *wl, cl_event *ev),
        (q, k, work_dim, gwo, gws, lws, n, wl, ev))

FWD_INT(clEnqueueReadBuffer,
        (cl_command_queue q, cl_mem buf, cl_bool blocking, size_t offset, size_t size, void *ptr,
         cl_uint n, const cl_event *wl, cl_event *ev),
        (q, buf, blocking, offset, size, ptr, n, wl, ev))

FWD_INT(clEnqueueUnmapMemObject,
        (cl_command_queue q, cl_mem mem, void *mapped, cl_uint n, const cl_event *wl, cl_event *ev),
        (q, mem, mapped, n, wl, ev))

FWD_INT(clEnqueueWriteBuffer,
        (cl_command_queue q, cl_mem buf, cl_bool blocking, size_t offset, size_t size, const void *ptr,
         cl_uint n, const cl_event *wl, cl_event *ev),
        (q, buf, blocking, offset, size, ptr, n, wl, ev))

FWD_INT(clFinish, (cl_command_queue q), (q))
FWD_INT(clFlush, (cl_command_queue q), (q))

FWD_INT(clGetDeviceIDs,
        (cl_platform_id platform, cl_bitfield device_type, cl_uint num_entries, cl_device_id *devices,
         cl_uint *num_devices),
        (platform, device_type, num_entries, devices, num_devices))

#ifdef CLSHIM_REPORT_20
/* Test only: turn "OpenCL 3.0 ..." / "OpenCL C 3.0 ..." into 2.0 in place. */
static void downgrade(void *v, size_t size) {
    char *s = (char *)v;
    if (!s) return;
    size_t off = !strncmp(s, "OpenCL C ", 9) ? 9 : !strncmp(s, "OpenCL ", 7) ? 7 : 0;
    if (off && size > off + 2 && s[off] == '3' && s[off + 1] == '.') s[off] = '2', s[off + 2] = '0';
}
#endif

EXPORT cl_int clGetDeviceInfo(cl_device_id device, cl_uint param_name, size_t param_value_size,
                              void *param_value, size_t *param_value_size_ret) {
    INIT();
    if (!p_clGetDeviceInfo) return CL_INVALID_OPERATION;
    cl_int r = ((cl_int(*)(cl_device_id, cl_uint, size_t, void *, size_t *))p_clGetDeviceInfo)(
        device, param_name, param_value_size, param_value, param_value_size_ret);
#ifdef CLSHIM_REPORT_20
    if (r == CL_SUCCESS && (param_name == 0x102F /* DEVICE_VERSION */ || param_name == 0x103D /* OPENCL_C_VERSION */))
        downgrade(param_value, param_value_size);
#endif
    return r;
}

/* NULL is the answer for a function a platform doesn't have. */
EXPORT void *clGetExtensionFunctionAddressForPlatform(cl_platform_id platform, const char *name) {
    INIT();
    if (!p_clGetExtensionFunctionAddressForPlatform) return NULL;
    return ((void *(*)(cl_platform_id, const char *))p_clGetExtensionFunctionAddressForPlatform)(platform, name);
}

#ifndef CLSHIM_OMIT_NEW
EXPORT cl_int clGetKernelSubGroupInfo(cl_kernel kernel, cl_device_id device, cl_uint param_name,
                                      size_t input_value_size, const void *input_value,
                                      size_t param_value_size, void *param_value,
                                      size_t *param_value_size_ret) {
    typedef cl_int (*fn)(cl_kernel, cl_device_id, cl_uint, size_t, const void *, size_t, void *, size_t *);
    INIT();
    /* 2.0 drivers with cl_khr_subgroups export the KHR name with the same signature. */
    void *f = p_clGetKernelSubGroupInfo ? p_clGetKernelSubGroupInfo : p_clGetKernelSubGroupInfoKHR;
    if (!f) return CL_INVALID_OPERATION;
    return ((fn)f)(kernel, device, param_name, input_value_size, input_value, param_value_size,
                   param_value, param_value_size_ret);
}
#endif

FWD_INT(clGetKernelWorkGroupInfo,
        (cl_kernel k, cl_device_id d, cl_uint name, size_t size, void *value, size_t *size_ret),
        (k, d, name, size, value, size_ret))

EXPORT cl_int clGetPlatformIDs(cl_uint num_entries, cl_platform_id *platforms, cl_uint *num_platforms) {
    INIT();
    if (!p_clGetPlatformIDs) {
        if (num_platforms) *num_platforms = 0;
        return CL_PLATFORM_NOT_FOUND_KHR;
    }
    return ((cl_int(*)(cl_uint, cl_platform_id *, cl_uint *))p_clGetPlatformIDs)(num_entries, platforms,
                                                                               num_platforms);
}

EXPORT cl_int clGetPlatformInfo(cl_platform_id platform, cl_uint param_name, size_t param_value_size,
                                void *param_value, size_t *param_value_size_ret) {
    INIT();
    if (!p_clGetPlatformInfo) return CL_INVALID_OPERATION;
    cl_int r = ((cl_int(*)(cl_platform_id, cl_uint, size_t, void *, size_t *))p_clGetPlatformInfo)(
        platform, param_name, param_value_size, param_value, param_value_size_ret);
#ifdef CLSHIM_REPORT_20
    if (r == CL_SUCCESS && param_name == 0x0901 /* PLATFORM_VERSION */) downgrade(param_value, param_value_size);
#endif
    return r;
}

FWD_INT(clGetProgramBuildInfo,
        (cl_program p, cl_device_id d, cl_uint name, size_t size, void *value, size_t *size_ret),
        (p, d, name, size, value, size_ret))

FWD_INT(clGetProgramInfo,
        (cl_program p, cl_uint name, size_t size, void *value, size_t *size_ret),
        (p, name, size, value, size_ret))

FWD_INT(clReleaseCommandQueue, (cl_command_queue q), (q))
FWD_INT(clReleaseEvent, (cl_event e), (e))
FWD_INT(clReleaseKernel, (cl_kernel k), (k))
FWD_INT(clReleaseMemObject, (cl_mem m), (m))
FWD_INT(clReleaseProgram, (cl_program p), (p))

FWD_INT(clSetKernelArg,
        (cl_kernel k, cl_uint index, size_t size, const void *value), (k, index, size, value))

FWD_INT(clWaitForEvents, (cl_uint n, const cl_event *list), (n, list))
