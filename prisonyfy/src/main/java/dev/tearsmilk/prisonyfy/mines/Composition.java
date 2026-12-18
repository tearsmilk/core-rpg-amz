package dev.tearsmilk.prisonyfy.mines;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Composition {

    private final List<String> keys = new ArrayList<>();
    private final List<Integer> weights = new ArrayList<>();
    private final long[] cumulative;
    private final long total;

    public Composition(Map<String, Integer> entries) {
        long sum = 0;
        List<Long> cum = new ArrayList<>();
        for (Map.Entry<String, Integer> e : entries.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0) {
                continue;
            }
            keys.add(e.getKey());
            weights.add(e.getValue());
            sum += e.getValue();
            cum.add(sum);
        }
        cumulative = new long[cum.size()];
        for (int i = 0; i < cum.size(); i++) {
            cumulative[i] = cum.get(i);
        }
        total = sum;
    }

    public static Composition parse(List<String> tokens) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String t : tokens) {
            String s = t.trim().toLowerCase(Locale.ROOT);
            if (s.isEmpty()) {
                continue;
            }
            int i = s.lastIndexOf(':');
            String key;
            int w;
            if (i < 0) {
                key = s;
                w = 1;
            } else {
                key = s.substring(0, i);
                String num = s.substring(i + 1).replace("%", "");
                try {
                    w = Integer.parseInt(num);
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException(t);
                }
                if (w <= 0) {
                    throw new IllegalArgumentException(t);
                }
            }
            if (key.startsWith("minecraft:")) {
                key = key.substring("minecraft:".length());
            }
            if (key.isEmpty()) {
                throw new IllegalArgumentException(t);
            }
            m.merge(key, w, Integer::sum);
        }
        return new Composition(m);
    }

    public boolean isEmpty() {
        return total <= 0;
    }

    public long total() {
        return total;
    }

    public List<String> keys() {
        return Collections.unmodifiableList(keys);
    }

    public int weight(int i) {
        return weights.get(i);
    }

    public int pickIndex(double r) {
        if (total <= 0) {
            return -1;
        }
        long target = (long) Math.floor(Math.max(0, Math.min(0.999999999, r)) * total);
        int lo = 0;
        int hi = cumulative.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cumulative[mid] > target) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return lo;
    }

    public String pick(double r) {
        int i = pickIndex(r);
        return i < 0 ? null : keys.get(i);
    }

    public Map<String, Integer> asMap() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            m.put(keys.get(i), weights.get(i));
        }
        return m;
    }

    public String describe() {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            parts.add(keys.get(i) + " " + Math.round(weights.get(i) * 1000.0 / total) / 10.0 + "%");
        }
        return String.join(", ", parts);
    }
}
