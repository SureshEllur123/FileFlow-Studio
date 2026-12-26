// Real-ESRGAN NCNN native JNI tiled inference bridge for FileFlow Studio.
// Uses prepadding (default 10px) with replicate border clamping, Vulkan GPU compute
// when supported with automatic CPU fallback, alpha preservation, and per-tile
// progress/cancellation callbacks into Kotlin.

#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "cpu.h"
#include "net.h"

#define LOG_TAG "FileFlowNCNN"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_gpu_mutex;

struct EsrganSession {
    ncnn::Net net;
    std::string param_path;
    std::string bin_path;
    int scale = 4;
    bool use_vulkan = false;

    bool load(bool enable_vulkan) {
        net.clear();
        use_vulkan = enable_vulkan && (ncnn::get_gpu_count() > 0);
        net.opt.use_vulkan_compute = use_vulkan;
        net.opt.use_fp16_packed = true;
        net.opt.use_fp16_storage = true;
        net.opt.use_fp16_arithmetic = false;
        net.opt.use_int8_inference = false;
        net.opt.num_threads = std::max(1, ncnn::get_big_cpu_count());

        const int pr = net.load_param(param_path.c_str());
        const int br = net.load_model(bin_path.c_str());
        if (pr != 0 || br != 0) {
            LOGE("Failed to load NCNN model (vulkan=%d): param=%d bin=%d", use_vulkan, pr, br);
            return false;
        }
        LOGI("Loaded Real-ESRGAN scale=%dx vulkan=%d threads=%d", scale, use_vulkan, net.opt.num_threads);
        return true;
    }
};

inline uint8_t clamp_u8(float v) {
    int i = static_cast<int>(std::lround(v * 255.0f));
    if (i < 0) return 0;
    if (i > 255) return 255;
    return static_cast<uint8_t>(i);
}

inline int clamp_int(int v, int lo, int hi) {
    return std::max(lo, std::min(v, hi));
}

bool run_tile(
        ncnn::Net& net,
        const std::vector<jint>& argb,
        int img_w,
        int img_h,
        int tile_x0,
        int tile_y0,
        int tile_w,
        int tile_h,
        int pad,
        int scale,
        std::vector<jint>& out_argb,
        int out_w) {
    const int in_tile_w = tile_w + pad * 2;
    const int in_tile_h = tile_h + pad * 2;
    const int plane_size = in_tile_w * in_tile_h;

    ncnn::Mat in(in_tile_w, in_tile_h, 3);
    float* r_ptr = in.channel(0);
    float* g_ptr = in.channel(1);
    float* b_ptr = in.channel(2);

    const float inv255 = 1.0f / 255.0f;
    for (int y = 0; y < in_tile_h; ++y) {
        const int sy = clamp_int(tile_y0 + y - pad, 0, img_h - 1);
        const int row_src = sy * img_w;
        const int row_dst = y * in_tile_w;
        for (int x = 0; x < in_tile_w; ++x) {
            const int sx = clamp_int(tile_x0 + x - pad, 0, img_w - 1);
            const uint32_t px = static_cast<uint32_t>(argb[row_src + sx]);
            r_ptr[row_dst + x] = static_cast<float>((px >> 16) & 0xFFu) * inv255;
            g_ptr[row_dst + x] = static_cast<float>((px >> 8) & 0xFFu) * inv255;
            b_ptr[row_dst + x] = static_cast<float>(px & 0xFFu) * inv255;
        }
    }
    (void)plane_size;

    ncnn::Extractor ex = net.create_extractor();
    ex.set_light_mode(true);
    if (ex.input("data", in) != 0) {
        LOGE("ex.input('data') failed");
        return false;
    }

    ncnn::Mat out;
    if (ex.extract("output", out) != 0) {
        LOGE("ex.extract('output') failed");
        return false;
    }

    if (out.c < 3 || out.w < (tile_w + pad) * scale || out.h < (tile_h + pad) * scale) {
        LOGE("Unexpected NCNN output shape: c=%d w=%d h=%d", out.c, out.w, out.h);
        return false;
    }

    const int out_pad = pad * scale;
    const int out_tile_w = tile_w * scale;
    const int out_tile_h = tile_h * scale;
    const float* or_ptr = out.channel(0);
    const float* og_ptr = out.channel(1);
    const float* ob_ptr = out.channel(2);

    for (int y = 0; y < out_tile_h; ++y) {
        const int src_row = (y + out_pad) * out.w + out_pad;
        const int dst_row = (tile_y0 * scale + y) * out_w + (tile_x0 * scale);
        for (int x = 0; x < out_tile_w; ++x) {
            const uint8_t r = clamp_u8(or_ptr[src_row + x]);
            const uint8_t g = clamp_u8(og_ptr[src_row + x]);
            const uint8_t b = clamp_u8(ob_ptr[src_row + x]);
            out_argb[dst_row + x] = static_cast<jint>(
                    0xFF000000u |
                    (static_cast<uint32_t>(r) << 16) |
                    (static_cast<uint32_t>(g) << 8) |
                    static_cast<uint32_t>(b));
        }
    }
    return true;
}

