package dev.tearsmilk.blockyfy.core;

public interface Module {

    String name();

    void enable() throws Exception;

    default void reload() throws Exception {
    }

    default void disable() {
    }
}
