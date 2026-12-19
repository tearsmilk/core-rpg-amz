package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.data.RecoilKeyFrame;

import java.util.concurrent.ThreadLocalRandom;

public final class RecoilCurve {

    private final double[] x;
    private final double[] a;
    private final double[] b;
    private final double[] c;
    private final double[] d;
    private double last;

    private RecoilCurve(double[] x, double[] y) {
        int n = x.length - 1;
        this.x = x;
        this.a = y.clone();
        this.b = new double[n];
        this.c = new double[n + 1];
        this.d = new double[n];
        if (n == 1) {
            b[0] = (y[1] - y[0]) / (x[1] - x[0]);
            return;
        }
        double[] h = new double[n];
        for (int i = 0; i < n; i++) {
            h[i] = x[i + 1] - x[i];
        }
        double[] mu = new double[n + 1];
        double[] z = new double[n + 1];
        for (int i = 1; i < n; i++) {
            double g = 2.0 * (x[i + 1] - x[i - 1]) - h[i - 1] * mu[i - 1];
            mu[i] = h[i] / g;
            z[i] = (3.0 * (y[i + 1] * h[i - 1] - y[i] * (x[i + 1] - x[i - 1]) + y[i - 1] * h[i]) / (h[i - 1] * h[i]) - h[i - 1] * z[i - 1]) / g;
        }
        for (int j = n - 1; j >= 0; j--) {
            c[j] = z[j] - mu[j] * c[j + 1];
            b[j] = (y[j + 1] - y[j]) / h[j] - h[j] * (c[j + 1] + 2.0 * c[j]) / 3.0;
            d[j] = (c[j + 1] - c[j]) / (3.0 * h[j]);
        }
    }

    public static RecoilCurve of(RecoilKeyFrame[] frames, double modifier) {
        if (frames == null || frames.length == 0) {
            return null;
        }
        double[] times = new double[frames.length + 1];
        double[] values = new double[frames.length + 1];
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double previous = 0;
        for (int i = 0; i < frames.length; i++) {
            double t = frames[i].time * 1000.0 + 30.0;
            if (t <= previous) {
                t = previous + 1.0;
            }
            times[i + 1] = t;
            previous = t;
            float[] v = frames[i].value;
            double lo = v == null || v.length == 0 ? 0 : v[0];
            double hi = v == null || v.length < 2 ? lo : v[1];
            values[i + 1] = (lo + random.nextDouble() * (hi - lo)) * modifier;
        }
        return new RecoilCurve(times, values);
    }

    public double duration() {
        return x[x.length - 1];
    }

    private double value(double t) {
        if (t <= x[0]) {
            return a[0];
        }
        int n = x.length - 1;
        if (t >= x[n]) {
            return a[n];
        }
        int i = 0;
        while (i < n - 1 && t >= x[i + 1]) {
            i++;
        }
        double dx = t - x[i];
        return a[i] + b[i] * dx + c[i] * dx * dx + d[i] * dx * dx * dx;
    }

    public double step(double elapsedMs) {
        double v = value(elapsedMs);
        double delta = v - last;
        last = v;
        return delta;
    }

    public boolean finished(double elapsedMs) {
        return elapsedMs >= duration();
    }
}
