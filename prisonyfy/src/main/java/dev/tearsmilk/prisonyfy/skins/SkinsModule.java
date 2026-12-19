package dev.tearsmilk.prisonyfy.skins;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.jetbrains.annotations.NotNull;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class SkinsModule implements Module, TabExecutor, Listener {

    public record Skin(String value, String signature) {
    }

    private static final class SkinException extends Exception {
        final String key;

        SkinException(String key) {
            super(key);
            this.key = key;
        }
    }

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Long> used = new ConcurrentHashMap<>();
    private final Map<String, Skin> memory = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private ConfigFile file;
    private Lang lang;

    public SkinsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "skins";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "skins.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema(
                "CREATE TABLE IF NOT EXISTS skin_choice (uuid TEXT PRIMARY KEY, source TEXT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS skin_cache (source TEXT PRIMARY KEY, value TEXT NOT NULL, signature TEXT, fetched INTEGER NOT NULL)");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("skin", this);
    }

    @Override
    public void reload() {
        file.load();
        memory.clear();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
    }

    private boolean enabled() {
        return file.yaml().getBoolean("enabled", true);
    }

    private long cacheMillis() {
        return Durations.parseSeconds(file.yaml().getString("cache", "6h")) * 1000L;
    }

    private String choice(UUID id) {
        try {
            return plugin.db().first("SELECT source FROM skin_choice WHERE uuid = ?", rs -> rs.getString(1), id.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private void saveChoice(UUID id, String source) {
        if (source == null) {
            plugin.db().updateAsync("DELETE FROM skin_choice WHERE uuid = ?", id.toString());
        } else {
            plugin.db().updateAsync("INSERT OR REPLACE INTO skin_choice (uuid, source) VALUES (?, ?)", id.toString(), source);
        }
    }

    private String sourceFor(UUID id, String playerName) {
        String c = choice(id);
        if (c != null) {
            return c;
        }
        if (!file.yaml().getBoolean("own-name-skin", true)) {
            String def = file.yaml().getString("default-skin", "");
            return def == null || def.isBlank() ? null : "name:" + def.toLowerCase(Locale.ROOT);
        }
        return "name:" + playerName.toLowerCase(Locale.ROOT);
    }

    private Skin cached(String source, boolean allowStale) {
        Skin m = memory.get(source);
        try {
            Object[] row = plugin.db().first("SELECT value, signature, fetched FROM skin_cache WHERE source = ?",
                    rs -> new Object[]{rs.getString(1), rs.getString(2), rs.getLong(3)}, source);
            if (row == null) {
                return m;
            }
            Skin s = new Skin((String) row[0], (String) row[1]);
            if (allowStale || System.currentTimeMillis() - (long) row[2] < cacheMillis()) {
                return s;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void store(String source, Skin s) {
        memory.put(source, s);
        plugin.db().updateAsync("INSERT OR REPLACE INTO skin_cache (source, value, signature, fetched) VALUES (?, ?, ?, ?)",
                source, s.value(), s.signature(), System.currentTimeMillis());
    }

    private Skin resolve(String source, boolean force) throws SkinException {
        if (!force) {
            Skin c = cached(source, false);
            if (c != null) {
                return c;
            }
        }
        try {
            Skin s = source.startsWith("url:") ? fetchUrl(source.substring(4)) : fetchName(source.substring(5));
            store(source, s);
            return s;
        } catch (SkinException e) {
            Skin stale = cached(source, true);
            if (stale != null && !e.key.equals("not-premium")) {
                return stale;
            }
            throw e;
        }
    }

    private JsonObject get(String url) throws SkinException {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "Prisonyfy").GET().build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 204 || r.statusCode() == 404) {
                return null;
            }
            if (r.statusCode() == 429) {
                throw new SkinException("rate-limited");
            }
            if (r.statusCode() != 200) {
                throw new SkinException("api-error");
            }
            return JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (SkinException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SkinException("api-error");
        } catch (Exception e) {
            throw new SkinException("api-error");
        }
    }

    private Skin fetchName(String name) throws SkinException {
        String profileApi = file.yaml().getString("api.profile", "https://api.mojang.com/users/profiles/minecraft/");
        String sessionApi = file.yaml().getString("api.session", "https://sessionserver.mojang.com/session/minecraft/profile/");
        JsonObject p = get(profileApi + URLEncoder.encode(name, StandardCharsets.UTF_8));
        if (p == null || !p.has("id")) {
            throw new SkinException("not-premium");
        }
        JsonObject s = get(sessionApi + p.get("id").getAsString() + "?unsigned=false");
        Skin skin = s == null ? null : texturesOf(s.getAsJsonArray("properties"));
        if (skin == null) {
            throw new SkinException("not-premium");
        }
        return skin;
    }

    private static Skin texturesOf(JsonArray props) {
        if (props == null) {
            return null;
        }
        for (JsonElement el : props) {
            JsonObject o = el.getAsJsonObject();
            if ("textures".equals(o.get("name").getAsString())) {
                return new Skin(o.get("value").getAsString(), o.has("signature") ? o.get("signature").getAsString() : null);
            }
        }
        return null;
    }

    private Skin fetchUrl(String spec) throws SkinException {
        String key = file.yaml().getString("mineskin.key", "");
        if (key == null || key.isBlank()) {
            throw new SkinException("url-disabled");
        }
        String variant = "classic";
        String url = spec;
        if (spec.startsWith("slim|")) {
            variant = "slim";
            url = spec.substring(5);
        }
        String api = file.yaml().getString("mineskin.api", "https://api.mineskin.org");
        JsonObject body = new JsonObject();
        body.addProperty("url", url);
        body.addProperty("variant", variant);
        body.addProperty("visibility", "unlisted");
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(api + "/v2/generate")).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Prisonyfy").header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 429) {
                throw new SkinException("rate-limited");
            }
            JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
            Skin s = mineskinSkin(o);
            if (s != null) {
                return s;
            }
            if (o.has("job") && o.getAsJsonObject("job").has("id")) {
                String job = o.getAsJsonObject("job").get("id").getAsString();
                for (int i = 0; i < 20; i++) {
                    Thread.sleep(1500);
                    HttpRequest q = HttpRequest.newBuilder(URI.create(api + "/v2/queue/" + job)).timeout(Duration.ofSeconds(10))
                            .header("User-Agent", "Prisonyfy").header("Authorization", "Bearer " + key).GET().build();
                    JsonObject qo = JsonParser.parseString(http.send(q, HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
                    s = mineskinSkin(qo);
                    if (s != null) {
                        return s;
                    }
                    String st = qo.has("job") && qo.getAsJsonObject("job").has("status") ? qo.getAsJsonObject("job").get("status").getAsString() : "";
                    if (st.equals("failed")) {
                        throw new SkinException("url-failed");
                    }
                }
            }
            throw new SkinException("url-failed");
        } catch (SkinException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SkinException("url-failed");
        } catch (Exception e) {
            throw new SkinException("url-failed");
        }
    }

    private static Skin mineskinSkin(JsonObject o) {
        try {
            JsonObject data = o.getAsJsonObject("skin").getAsJsonObject("texture").getAsJsonObject("data");
            return new Skin(data.get("value").getAsString(), data.get("signature").getAsString());
        } catch (Exception e) {
            return null;
        }
    }

    private static void put(PlayerProfile profile, Skin s) {
        profile.removeProperty("textures");
        if (s != null) {
            profile.setProperty(new ProfileProperty("textures", s.value(), s.signature()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (!enabled() || e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        PlayerProfile profile = e.getPlayerProfile();
        if (profile.hasProperty("textures") && !file.yaml().getBoolean("override-existing", false)) {
            return;
        }
        String source = sourceFor(e.getUniqueId(), e.getName());
        if (source == null) {
            return;
        }
        try {
            put(profile, resolve(source, false));
            e.setPlayerProfile(profile);
        } catch (SkinException ex) {
            if (!ex.key.equals("not-premium")) {
                plugin.getLogger().warning("Скин для " + e.getName() + " не загружен: " + ex.key);
            }
        }
    }

    private void apply(Player p, Skin s) {
        PlayerProfile profile = p.getPlayerProfile();
        put(profile, s);
        p.setPlayerProfile(profile);
    }

    private void change(CommandSender sender, Player target, String source, boolean force) {
        lang.send(sender, "loading");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Skin s = source == null ? null : resolve(source, force);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!target.isOnline()) {
                        return;
                    }
                    String own = "name:" + target.getName().toLowerCase(Locale.ROOT);
                    saveChoice(target.getUniqueId(), source == null || source.equals(own) ? null : source);
                    apply(target, s);
                    lang.ok(sender, "changed", "player", target.getName());
                    if (sender != target) {
                        lang.ok(target, "changed-by", "player", sender instanceof Player ? sender.getName() : file.yaml().getString("console-name", "Сервер"));
                    }
                    lang.sound(target, "changed");
                });
            } catch (SkinException ex) {
                Bukkit.getScheduler().runTask(plugin, () -> lang.fail(sender, ex.key));
            }
        });
    }

    private boolean cooldown(CommandSender sender) {
        if (!(sender instanceof Player p) || p.hasPermission("prisonyfy.skin.bypass")) {
            return false;
        }
        long cd = Durations.parseSeconds(file.yaml().getString("cooldown", "30s")) * 1000L;
        long last = used.getOrDefault(p.getUniqueId(), 0L);
        long left = last + cd - System.currentTimeMillis();
        if (left > 0) {
            lang.fail(p, "cooldown", "time", Durations.format(Math.max(1, left / 1000)));
            return true;
        }
        used.put(p.getUniqueId(), System.currentTimeMillis());
        return false;
    }

    private Player target(CommandSender sender, String[] args, int idx) {
        if (args.length > idx) {
            if (!sender.hasPermission("prisonyfy.skin.other")) {
                lang.noPermission(sender);
                return null;
            }
            Player t = Bukkit.getPlayerExact(args[idx]);
            if (t == null) {
                lang.fail(sender, "player-offline", "player", args[idx]);
            }
            return t;
        }
        if (sender instanceof Player p) {
            return p;
        }
        lang.onlyPlayers(sender);
        return null;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!enabled()) {
            lang.fail(sender, "disabled");
            return true;
        }
        if (!sender.hasPermission("prisonyfy.skin")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "set" -> {
                if (args.length < 2) {
                    lang.fail(sender, "usage-set");
                    return true;
                }
                setName(sender, args[1], args, 2);
            }
            case "url" -> {
                if (!sender.hasPermission("prisonyfy.skin.url")) {
                    lang.noPermission(sender);
                    return true;
                }
                if (args.length < 2 || !args[1].toLowerCase(Locale.ROOT).startsWith("http")) {
                    lang.fail(sender, "usage-url");
                    return true;
                }
                boolean slim = args.length > 2 && args[2].equalsIgnoreCase("slim");
                int idx = args.length > 2 && (args[2].equalsIgnoreCase("slim") || args[2].equalsIgnoreCase("classic")) ? 3 : 2;
                Player t = target(sender, args, idx);
                if (t == null || cooldown(sender)) {
                    return true;
                }
                change(sender, t, "url:" + (slim ? "slim|" : "") + args[1], false);
            }
            case "clear", "reset" -> {
                Player t = target(sender, args, 1);
                if (t == null || cooldown(sender)) {
                    return true;
                }
                String own = file.yaml().getBoolean("own-name-skin", true) ? "name:" + t.getName().toLowerCase(Locale.ROOT) : null;
                saveChoice(t.getUniqueId(), null);
                if (own == null) {
                    apply(t, null);
                    lang.ok(sender, "cleared", "player", t.getName());
                    return true;
                }
                changeOrClear(sender, t, own);
            }
            case "update", "refresh" -> {
                Player t = target(sender, args, 1);
                if (t == null || cooldown(sender)) {
                    return true;
                }
                String src = sourceFor(t.getUniqueId(), t.getName());
                if (src == null) {
                    lang.fail(sender, "nothing");
                    return true;
                }
                change(sender, t, src, true);
            }
            default -> setName(sender, args[0], args, 1);
        }
        return true;
    }

    private void changeOrClear(CommandSender sender, Player t, String own) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Skin s = null;
            try {
                s = resolve(own, false);
            } catch (SkinException ignored) {
            }
            Skin fin = s;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (t.isOnline()) {
                    apply(t, fin);
                    lang.ok(sender, "cleared", "player", t.getName());
                }
            });
        });
    }

    private void setName(CommandSender sender, String name, String[] args, int idx) {
        if (!NAME.matcher(name).matches()) {
            lang.fail(sender, "bad-name", "name", name);
            return;
        }
        Player t = target(sender, args, idx);
        if (t == null || cooldown(sender)) {
            return;
        }
        change(sender, t, "name:" + name.toLowerCase(Locale.ROOT), false);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("set", "url", "clear", "update", "help"));
            return Lang.filter(out, args[0]);
        }
        boolean other = sender.hasPermission("prisonyfy.skin.other");
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 3 && sub.equals("url")) {
            out.addAll(List.of("classic", "slim"));
        }
        if (other && ((args.length == 2 && (sub.equals("clear") || sub.equals("update") || sub.equals("reset") || sub.equals("refresh")))
                || (args.length == 3 && sub.equals("set")) || (args.length >= 3 && sub.equals("url")))) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        }
        return Lang.filter(out, args[args.length - 1]);
    }
}
