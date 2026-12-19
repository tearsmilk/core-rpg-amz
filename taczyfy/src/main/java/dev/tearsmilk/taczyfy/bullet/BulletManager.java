package dev.tearsmilk.taczyfy.bullet;

import dev.tearsmilk.taczyfy.TaCZyfyPlugin;
import dev.tearsmilk.taczyfy.data.BulletData;
import dev.tearsmilk.taczyfy.data.DistanceDamagePair;
import dev.tearsmilk.taczyfy.data.ExplosionData;
import dev.tearsmilk.taczyfy.data.ExtraDamage;
import dev.tearsmilk.taczyfy.gun.GunDefinition;
import dev.tearsmilk.taczyfy.gun.GunSound;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

public final class BulletManager implements Listener {

    private record Hit(LivingEntity entity, Vector point, double distance, boolean headshot) {
    }

    private final TaCZyfyPlugin plugin;
    private final List<Bullet> bullets = new ArrayList<>();
    private Bullet damaging;

    public BulletManager(TaCZyfyPlugin plugin) {
        this.plugin = plugin;
    }

    public void spawn(Player shooter, GunDefinition gun, Vector origin, Vector velocity, float damageModifier, boolean tracer) {
        Bullet bullet = new Bullet(shooter.getWorld(), shooter, gun, origin, velocity, damageModifier, tracer);
        step(bullet);
        if (!bullet.dead) {
            bullets.add(bullet);
        }
    }

    public void tick() {
        Iterator<Bullet> it = bullets.iterator();
        while (it.hasNext()) {
            Bullet bullet = it.next();
            if (!bullet.dead) {
                step(bullet);
            }
            if (bullet.dead) {
                it.remove();
            }
        }
    }

    public void clear() {
        bullets.clear();
    }

    private void step(Bullet b) {
        World world = b.world;
        if (b.age++ >= b.life || !world.isChunkLoaded(b.position.getBlockX() >> 4, b.position.getBlockZ() >> 4)) {
            b.dead = true;
            return;
        }
        Vector from = b.position.clone();
        double length = b.velocity.length();
        if (length < 1.0E-4) {
            b.dead = true;
            return;
        }
        Vector dir = b.velocity.clone().multiply(1.0 / length);
        RayTraceResult blockHit = world.rayTraceBlocks(from.toLocation(world), dir, length, FluidCollisionMode.NEVER, true);
        double travel = length;
        if (blockHit != null && blockHit.getHitBlock() != null) {
            travel = blockHit.getHitPosition().distance(from);
        }
        Vector to = from.clone().add(dir.clone().multiply(travel));
        if (b.tracer) {
            trail(b, from, to);
        }
        List<Hit> hits = findHits(b, from, dir, travel);
        BulletData data = b.gun.data().bullet;
        boolean explosive = data.explosion != null && data.explosion.explode;
        for (Hit hit : hits) {
            if (b.dead) {
                break;
            }
            hitEntity(b, hit);
            b.pierce--;
            if (b.pierce < 1 || explosive) {
                if (explosive) {
                    explode(b, hit.point());
                }
                b.dead = true;
                return;
            }
        }
        if (blockHit != null && blockHit.getHitBlock() != null) {
            hitBlock(b, blockHit);
            b.dead = true;
            return;
        }
        b.position.copy(to);
        float friction = b.friction;
        float gravity = b.gravity;
        Block in = world.getBlockAt(to.getBlockX(), to.getBlockY(), to.getBlockZ());
        if (in.getType() == Material.WATER) {
            friction = 0.4f;
            gravity *= 0.6f;
            world.spawnParticle(Particle.BUBBLE, to.getX(), to.getY(), to.getZ(), 4, 0.1, 0.1, 0.1, 0);
        }
        b.velocity.multiply(1.0 - friction);
        b.velocity.setY(b.velocity.getY() - gravity);
    }

