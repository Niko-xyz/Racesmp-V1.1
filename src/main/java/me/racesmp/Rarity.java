package me.racesmp;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Particle;

enum Rarity {
    COMMON(NamedTextColor.WHITE, Material.WHITE_STAINED_GLASS_PANE, Particle.CLOUD, "minecraft:entity.experience_orb.pickup"),
    UNCOMMON(NamedTextColor.GREEN, Material.LIME_STAINED_GLASS_PANE, Particle.HAPPY_VILLAGER, "minecraft:entity.player.levelup"),
    RARE(NamedTextColor.BLUE, Material.BLUE_STAINED_GLASS_PANE, Particle.SOUL_FIRE_FLAME, "minecraft:block.beacon.activate"),
    EPIC(NamedTextColor.DARK_PURPLE, Material.PURPLE_STAINED_GLASS_PANE, Particle.WITCH, "minecraft:block.end_portal.spawn"),
    LEGENDARY(NamedTextColor.GOLD, Material.ORANGE_STAINED_GLASS_PANE, Particle.TOTEM_OF_UNDYING, "minecraft:ui.toast.challenge_complete"),
    MYTHICAL(NamedTextColor.LIGHT_PURPLE, Material.MAGENTA_STAINED_GLASS_PANE, Particle.END_ROD, "minecraft:entity.ender_dragon.growl");

    final NamedTextColor color;
    final Material pane;
    final Particle particle;
    final String sound;

    Rarity(NamedTextColor color, Material pane, Particle particle, String sound) {
        this.color = color;
        this.pane = pane;
        this.particle = particle;
        this.sound = sound;
    }
}
