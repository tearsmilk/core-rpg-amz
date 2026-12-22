package dev.tearsmilk.prisonyfy.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordsTest {

    @Test
    void hashAndVerify() {
        String h = Passwords.hash("secret123", 10000);
        assertTrue(h.startsWith("pbkdf2$10000$"));
        assertTrue(Passwords.verify("secret123", h));
        assertFalse(Passwords.verify("secret124", h));
        assertFalse(Passwords.verify("secret123", "garbage"));
        assertNotEquals(h, Passwords.hash("secret123", 10000));
    }

    @Test
    void rules() {
        assertEquals("password-short", Passwords.problem("abc", "Bob", 6, 32));
        assertEquals("password-long", Passwords.problem("a".repeat(33), "Bob", 6, 32));
        assertEquals("password-name", Passwords.problem("bobbob", "BobBob", 6, 32));
        assertEquals("password-chars", Passwords.problem("пароль123", "Bob", 6, 32));
        assertNull(Passwords.problem("Qwerty!1", "Bob", 6, 32));
    }

    @Test
    void logFilter() {
        assertTrue(LogFilter.hides("Bob issued server command: /l secret"));
        assertTrue(LogFilter.hides("Bob issued server command: /reg a a"));
        assertTrue(LogFilter.hides("Bob issued server command: /auth setpassword Bob x"));
        assertFalse(LogFilter.hides("Bob issued server command: /list"));
        assertFalse(LogFilter.hides("Bob issued server command: /lobby"));
    }
}
