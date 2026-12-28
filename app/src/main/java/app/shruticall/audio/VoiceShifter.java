package app.shruticall.audio;

/**
 * Live pitch shifter for one voice.
 *
 * Works in the time domain: it finds each vocal-cord period, cuts a two-period grain around it and
 * lays the grains back down closer together (higher) or further apart (lower). The grains themselves
 * are not stretched, so vowels and voice character stay put. Every pitch moves by the same ratio and
 * nothing is snapped to a note, so gamakas survive and wrong notes stay wrong.
 *
 * Mono, any sample rate, any block size. Values may be +-1 or 16-bit range. Not thread safe, except
 * that {@link #setSemitones} may be called from another thread.
 */
public final class VoiceShifter {
    private static final double MIN_HZ = 72, MAX_HZ = 1000;
    private static final double DELAY_SEC = 0.028;
    private static final double HOP_SEC = 0.005;
    private static final int MARKS = 64;

    private final int rate, delay, hop, size, mask;
    private final float[] in, out;
    private final int pMin, pMax;

    // Decimated copy used for the first, rough pitch search.
    private final int dec, dSize, dMask, dMin, dMax, dWin;
    private final float[] low;
    private final float[] fir;
    private final float[] corr;

    // Analysis marks: one per period, at the same point of every cycle.
    private final double[] mark = new double[MARKS];
    private final double[] markPeriod = new double[MARKS];
    private final boolean[] markVoiced = new boolean[MARKS];
    private long marks;

    private long written;      // input samples seen so far
    private long lowWritten;
    private long nextHop;
    private double nextOut;    // input-time position of the next output grain
    private double period;     // latest period estimate, in samples
    private boolean voiced;
    private int unvoicedRun;
    private volatile double targetRatio = 1;
    private double ratio = 1;
    private float wet;         // 0 = dry, 1 = shifted; ramps so the switch never clicks

    public VoiceShifter(int sampleRate) {
        rate = sampleRate;
        delay = (int) Math.round(DELAY_SEC * rate);
        hop = (int) Math.round(HOP_SEC * rate);
        int s = 1;
        while (s < rate / 4) s <<= 1;
        size = s;
        mask = s - 1;
        in = new float[size];
        out = new float[size];
        pMin = (int) Math.floor(rate / MAX_HZ);
        pMax = (int) Math.ceil(rate / MIN_HZ);
        dec = Math.max(1, rate / 12000);
        dSize = size / dec >= 1024 ? Integer.highestOneBit(size / dec) : 1024;
        dMask = dSize - 1;
        low = new float[dSize];
        dMin = Math.max(2, (int) Math.floor(rate / dec / MAX_HZ));
        dMax = (int) Math.ceil(rate / dec / MIN_HZ);
        dWin = (int) Math.round(0.014 * rate / dec);
        corr = new float[dMax + 2];
        fir = lowPass(dec);
        reset();
    }

    /** Delay added while shifting, in milliseconds. */
    public double delayMs() { return 1000.0 * delay / rate; }

    public void setSemitones(double semitones) { targetRatio = Math.pow(2, semitones / 12); }

    public void reset() {
        java.util.Arrays.fill(in, 0);
        java.util.Arrays.fill(out, 0);
        java.util.Arrays.fill(low, 0);
        written = 0;
        lowWritten = 0;
        nextHop = 0;
        marks = 0;
        period = rate / 200.0;
        voiced = false;
        unvoicedRun = 0;
        nextOut = 0;
        wet = 0;
        ratio = targetRatio;
        addMark(0, period, false);
    }

    /** Shifts {@code n} samples in place. */
    public void process(float[] buf, int n) {
        int done = 0;
        while (done < n) {
            int step = Math.min(n - done, hop);
            run(buf, done, step);
            done += step;
        }
    }

    private void run(float[] buf, int off, int n) {
        for (int i = 0; i < n; i++) {
            float v = buf[off + i];
            in[(int) (written & mask)] = v - v == 0 ? v : 0; // drops NaN and infinity
            written++;
            if (written % dec == 0) {
                double acc = 0;
                long p = written - 1;
                for (int k = 0; k < fir.length; k++) acc += fir[k] * in[(int) ((p - k) & mask)];
                low[(int) (lowWritten & dMask)] = (float) acc;
                lowWritten++;
            }
        }
        while (nextHop <= written) {
            findPeriod();
            nextHop += hop;
        }
        placeMarks();
        layGrains();

        double t = targetRatio;
        boolean on = Math.abs(t - 1) > 1e-4;
        float wetStep = 1f / (0.02f * rate);
        long base = written - n - delay;
        for (int i = 0; i < n; i++) {
            int o = (int) ((base + i) & mask);
            float shifted = out[o];
            out[o] = 0;
            wet = on ? Math.min(1f, wet + wetStep) : Math.max(0f, wet - wetStep);
            buf[off + i] = wet <= 0 ? in[(int) ((written - n + i) & mask)] : wet >= 1 ? shifted : wet * shifted + (1 - wet) * in[(int) ((written - n + i) & mask)];
        }
    }

