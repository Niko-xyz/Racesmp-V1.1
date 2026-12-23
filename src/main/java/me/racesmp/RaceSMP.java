package me.racesmp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.*;

public final class RaceSMP extends JavaPlugin {
    final Map<String, Race> races = new LinkedHashMap<>();
    final SecureRandom random = new SecureRandom();
    YamlConfiguration data = new YamlConfiguration();
    Wheel wheel;
    Abilities abilities;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            // Strict loading: a broken data file must never look empty, or everyone could reroll.
            File file = new File(getDataFolder(), "data.yml");
            if (file.exists()) data.load(file);
            loadRaces();
        } catch (Exception e) {
            getLogger().severe("Not starting: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        wheel = new Wheel(this);
        abilities = new Abilities(this);
        getServer().getPluginManager().registerEvents(wheel, this);
        getServer().getPluginManager().registerEvents(abilities, this);
        getServer().getScheduler().runTaskTimer(this, abilities::tick, 1L, 1L);
        getServer().getOnlinePlayers().forEach(wheel::welcome);
    }

    @Override
    public void onDisable() {
        if (wheel != null) wheel.shutdown();
        if (abilities != null) abilities.shutdown();
    }

    private void loadRaces() throws IOException, InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.load(new File(getDataFolder(), "config.yml"));
        ConfigurationSection root = config.getConfigurationSection("races");
        if (root == null) throw new IllegalArgumentException("config.yml has no races section");
        Map<String, Race> loaded = new LinkedHashMap<>();
        int total = 0;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !Abilities.IDS.contains(id)) throw new IllegalArgumentException("Unknown race: " + id);
            int weight = (int) Math.round(s.getDouble("chance") * 100);
            TextColor color = TextColor.fromHexString(s.getString("color", "#FFFFFF"));
            Material icon = Material.matchMaterial(s.getString("icon", "PAPER"));
            if (weight < 0 || color == null || icon == null)
                throw new IllegalArgumentException("Bad chance, color or icon for " + id);
            total += weight;
            Map<String, Double> attributes = new HashMap<>();
            ConfigurationSection a = s.getConfigurationSection("attributes");
            if (a != null) a.getKeys(false).forEach(k -> attributes.put(k, a.getDouble(k)));
            Rarity rarity = Rarity.valueOf(s.getString("rarity", "common").toUpperCase(Locale.ROOT));
            loaded.put(id, new Race(id, s.getString("name", id), color, icon, rarity, weight,
                    s.getInt("cooldown", 30), s.getInt("duration", 5), s.getDouble("power"), attributes,
                    s.getString("description", ""), s.getString("active", ""),
                    s.getStringList("passives"), s.getString("weakness", "")));
        }
        if (total != 10000)
            throw new IllegalArgumentException("Race chances total " + total / 100.0 + "%, they must total 100%");
        races.clear();
        races.putAll(loaded);
    }

    String path(UUID id) {
        return "players." + id;
    }

    Race raceOf(UUID id) {
        String race = data.getString(path(id) + ".race");
        return race == null ? null : races.get(race);
    }

    /** True until the player has watched their wheel finish. */
    boolean pending(UUID id) {
        return !data.getBoolean(path(id) + ".revealed");
    }

    Race activeRace(Player p) {
        return pending(p.getUniqueId()) ? null : raceOf(p.getUniqueId());
    }

    boolean save() {
        try {
            File temp = new File(getDataFolder(), "data.yml.tmp");
            data.save(temp);
            Files.move(temp.toPath(), new File(getDataFolder(), "data.yml").toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            getLogger().severe("Could not save data.yml: " + e.getMessage());
            return false;
        }
    }

    Race roll() {
        int n = random.nextInt(10000);
        for (Race race : races.values()) {
            n -= race.weight();
            if (n < 0) return race;
        }
        throw new IllegalStateException("Race chances do not total 100%");
    }

    static String percent(Race race) {
        return String.format(Locale.ROOT, "%.2f%%", race.weight() / 100.0);
    }

    private static void tell(CommandSender to, String message, NamedTextColor color) {
        to.sendMessage(Component.text(message, color));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        Player p = sender instanceof Player player ? player : null;
        switch (sub) {
            case "" -> {
                Race race = p == null ? null : activeRace(p);
                if (race == null) tell(sender, "No race yet. Spin with /race select", NamedTextColor.YELLOW);
                else sender.sendMessage(Component.text("Your race: " + race.name() + " (" + race.rarity() + ")", race.color()));
            }
            case "list" -> {
                races.values().forEach(r -> sender.sendMessage(Component.text(
                        r.name() + " - " + r.rarity() + " " + percent(r), r.color())));
                if (p != null) wheel.openList(p);
            }
            case "info" -> {
                Race race = args.length > 1 ? races.get(args[1].toLowerCase(Locale.ROOT))
                        : p == null ? null : activeRace(p);
                if (race == null) tell(sender, "Usage: /race info <race>", NamedTextColor.RED);
                else if (p != null) wheel.openDetail(p, race);
                else {
                    tell(sender, race.name() + " abilities:", NamedTextColor.GRAY);
                    for (int slot = 1; slot <= 3; slot++) {
                        tell(sender, "Level " + slot + " - " + Abilities.abilityName(race.id(), slot)
                                + ": " + Abilities.abilityDescription(race.id(), slot), NamedTextColor.YELLOW);
                    }
                    tell(sender, "Weakness: " + race.weakness(), NamedTextColor.RED);
                }
            }
            case "select" -> {
                if (p != null && pending(p.getUniqueId())) wheel.openList(p);
                else tell(sender, "Your race is permanent. Only an admin can change it.", NamedTextColor.RED);
            }
            case "core" -> {
                if (p != null && activeRace(p) != null) wheel.giveCore(p);
            }
            case "ability" -> {
                if (p != null) abilities.use(p);
            }
            case "set", "reset", "reload" -> admin(sender, sub, args);
            default -> tell(sender, command.getUsage(), NamedTextColor.RED);
        }
        return true;
    }

    private void admin(CommandSender sender, String sub, String[] args) {
        if (!sender.hasPermission("racesmp.admin")) {
            tell(sender, "You don't have permission.", NamedTextColor.RED);
            return;
        }
        if (sub.equals("reload")) {
            try {
                loadRaces();
                reloadConfig();
                wheel.shutdown();
                Bukkit.getOnlinePlayers().forEach(abilities::reset);
                Bukkit.getOnlinePlayers().forEach(wheel::welcome);
                tell(sender, "RaceSMP reloaded.", NamedTextColor.GREEN);
            } catch (Exception e) {
                tell(sender, "Reload failed, old races kept: " + e.getMessage(), NamedTextColor.RED);
            }
            return;
        }
        boolean set = sub.equals("set");
        if (args.length < (set ? 3 : 2)) {
            tell(sender, set ? "Usage: /race set <player> <race>" : "Usage: /race reset <player>", NamedTextColor.RED);
            return;
        }
        OfflinePlayer target = Bukkit.getPlayerExact(args[1]);
        if (target == null) target = Bukkit.getOfflinePlayerIfCached(args[1]);
        Race race = set ? races.get(args[2].toLowerCase(Locale.ROOT)) : null;
        if (target == null || (set && race == null)) {
            tell(sender, "Unknown player or race.", NamedTextColor.RED);
            return;
        }
        Player online = target.getPlayer();
        if (online != null) wheel.cancel(online);
        String path = path(target.getUniqueId());
        data.set(path + ".race", race == null ? null : race.id());
        data.set(path + ".revealed", race == null ? null : true);
        data.set(path + ".core-level", race == null ? null : 1);
        save();
        if (online != null) {
            online.closeInventory();
            abilities.reset(online);
            if (race == null) wheel.welcome(online);
            else wheel.giveCore(online);
        }
        String done = args[1] + (race == null ? "'s race was reset" : " is now " + race.name());
        getLogger().info(sender.getName() + ": " + done);
        tell(sender, done, NamedTextColor.GREEN);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        boolean admin = sender.hasPermission("racesmp.admin");
        String first = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            out.addAll(List.of("select", "info", "list", "core", "ability"));
            if (admin) out.addAll(List.of("set", "reset", "reload"));
        } else if (args.length == 2 && first.equals("info")) {
            out.addAll(races.keySet());
        } else if (args.length == 2 && admin && (first.equals("set") || first.equals("reset"))) {
            return null; // player names
        } else if (args.length == 3 && admin && first.equals("set")) {
            out.addAll(races.keySet());
        }
        out.removeIf(s -> !s.startsWith(args[args.length - 1].toLowerCase(Locale.ROOT)));
        return out;
    }
}
