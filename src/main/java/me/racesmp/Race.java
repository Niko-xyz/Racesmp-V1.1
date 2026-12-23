package me.racesmp;

import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

import java.util.List;
import java.util.Map;

/** One race as configured. weight is the chance in hundredths of a percent (10000 = 100%). */
record Race(String id, String name, TextColor color, Material icon, Rarity rarity, int weight,
            int cooldown, int duration, double power, Map<String, Double> attributes,
            String description, String active, List<String> passives, String weakness) {
}