    private List<Hit> findHits(Bullet b, Vector from, Vector dir, double travel) {
        List<Hit> out = new ArrayList<>();
        Vector to = from.clone().add(dir.clone().multiply(travel));
        BoundingBox area = BoundingBox.of(from, to).expand(1.0);
        double margin = plugin.getConfig().getDouble("bullet.hitbox-margin", 0.1);
        Entity vehicle = b.shooter.getVehicle();
        for (Entity e : b.world.getNearbyEntities(area)) {
            if (!(e instanceof LivingEntity living) || e.equals(b.shooter) || e.equals(vehicle) || living.isDead() || b.hit.contains(e.getUniqueId())) {
                continue;
            }
            if (e instanceof Player p && (p.getGameMode() == GameMode.SPECTATOR)) {
                continue;
            }
            if (sameTeam(b.shooter, e)) {
                continue;
            }
            BoundingBox box = e.getBoundingBox().expand(margin);
            RayTraceResult r = box.rayTrace(from, dir, travel);
            if (r == null) {
                continue;
            }
            Vector point = r.getHitPosition();
            double localY = point.getY() - e.getLocation().getY();
            double eye = living.getEyeHeight();
            double half = plugin.getConfig().getDouble("bullet.headshot-half-height", 0.25);
            boolean headshot = localY > eye - half && localY < eye + half;
            out.add(new Hit(living, point, point.distance(from), headshot));
        }
        out.sort(Comparator.comparingDouble(Hit::distance));
        return out;
    }

    private boolean sameTeam(Player shooter, Entity target) {
        if (!plugin.getConfig().getBoolean("bullet.ignore-team-friendly-fire", true)) {
            return false;
        }
        Team team = shooter.getScoreboard().getEntityTeam(shooter);
        if (team == null || team.allowFriendlyFire()) {
            return false;
        }
        Team other = shooter.getScoreboard().getEntityTeam(target);
        return team.equals(other);
    }

    public float damageAt(Bullet b, Vector point) {
        BulletData data = b.gun.data().bullet;
        double dist = point.distance(b.start);
        float base = data.damage;
        ExtraDamage extra = data.extraDamage;
        if (extra != null && extra.damageAdjust != null && !extra.damageAdjust.isEmpty()) {
            base = 0f;
            for (DistanceDamagePair pair : extra.damageAdjust) {
                if (dist < pair.distance()) {
                    base = pair.damage();
                    break;
                }
            }
        }
        float mult = (float) plugin.getConfig().getDouble("damage.multiplier", 1.0);
        return Math.max(base * b.damageModifier * mult, 0f);
    }

    private void hitEntity(Bullet b, Hit hit) {
        LivingEntity target = hit.entity();
        b.hit.add(target.getUniqueId());
        BulletData data = b.gun.data().bullet;
        ExtraDamage extra = data.extraDamage;
        float damage = damageAt(b, hit.point());
        if (hit.headshot()) {
            damage *= Math.max(extra == null ? 1f : extra.headShotMultiplier, 0f);
        }
        float armorIgnore = extra == null ? 0f : Math.max(0f, Math.min(1f, extra.armorIgnore));
        float amount = armorAdjusted(target, damage, armorIgnore);
        if (data.ignite != null && data.ignite.entity) {
            target.setFireTicks(Math.max(target.getFireTicks(), data.igniteEntityTime * 20));
        }
        Location at = hit.point().toLocation(b.world);
        DamageSource source = DamageSource.builder(DamageType.ARROW)
                .withCausingEntity(b.shooter)
                .withDirectEntity(b.shooter)
                .withDamageLocation(at)
                .build();
        if (plugin.getConfig().getBoolean("damage.ignore-invulnerability", true)) {
            target.setNoDamageTicks(0);
        }
        damaging = b;
        try {
            target.damage(amount, source);
        } finally {
            damaging = null;
        }
        if (plugin.getConfig().getBoolean("damage.ignore-invulnerability", true)) {
            target.setNoDamageTicks(0);
        }
        b.world.spawnParticle(Particle.BLOCK, at, 6, 0.05, 0.05, 0.05, 0, Material.REDSTONE_BLOCK.createBlockData());
        GunSound sound = b.gun.sound(hit.headshot() ? "headshot" : "hit_entity");
        if (sound != null) {
            b.shooter.playSound(b.shooter, sound.key(), sound.volume(), sound.pitch());
        }
    }

