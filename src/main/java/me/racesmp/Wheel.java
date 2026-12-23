package me.racesmp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.awt.Color;
import java.time.Duration;
import java.util.*;

/** Join flow, race menus and the spinning wheel. */
final class Wheel implements Listener {
    private static final class Menu implements InventoryHolder {
        Inventory inventory;
        final Map<Integer, Race> slots = new HashMap<>();
        int spinSlot = -1;
        int backSlot = -1;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /** Draws the wheel on a map. Slice sizes come from the same weights the server rolls with. */
    private static final class WheelRenderer extends MapRenderer {
        private final Race[] units;
        double rotation;

        WheelRenderer(Race[] units) {
            super(true);
            this.units = units;
        }

        @Override
        public void render(MapView view, MapCanvas canvas, Player player) {
            for (int x = 0; x < 128; x++) {
                for (int y = 0; y < 128; y++) {
                    double dx = x - 63.5, dy = y - 66, r = Math.hypot(dx, dy);
                    Color color = new Color(30, 30, 40);
                    if (r <= 60) {
                        if (r < 7) color = Color.WHITE;
                        else if (r > 57) color = Color.BLACK;
                        else color = new Color(units[unit(Math.toDegrees(Math.atan2(dx, -dy)) - rotation)].color().value());
                    }
                    double half = (18 - y) / 2.0; // pointer at the top
                    if (y < 18 && Math.abs(dx) <= half) color = Math.abs(dx) > half - 1.5 ? Color.BLACK : Color.WHITE;
                    canvas.setPixelColor(x, y, color);
                }
            }
        }
    }

    private static final int SPIN_TICKS = 160;
    private static final int HOLD_TICKS = 40;

    private final RaceSMP plugin;
    private final NamespacedKey wheelKey;
    private final NamespacedKey coreKey;
    private final NamespacedKey coreLevelKey;
    private final NamespacedKey upgraderKey;
    private final NamespacedKey upgraderRecipeKey;
    private final Map<UUID, BukkitTask> spins = new HashMap<>();

    Wheel(RaceSMP plugin) {
        this.plugin = plugin;
        this.wheelKey = new NamespacedKey(plugin, "wheel");
        this.coreKey = new NamespacedKey(plugin, "core");
        this.coreLevelKey = new NamespacedKey(plugin, "core_level");
        this.upgraderKey = new NamespacedKey(plugin, "core_upgrader");
        this.upgraderRecipeKey = new NamespacedKey(plugin, "core_upgrader_recipe");
        registerUpgraderRecipe();
    }

    /** Which 0.01% step of the wheel sits at this angle, clockwise from the top. */
    private static int unit(double degrees) {
        double d = ((degrees % 360) + 360) % 360;
        return (int) (d / 360 * 10000) % 10000;
    }

    private void later(long ticks, Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, task, ticks);
    }

    // ---- menus

    private static Component text(String s, TextColor color) {
        return Component.text(s, color).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(name);
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        stack.setItemMeta(meta);
        return stack;
    }

