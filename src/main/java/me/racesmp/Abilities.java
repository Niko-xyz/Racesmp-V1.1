package me.racesmp;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;

/** Passives, weaknesses and active abilities for all 14 races. */
final class Abilities implements Listener {
    static final Set<String> IDS = Set.of("gecko", "wolf", "shark", "dragon", "phantom", "vampire", "kitsune",
            "golem", "moth", "slime", "enderman", "phoenix", "spider", "siren");
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private record Trap(UUID owner, BlockDisplay display, long expires) {
    }

    private final RaceSMP plugin;
    private final Map<UUID, Long> boosted = new HashMap<>(); // vampire frenzy, slime bounce
    private final List<Trap> traps = new ArrayList<>();
    private final Set<Entity> illusions = new HashSet<>();
    private boolean abilityHit;
    private long ticks;

    Abilities(RaceSMP plugin) {
        this.plugin = plugin;
    }

    // ---- passives

    void tick() {
        ticks++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (ticks % 20 == 0) passives(p);
            Race race = plugin.activeRace(p);
            if (race == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            String id = race.id();
            if ((id.equals("gecko") || id.equals("spider")) && p.getCurrentInput().isJump() && touchingWall(p)) {
                Vector velocity = p.getVelocity();
                velocity.setY(0.22);
                p.setVelocity(velocity);
                p.setFallDistance(0);
            }
            if (id.equals("phantom") && p.isSneaking() && p.getFallDistance() > 1.5) {
                give(p, PotionEffectType.SLOW_FALLING, 0, 10);
            }
            if (ticks % 40 == 0 && id.equals("enderman") && wet(p)) p.damage(1.0);
            if (ticks % 80 == 0 && id.equals("slime")) heal(p, 1);
        }
        if (ticks % 5 == 0) tickTraps();
    }

    private void passives(Player p) {
        Race race = plugin.activeRace(p);
        if (race == null || p.isDead()) return;
        race.attributes().forEach((key, value) -> modifier(p, key, "race_" + key, value));
        boolean wet = wet(p), night = night(p.getWorld());
        switch (race.id()) {
            case "shark" -> {
                give(p, PotionEffectType.WATER_BREATHING, 0, 260);
                modifier(p, "movement_speed", "shark_land", wet ? 0 : -0.15);
            }
            case "siren" -> {
                give(p, PotionEffectType.WATER_BREATHING, 0, 260);
                if (p.isInWater()) {
                    give(p, PotionEffectType.DOLPHINS_GRACE, 0, 60);
                    if (ticks % 60 == 0) heal(p, 1);
                }
            }
            case "dragon", "phoenix" -> give(p, PotionEffectType.FIRE_RESISTANCE, 0, 260);
            case "moth" -> {
                if (night) {
                    give(p, PotionEffectType.NIGHT_VISION, 0, 260);
                    give(p, PotionEffectType.SLOW_FALLING, 0, 40);
                }
            }
            case "vampire" -> {
                if (night) {
                    give(p, PotionEffectType.NIGHT_VISION, 0, 260);
                    give(p, PotionEffectType.SPEED, 0, 40);
                    if (ticks % 100 == 0) heal(p, 1);
                } else if (p.getEyeLocation().getBlock().getLightFromSky() > 12) {
                    give(p, PotionEffectType.WEAKNESS, 0, 40);
                }
            }
            case "spider" -> modifier(p, "movement_speed", "spider_surface", fastBlock(p) ? 0.2 : 0);
            case "gecko" -> {
                if (p.isSneaking() && !p.isInWater() && p.getVelocity().lengthSquared() < 0.01) {
                    give(p, PotionEffectType.INVISIBILITY, 0, 25);
                }
            }
            default -> {
            }
        }
    }

