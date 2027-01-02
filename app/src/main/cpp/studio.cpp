#include <jni.h>

#include <fcntl.h>
#include <unistd.h>

#include <sys/mman.h>
#include <sys/stat.h>

#include <memory>
#include <string>
#include <vector>
#include <complex>

#include "Dsp.hpp"
#include "StemEngine.hpp"
#include "BeatGrid.hpp"
#include "PlaybackTempo.hpp"
#include "Loudness.hpp"
#include "Spectrum.hpp"
#include "Recognition.hpp"
#include "AudioOutput.hpp"

using namespace studio;

namespace {

struct RenderMeter {
    static constexpr int block = 8192;
    Loudness stats;
    std::array<float, block * 2> buffer;
};

// Owned by one playback, analysis or export session. Keep PCM on disk
// and map it read-only. An active mapping stays valid if the cache is unlinked.
struct StemMaps {
    std::string folder;
    size_t bytes = 0;
    StemEngine::Sources sources{};

    bool load(const std::string& path, size_t length) {
        folder = path;
        bytes = length;
        for (int i = 0; i < StemEngine::Count; ++i) {
            const std::string file = folder + "/" + std::to_string(i) + ".f32";
            const int fd = ::open(file.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
            if (fd < 0) return false;
            struct stat info{};
            const bool valid = fstat(fd, &info) == 0 && S_ISREG(info.st_mode) &&
                info.st_size == static_cast<off_t>(bytes);
            void* data = valid ? mmap(nullptr, bytes, PROT_READ, MAP_PRIVATE, fd, 0) : MAP_FAILED;
            close(fd);
            if (data == MAP_FAILED) return false;
            madvise(data, bytes, MADV_SEQUENTIAL);
            sources[i] = static_cast<const float*>(data);
        }
        return true;
    }
    ~StemMaps() {
        for (const float* source : sources) if (source) munmap(const_cast<float*>(source), bytes);
    }
};

struct Session {
    int file = -1;
    void* mapping = MAP_FAILED;
    size_t length = 0;
    int64_t frames = 0;
    std::unique_ptr<StemMaps> stems;
    std::unique_ptr<Engine> engine;
    void seek(int64_t at) {
        if (stems) static_cast<StemEngine&>(*engine).seekAll(at);
        else engine->seek(at);
    }
    std::unique_ptr<AudioOutput> output;
    std::unique_ptr<Session> previous;
    std::unique_ptr<RenderMeter> meter;

    // The writer only appends complete PCM frames. Map just the bytes already
    // present, then replace both reader pointers before releasing the old map.
    bool extend(int64_t requested) {
        if (requested <= frames) return true;
        struct stat info {};
        if (fstat(file, &info) != 0 || info.st_size / 8 < requested) return false;
        const auto bytes = static_cast<size_t>(info.st_size / 8) * 8;
        void* next = mmap(nullptr, bytes, PROT_READ, MAP_PRIVATE, file, 0);
        if (next == MAP_FAILED) return false;
        madvise(next, bytes, MADV_SEQUENTIAL);
        frames = bytes / 8;
        if (engine) engine->remap(static_cast<const float*>(next), frames);
        if (mapping != MAP_FAILED) munmap(mapping, length);
        mapping = next;
        length = bytes;
        return true;
    }

    ~Session() {
        output.reset();
        engine.reset();
        if (mapping != MAP_FAILED) munmap(mapping, length);
        if (file >= 0) close(file);
    }
};

Session* session(jlong handle) {
    return reinterpret_cast<Session*>(handle);
}

void fail(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) env->ThrowNew(type, message);
}

}

