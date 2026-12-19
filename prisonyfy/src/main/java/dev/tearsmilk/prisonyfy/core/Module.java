package dev.tearsmilk.prisonyfy.core;

public interface Module {

    String name();

    void enable() throws Exception;

    default void reload() throws Exception {
    }

    default void disable() {
    }

    default void moved(java.util.UUID from, java.util.UUID to) {
    }
}
