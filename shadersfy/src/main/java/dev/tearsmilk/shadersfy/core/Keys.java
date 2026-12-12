package dev.tearsmilk.shadersfy.core;

import org.bukkit.NamespacedKey;

public final class Keys {
    public final NamespacedKey effect;
    public final NamespacedKey shape;
    public final NamespacedKey image;
    public final NamespacedKey color;
    public final NamespacedKey face;
    public final NamespacedKey block;
    public final NamespacedKey link;
    public final NamespacedKey owner;
    public final NamespacedKey wand;
    public final NamespacedKey rim;
    public final NamespacedKey commands;
    public final NamespacedKey trigger;
    public final NamespacedKey cooldown;
    public final NamespacedKey permission;
    public final NamespacedKey message;
    public final NamespacedKey group;

    public Keys() {
        effect = new NamespacedKey("coreshaders", "effect");
        shape = new NamespacedKey("coreshaders", "shape");
        image = new NamespacedKey("coreshaders", "image");
        color = new NamespacedKey("coreshaders", "color");
        face = new NamespacedKey("coreshaders", "face");
        block = new NamespacedKey("coreshaders", "block");
        link = new NamespacedKey("coreshaders", "link");
        owner = new NamespacedKey("coreshaders", "owner");
        wand = new NamespacedKey("coreshaders", "wand");
        rim = new NamespacedKey("coreshaders", "rim");
        commands = new NamespacedKey("coreshaders", "commands");
        trigger = new NamespacedKey("coreshaders", "trigger");
        cooldown = new NamespacedKey("coreshaders", "cooldown");
        permission = new NamespacedKey("coreshaders", "permission");
        message = new NamespacedKey("coreshaders", "message");
        group = new NamespacedKey("coreshaders", "group");
    }
}