extern "C"
JNIEXPORT jlong JNICALL
Java_studio_audio_NativeAudio_open(JNIEnv* env, jobject, jstring path) {
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return 0;

    int fd = ::open(filename, O_RDONLY | O_CLOEXEC);
    env->ReleaseStringUTFChars(path, filename);

    if (fd < 0) {
        fail(env, "Cannot open PCM file");
        return 0;
    }

    auto s = std::make_unique<Session>();
    s->file = fd;
    if (!s->extend(1)) {
        fail(env, "PCM mapping failed");
        return 0;
    }

    try {
        s->engine = std::make_unique<Engine>(
            static_cast<const float*>(s->mapping),
            s->frames
        );
    } catch (...) {
        fail(env, "DSP initialization failed");
        return 0;
    }

    return reinterpret_cast<jlong>(s.release());
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_close(JNIEnv*, jobject, jlong handle) {
    delete session(handle);
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_configure(
    JNIEnv* env,
    jobject,
    jlong handle,
    jdoubleArray values,
    jlong start,
    jlong end,
    jboolean loop,
    jlong tail,
    jboolean immediate,
    jboolean growing,
    jlong cutAt,
    jlong cutFrames,
    jstring stemPath,
    jdoubleArray laneValues,
    jlongArray laneWindows,
    jint audible
) {
    auto* s = session(handle);
    if (!s) return;

    if (env->GetArrayLength(values) != PARAM_COUNT) {
        fail(env, "Invalid parameter count");
        return;
    }

    Params params {};
    env->GetDoubleArrayRegion(values, 0, PARAM_COUNT, params.data());

    for (double value : params) {
        if (!std::isfinite(value)) {
            fail(env, "Invalid DSP parameter");
            return;
        }
    }

    if (start < 0 || end <= start || cutAt < 0 || cutAt > end || cutFrames < 0 ||
        cutFrames > std::numeric_limits<int64_t>::max() - end) {
        fail(env, "Invalid audio selection");
        return;
    }
    if (!s->extend(end + cutFrames)) {
        fail(env, "Не удалось прочитать новую часть аудио");
        return;
    }
    LiveTrim edit;
    const auto heard = s->output ? s->output->position() : -1;
    const auto queued = s->output && s->output->queuedLoop();
    try {
        bool replaced = false;
        if (stemPath) {
            constexpr int N = StemEngine::Count;
            if (growing || !laneValues || !laneWindows ||
                env->GetArrayLength(laneValues) != N * PARAM_COUNT ||
                env->GetArrayLength(laneWindows) != N * 3) {
                fail(env, "Invalid stem layout");
                return;
            }
            StemEngine::Settings settings;
            std::array<jlong, N*3> ranges;
            env->GetLongArrayRegion(laneWindows, 0, N*3, ranges.data());
            StemEngine::Windows windows;
            std::copy(ranges.begin(), ranges.end(), windows.begin());
            for (int i = 0; i < N; ++i) {
                env->GetDoubleArrayRegion(laneValues, i*PARAM_COUNT, PARAM_COUNT, settings[i].data());
                if (windows[i*3] < 0 || windows[i*3+1] < windows[i*3] ||
                    windows[i*3+1] > s->frames ||
                    !std::all_of(settings[i].begin(), settings[i].end(), [](double x){ return std::isfinite(x); })) {
                    fail(env, "Invalid stem parameters");
                    return;
                }
            }
            const char* raw = env->GetStringUTFChars(stemPath, nullptr);
            if (!raw) return;
            const bool reuse = s->stems && s->stems->folder == raw;
            std::string path;
            if (!reuse) path = raw;
            env->ReleaseStringUTFChars(stemPath, raw);
            if (!reuse) {
                auto files = std::make_unique<StemMaps>();
                if (!files->load(path, s->length)) {
                    fail(env, "Stem PCM unavailable");
                    return;
                }
                auto next = std::make_unique<StemEngine>(files->sources, s->frames);
                s->engine = std::move(next);
                s->stems = std::move(files);
                replaced = true;
            }
            edit = static_cast<StemEngine&>(*s->engine).setMix(params, settings, windows,
                audible, start, end, loop, tail, immediate || replaced, cutAt, cutFrames, heard, queued);
        } else {
            if (s->stems) {
                s->engine = std::make_unique<Engine>(static_cast<const float*>(s->mapping), s->frames);
                s->stems.reset();
                replaced = true;
            }
            edit = s->engine->configure(params, start, end, loop, tail, immediate || replaced,
                growing, cutAt, cutFrames, heard, queued);
        }
        if (replaced && heard >= 0) {
            edit = {0, std::clamp<int64_t>(heard, start, end - 1)};
            s->seek(edit.seek);
        }
    } catch (...) {
        fail(env, "Could not prepare audio for mixing");
        return;
    }
    if (s->output) {
        s->output->applyEdit(edit);
        if (edit.seek >= 0) s->previous.reset();
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_seek(JNIEnv*, jobject, jlong handle, jlong position) {
    auto* s = session(handle);

    if (s) {

        s->seek(position);

        if (s->output) {
            s->output->seek(static_cast<int64_t>(s->engine->position));
            s->previous.reset();
        }
    }
}

extern "C"
JNIEXPORT jint JNICALL
Java_studio_audio_NativeAudio_process(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject buffer,
    jint frames
) {
    auto* s = session(handle);
    if (!s || frames <= 0) return 0;

    void* memory = env->GetDirectBufferAddress(buffer);
    const jlong capacity = env->GetDirectBufferCapacity(buffer);

    if (!memory || capacity < static_cast<jlong>(frames) * 8) {
        fail(env, "Invalid direct audio buffer");
        return 0;
    }

    return s->engine->process(static_cast<float*>(memory), frames);
}

// Own a separate session for analysis. No Oboe output, intermediate files,
// or synchronization with the main audio callback. Kotlin can cancel per block.
extern "C"
JNIEXPORT jint JNICALL
Java_studio_audio_NativeAudio_scanBlock(JNIEnv* env, jobject, jlong handle) {
    auto* s = session(handle);
    if (!s || !s->engine || s->output) {
        fail(env, "Invalid analysis session");
        return 0;
    }
    try {
        if (!s->meter) s->meter = std::make_unique<RenderMeter>();
        auto& meter = *s->meter;
        const int count = s->engine->process(meter.buffer.data(), RenderMeter::block);
        if (!meter.stats.process(meter.buffer.data(), count)) {
            fail(env, "Invalid audio samples");
            return 0;
        }
        return count;
    } catch (...) {
        fail(env, "Cannot measure audio");
        return 0;
    }
}

extern "C"
JNIEXPORT jdoubleArray JNICALL
Java_studio_audio_NativeAudio_scanResult(JNIEnv* env, jobject, jlong handle) {
    auto* s = session(handle);
    if (!s || !s->meter) {
        fail(env, "Invalid analysis session");
        return nullptr;
    }
    try {
        const auto report = s->meter->stats.report();
        const auto size = static_cast<jsize>(report.size());
        jdoubleArray result = env->NewDoubleArray(size);
        if (result && size > 0) env->SetDoubleArrayRegion(result, 0, size, report.data());
        return result;
    } catch (...) {
        fail(env, "Cannot read analysis results");
        return nullptr;
    }
}

extern "C"
JNIEXPORT jdouble JNICALL
Java_studio_audio_NativeAudio_position(JNIEnv*, jobject, jlong handle) {
    auto* s = session(handle);
    return s ? s->engine->position : 0.0;
}

extern "C"
JNIEXPORT jdouble JNICALL
Java_studio_audio_NativeAudio_peak(JNIEnv*, jobject, jlong handle) {
    auto* s = session(handle);
    return s ? s->engine->peak : 0.0;
}

extern "C"
JNIEXPORT jfloatArray JNICALL
Java_studio_audio_NativeAudio_waveform(
    JNIEnv* env,
    jobject,
    jlong handle,
    jint requested
) {
    auto* s = session(handle);
    if (!s) return env->NewFloatArray(0);

    const int width = std::clamp(static_cast<int>(requested), 1, 8192);
    const float* data = static_cast<const float*>(s->mapping);

    std::vector<float> values(width * 3, 0.0f);

    for (int x = 0; x < width; ++x) {
        const int64_t from = x * s->frames / width;
        const int64_t to = std::min<int64_t>(
            s->frames,
            std::max<int64_t>(from + 1, (x + 1) * s->frames / width)
        );

        float positive = 0.0f;
        float negative = 0.0f;
        double energy = 0.0;

        for (int64_t i = from; i < to; ++i) {
            const float l = data[i * 2];
            const float r = data[i * 2 + 1];

            positive = std::max(positive, std::max(l, r));
            negative = std::min(negative, std::min(l, r));
            energy += (static_cast<double>(l) * l + static_cast<double>(r) * r) * 0.5;
        }

        values[x * 3] = positive;
        values[x * 3 + 1] = negative;
        values[x * 3 + 2] = static_cast<float>(
            std::sqrt(energy / std::max<int64_t>(1, to - from))
        );
    }

    auto result = env->NewFloatArray(width * 3);
    if (result) env->SetFloatArrayRegion(result, 0, width * 3, values.data());
    return result;
}

extern "C"
JNIEXPORT jfloatArray JNICALL
Java_studio_audio_NativeAudio_eqCurve(
    JNIEnv* env,
    jobject,
    jdoubleArray values,
    jint requested
) {
    if (env->GetArrayLength(values) != PARAM_COUNT) {
        return env->NewFloatArray(0);
    }

    Params p {};
    env->GetDoubleArrayRegion(values, 0, PARAM_COUNT, p.data());

    const int count = std::clamp(static_cast<int>(requested), 2, 2048);
    std::vector<float> result(count);
    std::array<Coeff, 10> filters {};

    for (int i = 0; i < 10; ++i) {
        const int base = 48 + i * 3;
        filters[i] = coefficients(
            FilterType::Bell,
            p[base],
            p[base + 2],
            p[base + 1]
        );
    }

    for (int x = 0; x < count; ++x) {
        const double f = 20.0 * std::pow(
            1000.0,
            static_cast<double>(x) / (count - 1)
        );

        const double omega = TAU * f / SR;
        const std::complex<double> z = std::polar(1.0, -omega);
        const auto z2 = z * z;

        double db = 0.0;

        for (const auto& c : filters) {
            const auto numerator = c[0] + c[1] * z + c[2] * z2;
            const auto denominator = 1.0 + c[3] * z + c[4] * z2;

            db += 10.0 * std::log10(std::max(
                1e-15,
                std::norm(numerator) / std::max(1e-15, std::norm(denominator))
            ));
        }

        result[x] = static_cast<float>(db);
    }

    auto output = env->NewFloatArray(count);
    if (output) env->SetFloatArrayRegion(output, 0, count, result.data());
    return output;
}


extern "C"
JNIEXPORT jboolean JNICALL
Java_studio_audio_NativeAudio_openOutput(JNIEnv*, jobject, jlong handle) {

    auto* s = session(handle);

    if (!s || !s->engine) return JNI_FALSE;

    try {

        s->output = std::make_unique<AudioOutput>();

        if (!s->output->open(static_cast<int64_t>(s->engine->position))) {
            s->output.reset();
            return JNI_FALSE;
        }

        spectrumTap.clear();
        visualTap.clear();
        return JNI_TRUE;

    } catch (...) {

        s->output.reset();
        return JNI_FALSE;
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_outputLevel(JNIEnv*, jobject, jlong handle, jfloat level) {
    auto* s = session(handle);
    if (s && s->output) s->output->setLevel(level);
}

// Both handles belong to the same DSP producer. Success transfers ownership
// of the previous mapping to the new session until its last samples are mixed.
extern "C"
JNIEXPORT jboolean JNICALL
Java_studio_audio_NativeAudio_follow(JNIEnv*, jobject, jlong previous, jlong next, jint frames) {
    auto* a = session(previous);
    auto* b = session(next);
    if (!a || !b || a == b || !a->engine || !b->engine || !a->output || b->output) return JNI_FALSE;
    b->output = std::move(a->output);
    b->output->follow(*a->engine, std::clamp(static_cast<int>(frames), 0, 10 * SR));
    a->previous.reset();
    b->previous.reset(a);
    return JNI_TRUE;
}

extern "C"
JNIEXPORT jint JNICALL
Java_studio_audio_NativeAudio_pump(JNIEnv*, jobject, jlong handle) {

    auto* s = session(handle);

    if (!s || !s->output) return -1;

    const int status = s->output->pump(*s->engine);
    if (s->previous && !s->output->joining()) s->previous.reset();
    return status;
}

extern "C"
JNIEXPORT jlong JNICALL
Java_studio_audio_NativeAudio_playedPosition(JNIEnv*, jobject, jlong handle) {

    auto* s = session(handle);

    return s && s->output ? s->output->position() : 0;
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_studio_audio_NativeAudio_outputPeak(JNIEnv*, jobject, jlong handle) {

    auto* s = session(handle);

    return s && s->output ? s->output->peak() : 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_studio_audio_NativeAudio_underruns(JNIEnv*, jobject, jlong handle) {

    auto* s = session(handle);

    return s && s->output ? s->output->underruns() : 0;
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_enableSpectrum(JNIEnv*, jobject, jboolean enabled) {

    spectrumTap.enabled.store(enabled, std::memory_order_release);
    spectrumTap.clear();
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_studio_audio_NativeAudio_readScope(JNIEnv* env, jobject, jfloatArray destination) {
    // At most 100 ms of stereo PCM plus 5 ms for a rising-edge trigger.
    thread_local std::array<float, 5040 * 2> pcm;
    const auto count = env->GetArrayLength(destination);
    if (count < 2 || count % 2 || count > static_cast<jsize>(pcm.size())) return JNI_FALSE;
    if (!spectrumTap.snapshot(pcm.data(), count / 2)) return JNI_FALSE;
    env->SetFloatArrayRegion(destination, 0, count, pcm.data());
    return JNI_TRUE;
}


extern "C"
JNIEXPORT jboolean JNICALL
Java_studio_audio_NativeAudio_readSpectrum(
    JNIEnv* env,
    jobject,
    jfloatArray destination
) {

    const int count = env->GetArrayLength(destination);

    if (count < 2 || count > 1024) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(spectrumCalculationMutex);

    std::array<float, 1024> levels {};

    const bool success = spectrumAnalyzer().analyze(levels.data(), count);

    if (!success) return JNI_FALSE;

    env->SetFloatArrayRegion(destination, 0, count, levels.data());

    return JNI_TRUE;
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_studio_audio_NativeAudio_outputRms(JNIEnv*, jobject, jlong handle) {
    auto* s = session(handle);
    return s && s->output ? s->output->rms() : 0.0f;
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_enableVisuals(JNIEnv*, jobject, jboolean enabled) {
    visualTap.enable(enabled);
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_studio_audio_NativeAudio_readVisuals(JNIEnv* env, jobject, jfloatArray destination) {
    // FFT and envelopes run on the renderer's thread, never on Oboe's callback.
    thread_local ButterchurnLevels levels;
    ButterchurnLevels::Output values {};
    if (env->GetArrayLength(destination) < static_cast<jsize>(values.size()) ||
        !levels.read(visualTap, values)) return JNI_FALSE;
    env->SetFloatArrayRegion(destination, 0, values.size(), values.data());
    return JNI_TRUE;
}

extern "C"
JNIEXPORT void JNICALL
Java_studio_audio_NativeAudio_previewPcm(
    JNIEnv* env, jobject, jobject buffer, jint offset, jint length, jint channels, jint rate
) {
    const auto* data = static_cast<const int16_t*>(env->GetDirectBufferAddress(buffer));
    if (!data || offset < 0 || (offset & 1) || length <= 0 || channels < 1 || channels > 8 ||
        static_cast<jlong>(offset) + length > env->GetDirectBufferCapacity(buffer)) return;
    visualTap.pushPreview(data + offset / 2, length / (2 * channels), channels, rate);
}

extern "C"
JNIEXPORT jintArray JNICALL
Java_studio_audio_NativeAudio_musicPeaks(JNIEnv* env, jobject, jshortArray samples) {
    if (!samples) return nullptr;
    const int size = env->GetArrayLength(samples);
    if (size < 16000 || size > recognition::MaxSamples) return nullptr;
    try {
        std::vector<int16_t> input(size);
        env->GetShortArrayRegion(samples, 0, size, input.data());
        if (env->ExceptionCheck()) return nullptr;
        auto values = recognition::peaks(input.data(), size);
        const auto length = static_cast<jsize>(values.size());
        auto result = env->NewIntArray(length);
        if (result && length) env->SetIntArrayRegion(result, 0, length, values.data());
        return result;
    } catch (const std::bad_alloc&) {
        return nullptr;
    }
}

extern "C"
JNIEXPORT jdoubleArray JNICALL
Java_studio_audio_NativeAudio_tempo(JNIEnv* env, jobject, jstring path) {
    // Separate read-only mapping: playback may seek or stop during analysis.
    Session input;
    const char* filename = env->GetStringUTFChars(path, nullptr);
    if (!filename) return nullptr;
    input.file = ::open(filename, O_RDONLY | O_CLOEXEC);
    env->ReleaseStringUTFChars(path, filename);
    if (input.file < 0 || !input.extend(1)) return nullptr;
    try {
        auto result = playtempo::analyze(static_cast<const float*>(input.mapping), input.frames);
        if (result.bpm <= 0.) return nullptr;
        const jdouble values[] = {result.bpm, result.phaseFrames, result.confidence};
        auto output = env->NewDoubleArray(3);
        if (output) env->SetDoubleArrayRegion(output, 0, 3, values);
        return output;
    } catch (...) {
        return nullptr;
    }
}
