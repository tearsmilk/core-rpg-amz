package dev.tearsmilk.prisonyfy.traders;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.economy.Lang;
import io.papermc.paper.event.player.PlayerPurchaseEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.entity.VillagerReplenishTradeEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

public final class TradersModule implements Module, TabExecutor, Listener {

    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private final PrisonyfyPlugin plugin;
    private final NamespacedKey key;
    private final Map<String, Profile> profiles = new LinkedHashMap<>();
    private final Map<String, TraderNpc> npcs = new LinkedHashMap<>();
    private final Map<String, UUID> entities = new HashMap<>();
    private final Map<String, Integer> uses = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private ConfigFile file;
    private Lang lang;
    private BukkitTask lookTask;

    private record Session(String profile, List<MerchantRecipe> recipes) {
    }

    public TradersModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey("blockyfy", "trader");
    }

    @Override
    public String name() {
        return "traders";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "traders.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema(
                "CREATE TABLE IF NOT EXISTS traders (id TEXT PRIMARY KEY, profile TEXT NOT NULL, world TEXT NOT NULL, x REAL NOT NULL, "
                        + "y REAL NOT NULL, z REAL NOT NULL, yaw REAL NOT NULL, pitch REAL NOT NULL, name TEXT)",
                "CREATE TABLE IF NOT EXISTS trader_uses (player TEXT NOT NULL, profile TEXT NOT NULL, idx INTEGER NOT NULL, "
                        + "uses INTEGER NOT NULL, PRIMARY KEY (player, profile, idx))");
        for (TraderNpc n : plugin.db().query("SELECT * FROM traders", rs -> new TraderNpc(rs.getString("id"), rs.getString("profile"),
                rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch"),
                rs.getString("name")))) {
            npcs.put(n.id, n);
        }
        plugin.db().query("SELECT * FROM trader_uses", rs -> {
            uses.put(useKey(rs.getString("player"), rs.getString("profile"), rs.getInt("idx")), rs.getInt("uses"));
            return null;
        });
        loadProfiles();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("trader", this);
        Bukkit.getScheduler().runTask(plugin, this::syncAll);
        startLook();
        plugin.getLogger().info("Торговцев: " + npcs.size() + ", профилей: " + profiles.size());
    }

    @Override
    public void reload() {
        file.load();
        loadProfiles();
        startLook();
        syncAll();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (lookTask != null) {
            lookTask.cancel();
        }
        for (UUID id : new ArrayList<>(sessions.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.closeInventory();
            }
        }
        sessions.clear();
    }

    private static String useKey(String player, String profile, int idx) {
        return player + "|" + profile + "|" + idx;
    }

    private EconomyModule economy() {
        return plugin.module(EconomyModule.class);
    }

    private void loadProfiles() {
        profiles.clear();
        ConfigurationSection s = file.yaml().getConfigurationSection("profiles");
        if (s == null) {
            return;
        }
        for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            if (c == null) {
                continue;
            }
            List<TradeSpec> trades = new ArrayList<>();
            List<MerchantRecipe> recipes = new ArrayList<>();
            List<Map<?, ?>> list = c.getMapList("trades");
            for (int i = 0; i < list.size(); i++) {
                try {
                    TradeSpec t = TradeSpec.parse(list.get(i));
                    MerchantRecipe r = recipe(t);
                    trades.add(t);
                    recipes.add(r);
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("traders.yml: профиль " + id + ", сделка #" + (i + 1) + ": " + e.getMessage());
                }
            }
            String name = c.getString("name", id);
            profiles.put(id.toLowerCase(Locale.ROOT), new Profile(id.toLowerCase(Locale.ROOT), name, c.getString("title", name),
                    c.getString("profession", "none"), c.getString("type", "plains"), Math.max(1, Math.min(5, c.getInt("level", 1))),
                    c.getBoolean("look-at-player", true), List.copyOf(trades), List.copyOf(recipes)));
        }
    }

    private MerchantRecipe recipe(TradeSpec t) {
        ItemStack out = item(t.out());
        MerchantRecipe r = new MerchantRecipe(out, 0, t.maxUses(), false, 0, 0f, 0, 0, true);
        r.addIngredient(item(t.in1()));
        if (t.in2() != null) {
            r.addIngredient(item(t.in2()));
        }
        return r;
    }

    public ItemStack item(ItemSpec s) {
        if (s.coin()) {
            ItemStack paper = new ItemStack(Material.PAPER);
            ItemMeta pm = paper.getItemMeta();
            pm.displayName(Texts.parse(money(dollars(s))).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            paper.setItemMeta(pm);
            return paper;
        }
        if (s.material().equalsIgnoreCase("sapphire") || s.material().equalsIgnoreCase("sapphires")) {
            EconomyModule eco = economy();
            if (eco == null || eco.sapphires() == null) {
                throw new IllegalArgumentException("модуль сапфиров не запущен");
            }
            return eco.sapphires().token(s.amount());
        }
        Material m = Material.matchMaterial(s.material());
        if (m == null || !m.isItem() || m.isAir()) {
            throw new IllegalArgumentException("неизвестный предмет " + s.material());
        }
        ItemStack i = new ItemStack(m);
        if (s.amount() > i.getMaxStackSize()) {
            throw new IllegalArgumentException(s.material() + ": количество " + s.amount() + " больше стака " + i.getMaxStackSize());
        }
        i.setAmount(s.amount());
        ItemMeta meta = i.getItemMeta();
        if (s.name() != null) {
            meta.displayName(Texts.parse(s.name()).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        if (!s.lore().isEmpty()) {
            List<Component> lore = new ArrayList<>();
            for (String l : s.lore()) {
                lore.add(Texts.parse(l).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            }
            meta.lore(lore);
        }
        for (Map.Entry<String, Integer> e : s.enchants().entrySet()) {
            Enchantment en = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(e.getKey()));
            if (en == null) {
                throw new IllegalArgumentException("неизвестные чары " + e.getKey());
            }
            if (meta instanceof EnchantmentStorageMeta esm) {
                esm.addStoredEnchant(en, e.getValue(), true);
            } else {
                meta.addEnchant(en, e.getValue(), true);
            }
        }
        if (s.potion() != null) {
            if (!(meta instanceof PotionMeta pm)) {
                throw new IllegalArgumentException("potion только для зелий");
            }
            PotionType pt = Registry.POTION.get(NamespacedKey.minecraft(s.potion()));
            if (pt == null) {
                throw new IllegalArgumentException("неизвестное зелье " + s.potion());
            }
            pm.setBasePotionType(pt);
        }
        if (s.unbreakable()) {
            meta.setUnbreakable(true);
        }
        if (s.glint()) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (s.model() != null) {
            NamespacedKey mk = NamespacedKey.fromString(s.model());
            if (mk == null) {
                throw new IllegalArgumentException("неверная model " + s.model());
            }
            meta.setItemModel(mk);
        }
        if (!s.only().isEmpty()) {
            for (String b : s.only()) {
                if (Material.matchMaterial(b) == null) {
                    throw new IllegalArgumentException("only: неизвестный блок " + b);
                }
            }
            meta.getPersistentDataContainer().set(onlyKey(), org.bukkit.persistence.PersistentDataType.STRING, String.join(",", s.only()));
        }
        if (file.yaml().getBoolean("tooltip.enabled", true) && ToolTooltip.isTool(m)) {
            ToolTooltip.apply(meta, m, s, file.yaml().getConfigurationSection("tooltip"));
        }
        i.setItemMeta(meta);
        return i;
    }

    private void startLook() {
        if (lookTask != null) {
            lookTask.cancel();
        }
        int period = Math.max(1, file.yaml().getInt("settings.look-period-ticks", 4));
        lookTask = Bukkit.getScheduler().runTaskTimer(plugin, this::look, period, period);
    }

    private void look() {
        double range = file.yaml().getDouble("settings.look-range", 8);
        double r2 = range * range;
        for (TraderNpc n : npcs.values()) {
            Profile p = profiles.get(n.profile);
            if (p == null || !p.lookAt()) {
                continue;
            }
            Entity e = entity(n);
            if (e == null) {
                continue;
            }
            Location el = e.getLocation();
            Player best = null;
            double bd = r2;
            for (Player pl : e.getWorld().getPlayers()) {
                double d = pl.getLocation().distanceSquared(el);
                if (d < bd) {
                    bd = d;
                    best = pl;
                }
            }
            if (best == null) {
                if (Math.abs(el.getYaw() - n.yaw) > 0.5f || Math.abs(el.getPitch()) > 0.5f) {
                    e.setRotation(n.yaw, 0f);
                }
                continue;
            }
            Location eye = best.getEyeLocation();
            double dx = eye.getX() - el.getX();
            double dy = eye.getY() - (el.getY() + 1.62);
            double dz = eye.getZ() - el.getZ();
            double h = Math.sqrt(dx * dx + dz * dz);
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
            e.setRotation(yaw, pitch);
        }
    }

    private Entity entity(TraderNpc n) {
        UUID id = entities.get(n.id);
        if (id == null) {
            return null;
        }
        Entity e = Bukkit.getEntity(id);
        return e != null && e.isValid() ? e : null;
    }

    private String tag(Entity e) {
        if (!(e instanceof Villager)) {
            return null;
        }
        return e.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    private void syncAll() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntitiesByClass(Villager.class)) {
                adopt(e);
            }
        }
        for (TraderNpc n : npcs.values()) {
            Entity e = entity(n);
            if (e != null) {
                configure((Villager) e, n);
                continue;
            }
            Location l = n.location();
            if (l != null && l.getWorld().isChunkLoaded(n.chunkX(), n.chunkZ())) {
                spawn(n);
            }
        }
    }

    private void adopt(Entity e) {
        String id = tag(e);
        if (id == null) {
            return;
        }
        TraderNpc n = npcs.get(id);
        if (n == null) {
            e.remove();
            return;
        }
        UUID cur = entities.get(id);
        if (cur != null && !cur.equals(e.getUniqueId())) {
            Entity other = Bukkit.getEntity(cur);
            if (other != null && other.isValid()) {
                e.remove();
                return;
            }
        }
        entities.put(id, e.getUniqueId());
        configure((Villager) e, n);
    }

    @EventHandler
    void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            adopt(en);
        }
        Chunk c = e.getChunk();
        String w = c.getWorld().getName();
        for (TraderNpc n : npcs.values()) {
            if (n.world.equals(w) && n.chunkX() == c.getX() && n.chunkZ() == c.getZ() && entity(n) == null) {
                spawn(n);
            }
        }
    }

    private void spawn(TraderNpc n) {
        Location l = n.location();
        if (l == null) {
            return;
        }
        Villager v = l.getWorld().spawn(l, Villager.class, x -> {
            x.getPersistentDataContainer().set(key, PersistentDataType.STRING, n.id);
            configure(x, n);
        });
        entities.put(n.id, v.getUniqueId());
    }

    private void configure(Villager v, TraderNpc n) {
        Profile p = profiles.get(n.profile);
        v.setAI(false);
        v.setInvulnerable(true);
        v.setSilent(true);
        v.setPersistent(true);
        v.setRemoveWhenFarAway(false);
        v.setCollidable(false);
        v.setGravity(false);
        v.setCanPickupItems(false);
        v.setAdult();
        v.setRecipes(List.of());
        if (p != null) {
            Villager.Profession prof = Registry.VILLAGER_PROFESSION.get(NamespacedKey.minecraft(p.profession().toLowerCase(Locale.ROOT)));
            if (prof != null) {
                v.setProfession(prof);
            }
            Villager.Type type = Registry.VILLAGER_TYPE.get(NamespacedKey.minecraft(p.type().toLowerCase(Locale.ROOT)));
            if (type != null) {
                v.setVillagerType(type);
            }
            v.setVillagerLevel(p.level());
            v.setVillagerExperience(Math.max(1, v.getVillagerExperience()));
        }
        String name = n.name != null ? n.name : p != null ? p.name() : n.id;
        v.customName(Texts.parse(name));
        v.setCustomNameVisible(true);
        Location cur = v.getLocation();
        if (Math.abs(cur.getX() - n.x) > 0.01 || Math.abs(cur.getY() - n.y) > 0.01 || Math.abs(cur.getZ() - n.z) > 0.01) {
            Location l = n.location();
            if (l != null) {
                v.teleport(l);
            }
        }
    }

    private void save(TraderNpc n) {
        plugin.db().updateAsync("INSERT OR REPLACE INTO traders (id, profile, world, x, y, z, yaw, pitch, name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                n.id, n.profile, n.world, n.x, n.y, n.z, (double) n.yaw, (double) n.pitch, n.name);
    }

    private TraderNpc byEntity(Entity e) {
        String id = tag(e);
        return id == null ? null : npcs.get(id);
    }

    private final Map<UUID, Integer> clickTicks = new HashMap<>();

    @EventHandler(priority = EventPriority.LOWEST)
    void onInteract(PlayerInteractEntityEvent e) {
        String id = tag(e.getRightClicked());
        if (id == null) {
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        int tick = Bukkit.getCurrentTick();
        Integer last = clickTicks.put(e.getPlayer().getUniqueId(), tick);
        if (last != null && last == tick) {
            return;
        }
        TraderNpc n = npcs.get(id);
        if (n == null) {
            return;
        }
        if (e.getPlayer().isSneaking() && file.yaml().getBoolean("settings.sneak-sell-all", true) && sellAll(e.getPlayer(), n)) {
            return;
        }
        open(e.getPlayer(), n);
    }

    private boolean sellAll(Player player, TraderNpc n) {
        Profile p = profiles.get(n.profile);
        if (p == null) {
            return false;
        }
        boolean any = false;
        for (int i : shopTrades(p)) {
            if (isSell(p.trades().get(i)) && !p.trades().get(i).limited()) {
                any = true;
            }
        }
        if (!any) {
            return false;
        }
        sellAll(player, p);
        return true;
    }

    private void sellAll(Player player, Profile p) {
        List<Integer> order = new ArrayList<>();
        for (int i : shopTrades(p)) {
            if (isSell(p.trades().get(i)) && !p.trades().get(i).limited()) {
                order.add(i);
            }
        }
        order.sort((a, b) -> {
            int ta = itemIns(p.trades().get(a)).stream().mapToInt(ItemSpec::amount).sum();
            int tb = itemIns(p.trades().get(b)).stream().mapToInt(ItemSpec::amount).sum();
            return Integer.compare(tb, ta);
        });
        int trades = 0;
        long got = 0;
        for (int idx : order) {
            try {
                int t = execute(player, p, idx, 100000);
                trades += t;
                got += payout(p.trades().get(idx)) * t;
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Торговец " + p.id() + ": " + ex.getMessage());
            }
        }
        if (trades == 0) {
            lang.fail(player, "sell-all-nothing");
            lang.sound(player, "fail");
            return;
        }
        EconomyModule eco = economy();
        lang.ok(player, "sell-all", "times", String.valueOf(trades), "balances", money(got),
                "balance", money(eco == null ? 0 : eco.money(player.getUniqueId())));
        lang.sound(player, "success");
    }

    private static int total(MerchantRecipe r) {
        int t = 0;
        for (ItemStack in : r.getIngredients()) {
            if (in != null) {
                t += in.getAmount();
            }
        }
        return t;
    }

    private void open(Player player, TraderNpc n) {
        Profile p = profiles.get(n.profile);
        if (p == null || shopTrades(p).isEmpty()) {
            lang.fail(player, "no-trades");
            return;
        }
        openShop(player, p, n.name != null ? n.name : p.title(), 0);
        lang.sound(player, "open");
    }

    private static final class Shop implements org.bukkit.inventory.InventoryHolder {
        String profile;
        String title;
        int page;
        final Map<Integer, Integer> slots = new HashMap<>();
        int prev = -1;
        int next = -1;
        int sellAll = -1;
        org.bukkit.inventory.Inventory inv;

        @Override
        public org.bukkit.inventory.@NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final int[] SHOP_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    public long dollars(ItemSpec s) {
        EconomyModule eco = economy();
        long rate = eco == null ? 1 : eco.rate(s.currency());
        return (long) s.amount() * rate;
    }

    private String money(long v) {
        EconomyModule eco = economy();
        return eco == null ? v + "$" : eco.format(v);
    }

    private List<ItemSpec> ins(TradeSpec t) {
        List<ItemSpec> l = new ArrayList<>();
        l.add(t.in1());
        if (t.in2() != null) {
            l.add(t.in2());
        }
        return l;
    }

    private long cost(TradeSpec t) {
        long c = 0;
        for (ItemSpec s : ins(t)) {
            if (s.coin()) {
                c += dollars(s);
            }
        }
        return c;
    }

    private List<ItemSpec> itemIns(TradeSpec t) {
        List<ItemSpec> l = new ArrayList<>();
        for (ItemSpec s : ins(t)) {
            if (!s.coin()) {
                l.add(s);
            }
        }
        return l;
    }

    private long payout(TradeSpec t) {
        return t.out().coin() ? dollars(t.out()) : 0;
    }

    private boolean isSell(TradeSpec t) {
        return t.out().coin() && !itemIns(t).isEmpty() && cost(t) == 0;
    }

    private List<Integer> shopTrades(Profile p) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < p.trades().size(); i++) {
            TradeSpec t = p.trades().get(i);
            if (!(t.out().coin() && itemIns(t).isEmpty())) {
                out.add(i);
            }
        }
        return out;
    }

    private String nameOf(ItemSpec s) {
        if (s.name() != null) {
            return s.name();
        }
        if (s.material().equalsIgnoreCase("sapphire") || s.material().equalsIgnoreCase("sapphires")) {
            EconomyModule eco = economy();
            return eco == null || eco.sapphires() == null ? "Сапфир" : eco.sapphires().display();
        }
        Material m = Material.matchMaterial(s.material());
        return m == null ? s.material() : "<lang:" + m.translationKey() + ">";
    }

    private int countIn(Player player, ItemStack like) {
        int n = 0;
        for (ItemStack i : player.getInventory().getStorageContents()) {
            if (i != null && i.isSimilar(like)) {
                n += i.getAmount();
            }
        }
        dev.tearsmilk.prisonyfy.backpack.BackpackModule bp = backpack(player);
        if (bp != null) {
            for (ItemStack i : bp.storage(player)) {
                if (i != null && i.isSimilar(like)) {
                    n += i.getAmount();
                }
            }
        }
        return n;
    }

    private void openShop(Player player, Profile p, String title, int page) {
        List<Integer> list = shopTrades(p);
        int pages = Math.max(1, (list.size() + SHOP_SLOTS.length - 1) / SHOP_SLOTS.length);
        page = Math.max(0, Math.min(pages - 1, page));
        Shop h = new Shop();
        h.profile = p.id();
        h.title = title;
        h.page = page;
        org.bukkit.inventory.Inventory inv = Bukkit.createInventory(h, 54, Texts.parse(title));
        h.inv = inv;
        ItemStack fill = pane(file.yaml().getString("shop.fill", "BLACK_STAINED_GLASS_PANE"));
        ItemStack border = pane(file.yaml().getString("shop.border", "LIGHT_BLUE_STAINED_GLASS_PANE"));
        for (int i = 0; i < 54; i++) {
            inv.setItem(i, i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8 ? border : fill);
        }
        String uid = player.getUniqueId().toString();
        EconomyModule eco = economy();
        long bal = eco == null ? 0 : eco.money(player.getUniqueId());
        boolean anySell = false;
        for (int k = 0; k < SHOP_SLOTS.length; k++) {
            int li = page * SHOP_SLOTS.length + k;
            if (li >= list.size()) {
                break;
            }
            int idx = list.get(li);
            TradeSpec t = p.trades().get(idx);
            ItemStack icon;
            List<String> lore = new ArrayList<>();
            try {
                if (isSell(t)) {
                    anySell = true;
                    ItemSpec in = itemIns(t).get(0);
                    icon = item(in);
                    lore.add(lang.raw("shop-sell").replace("<items>", items(t)).replace("<price>", money(payout(t))));
                    lore.add(lang.raw("shop-have").replace("<amount>", String.valueOf(countIn(player, icon))));
                    lore.add("");
                    lore.add(lang.raw("shop-sell-click"));
                } else {
                    icon = item(t.out());
                    ItemMeta im = icon.getItemMeta();
                    List<net.kyori.adventure.text.Component> old = im.lore();
                    if (old != null) {
                        for (net.kyori.adventure.text.Component c : old) {
                            lore.add(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().serialize(c));
                        }
                        lore.add("");
                    }
                    long c = cost(t);
                    lore.add(lang.raw("shop-price").replace("<price>", c > 0 ? money(c) : lang.raw("shop-free")));
                    if (!itemIns(t).isEmpty()) {
                        lore.add(lang.raw("shop-need").replace("<items>", items(t)));
                    }
                    if (payout(t) > 0) {
                        lore.add(lang.raw("shop-sell").replace("<items>", items(t)).replace("<price>", money(payout(t))));
                    }
                    if (t.limited()) {
                        int left = Math.max(0, t.maxUses() - uses.getOrDefault(useKey(uid, p.id(), idx), 0));
                        lore.add(lang.raw("shop-left").replace("<left>", String.valueOf(left)));
                    }
                    lore.add(lang.raw(bal >= c ? "shop-can" : "shop-cant").replace("<balance>", money(bal)));
                    lore.add("");
                    lore.add(lang.raw(icon.getMaxStackSize() > 1 ? "shop-buy-click" : "shop-buy-click-one"));
                }
            } catch (RuntimeException ex) {
                continue;
            }
            ItemMeta meta = icon.getItemMeta();
            List<net.kyori.adventure.text.Component> l = new ArrayList<>();
            for (String line : lore) {
                l.add(Texts.parse(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            }
            meta.lore(l);
            icon.setItemMeta(meta);
            inv.setItem(SHOP_SLOTS[k], icon);
            h.slots.put(SHOP_SLOTS[k], idx);
        }
        inv.setItem(4, button(Material.PAPER, lang.raw("shop-balance").replace("<balance>", money(bal)), List.of(lang.raw("shop-balance-lore"))));
        if (anySell) {
            h.sellAll = 49;
            inv.setItem(49, button(Material.HOPPER, lang.raw("shop-sell-all"), List.of(lang.raw("shop-sell-all-lore"))));
        }
        if (page > 0) {
            h.prev = 45;
            inv.setItem(45, button(Material.ARROW, lang.raw("shop-prev"), List.of()));
        }
        if (page < pages - 1) {
            h.next = 53;
            inv.setItem(53, button(Material.ARROW, lang.raw("shop-next"), List.of()));
        }
        player.openInventory(inv);
    }

    private String items(TradeSpec t) {
        List<String> parts = new ArrayList<>();
        for (ItemSpec s : itemIns(t)) {
            parts.add("<white>" + s.amount() + "x</white> " + nameOf(s));
        }
        return String.join("<gray>, </gray>", parts);
    }

    private ItemStack pane(String mat) {
        Material m = Material.matchMaterial(mat);
        ItemStack i = new ItemStack(m == null || !m.isItem() ? Material.BLACK_STAINED_GLASS_PANE : m);
        ItemMeta meta = i.getItemMeta();
        meta.setHideTooltip(true);
        i.setItemMeta(meta);
        return i;
    }

    private ItemStack button(Material m, String name, List<String> lore) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Texts.parse(name).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        List<net.kyori.adventure.text.Component> l = new ArrayList<>();
        for (String s : lore) {
            for (String part : s.split("\n")) {
                l.add(Texts.parse(part).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            }
        }
        meta.lore(l);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        i.setItemMeta(meta);
        return i;
    }

    private int execute(Player player, Profile p, int idx, int max) {
        TradeSpec t = p.trades().get(idx);
        EconomyModule eco = economy();
        if (eco == null) {
            return 0;
        }
        List<ItemStack> need = new ArrayList<>();
        for (ItemSpec s : itemIns(t)) {
            ItemStack in = item(s);
            ItemStack found = null;
            for (ItemStack x : need) {
                if (x.isSimilar(in)) {
                    found = x;
                }
            }
            if (found != null) {
                found.setAmount(found.getAmount() + in.getAmount());
            } else {
                need.add(in);
            }
        }
        long c = cost(t);
        long pay = payout(t);
        ItemStack result = t.out().coin() ? null : item(t.out());
        boolean token = result != null && eco.sapphires() != null && eco.sapphires().isToken(result);
        String uid = player.getUniqueId().toString();
        String k = useKey(uid, p.id(), idx);
        int left = t.limited() ? Math.max(0, t.maxUses() - uses.getOrDefault(k, 0)) : Integer.MAX_VALUE;
        PlayerInventory inv = player.getInventory();
        ItemStack[] storage = inv.getStorageContents();
        dev.tearsmilk.prisonyfy.backpack.BackpackModule bp = backpack(player);
        ItemStack[] bag = bp == null ? new ItemStack[0] : bp.storage(player);
        ItemStack[] pool = new ItemStack[storage.length + bag.length];
        for (int i = 0; i < storage.length; i++) {
            pool[i] = storage[i] == null || storage[i].getType().isAir() ? null : storage[i].clone();
        }
        for (int i = 0; i < bag.length; i++) {
            pool[storage.length + i] = bag[i] == null || bag[i].getType().isAir() ? null : bag[i].clone();
        }
        long bal = eco.money(player.getUniqueId());
        int times = 0;
        while (times < max && times < left) {
            if (c > 0 && bal < c * (times + 1)) {
                break;
            }
            ItemStack[] trial = new ItemStack[pool.length];
            for (int i = 0; i < pool.length; i++) {
                trial[i] = pool[i] == null ? null : pool[i].clone();
            }
            if (!removeAll(trial, need) || (result != null && !token && !addTo(trial, storage.length, result))) {
                break;
            }
            pool = trial;
            times++;
        }
        if (times == 0) {
            return 0;
        }
        if (!need.isEmpty() || (result != null && !token)) {
            inv.setStorageContents(Arrays.copyOf(pool, storage.length));
            if (bp != null && !need.isEmpty()) {
                bp.setStorage(player, Arrays.copyOfRange(pool, storage.length, pool.length));
            }
        }
        eco.takeMoney(player.getUniqueId(), c * times);
        eco.addMoney(player.getUniqueId(), pay * times);
        if (token) {
            eco.sapphires().add(player.getUniqueId(), (long) times * result.getAmount());
        }
        if (t.limited()) {
            int n = uses.getOrDefault(k, 0) + times;
            uses.put(k, n);
            plugin.db().updateAsync("INSERT OR REPLACE INTO trader_uses (player, profile, idx, uses) VALUES (?, ?, ?, ?)", uid, p.id(), idx, n);
        }
        return times;
    }

    @EventHandler
    void onShopClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Shop h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player player) || e.getClickedInventory() != e.getInventory()) {
            return;
        }
        Profile p = profiles.get(h.profile);
        if (p == null) {
            player.closeInventory();
            return;
        }
        int slot = e.getSlot();
        if (slot == h.prev) {
            openShop(player, p, h.title, h.page - 1);
            return;
        }
        if (slot == h.next) {
            openShop(player, p, h.title, h.page + 1);
            return;
        }
        if (slot == h.sellAll) {
            sellAll(player, p);
            openShop(player, p, h.title, h.page);
            return;
        }
        Integer idx = h.slots.get(slot);
        if (idx == null) {
            return;
        }
        TradeSpec t = p.trades().get(idx);
        boolean sell = isSell(t);
        int max = 1;
        if (e.isShiftClick()) {
            if (sell) {
                max = 100000;
            } else {
                ItemStack r = t.out().coin() ? null : item(t.out());
                max = r == null || r.getMaxStackSize() <= 1 ? 1 : Math.max(1, 64 / Math.max(1, r.getAmount()));
            }
        }
        int times;
        try {
            times = execute(player, p, idx, max);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Торговец " + p.id() + ", сделка " + idx + ": " + ex.getMessage());
            times = 0;
        }
        EconomyModule eco = economy();
        if (times == 0) {
            long c = cost(t);
            if (c > 0 && eco != null && eco.money(player.getUniqueId()) < c) {
                lang.fail(player, "shop-no-money", "price", money(c), "balance", money(eco.money(player.getUniqueId())));
            } else if (!itemIns(t).isEmpty()) {
                lang.fail(player, "shop-no-items", "items", items(t));
            } else {
                lang.fail(player, "shop-full");
            }
            lang.sound(player, "fail");
            return;
        }
        long bal = eco == null ? 0 : eco.money(player.getUniqueId());
        if (sell) {
            lang.ok(player, "shop-sold", "times", String.valueOf(times), "amount", money(payout(t) * times), "balance", money(bal));
        } else {
            lang.ok(player, "shop-bought", "times", String.valueOf(times), "item", nameOf(t.out()), "price", money(cost(t) * times), "balance", money(bal));
        }
        lang.sound(player, "success");
        openShop(player, p, h.title, h.page);
    }

    @EventHandler
    void onShopDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Shop) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onPurchase(PlayerPurchaseEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null) {
            return;
        }
        Profile p = profiles.get(s.profile());
        if (p == null) {
            return;
        }
        MerchantRecipe t = e.getTrade();
        for (int i = 0; i < p.recipes().size(); i++) {
            MerchantRecipe r = p.recipes().get(i);
            if (same(r, t)) {
                if (p.trades().get(i).limited()) {
                    String uid = e.getPlayer().getUniqueId().toString();
                    String k = useKey(uid, p.id(), i);
                    int n = uses.getOrDefault(k, 0) + 1;
                    uses.put(k, n);
                    plugin.db().updateAsync("INSERT OR REPLACE INTO trader_uses (player, profile, idx, uses) VALUES (?, ?, ?, ?)",
                            uid, p.id(), i, n);
                }
                lang.sound(e.getPlayer(), "trade");
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    void onBulk(InventoryClickEvent e) {
        if (!e.isShiftClick() || e.getRawSlot() != 2 || !(e.getWhoClicked() instanceof Player player)
                || !(e.getView().getTopInventory() instanceof MerchantInventory mi)) {
            return;
        }
        Session s = sessions.get(player.getUniqueId());
        Profile p = s == null ? null : profiles.get(s.profile());
        EconomyModule eco = economy();
        MerchantRecipe selected = mi.getSelectedRecipe();
        boolean virtual = eco != null && selected != null && eco.sapphires() != null && eco.sapphires().isToken(selected.getResult());
        if (p == null || eco == null || selected == null || (!virtual && !eco.isCoin(selected.getResult()))) {
            return;
        }
        int idx = -1;
        for (int i = 0; i < p.recipes().size(); i++) {
            if (same(p.recipes().get(i), selected)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return;
        }
        e.setCancelled(true);
        PlayerInventory inv = player.getInventory();
        ItemStack[] storage = inv.getStorageContents();
        dev.tearsmilk.prisonyfy.backpack.BackpackModule bp = backpack(player);
        ItemStack[] bag = bp == null ? new ItemStack[0] : bp.storage(player);
        ItemStack[] pool = Arrays.copyOf(storage, storage.length + 2 + bag.length);
        pool[storage.length] = mi.getItem(0);
        pool[storage.length + 1] = mi.getItem(1);
        System.arraycopy(bag, 0, pool, storage.length + 2, bag.length);
        for (int i = 0; i < pool.length; i++) {
            pool[i] = pool[i] == null || pool[i].getType().isAir() ? null : pool[i].clone();
        }
        List<ItemStack> need = new ArrayList<>();
        for (ItemStack in : selected.getIngredients()) {
            if (in == null || in.getType().isAir()) {
                continue;
            }
            ItemStack found = null;
            for (ItemStack n : need) {
                if (n.isSimilar(in)) {
                    found = n;
                }
            }
            if (found != null) {
                found.setAmount(found.getAmount() + in.getAmount());
            } else {
                need.add(in.clone());
            }
        }
        boolean limited = p.trades().get(idx).limited();
        String uid = player.getUniqueId().toString();
        String k = useKey(uid, p.id(), idx);
        int left = limited ? Math.max(0, selected.getMaxUses() - uses.getOrDefault(k, 0)) : Integer.MAX_VALUE;
        ItemStack result = selected.getResult();
        int times = 0;
        while (times < left) {
            ItemStack[] trial = new ItemStack[pool.length];
            for (int i = 0; i < pool.length; i++) {
                trial[i] = pool[i] == null ? null : pool[i].clone();
            }
            if (!removeAll(trial, need) || (!virtual && !addTo(trial, storage.length, result))) {
                break;
            }
            pool = trial;
            times++;
        }
        if (times == 0) {
            lang.sound(player, "fail");
            return;
        }
        inv.setStorageContents(Arrays.copyOf(pool, storage.length));
        mi.setItem(0, pool[storage.length]);
        mi.setItem(1, pool[storage.length + 1]);
        if (bp != null) {
            bp.setStorage(player, Arrays.copyOfRange(pool, storage.length + 2, pool.length));
        }
        if (limited) {
            int n = uses.getOrDefault(k, 0) + times;
            uses.put(k, n);
            plugin.db().updateAsync("INSERT OR REPLACE INTO trader_uses (player, profile, idx, uses) VALUES (?, ?, ?, ?)",
                    uid, p.id(), idx, n);
        }
        if (virtual) {
            eco.sapphires().add(player.getUniqueId(), (long) times * result.getAmount());
        }
        lang.ok(player, "bulk", "times", String.valueOf(times), "amount", String.valueOf(times * result.getAmount()),
                "currency", virtual ? eco.sapphires().display() : eco.display(eco.currencyOf(result)));
        lang.sound(player, "success");
        Bukkit.getScheduler().runTask(plugin, player::updateInventory);
    }

    private dev.tearsmilk.prisonyfy.backpack.BackpackModule backpack(Player player) {
        dev.tearsmilk.prisonyfy.backpack.BackpackModule bp = plugin.module(dev.tearsmilk.prisonyfy.backpack.BackpackModule.class);
        return bp != null && bp.available(player) && file.yaml().getBoolean("settings.use-backpack", true) ? bp : null;
    }

    private static boolean removeAll(ItemStack[] pool, List<ItemStack> need) {
        for (ItemStack n : need) {
            int rest = n.getAmount();
            for (int i = pool.length - 1; i >= 0 && rest > 0; i--) {
                ItemStack it = pool[i];
                if (it != null && it.isSimilar(n)) {
                    int take = Math.min(rest, it.getAmount());
                    rest -= take;
                    if (take == it.getAmount()) {
                        pool[i] = null;
                    } else {
                        it.setAmount(it.getAmount() - take);
                    }
                }
            }
            if (rest > 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean addTo(ItemStack[] pool, int size, ItemStack item) {
        int rest = item.getAmount();
        int max = item.getMaxStackSize();
        for (int i = 0; i < size && rest > 0; i++) {
            ItemStack it = pool[i];
            if (it != null && it.isSimilar(item) && it.getAmount() < max) {
                int put = Math.min(rest, max - it.getAmount());
                it.setAmount(it.getAmount() + put);
                rest -= put;
            }
        }
        for (int i = 0; i < size && rest > 0; i++) {
            if (pool[i] == null) {
                ItemStack it = item.clone();
                int put = Math.min(rest, max);
                it.setAmount(put);
                pool[i] = it;
                rest -= put;
            }
        }
        return rest == 0;
    }

    private static boolean same(MerchantRecipe a, MerchantRecipe b) {
        if (!a.getResult().equals(b.getResult())) {
            return false;
        }
        List<ItemStack> ia = a.getIngredients();
        List<ItemStack> ib = b.getIngredients();
        if (ia.size() != ib.size()) {
            return false;
        }
        for (int i = 0; i < ia.size(); i++) {
            if (!ia.get(i).equals(ib.get(i))) {
                return false;
            }
        }
        return true;
    }

    @EventHandler
    void onClose(InventoryCloseEvent e) {
        sessions.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    void onQuit(PlayerQuitEvent e) {
        sessions.remove(e.getPlayer().getUniqueId());
        clickTicks.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onDamage(EntityDamageEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onCombust(EntityCombustEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onTransform(EntityTransformEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onCareer(VillagerCareerChangeEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onAcquire(VillagerAcquireTradeEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onReplenish(VillagerReplenishTradeEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onLeash(PlayerLeashEntityEvent e) {
        if (tag(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.trader")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> {
                if (npcs.isEmpty()) {
                    lang.send(sender, "list-empty");
                    return true;
                }
                lang.send(sender, "list-header", "count", String.valueOf(npcs.size()));
                for (TraderNpc n : npcs.values()) {
                    lang.send(sender, "list-entry", "id", n.id, "profile", n.profile, "world", n.world,
                            "x", String.valueOf((int) Math.floor(n.x)), "y", String.valueOf((int) Math.floor(n.y)),
                            "z", String.valueOf((int) Math.floor(n.z)), "status", entity(n) != null ? "+" : "-");
                }
            }
            case "profiles" -> {
                List<String> l = new ArrayList<>();
                for (Profile p : profiles.values()) {
                    l.add(p.id() + " (" + p.recipes().size() + ")");
                }
                lang.send(sender, "profiles", "profiles", l.isEmpty() ? "-" : String.join(", ", l));
            }
            case "create" -> create(sender, args);
            case "remove", "delete" -> {
                TraderNpc n = args.length > 1 ? npcs.get(args[1].toLowerCase(Locale.ROOT)) : looked(sender);
                if (n == null) {
                    lang.fail(sender, args.length > 1 ? "not-found" : "look-at", "id", args.length > 1 ? args[1] : "");
                    return true;
                }
                Entity e = entity(n);
                if (e != null) {
                    e.remove();
                }
                entities.remove(n.id);
                npcs.remove(n.id);
                plugin.db().updateAsync("DELETE FROM traders WHERE id = ?", n.id);
                lang.ok(sender, "removed", "id", n.id);
            }
            case "tp" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                TraderNpc n = need(sender, args);
                if (n == null) {
                    return true;
                }
                Location l = n.location();
                if (l == null) {
                    lang.fail(sender, "world-not-found", "world", n.world);
                    return true;
                }
                p.teleportAsync(l.clone().add(l.getDirection().setY(0).normalize().multiply(2)).setDirection(l.getDirection().multiply(-1)),
                        PlayerTeleportEvent.TeleportCause.COMMAND);
                lang.ok(p, "teleported", "id", n.id);
            }
            case "movehere" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                TraderNpc n = need(sender, args);
                if (n == null) {
                    return true;
                }
                n.move(p.getLocation());
                save(n);
                Entity e = entity(n);
                if (e != null) {
                    e.teleport(n.location());
                } else {
                    spawn(n);
                }
                lang.ok(p, "moved", "id", n.id);
            }
            case "name" -> {
                TraderNpc n = need(sender, args);
                if (n == null) {
                    return true;
                }
                String text = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "reset";
                n.name = text.equalsIgnoreCase("reset") ? null : text;
                save(n);
                Entity e = entity(n);
                if (e instanceof Villager v) {
                    configure(v, n);
                }
                lang.ok(sender, "renamed", "id", n.id);
            }
            case "profile" -> {
                TraderNpc n = need(sender, args);
                if (n == null) {
                    return true;
                }
                if (args.length < 3 || !profiles.containsKey(args[2].toLowerCase(Locale.ROOT))) {
                    lang.fail(sender, "unknown-profile", "profile", args.length < 3 ? "" : args[2]);
                    return true;
                }
                n.profile = args[2].toLowerCase(Locale.ROOT);
                save(n);
                Entity e = entity(n);
                if (e instanceof Villager v) {
                    configure(v, n);
                }
                lang.ok(sender, "profile-set", "id", n.id, "profile", n.profile);
            }
            default -> lang.send(sender, "help");
        }
        return true;
    }

    private TraderNpc need(CommandSender sender, String[] args) {
        if (args.length < 2) {
            lang.fail(sender, "need-id");
            return null;
        }
        TraderNpc n = npcs.get(args[1].toLowerCase(Locale.ROOT));
        if (n == null) {
            lang.fail(sender, "not-found", "id", args[1]);
        }
        return n;
    }

    private TraderNpc looked(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            return null;
        }
        Entity e = p.getTargetEntity(6);
        return e == null ? null : byEntity(e);
    }

    private void create(CommandSender sender, String[] args) {
        if (args.length < 2) {
            lang.fail(sender, "usage-create");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        if (!ID.matcher(id).matches()) {
            lang.fail(sender, "invalid-id", "id", id);
            return;
        }
        if (npcs.containsKey(id)) {
            lang.fail(sender, "exists", "id", id);
            return;
        }
        String profile = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : id;
        if (!profiles.containsKey(profile)) {
            lang.fail(sender, "unknown-profile", "profile", profile);
            return;
        }
        Location l;
        if (args.length >= 7) {
            World w = Bukkit.getWorld(args[3]);
            if (w == null) {
                lang.fail(sender, "world-not-found", "world", args[3]);
                return;
            }
            try {
                l = new Location(w, Double.parseDouble(args[4]), Double.parseDouble(args[5]), Double.parseDouble(args[6]),
                        args.length > 7 ? Float.parseFloat(args[7]) : 0f, 0f);
            } catch (NumberFormatException e) {
                lang.fail(sender, "usage-create");
                return;
            }
        } else if (sender instanceof Player p) {
            l = p.getLocation();
        } else {
            lang.fail(sender, "usage-create");
            return;
        }
        TraderNpc n = new TraderNpc(id, profile, l);
        npcs.put(id, n);
        save(n);
        spawn(n);
        lang.ok(sender, "created", "id", id, "profile", profile);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.trader")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(List.of("create", "remove", "list", "tp", "movehere", "name", "profile", "profiles"), args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "remove", "delete", "tp", "movehere", "name", "profile" -> Lang.filter(npcs.keySet(), args[1]);
                case "create" -> Lang.filter(profiles.keySet(), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3 && (sub.equals("create") || sub.equals("profile"))) {
            return Lang.filter(profiles.keySet(), args[2]);
        }
        if (args.length == 3 && sub.equals("name")) {
            return Lang.filter(List.of("reset"), args[2]);
        }
        if (args.length == 4 && sub.equals("create")) {
            List<String> w = new ArrayList<>();
            for (World x : Bukkit.getWorlds()) {
                w.add(x.getName());
            }
            return Lang.filter(w, args[3]);
        }
        return List.of();
    }

    private org.bukkit.NamespacedKey onlyKey() {
        return new org.bukkit.NamespacedKey("blockyfy", "tool_only");
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.LOW, ignoreCancelled = true)
    public void onOnlyBreak(org.bukkit.event.block.BlockBreakEvent e) {
        ItemStack tool = e.getPlayer().getInventory().getItemInMainHand();
        if (!tool.hasItemMeta()) {
            return;
        }
        String only = tool.getItemMeta().getPersistentDataContainer().get(onlyKey(), org.bukkit.persistence.PersistentDataType.STRING);
        if (only == null || only.isEmpty()) {
            return;
        }
        String type = e.getBlock().getType().name();
        for (String b : only.split(",")) {
            if (b.equals(type)) {
                return;
            }
        }
        e.setCancelled(true);
        lang.actionbar(e.getPlayer(), "only-break");
    }

}