    // ---- pitch ----

    /** Rough search on the decimated signal, newest samples last. */
    private void findPeriod() {
        if (lowWritten < dMax + 2L * dWin) return;
        long end = lowWritten;
        // Correlate the newest window with earlier ones.
        long a0 = end - dWin;
        double e0 = 0;
        for (int i = 0; i < dWin; i++) { float v = low[(int) ((a0 + i) & dMask)]; e0 += v * v; }
        double best = 0;
        double eL = 0;
        for (int i = 0; i < dWin; i++) { float v = low[(int) ((a0 - dMin + 1 + i) & dMask)]; eL += v * v; }
        for (int lag = dMin - 1; lag <= dMax + 1; lag++) {
            double c = 0;
            for (int i = 0; i < dWin; i++) c += low[(int) ((a0 + i) & dMask)] * low[(int) ((a0 - lag + i) & dMask)];
            double v = c / Math.sqrt(e0 * eL + 1e-9);
            corr[lag] = (float) v;
            if (lag >= dMin && lag <= dMax && v > best) best = v;
            float add = low[(int) ((a0 - lag - 1) & dMask)], drop = low[(int) ((a0 - lag - 1 + dWin) & dMask)];
            eL += add * add - drop * drop;
            if (eL < 0) eL = 0;
        }
        double floor = 0.5;
        if (best < floor || e0 / dWin < 1e-9) {
            if (++unvoicedRun > 1) voiced = false;
            return;
        }
        // First strong peak wins (avoids octave-down errors); stay near the previous pitch when it is just as good.
        double need = 0.88 * best;
        int pick = -1;
        double prev = period / dec;
        for (int lag = dMin; lag <= dMax; lag++) {
            float v = corr[lag];
            if (v >= need && v >= corr[lag - 1] && v > corr[lag + 1]) {
                if (pick < 0) pick = lag;
                if (voiced && Math.abs(lag - prev) < 0.12 * prev && v >= 0.93 * best) { pick = lag; break; }
            }
        }
        if (pick < 0) { if (++unvoicedRun > 1) voiced = false; return; }
        double l = corr[pick - 1], c = corr[pick], r = corr[pick + 1], d = l - 2 * c + r;
        double frac = Math.abs(d) < 1e-9 ? 0 : 0.5 * (l - r) / d;
        period = clamp((pick + frac) * dec, pMin, pMax);
        voiced = true;
        unvoicedRun = 0;
    }

    // ---- marks ----

    private void addMark(double pos, double per, boolean v) {
        int i = (int) (marks % MARKS);
        mark[i] = pos;
        markPeriod[i] = per;
        markVoiced[i] = v;
        marks++;
    }

    private void placeMarks() {
        while (true) {
            int last = (int) ((marks - 1) % MARKS);
            double m = mark[last];
            double p = voiced ? period : markVoiced[last] ? markPeriod[last] : rate / 200.0;
            // Everything the search and the grain need must already be here.
            if (m + 1.25 * p + 0.75 * p + 4 > written) return;
            if (!voiced) { addMark(m + p, p, false); continue; }
            double next;
            if (!markVoiced[last]) {
                next = strongest(m + 0.5 * p, p);
            } else {
                next = align(m, p);
            }
            double real = markVoiced[last] ? clamp(next - m, 0.8 * p, 1.25 * p) : p;
            addMark(next, real, true);
        }
    }

    /** Position of the largest swing within one period: a good place to centre the first grain. */
    private double strongest(double from, double p) {
        long s = (long) from;
        int n = (int) p;
        float top = -1;
        long at = s;
        for (int i = 0; i < n; i++) {
            float v = Math.abs(in[(int) ((s + i) & mask)]);
            if (v > top) { top = v; at = s + i; }
        }
        return at;
    }