    private float armorAdjusted(LivingEntity target, float damage, float armorIgnore) {
        if (armorIgnore <= 0f || damage <= 0f) {
            return damage;
        }
        AttributeInstance armorAttr = target.getAttribute(Attribute.ARMOR);
        AttributeInstance toughAttr = target.getAttribute(Attribute.ARMOR_TOUGHNESS);
        double armor = armorAttr == null ? 0 : armorAttr.getValue();
        double tough = toughAttr == null ? 0 : toughAttr.getValue();
        if (armor <= 0) {
            return damage;
        }
        double desired = damage * (1 - armorIgnore) * armorFactor(damage, armor, tough) + damage * armorIgnore;
        double amount = desired;
        for (int i = 0; i < 4; i++) {
            amount = desired / armorFactor(amount, armor, tough);
        }
        return (float) amount;
    }

    private static double armorFactor(double damage, double armor, double tough) {
        double f = 2.0 + tough / 4.0;
        double g = Math.max(armor * 0.2, Math.min(armor - damage / f, 20.0));
        return Math.max(0.05, 1.0 - g / 25.0);
    }

    private void hitBlock(Bullet b, RayTraceResult result) {
        Block block = result.getHitBlock();
        Vector p = result.getHitPosition();
        Location at = p.toLocation(b.world);
        BulletData data = b.gun.data().bullet;
        if (data.explosion != null && data.explosion.explode) {
            explode(b, p);
            return;
        }
        if (block != null && !block.getType().isAir()) {
            b.world.spawnParticle(Particle.BLOCK, at, 8, 0.05, 0.05, 0.05, 0, block.getBlockData());
            b.world.spawnParticle(Particle.SMOKE, at, 2, 0.02, 0.02, 0.02, 0.01);
            GunSound sound = b.gun.sound("hit_block");
            if (sound != null) {
                b.world.playSound(at, sound.key(), sound.volume(), sound.pitch());
            } else {
                b.world.playSound(at, block.getBlockSoundGroup().getHitSound(), 0.6f, 1.2f);
            }
            if (data.ignite != null && data.ignite.block && plugin.getConfig().getBoolean("bullet.ignite-blocks", false)) {
                BlockFace face = result.getHitBlockFace();
                if (face != null) {
                    Block fire = block.getRelative(face);
                    if (fire.getType().isAir()) {
                        fire.setType(Material.FIRE);
                    }
                }
            }
        }
    }

    private void explode(Bullet b, Vector p) {
        ExplosionData ex = b.gun.data().bullet.explosion;
        boolean breakBlocks = ex.destroyBlock && plugin.getConfig().getBoolean("bullet.explosions-break-blocks", false);
        b.world.createExplosion(b.shooter, p.toLocation(b.world), Math.max(0.5f, ex.radius / 2f), false, breakBlocks);
    }

    private void trail(Bullet b, Vector from, Vector to) {
        double dist = from.distance(to);
        double spacing = plugin.getConfig().getDouble("bullet.tracer.spacing", 0.8);
        if (dist <= 0 || spacing <= 0) {
            return;
        }
        Color color = parse(plugin.getConfig().getString("bullet.tracer.color", "#FFE9A0"));
        float size = (float) plugin.getConfig().getDouble("bullet.tracer.size", 0.45);
        Particle.DustOptions dust = new Particle.DustOptions(color, size);
        Vector step = to.clone().subtract(from).normalize().multiply(spacing);
        Vector cur = from.clone();
        int skip = b.age <= 1 ? (int) Math.ceil(plugin.getConfig().getDouble("bullet.tracer.skip-near", 1.5) / spacing) : 0;
        int n = (int) (dist / spacing);
        for (int i = 0; i < n; i++) {
            cur.add(step);
            if (i < skip) {
                continue;
            }
            b.world.spawnParticle(Particle.DUST, cur.getX(), cur.getY(), cur.getZ(), 1, 0, 0, 0, 0, dust);
        }
    }

    private static Color parse(String hex) {
        try {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            return Color.fromRGB(Integer.parseInt(h, 16));
        } catch (Exception e) {
            return Color.fromRGB(0xFFE9A0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        Bullet b = damaging;
        if (b == null) {
            return;
        }
        float kb = b.gun.data().bullet.knockback;
        if (kb <= 0f) {
            event.setCancelled(true);
            return;
        }
        Vector v = event.getKnockback();
        if (v.lengthSquared() > 0) {
            event.setKnockback(v.normalize().multiply(kb));
        }
    }
}
