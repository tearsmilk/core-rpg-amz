package dev.tearsmilk.prisonyfy.we;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Nbt {

    static final class Named {
        final String name;
        final Object value;

        Named(String name, Object value) {
            this.name = name;
            this.value = value;
        }
    }

    record IntArr(int[] v) {
    }

    record LongArr(long[] v) {
    }

    record Typed(byte type, Object value) {
    }

    private Nbt() {
    }

    static Named read(DataInputStream in) throws IOException {
        byte t = in.readByte();
        if (t != 10) {
            throw new IOException("root is not a compound");
        }
        String name = in.readUTF();
        return new Named(name, payload(in, t, 0));
    }

    private static Object payload(DataInputStream in, byte t, int depth) throws IOException {
        if (depth > 64) {
            throw new IOException("nbt too deep");
        }
        switch (t) {
            case 1:
                return in.readByte();
            case 2:
                return in.readShort();
            case 3:
                return in.readInt();
            case 4:
                return in.readLong();
            case 5:
                return in.readFloat();
            case 6:
                return in.readDouble();
            case 7: {
                int n = in.readInt();
                if (n < 0 || n > 256 * 1024 * 1024) {
                    throw new IOException("bad array");
                }
                byte[] b = new byte[n];
                in.readFully(b);
                return b;
            }
            case 8: {
                int n = in.readUnsignedShort();
                byte[] b = new byte[n];
                in.readFully(b);
                return new String(b, StandardCharsets.UTF_8);
            }
            case 9: {
                byte et = in.readByte();
                int n = in.readInt();
                if (n < 0 || n > 64 * 1024 * 1024) {
                    throw new IOException("bad list");
                }
                List<Object> l = new ArrayList<>(Math.min(n, 4096));
                for (int i = 0; i < n; i++) {
                    l.add(payload(in, et, depth + 1));
                }
                return l;
            }
            case 10: {
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    byte ct = in.readByte();
                    if (ct == 0) {
                        return m;
                    }
                    String k = in.readUTF();
                    m.put(k, payload(in, ct, depth + 1));
                }
            }
            case 11: {
                int n = in.readInt();
                if (n < 0 || n > 64 * 1024 * 1024) {
                    throw new IOException("bad array");
                }
                int[] a = new int[n];
                for (int i = 0; i < n; i++) {
                    a[i] = in.readInt();
                }
                return new IntArr(a);
            }
            case 12: {
                int n = in.readInt();
                if (n < 0 || n > 32 * 1024 * 1024) {
                    throw new IOException("bad array");
                }
                long[] a = new long[n];
                for (int i = 0; i < n; i++) {
                    a[i] = in.readLong();
                }
                return new LongArr(a);
            }
            default:
                throw new IOException("unknown tag " + t);
        }
    }

    static void write(DataOutputStream out, String name, Map<String, Object> root) throws IOException {
        out.writeByte(10);
        out.writeUTF(name);
        writePayload(out, root);
    }

    private static byte typeOf(Object o) {
        if (o instanceof Typed t) {
            return t.type();
        }
        if (o instanceof Byte) {
            return 1;
        }
        if (o instanceof Short) {
            return 2;
        }
        if (o instanceof Integer) {
            return 3;
        }
        if (o instanceof Long) {
            return 4;
        }
        if (o instanceof Float) {
            return 5;
        }
        if (o instanceof Double) {
            return 6;
        }
        if (o instanceof byte[]) {
            return 7;
        }
        if (o instanceof String) {
            return 8;
        }
        if (o instanceof List) {
            return 9;
        }
        if (o instanceof Map) {
            return 10;
        }
        if (o instanceof IntArr) {
            return 11;
        }
        if (o instanceof LongArr) {
            return 12;
        }
        throw new IllegalArgumentException("unsupported " + o);
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(DataOutputStream out, Object o) throws IOException {
        if (o instanceof Typed t) {
            o = t.value();
        }
        if (o instanceof Byte b) {
            out.writeByte(b);
        } else if (o instanceof Short s) {
            out.writeShort(s);
        } else if (o instanceof Integer i) {
            out.writeInt(i);
        } else if (o instanceof Long l) {
            out.writeLong(l);
        } else if (o instanceof Float f) {
            out.writeFloat(f);
        } else if (o instanceof Double d) {
            out.writeDouble(d);
        } else if (o instanceof byte[] b) {
            out.writeInt(b.length);
            out.write(b);
        } else if (o instanceof String s) {
            out.writeUTF(s);
        } else if (o instanceof List<?> l) {
            byte et = l.isEmpty() ? 10 : typeOf(l.get(0));
            out.writeByte(et);
            out.writeInt(l.size());
            for (Object x : l) {
                writePayload(out, x);
            }
        } else if (o instanceof Map<?, ?> m) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) m).entrySet()) {
                out.writeByte(typeOf(e.getValue()));
                out.writeUTF(e.getKey());
                writePayload(out, e.getValue());
            }
            out.writeByte(0);
        } else if (o instanceof IntArr a) {
            out.writeInt(a.v().length);
            for (int x : a.v()) {
                out.writeInt(x);
            }
        } else if (o instanceof LongArr a) {
            out.writeInt(a.v().length);
            for (long x : a.v()) {
                out.writeLong(x);
            }
        }
    }

    static int num(Object o, int def) {
        return o instanceof Number n ? n.intValue() : def;
    }
}