    /** The point about one period after {@code m} where the waveform best repeats itself. */
    private double align(double m, double p) {
        long c = Math.round(m);
        int half = (int) Math.max(16, 0.7 * p);
        int lo = (int) Math.floor(0.84 * p), hi = (int) Math.ceil(1.19 * p);
        double e0 = 0;
        for (int i = -half; i <= half; i++) { float v = in[(int) ((c + i) & mask)]; e0 += v * v; }
        double best = -2, bl = 0, br = 0, prev = -2;
        int at = (int) Math.round(p);
        boolean takeRight = false;
        for (int lag = lo; lag <= hi; lag++) {
            double x = 0, e = 0;
            for (int i = -half; i <= half; i++) {
                float a = in[(int) ((c + i) & mask)], b = in[(int) ((c + lag + i) & mask)];
                x += a * b;
                e += b * b;
            }
            double v = x / Math.sqrt(e0 * e + 1e-9);
            // Prefer the expected period slightly, so noise cannot drag the marks away.
            double off = (lag - p) / p;
            v -= 0.5 * off * off;
            if (takeRight) { br = v; takeRight = false; }
            if (v > best) { best = v; bl = prev; at = lag; takeRight = true; br = v; }
            prev = v;
        }
        double d = bl - 2 * best + br;
        double frac = at > lo && at < hi && Math.abs(d) > 1e-12 ? clamp(0.5 * (bl - br) / d, -0.5, 0.5) : 0;
        return m + at + frac;
    }

    // ---- output ----

    private void layGrains() {
        while (true) {
            long newest = marks - 1;
            double span = markPeriod[(int) (newest % MARKS)];
            // The output starts reading this grain on the next step, so it has to go down now.
            boolean due = nextOut - span < written + hop - delay;
            int a = -1;
            double right = 0, near = Double.MAX_VALUE;
            for (long k = newest; k >= 0 && k > marks - MARKS; k--) {
                int i = (int) (k % MARKS);
                double r = k == newest ? markPeriod[i] : mark[(int) ((k + 1) % MARKS)] - mark[i];
                if (mark[i] + r + 3 > written) continue;
                double dist = Math.abs(mark[i] - nextOut);
                if (dist < near) { near = dist; a = i; right = r; }
                if (mark[i] < nextOut) break;
            }
            if (a < 0) return;
            double p = markPeriod[a];
            // A closer mark is still on its way: wait for it unless time is up.
            if (!due && nextOut - mark[a] > 0.5 * p) return;
            boolean v = markVoiced[a];
            double r = v ? ratio : 1;
            grain(mark[a], nextOut, p, right, (float) (v ? Math.pow(r, -0.5) : 1));
            // Glide to a new setting over a few periods instead of jumping.
            ratio += (targetRatio - ratio) * 0.25;
            nextOut += p / r;
        }
    }

    /** Adds the two-period grain centred on {@code from} into the output at {@code to}. */
    private void grain(double from, double to, double pl, double pr, float gain) {
        long first = (long) Math.ceil(to - pl), last = (long) Math.floor(to + pr);
        for (long n = first; n <= last; n++) {
            double dt = n - to;
            double w = Math.PI / (dt < 0 ? pl : pr);
            double src = from + dt;
            long i = (long) Math.floor(src);
            float f = (float) (src - i);
            float a = in[(int) ((i - 1) & mask)], b = in[(int) (i & mask)], c = in[(int) ((i + 1) & mask)], d = in[(int) ((i + 2) & mask)];
            float y = b + 0.5f * f * (c - a + f * (2 * a - 5 * b + 4 * c - d + f * (3 * (b - c) + d - a)));
            out[(int) (n & mask)] += y * gain * (float) (0.5 + 0.5 * Math.cos(w * dt));
        }
    }

    private static double clamp(double v, double lo, double hi) { return v < lo ? lo : Math.min(v, hi); }

    private static float[] lowPass(int dec) {
        if (dec == 1) return new float[] {1f};
        int n = 8 * dec + 1;
        float[] h = new float[n];
        double fc = 0.42 / dec, sum = 0;
        for (int i = 0; i < n; i++) {
            double x = i - (n - 1) / 2.0;
            double s = x == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * x) / (Math.PI * x);
            double win = 0.54 + 0.46 * Math.cos(2 * Math.PI * x / (n - 1));
            h[i] = (float) (s * win);
            sum += h[i];
        }
        for (int i = 0; i < n; i++) h[i] /= sum;
        return h;
    }
}