    /** Removes everything a previous race left behind, then applies the current one. */
    void reset(Player p) {
        boosted.remove(p.getUniqueId());
        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance instance = p.getAttribute(attribute);
            if (instance == null) continue;
            for (AttributeModifier m : List.copyOf(instance.getModifiers())) {
                if (m.getKey().getNamespace().equals("racesmp")) instance.removeModifier(m);
            }
        }
        passives(p);
    }

    private void modifier(Player p, String key, String name, double amount) {
        Attribute attribute = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key));
        AttributeInstance instance = attribute == null ? null : p.getAttribute(attribute);
        if (instance == null) return;
        NamespacedKey id = new NamespacedKey(plugin, name);
        for (AttributeModifier m : List.copyOf(instance.getModifiers())) {
            if (!m.getKey().equals(id)) continue;
            if (m.getAmount() == amount) return;
            instance.removeModifier(m);
        }
        if (amount == 0) return;
        AttributeModifier.Operation operation = key.equals("movement_speed") || key.equals("attack_damage")
                ? AttributeModifier.Operation.ADD_SCALAR : AttributeModifier.Operation.ADD_NUMBER;
        instance.addModifier(new AttributeModifier(id, amount, operation, EquipmentSlotGroup.ANY));
    }

    private void give(LivingEntity entity, PotionEffectType type, int amplifier, int duration) {
        entity.addPotionEffect(new PotionEffect(type, duration, amplifier, true, false, true));
    }

    private boolean wet(Player p) {
        if (p.isInWater()) return true;
        Location l = p.getLocation();
        World w = p.getWorld();
        double temperature = l.getBlock().getTemperature();
        return w.getEnvironment() == World.Environment.NORMAL && w.hasStorm()
                && temperature >= 0.15 && temperature <= 0.95 && l.getBlockY() >= w.getHighestBlockYAt(l);
    }

    private boolean night(World w) {
        long time = w.getTime();
        return w.getEnvironment() != World.Environment.NORMAL || (time >= 13000 && time < 23000);
    }

    private boolean touchingWall(Player p) {
        for (BlockFace face : SIDES) {
            Location side = p.getLocation().add(face.getModX() * 0.4, 0, face.getModZ() * 0.4);
            if (side.getBlock().getType().isSolid() || side.add(0, 1, 0).getBlock().getType().isSolid()) return true;
        }
        return false;
    }

    private boolean fastBlock(Player p) {
        String below = p.getLocation().subtract(0, 0.2, 0).getBlock().getType().name();
        return plugin.getConfig().getStringList("spider-fast-blocks").contains(below);
    }

    private double maxHealth(LivingEntity entity) {
        AttributeInstance instance = entity.getAttribute(Attribute.MAX_HEALTH);
        return instance == null ? entity.getHealth() : instance.getValue();
    }

    private void heal(Player p, double amount) {
        if (!p.isDead()) p.setHealth(Math.min(maxHealth(p), p.getHealth() + amount));
    }

    /** Persisted cooldown, so relogging never resets it. */
    private boolean ready(Player p, String name, int seconds) {
        String key = plugin.path(p.getUniqueId()) + "." + name;
        long now = System.currentTimeMillis();
        if (plugin.data.getLong(key) > now) return false;
        plugin.data.set(key, now + seconds * 1000L);
        return true;
    }

    private boolean active(Player p) {
        return boosted.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    // ---- active abilities

    static String abilityName(String race, int slot) {
        String[][] names = {
                {"Camouflage", "Gecko Launch", "Chameleon Veil"},
                {"Predator's Hunt", "Alpha Howl", "Predator Pounce"},
                {"Riptide Surge", "Abyssal Bite", "Tidal Breaker"},
                {"Dragon Breath", "Skybreaker Wings", "Inferno Nova"},
                {"Phantom Dash", "Wraith Pulse", "Veil of the Fallen"},
                {"Blood Frenzy", "Sanguine Siphon", "Bat Swarm"},
                {"Kitsune Trick", "Foxfire Volley", "Nine-Tail Mirage"},
                {"Seismic Slam", "Stone Aegis", "Earthshatter"},
                {"Moth Flight", "Dust Veil", "Moonbeam Mend"},
                {"Bounce", "Slimeburst", "Elastic Shell"},
                {"Void Blink", "Rift Snare", "Dimensional Step"},
                {"Renewal", "Blazing Dash", "Solar Flare"},
                {"Web Trap", "Venom Spit", "Cocoon Field"},
                {"Siren Shriek", "Undertow", "Lullaby of the Deep"}
        };
        int index = raceIndex(race);
        return index < 0 || slot < 1 || slot > 3 ? "Unknown Ability" : names[index][slot - 1];
    }

    static String abilityDescription(String race, int slot) {
        String[][] descriptions = {
                {"Fade from sight and move like a gecko.", "Spring forward in a powerful wall-climbing leap.", "Vanish in a burst of camouflage, cleanse fire and recover."},
                {"Track the nearest player and gain a burst of speed.", "Unleash an alpha howl that empowers you and weakens nearby foes.", "Lunge at the nearest enemy and knock them away."},
                {"Surge forward with the force of a riptide.", "Bite a nearby enemy and steal back health.", "Send a crashing wave through nearby enemies."},
                {"Breathe a scorching cone of dragonfire.", "Launch into the air and glide on powerful wings.", "Detonate a ring of dragonfire around you."},
                {"Dash through the shadows and disappear.", "Release a pulse that disorients nearby enemies.", "Become a fleeting wraith, swift and almost untouchable."},
                {"Enter a blood frenzy with speed and lifesteal.", "Drain life from enemies in front of you.", "Summon a swarm that blinds and weakens nearby foes."},
                {"Leave a decoy and blink away from danger.", "Unleash a volley of supernatural foxfire.", "Create a dazzling mirage that confuses nearby enemies."},
                {"Crush the ground and launch nearby enemies.", "Harden into stone and resist incoming damage.", "Send a devastating shockwave through the ground."},
                {"Rise into the air, then drift safely down.", "Scatter shimmering dust that blinds nearby enemies.", "Call down a calming moonbeam to restore your strength."},
                {"Launch yourself high into the air.", "Burst outward with a bouncing shockwave.", "Wrap yourself in a resilient slime shield."},
                {"Blink to a safe location in the direction you face.", "Open a rift that traps and disorients nearby enemies.", "Step between dimensions and reappear in a burst of void energy."},
                {"Surround yourself with restorative phoenix flame.", "Dash forward in a trail of cleansing fire.", "Release a radiant solar explosion that burns foes and heals you."},
                {"Place a temporary web trap.", "Spit venom in a cone, poisoning and slowing enemies.", "Spread a temporary web field around nearby enemies."},
                {"Release a sonic shriek that slows nearby enemies.", "Drag nearby enemies toward you with a powerful current.", "Sing a haunting melody that weakens foes and restores you."}
        };
        int index = raceIndex(race);
        return index < 0 || slot < 1 || slot > 3 ? "" : descriptions[index][slot - 1];
    }

    private static int raceIndex(String race) {
        return switch (race) {
            case "gecko" -> 0; case "wolf" -> 1; case "shark" -> 2; case "dragon" -> 3;
            case "phantom" -> 4; case "vampire" -> 5; case "kitsune" -> 6; case "golem" -> 7;
            case "moth" -> 8; case "slime" -> 9; case "enderman" -> 10; case "phoenix" -> 11;
            case "spider" -> 12; case "siren" -> 13; default -> -1;
        };
    }

    void use(Player p) { use(p, 1); }

    void use(Player p, int slot) {
        Race race = plugin.activeRace(p);
        if (race == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return;
        int level = plugin.wheel.coreLevel(p);
        if (level < slot) {
            p.sendActionBar(Component.text("Upgrade your " + race.name() + " Core to Level " + roman(slot) + " to unlock this ability.", NamedTextColor.RED));
            return;
        }
        int cooldown = Math.max(1, (int) Math.round(race.cooldown() * (slot == 1 ? 1.0 : slot == 2 ? 1.25 : 1.5)));
        String key = plugin.path(p.getUniqueId()) + ".cooldown." + race.id() + "." + slot;
        long now = System.currentTimeMillis();
        long left = plugin.data.getLong(key) - now;
        if (left > 0) {
            p.sendActionBar(Component.text(abilityName(race.id(), slot) + " ready in " + (left + 999) / 1000 + "s", NamedTextColor.RED));
            return;
        }
        boolean success = slot == 1 ? activatePrimary(p, race) : activateAdvanced(p, race, slot);
        if (!success) {
            p.sendActionBar(Component.text("No valid target or safe space there", NamedTextColor.RED));
            return;
        }
        plugin.data.set(key, now + cooldown * 1000L);
        p.sendActionBar(Component.text(abilityName(race.id(), slot) + " activated!", race.color()));
        p.getWorld().spawnParticle(Particle.DUST, p.getLocation().add(0, 1, 0), 45, 0.6, 0.9, 0.6,
                new Particle.DustOptions(Color.fromRGB(race.color().value()), 1.7f));
    }

    private String roman(int level) { return level == 1 ? "I" : level == 2 ? "II" : "III"; }

    private void burst(Player p, Particle particle, int count, double spread) {
        p.getWorld().spawnParticle(particle, p.getLocation().add(0, 1, 0), count, spread, 0.7, spread, 0.08);
    }

    private boolean activateAdvanced(Player p, Race race, int slot) {
        int duration = Math.max(40, race.duration() * 20);
        List<LivingEntity> nearby = targets(p, 6);
        switch (race.id()) {
            case "gecko" -> {
                if (slot == 2) {
                    Vector v = p.getEyeLocation().getDirection().multiply(1.55);
                    v.setY(Math.max(0.55, Math.min(0.9, v.getY() + 0.5)));
                    p.setVelocity(v); p.setFallDistance(0);
                    give(p, PotionEffectType.SPEED, 1, 100);
                    burst(p, Particle.CRIT, 35, 1.1); sound(p, "entity.player.attack.sweep");
                } else {
                    give(p, PotionEffectType.INVISIBILITY, 0, 120); give(p, PotionEffectType.SPEED, 1, 120);
                    give(p, PotionEffectType.REGENERATION, 0, 80); p.setFireTicks(0);
                    burst(p, Particle.CLOUD, 55, 1.4); sound(p, "entity.illusioner.mirror_move");
                }
            }
            case "wolf" -> {
                if (slot == 2) {
                    give(p, PotionEffectType.STRENGTH, 1, 160); give(p, PotionEffectType.SPEED, 1, 160);
                    for (LivingEntity target : targets(p, 10)) { if (target instanceof Player || target instanceof Mob) { give(target, PotionEffectType.WEAKNESS, 0, 100); give(target, PotionEffectType.GLOWING, 0, 100); } }
                    burst(p, Particle.ANGRY_VILLAGER, 30, 2.2); sound(p, "entity.wolf.howl");
                } else {
                    LivingEntity prey = nearestTarget(p, 14); if (prey == null) return false;
                    Vector v = prey.getLocation().toVector().subtract(p.getLocation().toVector()).normalize().multiply(1.45); v.setY(0.38);
                    p.setVelocity(v); Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && prey.isValid() && p.getLocation().distanceSquared(prey.getLocation()) < 16) { hit(p, prey, 4); prey.setVelocity(prey.getVelocity().add(new Vector(0, 0.45, 0))); } }, 5L);
                    burst(p, Particle.CRIT, 25, 0.8); sound(p, "entity.wolf.growl");
                }
            }
            case "shark" -> {
                if (slot == 2) {
                    LivingEntity prey = nearestTarget(p, 7); if (prey == null) return false;
                    if (hit(p, prey, 5)) heal(p, 4); give(prey, PotionEffectType.SLOWNESS, 2, 50);
                    p.getWorld().spawnParticle(Particle.BUBBLE, prey.getLocation().add(0, 1, 0), 35, 0.7, 0.8, 0.7, 0.1); sound(p, "entity.drowned.shoot");
                } else {
                    Vector forward = p.getEyeLocation().getDirection().setY(0).normalize();
                    for (int i = 1; i <= 8; i++) { Location at = p.getLocation().add(forward.clone().multiply(i)); p.getWorld().spawnParticle(Particle.SPLASH, at.add(0, 0.8, 0), 18, 0.7, 0.5, 0.7, 0.1); }
                    for (LivingEntity target : targets(p, 9)) { Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(1.25); target.setVelocity(away.setY(0.4)); give(target, PotionEffectType.SLOWNESS, 1, 80); }
                    give(p, PotionEffectType.DOLPHINS_GRACE, 1, 100); sound(p, "entity.player.splash.high_speed");
                }
            }
            case "dragon" -> {
                if (slot == 2) {
                    Vector v = p.getEyeLocation().getDirection().multiply(1.15); v.setY(Math.max(0.65, v.getY() + 0.55)); p.setVelocity(v);
                    give(p, PotionEffectType.SLOW_FALLING, 0, 160); give(p, PotionEffectType.RESISTANCE, 0, 100);
                    burst(p, Particle.FLAME, 55, 1.1); sound(p, "entity.ender_dragon.flap");
                } else {
                    for (LivingEntity target : nearby) { if (hit(p, target, 5)) target.setFireTicks(100); }
                    burst(p, Particle.FLAME, 100, 3.0); burst(p, Particle.LAVA, 25, 2.3); sound(p, "entity.generic.explode");
                }
            }
            case "phantom" -> {
                if (slot == 2) {
                    Vector v = p.getEyeLocation().getDirection().multiply(1.65); v.setY(Math.max(0.25, v.getY())); p.setVelocity(v);
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.BLINDNESS, 0, 50); give(target, PotionEffectType.SLOWNESS, 2, 60); }
                    burst(p, Particle.SOUL, 45, 2.0); sound(p, "entity.phantom.swoop");
                } else {
                    give(p, PotionEffectType.INVISIBILITY, 0, 160); give(p, PotionEffectType.SPEED, 2, 160); give(p, PotionEffectType.RESISTANCE, 1, 60);
                    burst(p, Particle.SOUL_FIRE_FLAME, 65, 1.4); sound(p, "entity.warden.heartbeat");
                }
            }
            case "vampire" -> {
                if (slot == 2) {
                    int drained = 0;
                    for (LivingEntity target : targets(p, 9)) if (inCone(p, target.getLocation().add(0, target.getHeight() / 2, 0)) && hit(p, target, 4)) drained++;
                    if (drained == 0) return false; heal(p, Math.min(8, drained * 2.5));
                    burst(p, Particle.DAMAGE_INDICATOR, 30, 1.7); sound(p, "entity.evoker.cast_spell");
                } else {
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.BLINDNESS, 0, 60); give(target, PotionEffectType.WEAKNESS, 1, 100); if (hit(p, target, 2)) heal(p, 0.5); }
                    burst(p, Particle.SMOKE, 70, 2.6); sound(p, "entity.bat.takeoff");
                }
            }
            case "kitsune" -> {
                if (slot == 2) {
                    int hits = 0;
                    for (LivingEntity target : targets(p, 9)) if (inCone(p, target.getLocation().add(0, target.getHeight() / 2, 0)) && p.hasLineOfSight(target)) { if (hit(p, target, 3)) hits++; target.setFireTicks(60); }
                    if (hits == 0) return false; burst(p, Particle.SOUL_FIRE_FLAME, 55, 1.5); sound(p, "entity.blaze.shoot");
                } else {
                    give(p, PotionEffectType.INVISIBILITY, 0, 100); give(p, PotionEffectType.SPEED, 2, 100);
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.NAUSEA, 0, 100); give(target, PotionEffectType.BLINDNESS, 0, 30); }
                    burst(p, Particle.WITCH, 80, 2.8); sound(p, "entity.illusioner.mirror_move");
                }
            }
            case "golem" -> {
                if (slot == 2) {
                    give(p, PotionEffectType.RESISTANCE, 2, 100); give(p, PotionEffectType.SLOWNESS, 1, 100);
                    for (LivingEntity target : nearby) { Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(0.9); target.setVelocity(away.setY(0.35)); }
                    burst(p, Particle.CLOUD, 75, 1.9); sound(p, "block.anvil.land");
                } else {
                    for (LivingEntity target : targets(p, 8)) { if (hit(p, target, 6)) { Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(1.2); target.setVelocity(away.setY(0.8)); } }
                    burst(p, Particle.EXPLOSION, 18, 3.2); sound(p, "entity.iron_golem.attack");
                }
            }
            case "moth" -> {
                if (slot == 2) {
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.BLINDNESS, 0, 80); give(target, PotionEffectType.SLOWNESS, 1, 100); }
                    give(p, PotionEffectType.SLOW_FALLING, 0, 120); burst(p, Particle.END_ROD, 65, 2.3); sound(p, "block.amethyst_block.chime");
                } else {
                    heal(p, 5); give(p, PotionEffectType.REGENERATION, 1, 120); give(p, PotionEffectType.SLOW_FALLING, 0, 160);
                    burst(p, Particle.GLOW, 70, 2.0); sound(p, "block.beacon.activate");
                }
            }
            case "slime" -> {
                if (slot == 2) {
                    p.setVelocity(p.getVelocity().setY(0.85));
                    for (LivingEntity target : nearby) { if (hit(p, target, 3)) { Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(0.8); target.setVelocity(away.setY(0.8)); } }
                    burst(p, Particle.BUBBLE, 70, 2.3); sound(p, "entity.slime.squish");
                } else {
                    give(p, PotionEffectType.RESISTANCE, 1, 120); give(p, PotionEffectType.ABSORPTION, 1, 160); boosted.put(p.getUniqueId(), System.currentTimeMillis() + 8000);
                    burst(p, Particle.BUBBLE, 80, 1.5); sound(p, "block.slime_block.fall");
                }
            }
            case "enderman" -> {
                if (slot == 2) {
                    if (nearby.isEmpty()) return false;
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.SLOWNESS, 4, 70); give(target, PotionEffectType.BLINDNESS, 0, 45); }
                    burst(p, Particle.PORTAL, 75, 2.5); sound(p, "block.end_portal.spawn");
                } else {
                    Location to = blink(p, Math.max(18, race.power() + 6)); if (to == null) return false;
                    p.teleport(to); give(p, PotionEffectType.INVISIBILITY, 0, 80); give(p, PotionEffectType.SPEED, 1, 100);
                    burst(p, Particle.PORTAL, 60, 1.5); sound(p, "entity.enderman.teleport");
                }
            }
            case "phoenix" -> {
                if (slot == 2) {
                    Vector v = p.getEyeLocation().getDirection().multiply(1.5); v.setY(Math.max(0.25, v.getY())); p.setVelocity(v);
                    give(p, PotionEffectType.FIRE_RESISTANCE, 0, 160); give(p, PotionEffectType.SPEED, 1, 100);
                    for (LivingEntity target : targets(p, 5)) if (inCone(p, target.getLocation()) && hit(p, target, 4)) target.setFireTicks(100);
                    burst(p, Particle.FLAME, 85, 1.3); sound(p, "item.firecharge.use");
                } else {
                    for (LivingEntity target : nearby) if (hit(p, target, 5)) target.setFireTicks(100);
                    heal(p, 6); give(p, PotionEffectType.REGENERATION, 1, 100); give(p, PotionEffectType.FIRE_RESISTANCE, 0, 200);
                    burst(p, Particle.FLAME, 110, 3.0); burst(p, Particle.TOTEM_OF_UNDYING, 35, 1.8); sound(p, "item.totem.use");
                }
            }
            case "spider" -> {
                if (slot == 2) {
                    int hits = 0;
                    for (LivingEntity target : targets(p, 9)) if (inCone(p, target.getLocation().add(0, target.getHeight() / 2, 0)) && p.hasLineOfSight(target)) { give(target, PotionEffectType.POISON, 1, 100); give(target, PotionEffectType.SLOWNESS, 1, 80); if (hit(p, target, 2)) hits++; }
                    if (hits == 0) return false; burst(p, Particle.SPORE_BLOSSOM_AIR, 55, 1.2); sound(p, "entity.spider.hurt");
                } else {
                    int placed = 0;
                    for (LivingEntity target : nearby) { Location spot = target.getLocation().getBlock().getLocation(); if (spot.getBlock().isPassable()) { BlockDisplay display = p.getWorld().spawn(spot, BlockDisplay.class, d -> { d.setBlock(Material.COBWEB.createBlockData()); d.setPersistent(false); }); traps.add(new Trap(p.getUniqueId(), display, System.currentTimeMillis() + 5000)); placed++; } }
                    if (placed == 0) return false; burst(p, Particle.CLOUD, 45, 2.0); sound(p, "block.cobweb.place");
                }
            }
            case "siren" -> {
                if (slot == 2) {
                    if (nearby.isEmpty()) return false;
                    for (LivingEntity target : nearby) { Vector pull = p.getLocation().toVector().subtract(target.getLocation().toVector()).normalize().multiply(0.85); target.setVelocity(pull.setY(0.22)); give(target, PotionEffectType.SLOWNESS, 1, 70); }
                    burst(p, Particle.BUBBLE, 80, 2.5); sound(p, "entity.drowned.shoot");
                } else {
                    for (LivingEntity target : nearby) { give(target, PotionEffectType.WEAKNESS, 1, 120); give(target, PotionEffectType.NAUSEA, 0, 80); }
                    heal(p, 4); give(p, PotionEffectType.REGENERATION, 0, 100); burst(p, Particle.NOTE, 65, 2.0); sound(p, "entity.warden.sonic_boom");
                }
            }
            default -> { return false; }
        }
        return true;
    }

    private LivingEntity nearestTarget(Player p, double radius) {
        LivingEntity nearest = null; double distance = radius * radius;
        for (LivingEntity target : targets(p, radius)) {
            if (target instanceof Player other && (other.getGameMode() == GameMode.SPECTATOR || other.getGameMode() == GameMode.CREATIVE)) continue;
            double d = target.getLocation().distanceSquared(p.getLocation());
            if (d < distance) { distance = d; nearest = target; }
        }
        return nearest;
    }

    private void sound(Player p, String name) {
        p.getWorld().playSound(p.getLocation(), "minecraft:" + name, 1f, 1f);
    }

    private boolean activatePrimary(Player p, Race race) {
        UUID id = p.getUniqueId();
        int duration = race.duration() * 20;
        long until = System.currentTimeMillis() + race.duration() * 1000L;
        Vector look = p.getEyeLocation().getDirection();
        switch (race.id()) {
            case "gecko" -> {
                give(p, PotionEffectType.INVISIBILITY, 0, duration);
                give(p, PotionEffectType.SPEED, 0, duration);
                burst(p, Particle.CLOUD, 35, 0.8);
                sound(p, "entity.illusioner.mirror_move");
            }
            case "wolf" -> { hunt(p, duration); give(p, PotionEffectType.STRENGTH, 0, duration); burst(p, Particle.CRIT, 25, 0.8); }
            case "shark" -> {
                p.setVelocity(look.multiply(p.isInWater() ? 1.8 : 0.7));
                give(p, PotionEffectType.STRENGTH, 1, duration);
                burst(p, Particle.SPLASH, 45, 1.0);
                sound(p, "entity.dolphin.splash");
            }
            case "dragon" -> fireBreath(p, race.power());
            case "phantom" -> {
                Vector dash = look.multiply(1.3);
                dash.setY(Math.max(0.2, Math.min(dash.getY(), 0.6)));
                p.setVelocity(dash);
                give(p, PotionEffectType.INVISIBILITY, 0, duration);
                give(p, PotionEffectType.SPEED, 1, duration);
                burst(p, Particle.SOUL, 40, 1.0);
                sound(p, "entity.phantom.flap");
            }
            case "vampire" -> {
                boosted.put(id, until);
                give(p, PotionEffectType.SPEED, 2, duration);
                give(p, PotionEffectType.RESISTANCE, 0, duration);
                burst(p, Particle.DAMAGE_INDICATOR, 30, 0.8);
                sound(p, "entity.bat.takeoff");
            }
            case "kitsune" -> {
                return trick(p, race);
            }
            case "golem" -> slam(p, race.power());
            case "moth" -> {
                give(p, PotionEffectType.LEVITATION, 4, 40);
                give(p, PotionEffectType.SLOW_FALLING, 0, duration + 40);
                sound(p, "entity.bat.takeoff");
            }
            case "slime" -> {
                boosted.put(id, until);
                p.setVelocity(p.getVelocity().setY(1.1));
                sound(p, "entity.slime.jump");
            }
            case "enderman" -> {
                Location to = blink(p, race.power());
                if (to == null) return false;
                p.teleport(to);
                sound(p, "entity.enderman.teleport");
            }
            case "phoenix" -> {
                give(p, PotionEffectType.REGENERATION, 1, duration);
                give(p, PotionEffectType.ABSORPTION, 1, duration);
                burst(p, Particle.FLAME, 45, 1.1);
                sound(p, "item.firecharge.use");
            }
            case "spider" -> {
                return web(p, race.duration());
            }
            case "siren" -> shriek(p, race);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Damages through normal events, so PvP settings, claim plugins and shields can block it. */
    private boolean hit(Player source, LivingEntity target, double damage) {
        double before = target.getHealth() + target.getAbsorptionAmount();
        abilityHit = true;
        try {
            target.damage(damage, source);
        } finally {
            abilityHit = false;
        }
        return target.getHealth() + target.getAbsorptionAmount() < before;
    }

    private List<LivingEntity> targets(Player p, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity e : p.getNearbyEntities(radius, radius, radius)) {
            if (!(e instanceof LivingEntity living) || e instanceof ArmorStand || illusions.contains(e)) continue;
            if (e instanceof Tameable pet && pet.getOwner() != null
                    && pet.getOwner().getUniqueId().equals(p.getUniqueId())) continue;
            out.add(living);
        }
        return out;
    }

    private void hunt(Player p, int duration) {
        Player prey = null;
        double best = 150;
        for (Player other : p.getWorld().getPlayers()) {
            if (other == p || !p.canSee(other) || other.getGameMode() == GameMode.SPECTATOR
                    || other.getGameMode() == GameMode.CREATIVE) continue;
            double distance = other.getLocation().distance(p.getLocation());
            if (distance < best) {
                best = distance;
                prey = other;
            }
        }
        give(p, PotionEffectType.SPEED, 1, duration);
        sound(p, "entity.wolf.growl");
        if (prey == null) {
            p.sendMessage(Component.text("No scent nearby.", NamedTextColor.GRAY));
            return;
        }
        Vector toward = prey.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector()).normalize();
        for (int i = 2; i <= 14; i++) {
            p.spawnParticle(Particle.END_ROD, p.getEyeLocation().add(toward.clone().multiply(i * 0.6)), 1, 0, 0, 0, 0);
        }
        p.sendMessage(Component.text("You smell " + prey.getName() + ", " + (int) best + " blocks away.",
                NamedTextColor.GRAY));
    }

    private boolean inCone(Player p, Location point) {
        Vector to = point.toVector().subtract(p.getEyeLocation().toVector());
        return to.length() <= 7 && to.normalize().dot(p.getEyeLocation().getDirection()) > 0.85;
    }

    private void fireBreath(Player p, double damage) {
        Location eye = p.getEyeLocation();
        for (int i = 2; i <= 14; i++) {
            Location at = eye.clone().add(eye.getDirection().multiply(i * 0.5));
            p.getWorld().spawnParticle(Particle.FLAME, at, 8, i * 0.03, i * 0.03, i * 0.03, 0.01);
        }
        for (LivingEntity target : targets(p, 7)) {
            Location middle = target.getLocation().add(0, target.getHeight() / 2, 0);
            if (inCone(p, middle) && p.hasLineOfSight(target) && hit(p, target, damage)) target.setFireTicks(80);
        }
        traps.removeIf(trap -> {
            Location middle = trap.display().getLocation().add(0.5, 0.5, 0.5);
            if (!trap.display().getWorld().equals(p.getWorld()) || !inCone(p, middle)) return false;
            trap.display().remove();
            return true;
        });
        sound(p, "entity.ender_dragon.shoot");
    }

    private boolean fits(Location l) {
        return l.getWorld().getWorldBorder().isInside(l) && l.getBlock().isPassable()
                && l.clone().add(0, 1, 0).getBlock().isPassable();
    }

    /** Furthest safe spot along the view, never through a wall or a window. */
    private Location blink(Player p, double range) {
        Vector direction = p.getEyeLocation().getDirection();
        double distance = range;
        for (Location from : List.of(p.getEyeLocation(), p.getLocation().add(0, 1, 0))) {
            RayTraceResult hit = p.getWorld().rayTraceBlocks(from, direction, range, FluidCollisionMode.NEVER, true);
            if (hit != null) distance = Math.min(distance, hit.getHitPosition().distance(from.toVector()) - 0.5);
        }
        for (; distance >= 1; distance -= 0.5) {
            Location to = p.getLocation().add(direction.clone().multiply(distance));
            if (fits(to)) return to;
        }
        return null;
    }

    private boolean trick(Player p, Race race) {
        Location from = p.getLocation();
        Location to = blink(p, race.power());
        if (to == null) return false;
        Mannequin decoy = p.getWorld().spawn(from, Mannequin.class, m -> {
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.setDescription(null);
            m.customName(p.name());
            m.setCustomNameVisible(true);
            m.setImmovable(true);
            m.setPersistent(false); // no equipment, so nothing can be duplicated
        });
        illusions.add(decoy);
        for (LivingEntity target : targets(p, 5)) {
            if (target instanceof Mob mob) mob.setTarget(decoy);
            else if (hit(p, target, 1)) {
                give(target, PotionEffectType.NAUSEA, 0, 100);
                give(target, PotionEffectType.BLINDNESS, 0, 40);
            }
        }
        p.teleport(to);
        sound(p, "entity.illusioner.mirror_move");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            decoy.remove();
            illusions.remove(decoy);
        }, race.duration() * 20L);
        return true;
    }

    private void slam(Player p, double damage) {
        for (LivingEntity target : targets(p, 5)) {
            if (!hit(p, target, damage)) continue;
            Vector away = target.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            if (away.lengthSquared() > 0.01) away.normalize().multiply(0.6);
            target.setVelocity(away.setY(0.7));
        }
        p.getWorld().spawnParticle(Particle.EXPLOSION, p.getLocation(), 6, 2, 0.2, 2);
        sound(p, "entity.iron_golem.attack");
    }

    private void shriek(Player p, Race race) {
        boolean wet = wet(p);
        for (LivingEntity target : targets(p, 7)) {
            if (!hit(p, target, wet ? race.power() : race.power() / 2)) continue;
            target.removePotionEffect(PotionEffectType.INVISIBILITY); // counters Gecko and Phantom
            give(target, PotionEffectType.SLOWNESS, 1, race.duration() * (wet ? 20 : 10));
            give(target, PotionEffectType.NAUSEA, 0, 100);
        }
        p.getWorld().spawnParticle(Particle.SONIC_BOOM, p.getEyeLocation(), 1);
        sound(p, "entity.warden.sonic_boom");
    }

    /** The web is only a display entity: no block is placed, so there is nothing to grief or duplicate. */
    private boolean web(Player p, int seconds) {
        RayTraceResult ray = p.rayTraceBlocks(12);
        if (ray == null || ray.getHitBlock() == null || ray.getHitBlockFace() == null) return false;
        Block spot = ray.getHitBlock().getRelative(ray.getHitBlockFace());
        if (!spot.isPassable()) return false;
        BlockDisplay display = p.getWorld().spawn(spot.getLocation(), BlockDisplay.class, d -> {
            d.setBlock(Material.COBWEB.createBlockData());
            d.setPersistent(false);
        });
        traps.add(new Trap(p.getUniqueId(), display, System.currentTimeMillis() + seconds * 1000L));
        sound(p, "block.cobweb.place");
        return true;
    }

    private void tickTraps() {
        long now = System.currentTimeMillis();
        traps.removeIf(trap -> {
            if (now >= trap.expires() || !trap.display().isValid()) {
                trap.display().remove();
                return true;
            }
            Location middle = trap.display().getLocation().add(0.5, 0.5, 0.5);
            for (LivingEntity target : middle.getNearbyLivingEntities(0.9)) {
                if (target.getUniqueId().equals(trap.owner()) || target instanceof ArmorStand) continue;
                if (target instanceof Player && !middle.getWorld().getPVP()) continue;
                give(target, PotionEffectType.SLOWNESS, 5, 15);
                target.setVelocity(target.getVelocity().multiply(0.2));
            }
            return false;
        });
    }

    // ---- combat

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!abilityHit && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && e instanceof EntityDamageByEntityEvent by && by.getDamager() instanceof Player attacker
                && e.getEntity() instanceof LivingEntity target) {
            attack(attacker, target, e);
        }
        if (e.getEntity() instanceof Player p) defend(p, e);
    }

    private void attack(Player attacker, LivingEntity target, EntityDamageEvent e) {
        Race race = plugin.activeRace(attacker);
        if (race == null) return;
        double multiplier = 1;
        switch (race.id()) {
            case "gecko", "phantom" -> attacker.removePotionEffect(PotionEffectType.INVISIBILITY);
            case "wolf" -> {
                if (attacker.getEyeLocation().getBlock().getLightLevel() >= 12) multiplier = 0.85;
                else if (target.getHealth() < maxHealth(target) / 2) multiplier = 1.25;
            }
            case "shark" -> {
                if (attacker.isInWater()) multiplier = 1.3;
            }
            case "siren" -> {
                if (!wet(attacker)) multiplier = 0.85;
            }
            case "spider" -> {
                if (plugin.random.nextDouble() < 0.18) give(target, PotionEffectType.POISON, 0, 50);
            }
            case "vampire" -> {
                if (night(attacker.getWorld()) || active(attacker)) {
                    heal(attacker, Math.min(4, e.getFinalDamage() * 0.2));
                }
            }
            default -> {
            }
        }
        e.setDamage(e.getDamage() * multiplier);
    }

    private void defend(Player p, EntityDamageEvent e) {
        Race race = plugin.activeRace(p);
        if (race == null) return;
        EntityDamageEvent.DamageCause cause = e.getCause();
        switch (race.id()) {
            case "kitsune" -> {
                if (cause == EntityDamageEvent.DamageCause.PROJECTILE && plugin.random.nextDouble() < 0.15) {
                    e.setCancelled(true);
                    p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 1, 0), 15);
                }
            }
            case "slime" -> {
                if (cause == EntityDamageEvent.DamageCause.FALL && active(p)) {
                    e.setCancelled(true);
                    double up = Math.min(1.3, 0.5 + e.getDamage() * 0.1);
                    Bukkit.getScheduler().runTask(plugin, () -> p.setVelocity(p.getVelocity().setY(up)));
                    sound(p, "entity.slime.jump");
                }
            }
            case "dragon" -> {
                if (wet(p)) e.setDamage(e.getDamage() * 1.25);
                if (p.getHealth() - e.getFinalDamage() < maxHealth(p) * 0.35 && ready(p, "scales", 60)) {
                    give(p, PotionEffectType.RESISTANCE, 1, 100);
                }
            }
            case "phoenix" -> rebirth(p, e);
            default -> {
            }
        }
    }

    private void rebirth(Player p, EntityDamageEvent e) {
        if (e.getFinalDamage() < p.getHealth() || e.getCause() == EntityDamageEvent.DamageCause.VOID
                || e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        // Let a held totem do its job first.
        if (p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING) return;
        if (!ready(p, "rebirth", plugin.getConfig().getInt("rebirth-cooldown", 1800))) return;
        e.setCancelled(true);
        p.setHealth(Math.min(maxHealth(p), 8));
        p.setFireTicks(0);
        give(p, PotionEffectType.REGENERATION, 1, 100);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 80, 0.5, 1, 0.5, 0.3);
        sound(p, "item.totem.use");
        plugin.save();
    }

    // ---- controls and cleanup

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (p.isSneaking() && plugin.getConfig().getBoolean("activation.sneak-swap-hands", true)
                && plugin.activeRace(p) != null
                && (plugin.wheel.isCore(p.getInventory().getItemInMainHand())
                    || plugin.wheel.isCore(p.getInventory().getItemInOffHand()))) {
            e.setCancelled(true);
            use(p, 3);
        }
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (!e.getAction().isRightClick()) return;
        Player p = e.getPlayer();
        ItemStack main = p.getInventory().getItemInMainHand();
        ItemStack off = p.getInventory().getItemInOffHand();

        // Main-hand interaction is the single decision point, including when the core
        // itself is in the offhand. This avoids relying on a second-hand event firing.
        if (e.getHand() == EquipmentSlot.OFF_HAND) {
            if (plugin.wheel.isCore(e.getItem()) || plugin.wheel.isUpgrader(e.getItem())) e.setCancelled(true);
            return;
        }

        // The upgrader takes priority over a core in the other hand.
        if (plugin.wheel.isUpgrader(main)) {
            e.setCancelled(true);
            plugin.wheel.upgradeCore(p, EquipmentSlot.HAND);
            return;
        }
        if (plugin.wheel.isUpgrader(off)) {
            e.setCancelled(true);
            plugin.wheel.upgradeCore(p, EquipmentSlot.OFF_HAND);
            return;
        }

        // Main hand wins if a player accidentally carries a core in both hands.
        ItemStack core = plugin.wheel.isCore(main) ? main : plugin.wheel.isCore(off) ? off : null;
        if (core == null) return;
        e.setCancelled(true);
        if (plugin.getConfig().getBoolean("activation.item", true)) use(p, p.isSneaking() ? 2 : 1);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        reset(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boosted.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        boosted.remove(e.getEntity().getUniqueId());
    }

    void shutdown() {
        traps.forEach(trap -> trap.display().remove());
        illusions.forEach(Entity::remove);
        plugin.save(); // keeps cooldowns across restarts
    }
}
