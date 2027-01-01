#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <oboe/Oboe.h>

#include "Dsp.hpp"
#include "Spectrum.hpp"
#include "VisualAudio.hpp"
#include "OutputFade.hpp"
#include "OutputJoin.hpp"

namespace studio {

class OutputCallback final :
    public oboe::AudioStreamDataCallback,
    public oboe::AudioStreamErrorCallback {

public:

    static constexpr int BLOCK = 512;
    static constexpr int SLOTS = 16;

    struct Slot {
        std::array<float, BLOCK * 2> pcm {};
        int frames = 0;
        int advance = 0;
        uint64_t position = 0;
        uint32_t epoch = 0;
        bool wrapped = false;
        float peak = 0;
        float rms = 0.0f;
    };

    std::array<Slot, SLOTS> slots {};

    alignas(64) std::atomic<uint32_t> readCounter {0};
    alignas(64) std::atomic<uint32_t> writeCounter {0};
    uint32_t currentEpoch = 1;
    bool priming = true;
    // Keep the source generation and its frame in the same atomic word.
    // 48 frame bits cover over 180 years at 48 kHz. A switch preserves
    // queued audio, whereas a seek also increments currentEpoch.
    static constexpr uint64_t CLIP = uint64_t{1} << 48;
    uint64_t clip = 0;
    // Producer-only origin for queue timestamps. Moving a cut behind the
    // playhead changes the clock of every pending block by the same amount.
    int64_t timelineShift = 0;
    int64_t initialPosition = 0;
    std::atomic<uint64_t> playedPosition {0};
    OutputJoin join;
    std::atomic<int> underruns {0};
    std::atomic<bool> disconnected {false};
    std::atomic<bool> eof {false};
    std::atomic<bool> buffering {false};
    std::atomic<int> silenceAfterEnd {0};
    std::atomic<float> currentPeak {0};
    std::atomic<float> currentRms {0.0f};

    OutputFade fader;
    int readOffset = 0;

    uint32_t queued() const {

        const auto write = writeCounter.load(std::memory_order_acquire);
        const auto read = readCounter.load(std::memory_order_acquire);

        return write - read;
    }

    int64_t position() const {
        const uint64_t value = playedPosition.load(std::memory_order_relaxed);
        if ((value & ~(CLIP - 1)) != clip) return initialPosition;
        return static_cast<int64_t>((value + timelineShift) & (CLIP - 1));
    }

    // Producer only. Comparing two cursor positions misses complete turns
    // of a short loop inside the queue, including multiple turns per slot.
    bool queuedLoop() const {
        const auto write = writeCounter.load(std::memory_order_relaxed);
        for (auto i = readCounter.load(std::memory_order_acquire); i != write; ++i) {
            const auto& slot = slots[i & (SLOTS - 1)];
            if (slot.epoch == currentEpoch && slot.wrapped) return true;
        }
        return false;
    }

    void follow(Engine& previous, int frames) {
        clip += CLIP;
        timelineShift = initialPosition = 0;
        join.begin(previous, frames);
        eof.store(false, std::memory_order_release);
        silenceAfterEnd.store(0, std::memory_order_release);
        buffering.store(false, std::memory_order_release);
    }

    void invalidate(int64_t position) {
        ++currentEpoch;
        clip += CLIP;
        timelineShift = 0;
        initialPosition = position;
        join.clear();
        priming = true;
        playedPosition.store(clip | static_cast<uint64_t>(position), std::memory_order_release);
        eof.store(false, std::memory_order_release);
        silenceAfterEnd.store(0, std::memory_order_release);
        currentPeak.store(0, std::memory_order_release);
        currentRms.store(0.0f, std::memory_order_relaxed);
    }

    void applyEdit(const LiveTrim& edit) {
        if (edit.seek >= 0) {
            invalidate(edit.seek);
            return;
        }
        timelineShift += edit.shift;
        if (edit.extend) {
            eof.store(false, std::memory_order_release);
            silenceAfterEnd.store(0, std::memory_order_relaxed);
        }
    }

    // Producer only. Publish the seek and its first PCM blocks together, even
    // when the previous position still has a full playback buffer.
    bool fill(Engine& engine, uint32_t target) {
        const uint32_t used = queued();
        if (used == SLOTS || (!priming && used >= target)) return false;
        const uint32_t count = priming ? std::min(target, SLOTS - used) : 1;
        uint32_t write = writeCounter.load(std::memory_order_relaxed);
        for (uint32_t i = 0; i < count; ++i) {
            auto& slot = slots[write & (SLOTS - 1)];
            const auto first = static_cast<int64_t>(engine.position);
            const auto turn = engine.loopIteration;
            const bool joining = join.active();
            const int frames = join.render(engine, slot.pcm.data(), BLOCK);
            if (frames == 0) break;
            slot.frames = frames;
            const auto last = static_cast<int64_t>(engine.position);
            // A crossfade may include a prefix from a different track. Only
            // interpolate within a single forward-moving playback clock.
            slot.wrapped = turn != engine.loopIteration;
            slot.advance = joining || slot.wrapped || last < first || last - first > frames * 2 + 1
                ? 0 : static_cast<int>(last - first);
            const auto time = last - timelineShift;
            slot.position = clip | (static_cast<uint64_t>(time) & (CLIP - 1));
            slot.epoch = currentEpoch;
            double top = 0.0;
            double energy = 0.0;
            for (int j = 0; j < frames * 2; ++j) {
                const double value = slot.pcm[j];
                energy += value * value;
                top = std::max(top, std::abs(value));
            }
            slot.peak = static_cast<float>(top);
            slot.rms = static_cast<float>(std::sqrt(energy / (frames * 2)));
            ++write;
        }
        writeCounter.store(write, std::memory_order_release);
        priming = false;
        if (engine.finished) eof.store(true, std::memory_order_release);
        return true;
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream*,
        void* audioData,
        int32_t numFrames
    ) override {

        auto* out = static_cast<float*>(audioData);

        int written = 0;

        while (written < numFrames) {

            const uint32_t read = readCounter.load(std::memory_order_relaxed);
            const uint32_t write = writeCounter.load(std::memory_order_acquire);

            if (read == write) break;

            Slot& slot = slots[read & (SLOTS - 1)];

            if (slot.epoch != slots[(write - 1) & (SLOTS - 1)].epoch) {

                readOffset = 0;
                readCounter.store(read + 1, std::memory_order_release);
                continue;
            }

            const int remaining = slot.frames - readOffset;
            const int count = std::min(remaining, numFrames - written);

            std::memcpy(
                out + written * 2,
                slot.pcm.data() + readOffset * 2,
                static_cast<size_t>(count) * 2 * sizeof(float)
            );

            written += count;
            readOffset += count;

            if (readOffset >= slot.frames) {

                playedPosition.store(slot.position, std::memory_order_relaxed);
                currentPeak.store(slot.peak, std::memory_order_relaxed);
                currentRms.store(slot.rms, std::memory_order_relaxed);

                readOffset = 0;
                readCounter.store(read + 1, std::memory_order_release);
            } else if (slot.advance > 0) {
                // Edits can arrive between two hardware bursts of the same
                // block. Resume at the consumed sample, not the block start.
                const int left = ((slot.frames - readOffset) * slot.advance + slot.frames - 1) / slot.frames;
                const auto stamp = (slot.position & ~(CLIP - 1)) | ((slot.position - left) & (CLIP - 1));
                playedPosition.store(stamp, std::memory_order_relaxed);
            }
        }

        if (written < numFrames) {

            std::memset(
                out + written * 2,
                0,
                static_cast<size_t>(numFrames - written) * 2 * sizeof(float)
            );

            if (buffering.load(std::memory_order_relaxed)) {
                currentRms.store(0.f, std::memory_order_relaxed);
                currentPeak.store(0.f, std::memory_order_relaxed);
            } else if (!eof.load(std::memory_order_acquire)) {
                underruns.fetch_add(1, std::memory_order_relaxed);
            } else {
                silenceAfterEnd.fetch_add(numFrames - written, std::memory_order_relaxed);
            }
        }

        // Observe what actually goes to the hardware, including tails and silence.
        // Tapping fill() here instead would put the meters 8–12 blocks ahead.
        fader.apply(out, numFrames);
        spectrumTap.push(out, numFrames);
        visualTap.push(out, numFrames);
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override {
        disconnected.store(true, std::memory_order_release);
    }
};

class AudioOutput {

    std::shared_ptr<OutputCallback> callback = std::make_shared<OutputCallback>();
    std::shared_ptr<oboe::AudioStream> stream;
    bool started = false;
    uint32_t targetBlocks = 8;
    int lastUnderruns = 0;

public:

    ~AudioOutput() {
        close();
    }

    bool open(int64_t position) {

        oboe::AudioStreamBuilder builder;

        builder.setDirection(oboe::Direction::Output);
        builder.setUsage(oboe::Usage::Media);
        builder.setContentType(oboe::ContentType::Music);
        builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
        builder.setSharingMode(oboe::SharingMode::Shared);
        builder.setSampleRate(SR);
        builder.setChannelCount(2);
        builder.setFormat(oboe::AudioFormat::Float);
        builder.setFormatConversionAllowed(true);
        builder.setChannelConversionAllowed(true);
        builder.setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium);
        builder.setDataCallback(callback);
        builder.setErrorCallback(callback);

        auto result = builder.openStream(stream);

        if (result != oboe::Result::OK || !stream) return false;

        callback->playedPosition.store(position);

        const int burst = stream->getFramesPerBurst();

        if (burst > 0) stream->setBufferSizeInFrames(burst * 3);

        return true;
    }

    void close() {

        if (stream) {
            stream->requestStop();
            stream->close();
            stream.reset();
        }

        started = false;
    }

    void seek(int64_t position) {
        applyEdit({0, position});
    }

    bool queuedLoop() const { return callback->queuedLoop(); }

    void applyEdit(const LiveTrim& edit) {
        callback->applyEdit(edit);
        if (edit.seek >= 0) {
            spectrumTap.clear();
            visualTap.clear();
        }
    }

    void follow(Engine& previous, int frames) {
        callback->follow(previous, frames);
    }

    bool joining() const { return callback->join.active(); }

    void setLevel(float value) {
        callback->fader.set(value);
    }

    int pump(Engine& engine) {

        if (!stream || callback->disconnected.load(std::memory_order_acquire)) {
            return -1;
        }

        const int misses = callback->underruns.load(std::memory_order_relaxed);

        if (misses > lastUnderruns) {
            targetBlocks = std::min(12u, targetBlocks + 2);
            lastUnderruns = misses;
        }

        if (callback->eof.load(std::memory_order_acquire)) {

            if (callback->queued() == 0 && callback->silenceAfterEnd.load() >= 2048) return 0;

            return 2;
        }

        const int request = OutputCallback::BLOCK * (callback->priming ? targetBlocks : 1);
        // After the queue drains, accumulate a short reserve instead of
        // restarting the output for every small network packet.
        const bool drained = callback->buffering.load(std::memory_order_relaxed) && callback->queued() == 0;
        if (engine.needsInput(request + (drained ? SR / 5 : 0))) {
            callback->buffering.store(true, std::memory_order_relaxed);
            return callback->queued() == 0 ? 3 : 2;
        }
        callback->buffering.store(false, std::memory_order_relaxed);
        if (!callback->fill(engine, targetBlocks)) return 2;

        if (!started) {

            if (callback->queued() == 0) return 0;

            if (stream->requestStart() != oboe::Result::OK) return -1;

            started = true;
        }

        return 1;
    }

    int64_t position() const {
        return callback->position();
    }

    float peak() const {
        return callback->currentPeak.load(std::memory_order_relaxed);
    }

    float rms() const {
        return callback->currentRms.load(std::memory_order_relaxed);
    }

    int underruns() const {
        return callback->underruns.load(std::memory_order_relaxed);
    }
};

}
