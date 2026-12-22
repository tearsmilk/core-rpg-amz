package dev.tearsmilk.modyfy.core;

public interface Module {

    String name();

    boolean available();

    void enable() throws Exception;

    default void disable() {
    }
}
