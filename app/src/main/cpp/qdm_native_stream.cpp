#include <jni.h>
#include <android/log.h>
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/sendfile.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#define LOG_TAG "QdmNativeStream"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr size_t kRingBufferBytes = 32ULL * 1024ULL * 1024ULL; // 32 MB ring buffer per active stream
constexpr size_t kSendChunkBytes = 4ULL * 1024ULL * 1024ULL;   // 4 MB zero-copy chunks
constexpr int kSocketBufBytes = 8 * 1024 * 1024;               // 8 MB SO_SNDBUF / SO_RCVBUF
constexpr int64_t kTelemetryIntervalMs = 300;                  // Batched JNI telemetry every 300ms

std::atomic<uint64_t> g_total_bytes_sent{0};
std::atomic<uint64_t> g_last_rate_bps{0};
std::atomic<int32_t> g_active_streams{0};

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

void tuneSocket(int fd) {
    if (fd < 0) return;
    int one = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
    setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
    int buf = kSocketBufBytes;
    setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &buf, sizeof(buf));
    setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &buf, sizeof(buf));
}

bool sendAll(int sockFd, const uint8_t* data, size_t len) {
    size_t sentTotal = 0;
    while (sentTotal < len) {
        ssize_t n = send(sockFd, data + sentTotal, len - sentTotal, MSG_NOSIGNAL);
        if (n > 0) {
            sentTotal += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            usleep(1000);
            continue;
        } else {
            return false;
        }
    }
    return true;
}

jlong streamFdInternal(
    int fileFd,
    int sockFd,
    int64_t startOffset,
    int64_t length,
    jboolean preferZeroCopy,
    jboolean closeFileFd
) {
    if (fileFd < 0 || sockFd < 0 || startOffset < 0 || length <= 0) {
        if (closeFileFd && fileFd >= 0) close(fileFd);
        return -1;
    }

    tuneSocket(sockFd);
    g_active_streams.fetch_add(1, std::memory_order_relaxed);

    // Tell kernel to perform aggressive sequential read-ahead
#if defined(POSIX_FADV_SEQUENTIAL)
    posix_fadvise64(fileFd, static_cast<off64_t>(startOffset), static_cast<off64_t>(length), POSIX_FADV_SEQUENTIAL);
#endif

    int64_t remaining = length;
    int64_t totalSent = 0;
    off64_t offset = static_cast<off64_t>(startOffset);
    int64_t lastEmitMs = nowMs();
    int64_t bytesSinceEmit = 0;

    // Primary path: zero-copy kernel sendfile64() in 4 MB slices
    bool fallbackNeeded = (preferZeroCopy == JNI_FALSE);
    if (!fallbackNeeded) {
        while (remaining > 0) {
            size_t want = static_cast<size_t>(std::min<int64_t>(remaining, static_cast<int64_t>(kSendChunkBytes)));
            ssize_t sent = sendfile64(sockFd, fileFd, &offset, want);
            if (sent > 0) {
                remaining -= sent;
                totalSent += sent;
                bytesSinceEmit += sent;
                g_total_bytes_sent.fetch_add(static_cast<uint64_t>(sent), std::memory_order_relaxed);

                int64_t t = nowMs();
                int64_t dt = t - lastEmitMs;
                if (dt >= kTelemetryIntervalMs) {
                    uint64_t rate = static_cast<uint64_t>((bytesSinceEmit * 1000LL) / std::max<int64_t>(1, dt));
                    g_last_rate_bps.store(rate, std::memory_order_relaxed);
                    lastEmitMs = t;
                    bytesSinceEmit = 0;
                }
            } else if (sent == 0) {
                // Sparse/growing file or EOF reached
                fallbackNeeded = (remaining > 0);
                break;
            } else {
                if (errno == EINTR) continue;
                if (errno == EAGAIN || errno == EWOULDBLOCK) {
                    usleep(1000);
                    continue;
                }
                if (errno == EINVAL || errno == ENOSYS || errno == ESPIPE) {
                    // File descriptor does not support sendfile (e.g., some content:// providers)
                    fallbackNeeded = true;
                    break;
                }
                // Client disconnected or fatal socket error
                LOGE("sendfile64 failed errno=%d", errno);
                totalSent = -1;
                fallbackNeeded = false;
                break;
            }
        }
    }

    // Secondary path: 32 MB ring-style read-ahead buffered streaming fallback
    if (fallbackNeeded && remaining > 0) {
        const size_t allocSize = static_cast<size_t>(std::min<int64_t>(remaining, static_cast<int64_t>(kRingBufferBytes)));
        const size_t chunkCap = std::max<size_t>(256ULL * 1024ULL, std::min<size_t>(allocSize, kSendChunkBytes));
        std::vector<uint8_t> ring(chunkCap);
        while (remaining > 0) {
            size_t toRead = static_cast<size_t>(std::min<int64_t>(remaining, static_cast<int64_t>(ring.size())));
            ssize_t r = pread64(fileFd, ring.data(), toRead, offset);
            if (r > 0) {
                if (!sendAll(sockFd, ring.data(), static_cast<size_t>(r))) {
                    totalSent = -1;
                    break;
                }
                offset += r;
                remaining -= r;
                totalSent += r;
                bytesSinceEmit += r;
                g_total_bytes_sent.fetch_add(static_cast<uint64_t>(r), std::memory_order_relaxed);

                int64_t t = nowMs();
                int64_t dt = t - lastEmitMs;
                if (dt >= kTelemetryIntervalMs) {
                    uint64_t rate = static_cast<uint64_t>((bytesSinceEmit * 1000LL) / std::max<int64_t>(1, dt));
                    g_last_rate_bps.store(rate, std::memory_order_relaxed);
                    lastEmitMs = t;
                    bytesSinceEmit = 0;
                }
            } else if (r == 0) {
                break;
            } else if (errno == EINTR) {
                continue;
            } else {
                LOGE("pread64 fallback failed errno=%d", errno);
                totalSent = -1;
                break;
            }
        }
    }

    int64_t endDt = nowMs() - lastEmitMs;
    if (bytesSinceEmit > 0 && endDt > 0) {
        uint64_t rate = static_cast<uint64_t>((bytesSinceEmit * 1000LL) / endDt);
        g_last_rate_bps.store(rate, std::memory_order_relaxed);
    }

    g_active_streams.fetch_sub(1, std::memory_order_relaxed);
    if (closeFileFd) close(fileFd);
    return totalSent;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("QDM-NDK-CPP/1.2.0 (sendfile64, 32MB-ring, 8MB-sock)");
}

