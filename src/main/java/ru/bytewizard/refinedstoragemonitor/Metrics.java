package ru.bytewizard.refinedstoragemonitor;

import java.util.ArrayDeque;
import java.util.List;

/** Server-thread counters. Times are monotonic, volume is never inferred from stock deltas. */
public final class Metrics {
    public record Sample(long in, long out, long fluidIn, long fluidOut, long operations,
                         long failed, long partial, long nanos, long idle, long blocked, long missing,
                         long cycles, long elapsed, int ticks, double mspt) {
        public double rate(long n) { return elapsed == 0 ? 0 : n * 1e9 / elapsed; }
        public double micros() { return operations == 0 ? 0 : nanos / 1000.0 / operations; }
        public double tps() { return Math.min(20, rate(ticks)); }
    }

    private long in, out, fluidIn, fluidOut, operations, failed, partial, nanos;
    long idle, blocked, missing, cycles;
    private Sample last = new Sample(0,0,0,0,0,0,0,0,0,0,0,0,0,0,0);

    void record(boolean input, boolean fluid, long requested, long moved, long duration) {
        operations++;
        nanos += duration;
        if (moved <= 0) failed++;
        else if (moved < requested) partial++;
        if (fluid) {
            if (input) fluidIn += moved;
            else fluidOut += moved;
        } else if (input) in += moved;
        else out += moved;
    }

    Sample finish(long elapsed, int ticks, double mspt) {
        last = new Sample(in,out,fluidIn,fluidOut,operations,failed,partial,nanos,
                idle,blocked,missing,cycles,elapsed,ticks,mspt);
        in = out = fluidIn = fluidOut = operations = failed = partial = nanos = 0;
        idle = blocked = missing = cycles = 0;
        return last;
    }

    Sample last() { return last; }

    static final class History {
        private final ArrayDeque<Sample> samples = new ArrayDeque<>();
        void push(Sample s) {
            if (samples.size() == 120) samples.removeFirst();
            samples.addLast(s);
        }
        List<Sample> copy() { return List.copyOf(samples); }
    }
}