    private static void wrap(List<Component> lore, String s, TextColor color) {
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            if (line.length() > 0 && line.length() + word.length() > 38) {
                lore.add(text(line.toString(), color));
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lore.add(text(line.toString(), color));
    }

    private ItemStack icon(Race race) {
        List<Component> lore = new ArrayList<>();
        lore.add(text(race.rarity() + " - " + RaceSMP.percent(race), race.rarity().color));
        wrap(lore, race.description(), NamedTextColor.GRAY);
        wrap(lore, "Active abilities:", NamedTextColor.YELLOW);
        for (int slot = 1; slot <= 3; slot++) {
            wrap(lore, "Level " + (slot == 1 ? "I" : slot == 2 ? "II" : "III") + ": "
                    + Abilities.abilityName(race.id(), slot) + " - " + Abilities.abilityDescription(race.id(), slot),
                    slot == 1 ? NamedTextColor.GREEN : NamedTextColor.GRAY);
        }
        race.passives().forEach(s -> wrap(lore, "+ " + s, NamedTextColor.GREEN));
        wrap(lore, "- " + race.weakness(), NamedTextColor.RED);
        return item(race.icon(), text(race.name(), race.color()), lore);
    }

    private static Menu menu(int size, Component title) {
        Menu menu = new Menu();
        menu.inventory = Bukkit.createInventory(menu, size, title);
        return menu;
    }

    void openList(Player p) {
        Menu menu = menu(36, Component.text("Race Wheel"));
        int i = 0;
        for (Race race : plugin.races.values()) {
            int slot = i < 7 ? 10 + i : 12 + i; // rows 10-16 and 19-25
            menu.inventory.setItem(slot, icon(race));
            menu.slots.put(slot, race);
            i++;
        }
        if (plugin.pending(p.getUniqueId())) {
            menu.spinSlot = 31;
            menu.inventory.setItem(31, item(Material.NETHER_STAR, text("SPIN THE WHEEL", NamedTextColor.GOLD),
                    List.of(text("Your race is permanent", NamedTextColor.GRAY))));
        }
        p.openInventory(menu.inventory);
    }

    void openDetail(Player p, Race race) {
        Menu menu = menu(27, Component.text(race.name()));
        ItemStack pane = item(race.rarity().pane, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) menu.inventory.setItem(i, pane);
        menu.inventory.setItem(13, icon(race));
        menu.backSlot = 22;
        menu.inventory.setItem(22, item(Material.ARROW, text("All races", NamedTextColor.WHITE), List.of()));
        p.openInventory(menu.inventory);
    }

    private static boolean viewingMenu(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder() instanceof Menu;
    }

    // ---- join, leave, spin

    void welcome(Player p) {
        p.discoverRecipe(upgraderRecipeKey);
        restore(p);
        if (plugin.pending(p.getUniqueId())) later(20, () -> reopen(p));
    }

    private void reopen(Player p) {
        if (p.isOnline() && !p.isDead() && plugin.pending(p.getUniqueId())
                && !spins.containsKey(p.getUniqueId()) && !viewingMenu(p)) openList(p);
    }

    private void spin(Player p) {
        UUID id = p.getUniqueId();
        if (!p.isOnline() || p.isDead() || !plugin.pending(id) || spins.containsKey(id)) return;
        String path = plugin.path(id);
        // The result is decided and saved BEFORE any animation. A relog replays it, never rerolls it.
        if (!plugin.data.contains(path + ".race")) {
            plugin.data.set(path + ".race", plugin.roll().id());
            plugin.data.set(path + ".revealed", false);
        }
        Race result = plugin.raceOf(id);
        int slot = p.getInventory().getHeldItemSlot();
        ItemStack held = p.getInventory().getItem(slot);
        plugin.data.set(path + ".slot", slot);
        plugin.data.set(path + ".item", held == null ? null : held.clone());
        if (result == null || !plugin.save()) {
            p.sendMessage(text("The wheel is broken, please tell an admin.", NamedTextColor.RED));
            return;
        }

        Race[] units = new Race[10000];
        int at = 0, start = 0;
        for (Race race : plugin.races.values()) {
            if (race == result) start = at;
            Arrays.fill(units, at, at + race.weight(), race);
            at += race.weight();
        }
        // Stop somewhere in the middle 60% of the winning slice, after five turns.
        double target = (start + result.weight() * (0.2 + 0.6 * plugin.random.nextDouble())) * 0.036;
        double end = 360 * 5 - target;

        WheelRenderer renderer = new WheelRenderer(units);
        MapView view = Bukkit.createMap(p.getWorld());
        List.copyOf(view.getRenderers()).forEach(view::removeRenderer);
        view.addRenderer(renderer);
        ItemStack map = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) map.getItemMeta();
        meta.setMapView(view);
        meta.getPersistentDataContainer().set(wheelKey, PersistentDataType.BYTE, (byte) 1);
        map.setItemMeta(meta);

        BukkitRunnable animation = new BukkitRunnable() {
            int tick;
            Race last;

            @Override
            public void run() {
                tick++;
                double progress = Math.min(1.0, tick / (double) SPIN_TICKS);
                renderer.rotation = end * (1 - Math.pow(1 - progress, 3)); // ease out
                p.sendMap(view);
                Race under = units[unit(-renderer.rotation)];
                if (under != last) {
                    last = under;
                    p.sendActionBar(text("▼ " + under.name() + " ▼", under.color()));
                    p.playSound(p.getLocation(), "minecraft:block.note_block.hat", 1f, 1.4f);
                }
                if (tick >= SPIN_TICKS + HOLD_TICKS) finish(p, result);
            }
        };
        spins.put(id, animation.runTaskTimer(plugin, 10L, 1L));
        p.closeInventory();
        p.getInventory().setItem(slot, map);
        Location look = p.getLocation();
        look.setPitch(90); // look down at the wheel
        p.teleport(look);
    }

