package dev.tearsmilk.prisonyfy.traders;

import java.util.List;
import java.util.Map;

public record TradeSpec(ItemSpec in1, ItemSpec in2, ItemSpec out, int maxUses) {

    public static final int UNLIMITED = Integer.MAX_VALUE;

    public static TradeSpec parse(Map<?, ?> m) {
        Object in = first(m, "in", "input", "buy", "cost");
        Object in2 = first(m, "in2", "input2", "cost2");
        ItemSpec a;
        ItemSpec b = null;
        if (in instanceof List<?> list) {
            if (list.isEmpty() || list.size() > 2) {
                throw new IllegalArgumentException("нужно 1 или 2 входных предмета");
            }
            a = ItemSpec.parse(list.get(0));
            if (list.size() == 2) {
                b = ItemSpec.parse(list.get(1));
            }
        } else {
            a = ItemSpec.parse(in);
        }
        if (a == null) {
            throw new IllegalArgumentException("нет входного предмета (in)");
        }
        if (in2 != null) {
            if (b != null) {
                throw new IllegalArgumentException("больше двух входных предметов");
            }
            b = ItemSpec.parse(in2);
        }
        ItemSpec out = ItemSpec.parse(first(m, "out", "output", "result", "sell"));
        if (out == null) {
            throw new IllegalArgumentException("нет результата (out)");
        }
        int max = UNLIMITED;
        Object mu = first(m, "max-uses", "uses");
        if (mu != null) {
            String s = String.valueOf(mu).trim();
            if (!s.equalsIgnoreCase("unlimited") && !s.equals("-1") && !s.equals("0")) {
                try {
                    max = Integer.parseInt(s);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("неверное max-uses: " + s);
                }
                if (max <= 0) {
                    max = UNLIMITED;
                }
            }
        }
        return new TradeSpec(a, b, out, max);
    }

    private static Object first(Map<?, ?> m, String... keys) {
        for (String k : keys) {
            if (m.containsKey(k)) {
                return m.get(k);
            }
        }
        return null;
    }

    public boolean limited() {
        return maxUses != UNLIMITED;
    }
}
