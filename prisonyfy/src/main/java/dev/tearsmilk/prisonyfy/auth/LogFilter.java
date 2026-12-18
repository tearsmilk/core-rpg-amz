package dev.tearsmilk.prisonyfy.auth;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.regex.Pattern;

public final class LogFilter {

    private static final Pattern SECRET = Pattern.compile(
            "(?i)issued server command: /(l|log|login|reg|register|cp|changepassword|changepass|unregister|auth\\s+setpassword)(\\s|$)");

    private LogFilter() {
    }

    public static boolean hides(String message) {
        return message != null && SECRET.matcher(message).find();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean install(ClassLoader loader) {
        try {
            Class<?> filterType = Class.forName("org.apache.logging.log4j.core.Filter", true, loader);
            Class<? extends Enum> resultType = (Class<? extends Enum>) Class.forName("org.apache.logging.log4j.core.Filter$Result", true, loader);
            Class<? extends Enum> stateType = (Class<? extends Enum>) Class.forName("org.apache.logging.log4j.core.LifeCycle$State", true, loader);
            Object deny = Enum.valueOf(resultType, "DENY");
            Object neutral = Enum.valueOf(resultType, "NEUTRAL");
            Object started = Enum.valueOf(stateType, "STARTED");
            Object filter = Proxy.newProxyInstance(loader, new Class<?>[]{filterType}, (proxy, m, args) -> {
                switch (m.getName()) {
                    case "filter":
                        return hides(text(args)) ? deny : neutral;
                    case "getOnMatch":
                    case "getOnMismatch":
                        return neutral;
                    case "getState":
                        return started;
                    case "isStarted":
                        return true;
                    case "isStopped":
                        return false;
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    case "toString":
                        return "PrisonyfyPasswordFilter";
                    default:
                        return null;
                }
            });
            Object root = Class.forName("org.apache.logging.log4j.LogManager", true, loader).getMethod("getRootLogger").invoke(null);
            Method add = root.getClass().getMethod("addFilter", filterType);
            add.invoke(root, filter);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private static String text(Object[] args) {
        if (args == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Object a : args) {
            if (a == null) {
                continue;
            }
            String n = a.getClass().getName();
            try {
                if (n.endsWith("LogEvent") || n.contains("LogEvent")) {
                    Object msg = a.getClass().getMethod("getMessage").invoke(a);
                    if (msg != null) {
                        sb.append(msg.getClass().getMethod("getFormattedMessage").invoke(msg)).append(' ');
                    }
                } else if (a instanceof String s) {
                    sb.append(s).append(' ');
                } else if (a.getClass().getName().contains("message") || a.getClass().getName().contains("Message")) {
                    try {
                        sb.append(a.getClass().getMethod("getFormattedMessage").invoke(a)).append(' ');
                    } catch (NoSuchMethodException ex) {
                        sb.append(a).append(' ');
                    }
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return sb.toString();
    }
}