JNIEXPORT jlong JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeGetRingBufferBytes(JNIEnv*, jclass) {
    return static_cast<jlong>(kRingBufferBytes);
}

JNIEXPORT jboolean JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeTuneSocket(JNIEnv*, jclass, jint sockFd) {
    if (sockFd < 0) return JNI_FALSE;
    tuneSocket(sockFd);
    return JNI_TRUE;
}

JNIEXPORT jlong JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeStreamFilePath(
    JNIEnv* env,
    jclass,
    jstring pathStr,
    jint sockFd,
    jlong startOffset,
    jlong length,
    jboolean preferZeroCopy
) {
    if (!pathStr) return -1;
    const char* path = env->GetStringUTFChars(pathStr, nullptr);
    if (!path) return -1;
    int fileFd = open64(path, O_RDONLY | O_LARGEFILE);
    env->ReleaseStringUTFChars(pathStr, path);
    if (fileFd < 0) {
        LOGE("open64 failed errno=%d", errno);
        return -1;
    }
    return streamFdInternal(fileFd, sockFd, startOffset, length, preferZeroCopy, JNI_TRUE);
}

JNIEXPORT jlong JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeStreamFd(
    JNIEnv*,
    jclass,
    jint fileFd,
    jint sockFd,
    jlong startOffset,
    jlong length,
    jboolean preferZeroCopy,
    jboolean closeFileFd
) {
    return streamFdInternal(fileFd, sockFd, startOffset, length, preferZeroCopy, closeFileFd);
}

JNIEXPORT jlongArray JNICALL
Java_com_qdm_downloadmanager_android_stream_NativeStreamEngine_nativeGetTelemetry(JNIEnv* env, jclass) {
    jlong values[3];
    values[0] = static_cast<jlong>(g_total_bytes_sent.load(std::memory_order_relaxed));
    values[1] = static_cast<jlong>(g_last_rate_bps.load(std::memory_order_relaxed));
    values[2] = static_cast<jlong>(g_active_streams.load(std::memory_order_relaxed));
    jlongArray arr = env->NewLongArray(3);
    if (arr) env->SetLongArrayRegion(arr, 0, 3, values);
    return arr;
}

} // extern "C"