void apply_bilinear_alpha(
        const std::vector<jint>& src_argb,
        int src_w,
        int src_h,
        std::vector<jint>& dst_argb,
        int dst_w,
        int dst_h) {
    bool has_alpha = false;
    for (jint px : src_argb) {
        if (((static_cast<uint32_t>(px) >> 24) & 0xFFu) < 255u) {
            has_alpha = true;
            break;
        }
    }
    if (!has_alpha) return;

    const float scale_x = static_cast<float>(src_w) / static_cast<float>(dst_w);
    const float scale_y = static_cast<float>(src_h) / static_cast<float>(dst_h);
    for (int y = 0; y < dst_h; ++y) {
        const float fy = (y + 0.5f) * scale_y - 0.5f;
        const int y0 = clamp_int(static_cast<int>(std::floor(fy)), 0, src_h - 1);
        const int y1 = clamp_int(y0 + 1, 0, src_h - 1);
        const float wy = std::max(0.0f, std::min(1.0f, fy - y0));
        for (int x = 0; x < dst_w; ++x) {
            const float fx = (x + 0.5f) * scale_x - 0.5f;
            const int x0 = clamp_int(static_cast<int>(std::floor(fx)), 0, src_w - 1);
            const int x1 = clamp_int(x0 + 1, 0, src_w - 1);
            const float wx = std::max(0.0f, std::min(1.0f, fx - x0));

            const float a00 = static_cast<float>((static_cast<uint32_t>(src_argb[y0 * src_w + x0]) >> 24) & 0xFFu);
            const float a10 = static_cast<float>((static_cast<uint32_t>(src_argb[y0 * src_w + x1]) >> 24) & 0xFFu);
            const float a01 = static_cast<float>((static_cast<uint32_t>(src_argb[y1 * src_w + x0]) >> 24) & 0xFFu);
            const float a11 = static_cast<float>((static_cast<uint32_t>(src_argb[y1 * src_w + x1]) >> 24) & 0xFFu);

            const float a0 = a00 + (a10 - a00) * wx;
            const float a1 = a01 + (a11 - a01) * wx;
            const uint32_t a = static_cast<uint32_t>(clamp_int(static_cast<int>(std::lround(a0 + (a1 - a0) * wy)), 0, 255));
            const int idx = y * dst_w + x;
            dst_argb[idx] = static_cast<jint>((static_cast<uint32_t>(dst_argb[idx]) & 0x00FFFFFFu) | (a << 24));
        }
    }
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_fileflow_studio_ai_NcnnUpscalerBridge_nativeInitModel(
        JNIEnv* env,
        jobject /* thiz */,
        jstring param_path,
        jstring bin_path,
        jint scale,
        jboolean use_vulkan) {
    const char* p = env->GetStringUTFChars(param_path, nullptr);
    const char* b = env->GetStringUTFChars(bin_path, nullptr);

    auto session = std::make_unique<EsrganSession>();
    session->param_path = p ? p : "";
    session->bin_path = b ? b : "";
    session->scale = (scale == 2) ? 2 : 4;

    env->ReleaseStringUTFChars(param_path, p);
    env->ReleaseStringUTFChars(bin_path, b);

    std::lock_guard<std::mutex> lock(g_gpu_mutex);
    if (!session->load(use_vulkan == JNI_TRUE)) {
        if (use_vulkan == JNI_TRUE) {
            LOGI("Retrying Real-ESRGAN initialization on CPU fallback");
            if (!session->load(false)) return 0L;
        } else {
            return 0L;
        }
    }
    return reinterpret_cast<jlong>(session.release());
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_fileflow_studio_ai_NcnnUpscalerBridge_nativeUpscaleArgb(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle,
        jintArray input_pixels,
        jint width,
        jint height,
        jint tile_size,
        jint tile_pad,
        jobject callback) {
    if (handle == 0L || width <= 0 || height <= 0) return nullptr;
    auto* session = reinterpret_cast<EsrganSession*>(handle);

    const int eff_tile = std::max(64, tile_size);
    const int eff_pad = std::max(4, tile_pad);
    const int in_count = width * height;
    std::vector<jint> argb(in_count);
    env->GetIntArrayRegion(input_pixels, 0, in_count, argb.data());

    const int out_w = width * session->scale;
    const int out_h = height * session->scale;
    std::vector<jint> out_argb(out_w * out_h, 0);

    const int tiles_x = (width + eff_tile - 1) / eff_tile;
    const int tiles_y = (height + eff_tile - 1) / eff_tile;
    const int total_tiles = tiles_x * tiles_y;

    jmethodID cb_method = nullptr;
    if (callback != nullptr) {
        jclass cb_cls = env->GetObjectClass(callback);
        cb_method = env->GetMethodID(cb_cls, "onTileProgress", "(II)Z");
        env->DeleteLocalRef(cb_cls);
    }

    int done_tiles = 0;
    for (int ty = 0; ty < tiles_y; ++ty) {
        const int y0 = ty * eff_tile;
        const int th = std::min(eff_tile, height - y0);
        for (int tx = 0; tx < tiles_x; ++tx) {
            const int x0 = tx * eff_tile;
            const int tw = std::min(eff_tile, width - x0);

            bool ok = false;
            {
                std::lock_guard<std::mutex> lock(g_gpu_mutex);
                ok = run_tile(session->net, argb, width, height, x0, y0, tw, th, eff_pad, session->scale, out_argb, out_w);
                if (!ok && session->use_vulkan) {
                    LOGI("Vulkan tile failed; falling back to CPU for remaining inference");
                    if (session->load(false)) {
                        ok = run_tile(session->net, argb, width, height, x0, y0, tw, th, eff_pad, session->scale, out_argb, out_w);
                    }
                }
            }
            if (!ok) {
                return nullptr;
            }

            ++done_tiles;
            if (callback != nullptr && cb_method != nullptr) {
                jboolean keep_going = env->CallBooleanMethod(callback, cb_method, done_tiles, total_tiles);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    return nullptr;
                }
                if (keep_going == JNI_FALSE) {
                    LOGI("Cancelled after tile %d/%d", done_tiles, total_tiles);
                    return nullptr;
                }
            }
        }
    }

    apply_bilinear_alpha(argb, width, height, out_argb, out_w, out_h);

    jintArray result = env->NewIntArray(static_cast<jsize>(out_argb.size()));
    if (result == nullptr) return nullptr;
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(out_argb.size()), out_argb.data());
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_fileflow_studio_ai_NcnnUpscalerBridge_nativeReleaseModel(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle) {
    if (handle != 0L) {
        std::lock_guard<std::mutex> lock(g_gpu_mutex);
        auto* session = reinterpret_cast<EsrganSession*>(handle);
        delete session;
    }
}