    private void finish(Player p, Race race) {
        stopTask(p.getUniqueId());
        restore(p);
        plugin.data.set(plugin.path(p.getUniqueId()) + ".revealed", true);
        plugin.save();
        plugin.abilities.reset(p);
        giveCore(p);

        Rarity rarity = race.rarity();
        p.showTitle(Title.title(text(race.name().toUpperCase(Locale.ROOT), race.color()),
                text(rarity.name(), rarity.color),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
        p.playSound(p.getLocation(), rarity.sound, 1f, 1f);
        p.getWorld().spawnParticle(rarity.particle, p.getLocation().add(0, 1, 0),
                30 + rarity.ordinal() * 40, 0.6, 1, 0.6, 0.1);
        if (rarity.ordinal() >= Rarity.LEGENDARY.ordinal()) {
            Bukkit.broadcast(text(p.getName() + " spun the " + rarity + " race " + race.name() + "!", rarity.color));
        }
        if (rarity == Rarity.MYTHICAL) {
            p.getWorld().strikeLightningEffect(p.getLocation()); // visual only
            Bukkit.getOnlinePlayers().forEach(o -> o.playSound(o.getLocation(), rarity.sound, 1f, 1f));
        }
        later(60, () -> {
            if (p.isOnline()) openDetail(p, race);
        });
    }

    private boolean tagged(ItemStack stack, NamespacedKey key) {
        return stack != null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(key);
    }

    /** Puts back whatever the wheel map replaced. Only ever overwrites our own map, so it cannot duplicate. */
    private void restore(Player p) {
        String path = plugin.path(p.getUniqueId());
        if (!plugin.data.contains(path + ".slot")) return;
        int slot = plugin.data.getInt(path + ".slot");
        if (tagged(p.getInventory().getItem(slot), wheelKey)) {
            p.getInventory().setItem(slot, plugin.data.getItemStack(path + ".item"));
        }
        plugin.data.set(path + ".slot", null);
        plugin.data.set(path + ".item", null);
        plugin.save();
    }

    private void stopTask(UUID id) {
        BukkitTask task = spins.remove(id);
        if (task != null) task.cancel();
    }

    void cancel(Player p) {
        stopTask(p.getUniqueId());
        restore(p);
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            cancel(p);
            if (viewingMenu(p)) p.closeInventory();
        }
    }

    // ---- race core item

    boolean isCore(ItemStack stack) {
        return tagged(stack, coreKey);
    }

    boolean isUpgrader(ItemStack stack) {
        return tagged(stack, upgraderKey);
    }

    int coreLevel(ItemStack stack) {
        if (!isCore(stack)) return 0;
        Integer level = stack.getItemMeta().getPersistentDataContainer().get(coreLevelKey, PersistentDataType.INTEGER);
        return level == null ? 1 : Math.max(1, Math.min(3, level));
    }

    int coreLevel(Player p) {
        int level = Math.max(coreLevel(p.getInventory().getItemInMainHand()), coreLevel(p.getInventory().getItemInOffHand()));
        if (level > 0) return level;
        for (ItemStack stack : p.getInventory().getStorageContents()) level = Math.max(level, coreLevel(stack));
        return level;
    }

    private String roman(int level) { return level == 1 ? "I" : level == 2 ? "II" : "III"; }

    private ItemStack createCore(Race race, int level) {
        List<Component> lore = new ArrayList<>();
        lore.add(text("Level " + roman(level) + " / III", NamedTextColor.GOLD));
        lore.add(text("Abilities unlocked: " + level + "/3", NamedTextColor.GREEN));
        lore.add(text("Right-click: Ability I", NamedTextColor.YELLOW));
        lore.add(text("Shift + right-click: Ability II", level >= 2 ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY));
        lore.add(text("Shift + F: Ability III", level >= 3 ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY));
        Material configuredMaterial = Material.matchMaterial(plugin.getConfig().getString("activation.item-material", "KNOWLEDGE_BOOK"));
        ItemStack core = item(configuredMaterial == null ? Material.KNOWLEDGE_BOOK : configuredMaterial,
                text(race.name() + " Core", race.color()), lore);
        ItemMeta meta = core.getItemMeta();
        meta.getPersistentDataContainer().set(coreKey, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(coreLevelKey, PersistentDataType.INTEGER, level);
        core.setItemMeta(meta);
        return core;
    }

    private ItemStack createUpgrader() {
        ItemStack item = new ItemStack(Material.ANVIL);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text("Core Upgrader", NamedTextColor.LIGHT_PURPLE));
        meta.lore(List.of(
                text("Right-click to upgrade the Race Core in your inventory.", NamedTextColor.GRAY),
                text("Raises the core by one level, up to Level III.", NamedTextColor.YELLOW),
                text("Craft: 1 Totem + 1 Netherite Upgrade Template + 4 Netherite Ingots", NamedTextColor.DARK_GRAY)));
        meta.getPersistentDataContainer().set(upgraderKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private void registerUpgraderRecipe() {
        Bukkit.removeRecipe(upgraderRecipeKey);
        ShapedRecipe recipe = new ShapedRecipe(upgraderRecipeKey, createUpgrader());
        recipe.shape("NTN", "NON");
        recipe.setIngredient('N', Material.NETHERITE_INGOT);
        recipe.setIngredient('T', Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
        recipe.setIngredient('O', Material.TOTEM_OF_UNDYING);
        Bukkit.addRecipe(recipe);
    }

    void giveCore(Player p) {
        if (!plugin.getConfig().getBoolean("activation.item", true)) return;
        Race race = plugin.activeRace(p);
        if (race == null) return;
        int savedLevel = Math.max(1, Math.min(3, plugin.data.getInt(plugin.path(p.getUniqueId()) + ".core-level", 1)));
        ItemStack offhand = p.getInventory().getItemInOffHand();
        if (isCore(offhand)) { p.getInventory().setItemInOffHand(createCore(race, Math.max(savedLevel, coreLevel(offhand)))); return; }
        for (int i = 0; i < p.getInventory().getStorageContents().length; i++) {
            ItemStack stack = p.getInventory().getItem(i);
            if (isCore(stack)) {
                p.getInventory().setItem(i, createCore(race, Math.max(savedLevel, coreLevel(stack))));
                return;
            }
        }
        if (!p.getInventory().addItem(createCore(race, savedLevel)).isEmpty()) {
            p.sendMessage(text("Inventory full. Free a slot, then use /race core", NamedTextColor.RED));
        }
    }

    void upgradeCore(Player p, EquipmentSlot upgraderHand) {
        ItemStack core = null;
        int storageSlot = -1;
        for (int i = 0; i < p.getInventory().getStorageContents().length; i++) {
            ItemStack candidate = p.getInventory().getItem(i);
            if (isCore(candidate)) { core = candidate; storageSlot = i; break; }
        }
        boolean offhandCore = false;
        if (core == null && isCore(p.getInventory().getItemInOffHand())) { core = p.getInventory().getItemInOffHand(); offhandCore = true; }
        if (core == null) {
            p.sendMessage(text("Keep your Race Core in your inventory or offhand before upgrading.", NamedTextColor.RED));
            return;
        }
        int current = coreLevel(core);
        if (current >= 3) { p.sendMessage(text("Your Race Core is already at maximum level.", NamedTextColor.GOLD)); return; }
        Race race = plugin.activeRace(p);
        if (race == null) return;
        int next = current + 1;
        ItemStack upgraded = createCore(race, next);
        if (offhandCore) p.getInventory().setItemInOffHand(upgraded);
        else p.getInventory().setItem(storageSlot, upgraded);
        plugin.data.set(plugin.path(p.getUniqueId()) + ".core-level", next);
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            ItemStack held = upgraderHand == EquipmentSlot.OFF_HAND ? p.getInventory().getItemInOffHand() : p.getInventory().getItemInMainHand();
            if (held != null && isUpgrader(held)) {
                if (held.getAmount() <= 1) {
                    if (upgraderHand == EquipmentSlot.OFF_HAND) p.getInventory().setItemInOffHand(null);
                    else p.getInventory().setItemInMainHand(null);
                } else held.setAmount(held.getAmount() - 1);
            }
        }
        plugin.save();
        p.getWorld().spawnParticle(org.bukkit.Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 90, 0.7, 1.1, 0.7, 0.25);
        p.playSound(p.getLocation(), "minecraft:ui.toast.challenge_complete", 1f, next == 3 ? 0.8f : 1.1f);
        p.showTitle(Title.title(text(race.name() + " Core", race.color()),
                text("Upgraded to Level " + roman(next), NamedTextColor.GOLD),
                Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(350))));
    }

    // ---- events

    private boolean locked(Entity entity) {
        return entity instanceof Player p && plugin.pending(p.getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        welcome(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancel(e.getPlayer());
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getView().getTopInventory().getHolder() instanceof Menu menu) {
            e.setCancelled(true);
            int slot = e.getRawSlot();
            if (slot < 0) return;
            if (slot == menu.spinSlot) later(1, () -> spin(p));
            else if (slot == menu.backSlot) later(1, () -> openList(p));
            else if (menu.slots.containsKey(slot)) later(1, () -> openDetail(p, menu.slots.get(slot)));
        } else if (locked(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu || locked(e.getWhoClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        // Delayed, so a player can still press Escape again and leave the server.
        if (e.getInventory().getHolder() instanceof Menu && e.getPlayer() instanceof Player p && locked(p)) {
            later(40, () -> reopen(p));
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.hasChangedPosition() && locked(e.getPlayer())) {
            Location stay = e.getFrom().clone();
            stay.setYaw(e.getTo().getYaw());
            stay.setPitch(e.getTo().getPitch());
            e.setTo(stay);
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (locked(e.getEntity()) || (e instanceof EntityDamageByEntityEvent by && locked(by.getDamager()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (locked(e.getPlayer()) || isCore(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (locked(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        if (spins.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent e) {
        String command = e.getMessage().toLowerCase(Locale.ROOT);
        if (locked(e.getPlayer()) && !e.getPlayer().hasPermission("racesmp.admin")
                && !command.equals("/race") && !command.startsWith("/race ")) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(stack -> isCore(stack) || tagged(stack, wheelKey));
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        later(1, () -> {
            if (plugin.activeRace(p) != null) giveCore(p);
            else reopen(p);
        });
    }
}
