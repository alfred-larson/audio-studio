#pragma once

#include <algorithm>
#include <cstdint>

namespace studio {

// A live edit either relabels already rendered audio or replaces it starting
// at a new frame. Never modify PCM that the output callback may be reading.
struct LiveTrim {
    int64_t shift = 0;
    int64_t seek = -1;
    bool extend = false;
};

struct TrimWindow {
    int64_t start, end, join, skip;
    bool reverse;

    int64_t mirror(int64_t frame) const {
        return reverse ? end - 1 - (frame - start) : frame;
    }

    int64_t source(int64_t time) const {
        const auto frame = mirror(time);
        return frame < join ? frame : frame + skip;
    }

    int64_t splice() const {
        return reverse ? end - (join - start) : join;
    }

    // Both endpoints must lie in the same contiguous piece of the recording.
    bool contiguous(int64_t heard, double rendered) const {
        return heard >= start && heard <= rendered && rendered < end &&
            !(skip && heard < splice() && rendered >= splice());
    }

    LiveTrim changeTo(const TrimWindow& next, int64_t heard, double rendered,
                      bool renderedTail = false, bool wrapped = false) const {
        const auto frame = source(std::clamp(heard, start, end - 1));
        if (frame < next.start || frame >= next.end + next.skip ||
            (frame >= next.join && frame < next.join + next.skip)) {
            // The audible sample itself was removed. Continue across a hole,
            // or restart the selection when there is no following fragment.
            const auto at = next.splice();
            return {0, next.skip && at < next.end ? at : next.start};
        }
        const auto time = next.mirror(frame < next.join ? frame : frame - next.skip);
        const auto delta = time - heard;
        if (reverse != next.reverse || wrapped || renderedTail ||
            !contiguous(heard, std::min(rendered, static_cast<double>(end - 1))) ||
            !next.contiguous(time, rendered + delta)) return {0, time};
        // An extended selection can still have a valid final block queued.
        // Resume at the producer head, even if the old endpoint set EOF.
        return {delta, -1, rendered >= end};
    }
};

}
