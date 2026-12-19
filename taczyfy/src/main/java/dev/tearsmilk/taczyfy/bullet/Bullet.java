package dev.tearsmilk.taczyfy.bullet;

import dev.tearsmilk.taczyfy.gun.GunDefinition;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class Bullet {

    final World world;
    final Player shooter;
    final GunDefinition gun;
    final Vector start;
    final Vector position;
    final Vector velocity;
    final float gravity;
    final float friction;
    final int life;
    final float damageModifier;
    final boolean tracer;
    final Set<UUID> hit = new HashSet<>();
    int pierce;
    int age;
    boolean dead;

    Bullet(World world, Player shooter, GunDefinition gun, Vector start, Vector velocity, float damageModifier, boolean tracer) {
        this.world = world;
        this.shooter = shooter;
        this.gun = gun;
        this.start = start.clone();
        this.position = start.clone();
        this.velocity = velocity;
        this.gravity = Math.max(0f, gun.data().bullet.gravity);
        this.friction = Math.max(0f, gun.data().bullet.friction);
        this.life = Math.max(1, (int) (gun.data().bullet.life * 20f));
        this.pierce = Math.max(1, gun.data().bullet.pierce);
        this.damageModifier = damageModifier;
        this.tracer = tracer;
    }
}
