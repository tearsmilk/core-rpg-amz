package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.TaCZyfyPlugin;
import dev.tearsmilk.taczyfy.data.Bolt;
import dev.tearsmilk.taczyfy.data.FeedType;
import dev.tearsmilk.taczyfy.data.FireMode;
import dev.tearsmilk.taczyfy.data.GunData;
import dev.tearsmilk.taczyfy.data.InaccuracyType;
import dev.tearsmilk.taczyfy.data.ReloadData;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.SwingAnimation;
import io.papermc.paper.math.Angle;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class GunController implements Listener {

    private static final double SPREAD = 0.0172275;

    private final TaCZyfyPlugin plugin;
    private final NamespacedKey speedKey;
    private final Map<UUID, ShooterData> shooters = new HashMap<>();

    public GunController(TaCZyfyPlugin plugin) {
        this.plugin = plugin;
        this.speedKey = new NamespacedKey(plugin, "gun_speed");
    }

    private ShooterData data(Player player) {
        return shooters.computeIfAbsent(player.getUniqueId(), k -> new ShooterData());
    }

    public void tick() {
        long now = System.currentTimeMillis();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ShooterData sd = data(player);
            trackMovement(player, sd);
            PlayerInventory inv = player.getInventory();
            ItemStack main = inv.getItemInMainHand();
            GunDefinition gun = plugin.registry().gun(plugin.items().gunId(main));
            if (gun == null || player.getGameMode() == GameMode.SPECTATOR || player.isDead()) {
                if (sd.state != null) {
                    unhold(player, sd);
                }
                applyRecoil(player, sd, now);
                continue;
            }
            String uid = plugin.items().uid(main);
            if (sd.state == null || uid == null || !sd.state.uid.equals(uid) || sd.slot != inv.getHeldItemSlot()) {
                if (sd.state != null) {
                    unhold(player, sd);
                }
                hold(player, sd, main, gun, now);
            }
            tickGun(player, sd, now);
            tickAnimation(player, sd, now);
            applyRecoil(player, sd, now);
            applySpeed(player, sd);
            hud(player, sd);
        }
    }

    private void trackMovement(Player player, ShooterData sd) {
        Vector pos = player.getLocation().toVector();
        if (sd.lastPos != null) {
            sd.moveDelta = pos.clone().subtract(sd.lastPos);
            double h = Math.hypot(sd.moveDelta.getX(), sd.moveDelta.getZ());
            sd.moving = h > 0.05;
        }
        sd.lastPos = pos;
    }

    private void hold(Player player, ShooterData sd, ItemStack item, GunDefinition gun, long now) {
        sd.state = plugin.items().readState(item, gun);
        sd.slot = player.getInventory().getHeldItemSlot();
        sd.drawUntil = now + (long) (gun.data().drawTime * 1000f);
        sd.reload = ShooterData.Reload.NONE;
        sd.burstLeft = 0;
        sd.boltUntil = 0;
        sd.pendingPress = false;
        sd.semiBuffered = 0;
        sd.wasUsing = isUsing(player);
        sd.lastHud = null;
        sd.hudTick = 0;
        sd.lastActivity = now;
        if (gun.data().bolt == Bolt.MANUAL_ACTION && !sd.state.barrel && sd.state.magazine > 0) {
            sd.boltUntil = sd.drawUntil + (long) (gun.data().boltActionTime * 1000f);
        }
        play(player, gun, "draw");
        sd.anim = null;
        sd.lastCmd = null;
        sd.pose = "hip";
        if (!item.hasData(DataComponentTypes.USE_COOLDOWN)) {
            item.setData(DataComponentTypes.USE_COOLDOWN, io.papermc.paper.datacomponent.item.UseCooldown.useCooldown(0.0001f).cooldownGroup(GunItems.cooldownGroup(gun)).build());
        }
        if (!item.hasData(DataComponentTypes.ATTACK_ANIMATION)) {
            item.setData(DataComponentTypes.ATTACK_ANIMATION, SwingAnimation.swingAnimation().type(SwingAnimation.Animation.NONE).build());
        }
        animate(sd, sd.state.total() == 0 && gun.animation("draw_empty") != null ? "draw_empty" : "draw", now);
    }

    private void animate(ShooterData sd, String name, long now) {
        if (sd.state == null || sd.state.gun.animation(name) == null) {
            return;
        }
        sd.anim = name;
        sd.animStart = now;
        sd.animReverse = false;
    }

    private boolean aimingPose(Player player, ShooterData sd, long now) {
        return isUsing(player) || player.isSneaking() || now - sd.lastShot < plugin.getConfig().getLong("animation.aim-hold-ms", 350);
    }

    private String desiredPose(Player player, ShooterData sd, long now) {
        if (player.isSprinting() && !sd.reloading()) {
            return "run";
        }
        if (!sd.reloading() && aimingPose(player, sd, now)) {
            return "aim";
        }
        return "hip";
    }

    private String idleFor(GunDefinition gun, ShooterData sd, String pose) {
        boolean empty = sd.state.total() == 0;
        return switch (pose) {
            case "run" -> gun.animation("run") != null ? "run" : "static_idle";
            case "aim" -> empty && gun.animation("aim:static_bolt_caught") != null ? "aim:static_bolt_caught"
                    : gun.animation("aim:static_idle") != null ? "aim:static_idle" : "static_idle";
            default -> empty && gun.animation("static_bolt_caught") != null ? "static_bolt_caught" : "static_idle";
        };
    }

    private void tickAnimation(Player player, ShooterData sd, long now) {
        GunDefinition gun = sd.state.gun;
        if (gun.animations() == null || gun.animations().isEmpty()) {
            return;
        }
        GunAnimation current = sd.anim == null ? null : gun.animation(sd.anim);
        boolean busy = current != null && !current.loop() && !current.finished(now - sd.animStart);
        boolean transition = "aim_in".equals(sd.anim) || "run_in".equals(sd.anim);
        String want = desiredPose(player, sd, now);
        if (busy && transition && !want.equals(sd.pose)) {
            busy = false;
        }
        if (!busy) {
            if (!want.equals(sd.pose)) {
                String from = sd.pose;
                sd.pose = want;
                String t = null;
                boolean reverse = false;
                if (want.equals("aim") && from.equals("hip")) {
                    t = "aim_in";
                } else if (want.equals("hip") && from.equals("aim")) {
                    t = "aim_in";
                    reverse = true;
                } else if (want.equals("run") && from.equals("hip")) {
                    t = "run_in";
                } else if (want.equals("hip") && from.equals("run")) {
                    t = "run_in";
                    reverse = true;
                }
                if (t != null && gun.animation(t) != null) {
                    sd.anim = t;
                    sd.animStart = now;
                    sd.animReverse = reverse;
                    current = gun.animation(t);
                } else {
                    current = null;
                }
            }
            if (current == null || current.loop() || current.finished(now - sd.animStart)) {
                String idle = idleFor(gun, sd, sd.pose);
                if (!idle.equals(sd.anim)) {
                    sd.anim = idle;
                    sd.animStart = now;
                    sd.animReverse = false;
                }
                current = gun.animation(sd.anim);
                if (current == null) {
                    return;
                }
            }
        }
        String cmd;
        if (current.client() && !sd.animReverse) {
            cmd = sd.anim;
            if (sd.cooldownFor != sd.animStart) {
                sd.cooldownFor = sd.animStart;
                int ticks = (int) Math.ceil(current.frames() * 20.0 / current.fps());
                player.setCooldown(GunItems.cooldownGroup(gun), ticks);
                sd.lastCmd = null;
            }
        } else {
            int frame = current.frameAt(now - sd.animStart);
            if (sd.animReverse) {
                frame = current.frames() - 1 - frame;
            }
            cmd = sd.anim + ":" + frame;
        }
        if (cmd.equals(sd.lastCmd)) {
            return;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (!sd.state.uid.equals(plugin.items().uid(main))) {
            return;
        }
        main.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addString(cmd).build());
        sd.lastCmd = cmd;
    }

    private void unhold(Player player, ShooterData sd) {
        if (sd.state != null && sd.cooldownFor >= 0) {
            player.setCooldown(GunItems.cooldownGroup(sd.state.gun), 0);
        }
        sd.cooldownFor = -1;
        flush(player, sd);
        sd.state = null;
        sd.slot = -1;
        sd.anim = null;
        sd.lastCmd = null;
        sd.reload = ShooterData.Reload.NONE;
        sd.burstLeft = 0;
        sd.boltUntil = 0;
        removeSpeed(player, sd);
        if (sd.lastHud != null) {
            player.sendActionBar(net.kyori.adventure.text.Component.empty());
            sd.lastHud = null;
        }
    }

    public void flush(Player player, ShooterData sd) {
        GunState state = sd.state;
        if (state == null || !state.dirty) {
            return;
        }
        ItemStack target = find(player, state.uid);
        if (target != null) {
            plugin.items().writeState(target, state);
            state.dirty = false;
        }
    }

    private ItemStack find(Player player, String uid) {
        PlayerInventory inv = player.getInventory();
        ItemStack main = inv.getItemInMainHand();
        if (uid.equals(plugin.items().uid(main))) {
            return main;
        }
        for (ItemStack item : inv.getContents()) {
            if (item != null && uid.equals(plugin.items().uid(item))) {
                return item;
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (uid.equals(plugin.items().uid(cursor))) {
            return cursor;
        }
        return null;
    }

    public void flushAll() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ShooterData sd = shooters.get(player.getUniqueId());
            if (sd != null) {
                flush(player, sd);
                removeSpeed(player, sd);
            }
        }
    }

    private boolean isUsing(Player player) {
        return player.hasActiveItem() && player.getActiveItemHand() == EquipmentSlot.HAND;
    }

    private void tickGun(Player player, ShooterData sd, long now) {
        GunState state = sd.state;
        GunData data = state.gun.data();
        boolean using = isUsing(player);
        boolean pressed = sd.pendingPress || (using && !sd.wasUsing);
        sd.pendingPress = false;
        sd.wasUsing = using;
        if (using) {
            int remaining = player.getActiveItemRemainingTime();
            if (remaining < 200) {
                player.setActiveItemRemainingTime(72000);
            }
        }
        if (sd.reloading()) {
            if (sd.reload == ShooterData.Reload.LOOP && pressed && state.total() > 0) {
                finishManual(player, sd, now);
            }
            tickReload(player, sd, now);
            if (sd.reloading()) {
                return;
            }
        }
        if (sd.boltUntil > 0 && now >= sd.boltUntil) {
            sd.boltUntil = 0;
            if (!state.barrel && state.magazine > 0) {
                state.magazine--;
                state.barrel = true;
                state.dirty = true;
            }
            play(player, state.gun, "bolt");
        }
        if (sd.burstLeft > 0) {
            int guard = 0;
            while (sd.burstLeft > 0 && now >= sd.nextBurst && guard++ < 4) {
                if (!fire(player, sd, now)) {
                    sd.burstLeft = 0;
                    break;
                }
                sd.burstLeft--;
                sd.nextBurst += data.burstIntervalMs();
            }
            return;
        }
        long interval = data.shootIntervalMs();
        switch (state.mode) {
            case AUTO -> {
                if (!using && !pressed) {
                    return;
                }
                if (sd.nextShot < now - 60) {
                    sd.nextShot = now;
                }
                int guard = 0;
                while (now >= sd.nextShot && guard++ < 4) {
                    if (!fire(player, sd, now)) {
                        break;
                    }
                    sd.nextShot += interval;
                }
            }
            case SEMI -> {
                if (pressed) {
                    sd.semiBuffered = now;
                }
                if (sd.semiBuffered > 0 && now - sd.semiBuffered > plugin.getConfig().getLong("controls.semi-buffer-ms", 250)) {
                    sd.semiBuffered = 0;
                }
                if (sd.semiBuffered > 0 && now >= sd.nextShot - 5) {
                    sd.semiBuffered = 0;
                    if (fire(player, sd, now)) {
                        sd.nextShot = now + interval;
                    }
                }
            }
            case BURST -> {
                boolean start = pressed || (using && data.burst.continuousShoot);
                if (start && now >= sd.burstReady) {
                    int count = Math.max(1, data.burst.count);
                    sd.burstLeft = count;
                    sd.nextBurst = now;
                    long min = (long) (data.burst.minInterval * 1000.0);
                    sd.burstReady = now + Math.max(min, count * data.burstIntervalMs());
                    tickGun(player, sd, now);
                }
            }
            default -> {
            }
        }
    }

    private boolean fire(Player player, ShooterData sd, long now) {
        GunState state = sd.state;
        GunDefinition gun = state.gun;
        GunData data = gun.data();
        if (now < sd.drawUntil || sd.reloading() || sd.boltUntil > 0) {
            return false;
        }
        if (player.isSprinting() && !plugin.getConfig().getBoolean("controls.allow-sprint-fire", false)) {
            player.setSprinting(false);
        }
        Bolt bolt = data.bolt;
        if (bolt == Bolt.CLOSED_BOLT && !state.barrel && state.magazine > 0) {
            state.magazine--;
            state.barrel = true;
        }
        boolean hasAmmo = bolt == Bolt.OPEN_BOLT ? state.magazine > 0 : state.barrel;
        if (!hasAmmo) {
            if (bolt == Bolt.MANUAL_ACTION && state.magazine > 0) {
                sd.boltUntil = now + (long) (data.boltActionTime * 1000f);
                return false;
            }
            if (now - sd.lastDry > 300) {
                sd.lastDry = now;
                play(player, gun, "dry");
                if (plugin.getConfig().getBoolean("controls.auto-reload-on-empty", true)) {
                    startReload(player, sd, now, false);
                }
            }
            return false;
        }
        switch (bolt) {
            case OPEN_BOLT -> state.magazine--;
            case CLOSED_BOLT -> {
                state.barrel = false;
                if (state.magazine > 0) {
                    state.magazine--;
                    state.barrel = true;
                }
            }
            case MANUAL_ACTION -> {
                state.barrel = false;
                if (data.boltActionTime > 0) {
                    sd.boltUntil = now + (long) (data.boltActionTime * 1000f);
                } else if (state.magazine > 0) {
                    state.magazine--;
                    state.barrel = true;
                }
            }
        }
        state.dirty = true;
        sd.lastShot = now;
        sd.lastActivity = now;
        spawnBullets(player, sd, gun);
        if (aimingPose(player, sd, now) && gun.animation("aim:shoot") != null) {
            sd.pose = "aim";
            animate(sd, "aim:shoot", now);
        } else {
            animate(sd, "shoot", now);
        }
        Location eye = player.getEyeLocation();
        GunSound shoot = gun.sound("shoot");
        if (shoot != null) {
            float pitch = shoot.pitch() * (0.9f + ThreadLocalRandom.current().nextFloat() * 0.125f);
            player.getWorld().playSound(eye, shoot.key(), SoundCategory.PLAYERS, shoot.volume() * Math.max(0f, data.fireSound.fireMultiplier), pitch);
        }
        if (plugin.getConfig().getBoolean("effects.muzzle-smoke", true)) {
            Vector dir = eye.getDirection();
            Vector right = dir.clone().crossProduct(new Vector(0, 1, 0)).normalize().multiply(0.25);
            Location muzzle = eye.clone().add(dir.clone().multiply(0.9)).add(right).add(0, -0.15, 0);
            player.getWorld().spawnParticle(Particle.SMOKE, muzzle, 2, 0.02, 0.02, 0.02, 0.01);
        }
        addRecoil(player, sd, data, now);
        return true;
    }

    private InaccuracyType inaccuracyType(Player player, ShooterData sd) {
        if (!((org.bukkit.entity.Entity) player).isOnGround() && !player.isFlying()) {
            return sd.moving ? InaccuracyType.MOVE : InaccuracyType.STAND;
        }
        if (aiming(player)) {
            return InaccuracyType.AIM;
        }
        if (!player.isSwimming() && player.getPose() == Pose.SWIMMING) {
            return InaccuracyType.LIE;
        }
        if (player.isSneaking()) {
            return InaccuracyType.SNEAK;
        }
        return sd.moving ? InaccuracyType.MOVE : InaccuracyType.STAND;
    }

    private boolean aiming(Player player) {
        return plugin.getConfig().getString("controls.aim", "sneak").equalsIgnoreCase("sneak") && player.isSneaking();
    }

    private void spawnBullets(Player player, ShooterData sd, GunDefinition gun) {
        GunData data = gun.data();
        int count = Math.max(1, data.bullet.bulletAmount);
        float inaccuracy = data.inaccuracy(inaccuracyType(player, sd));
        double speed = data.bullet.speed * plugin.getConfig().getDouble("bullet.global-speed-multiplier", 2.0) / 20.0;
        float modifier = count > 1 ? 1f / count : 1f;
        Location eye = player.getEyeLocation();
        Vector origin = eye.toVector();
        Vector look = eye.getDirection();
        Vector inherit = sd.moveDelta.clone();
        if (((org.bukkit.entity.Entity) player).isOnGround()) {
            inherit.setY(0);
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        boolean always = plugin.getConfig().getBoolean("bullet.tracer.always", true);
        int interval = data.bullet.tracerCountInterval;
        for (int i = 0; i < count; i++) {
            double bound = SPREAD * inaccuracy;
            Vector dir = look.clone().add(new Vector(
                    (random.nextDouble() - random.nextDouble()) * bound,
                    (random.nextDouble() - random.nextDouble()) * bound,
                    (random.nextDouble() - random.nextDouble()) * bound)).normalize();
            Vector velocity = dir.multiply(speed).add(inherit);
            boolean tracer = always;
            if (!tracer && interval >= 0) {
                tracer = sd.tracerCounter % (interval + 1) == 0;
                sd.tracerCounter++;
            }
            plugin.bullets().spawn(player, gun, origin, velocity, modifier, tracer);
        }
    }

    private void addRecoil(Player player, ShooterData sd, GunData data, long now) {
        if (!plugin.getConfig().getBoolean("recoil.enabled", true) || data.recoil == null) {
            return;
        }
        double modifier = plugin.getConfig().getDouble("recoil.multiplier", 1.0);
        if (!player.isSwimming() && player.getPose() == Pose.SWIMMING) {
            modifier *= data.crawlRecoilMultiplier;
        }
        if (aiming(player)) {
            modifier *= plugin.getConfig().getDouble("recoil.aim-multiplier", 0.75);
        }
        RecoilCurve pitch = RecoilCurve.of(data.recoil.pitch, modifier);
        RecoilCurve yaw = RecoilCurve.of(data.recoil.yaw, modifier);
        if (pitch != null || yaw != null) {
            sd.recoils.add(new ShooterData.ActiveRecoil(pitch, yaw, now));
        }
    }

    private void applyRecoil(Player player, ShooterData sd, long now) {
        if (sd.recoils.isEmpty()) {
            return;
        }
        double dPitch = 0;
        double dYaw = 0;
        Iterator<ShooterData.ActiveRecoil> it = sd.recoils.iterator();
        while (it.hasNext()) {
            ShooterData.ActiveRecoil r = it.next();
            double t = now - r.start;
            boolean done = true;
            if (r.pitch != null) {
                dPitch += r.pitch.step(t);
                done = r.pitch.finished(t);
            }
            if (r.yaw != null) {
                dYaw += r.yaw.step(t);
                done = done && r.yaw.finished(t);
            }
            if (done) {
                it.remove();
            }
        }
        if (Math.abs(dPitch) < 0.01 && Math.abs(dYaw) < 0.01) {
            return;
        }
        player.setRotation(Angle.relative((float) dYaw), Angle.relative((float) -dPitch));
    }

    private boolean freeAmmo(Player player, GunData data) {
        return data.reload.infinite || player.getGameMode() == GameMode.CREATIVE;
    }

    public void startReload(Player player, ShooterData sd, long now, boolean manual) {
        GunState state = sd.state;
        if (state == null || sd.reloading() || now < sd.drawUntil || sd.boltUntil > 0 || sd.burstLeft > 0) {
            return;
        }
        GunData data = state.gun.data();
        if (state.magazine >= data.ammoAmount) {
            if (manual) {
                if (state.gun.animation("inspect") != null) {
                    String a = state.total() == 0 && state.gun.animation("inspect_empty") != null ? "inspect_empty" : "inspect";
                    if (!a.equals(sd.anim) || state.gun.animation(a).finished(now - sd.animStart)) {
                        animate(sd, a, now);
                    }
                } else {
                    message(player, "magazine-full");
                }
            }
            return;
        }
        if (!freeAmmo(player, data) && (data.ammo == null || plugin.items().countAmmo(player, data.ammo) <= 0)) {
            if (manual) {
                message(player, "no-ammo");
            }
            return;
        }
        boolean empty = state.total() == 0;
        ReloadData reload = data.reload;
        sd.feedAt = now + (long) ((empty ? reload.feed.empty : reload.feed.tactical) * 1000f);
        if (reload.type == FeedType.MANUAL) {
            sd.endAt = 0;
        } else {
            sd.endAt = Math.max(sd.feedAt, now + (long) ((empty ? reload.cooldown.empty : reload.cooldown.tactical) * 1000f));
        }
        sd.reload = ShooterData.Reload.FEEDING;
        sd.reloadStart = now;
        animate(sd, empty && state.gun.animation("reload_empty") != null ? "reload_empty" : "reload_tactical", now);
        sd.semiBuffered = 0;
        sd.lastActivity = now;
        play(player, state.gun, "reload_start");
    }

    private int take(Player player, GunData data, int need) {
        if (need <= 0) {
            return 0;
        }
        if (freeAmmo(player, data)) {
            return need;
        }
        return data.ammo == null ? 0 : plugin.items().takeAmmo(player, data.ammo, need);
    }

    private void tickReload(Player player, ShooterData sd, long now) {
        GunState state = sd.state;
        GunData data = state.gun.data();
        ReloadData reload = data.reload;
        sd.lastActivity = now;
        if (reload.type == FeedType.MANUAL) {
            switch (sd.reload) {
                case FEEDING -> {
                    if (now >= sd.feedAt) {
                        sd.reload = ShooterData.Reload.LOOP;
                        sd.nextRound = now;
                    }
                }
                case LOOP -> {
                    if (now >= sd.nextRound) {
                        int got = state.magazine < data.ammoAmount ? take(player, data, 1) : 0;
                        if (got > 0) {
                            state.magazine += got;
                            state.dirty = true;
                            play(player, state.gun, "reload_feed");
                        }
                        boolean more = state.magazine < data.ammoAmount && (freeAmmo(player, data) || plugin.items().countAmmo(player, data.ammo) > 0);
                        if (got <= 0 || !more) {
                            finishManual(player, sd, now);
                        } else {
                            sd.nextRound = now + (long) (reload.cooldown.empty * 1000f);
                        }
                    }
                }
                case FINISHING -> {
                    if (now >= sd.endAt) {
                        endReload(player, sd);
                    }
                }
                default -> {
                }
            }
            return;
        }
        if (sd.reload == ShooterData.Reload.FEEDING && now >= sd.feedAt) {
            int got = take(player, data, data.ammoAmount - state.magazine);
            state.magazine += got;
            if (data.bolt != Bolt.OPEN_BOLT && !state.barrel && state.magazine > 0) {
                state.magazine--;
                state.barrel = true;
            }
            state.dirty = true;
            sd.reload = ShooterData.Reload.FINISHING;
            play(player, state.gun, "reload_feed");
        }
        if (sd.reload == ShooterData.Reload.FINISHING && now >= sd.endAt) {
            endReload(player, sd);
        }
    }

    private void finishManual(Player player, ShooterData sd, long now) {
        sd.reload = ShooterData.Reload.FINISHING;
        sd.endAt = now + (long) (sd.state.gun.data().reload.cooldown.tactical * 1000f);
    }

    private void endReload(Player player, ShooterData sd) {
        GunState state = sd.state;
        if (state.gun.data().bolt != Bolt.OPEN_BOLT && !state.barrel && state.magazine > 0) {
            state.magazine--;
            state.barrel = true;
            state.dirty = true;
        }
        sd.reload = ShooterData.Reload.NONE;
        sd.nextShot = Math.max(sd.nextShot, System.currentTimeMillis());
        play(player, state.gun, "reload_end");
        flush(player, sd);
    }

    private void applySpeed(Player player, ShooterData sd) {
        GunData data = sd.state.gun.data();
        double value = data.movementSpeed.base;
        if (aiming(player)) {
            value += data.movementSpeed.aim;
        }
        if (sd.reloading()) {
            value += data.movementSpeed.reload;
        }
        if (!plugin.getConfig().getBoolean("controls.movement-modifiers", true)) {
            value = 0;
        }
        if (value == sd.speedApplied) {
            return;
        }
        AttributeInstance attr = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr == null) {
            return;
        }
        attr.removeModifier(speedKey);
        if (value != 0) {
            attr.addModifier(new AttributeModifier(speedKey, value, AttributeModifier.Operation.ADD_SCALAR, EquipmentSlotGroup.ANY));
        }
        sd.speedApplied = value;
    }

    private void removeSpeed(Player player, ShooterData sd) {
        AttributeInstance attr = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr != null) {
            attr.removeModifier(speedKey);
        }
        sd.speedApplied = Double.NaN;
    }

    private void hud(Player player, ShooterData sd) {
        if (!plugin.getConfig().getBoolean("hud.enabled", true)) {
            return;
        }
        GunState state = sd.state;
        GunData data = state.gun.data();
        String text;
        if (sd.reloading()) {
            long now = System.currentTimeMillis();
            int cells = 10;
            int filled;
            if (data.reload.type == FeedType.MANUAL) {
                filled = (int) Math.round(cells * (double) state.magazine / Math.max(1, data.ammoAmount));
            } else {
                long span = Math.max(1, sd.endAt - sd.reloadStart);
                filled = (int) Math.round(cells * Math.max(0, Math.min(1, (now - sd.reloadStart) / (double) span)));
            }
            text = plugin.getConfig().getString("hud.reloading", "<yellow>Перезарядка</yellow> <bar>")
                    .replace("<bar>", "<white>" + "▮".repeat(filled) + "</white><dark_gray>" + "▮".repeat(cells - filled) + "</dark_gray>");
        } else {
            String reserve = freeAmmo(player, data) ? "∞" : data.ammo == null ? "0" : String.valueOf(plugin.items().countAmmo(player, data.ammo));
            text = plugin.getConfig().getString("hud.format", "<white><ammo></white><gray>/<capacity></gray>  <gray><reserve></gray>  <yellow><mode></yellow>")
                    .replace("<ammo>", String.valueOf(state.total()))
                    .replace("<capacity>", String.valueOf(data.ammoAmount))
                    .replace("<reserve>", reserve)
                    .replace("<mode>", plugin.getConfig().getString("hud.modes." + state.mode.name(), state.mode.name()));
        }
        sd.hudTick++;
        if (!text.equals(sd.lastHud) || sd.hudTick >= 30) {
            sd.hudTick = 0;
            sd.lastHud = text;
            player.sendActionBar(MiniMessage.miniMessage().deserialize(text));
        }
    }

    private void play(Player player, GunDefinition gun, String key) {
        GunSound sound = gun.sound(key);
        if (sound == null) {
            return;
        }
        player.getWorld().playSound(player.getLocation(), sound.key(), SoundCategory.PLAYERS, sound.volume(), sound.pitch());
    }

    private void message(Player player, String key) {
        String raw = plugin.getConfig().getString("messages." + key, "");
        if (!raw.isEmpty()) {
            player.sendActionBar(MiniMessage.miniMessage().deserialize(raw));
            ShooterData sd = shooters.get(player.getUniqueId());
            if (sd != null) {
                sd.lastHud = raw;
                sd.hudTick = -20;
            }
        }
    }

    private void cycleMode(Player player, ShooterData sd) {
        GunState state = sd.state;
        var modes = state.gun.data().fireModes;
        if (modes.size() <= 1) {
            return;
        }
        int idx = modes.indexOf(state.mode);
        state.mode = modes.get((idx + 1) % modes.size());
        state.dirty = true;
        sd.burstLeft = 0;
        play(player, state.gun, "mode");
        String name = plugin.getConfig().getString("hud.modes." + state.mode.name(), state.mode.name());
        String raw = plugin.getConfig().getString("messages.mode", "<yellow><mode></yellow>").replace("<mode>", name);
        player.sendActionBar(MiniMessage.miniMessage().deserialize(raw));
        sd.lastHud = raw;
        sd.hudTick = -20;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (plugin.registry().gun(plugin.items().gunId(event.getItem())) == null) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (action == Action.RIGHT_CLICK_BLOCK && clicked != null && clicked.getType().isInteractable() && !player.isSneaking()) {
            return;
        }
        data(player).pendingPress = true;
    }

    private boolean holdingGun(Player player) {
        ShooterData sd = shooters.get(player.getUniqueId());
        return sd != null && sd.state != null && plugin.registry().gun(plugin.items().gunId(player.getInventory().getItemInMainHand())) != null;
    }

    private void leftClick(Player player) {
        if (!plugin.getConfig().getBoolean("controls.left-click-reload", true)) {
            return;
        }
        ShooterData sd = data(player);
        long now = System.currentTimeMillis();
        if (now - sd.lastLeft < 150) {
            return;
        }
        sd.lastLeft = now;
        startReload(player, sd, now, true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onLeft(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (!holdingGun(player)) {
            return;
        }
        event.setCancelled(true);
        leftClick(player);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttack(io.papermc.paper.event.player.PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        if (!holdingGun(player)) {
            return;
        }
        event.setCancelled(true);
        leftClick(player);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockDamage(org.bukkit.event.block.BlockDamageEvent event) {
        if (holdingGun(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockBreak(org.bukkit.event.block.BlockBreakEvent event) {
        if (holdingGun(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        ShooterData sd = data(player);
        if (sd.state == null || plugin.registry().gun(plugin.items().gunId(player.getInventory().getItemInMainHand())) == null) {
            return;
        }
        event.setCancelled(true);
        if (player.isSneaking()) {
            cycleMode(player, sd);
        } else {
            startReload(player, sd, System.currentTimeMillis(), true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (plugin.items().gunId(event.getItem()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        ShooterData sd = shooters.get(event.getPlayer().getUniqueId());
        if (sd == null || sd.state == null) {
            return;
        }
        Item drop = event.getItemDrop();
        ItemStack stack = drop.getItemStack();
        if (sd.state.uid.equals(plugin.items().uid(stack))) {
            plugin.items().writeState(stack, sd.state);
            drop.setItemStack(stack);
            sd.state.dirty = false;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent event) {
        ShooterData sd = shooters.get(event.getPlayer().getUniqueId());
        if (sd == null || sd.state == null || !sd.state.dirty) {
            return;
        }
        for (ItemStack stack : event.getDrops()) {
            if (sd.state.uid.equals(plugin.items().uid(stack))) {
                plugin.items().writeState(stack, sd.state);
            }
        }
        flush(event.getPlayer(), sd);
        sd.state.dirty = false;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ShooterData sd = shooters.remove(event.getPlayer().getUniqueId());
        if (sd != null) {
            flush(event.getPlayer(), sd);
            removeSpeed(event.getPlayer(), sd);
        }
    }

    public void idleFlush() {
        long now = System.currentTimeMillis();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ShooterData sd = shooters.get(player.getUniqueId());
            if (sd == null || sd.state == null || !sd.state.dirty || sd.reloading() || sd.burstLeft > 0 || isUsing(player)) {
                continue;
            }
            if (now - sd.lastActivity >= plugin.getConfig().getLong("item.save-idle-ms", 1500)) {
                flush(player, sd);
            }
        }
    }
}
