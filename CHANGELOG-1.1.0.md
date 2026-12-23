# RaceSMP 1.1.0

## Race Core progression
- Race Core items are named after the player's race (for example, `Phantom Core`).
- Each core has Level I, II, or III.
- Level I unlocks ability 1, Level II unlocks ability 2, and Level III unlocks ability 3.
- Core levels are stored on the item and in `plugins/RaceSMP/data.yml`.
- `/race core` refreshes or returns the correctly named core without resetting its saved level.

## Core Upgrader
- Added a custom `Core Upgrader` crafting recipe.
- Recipe: 4 Netherite Ingots, 1 Netherite Upgrade Smithing Template, and 1 Totem of Undying.
- Right-click the upgrader while a Race Core is in your inventory or offhand to advance one level.
- Each upgrade consumes one Core Upgrader. Level III is the maximum.

## Ability controls
- Right-click: ability 1.
- Shift + right-click: ability 2 (requires Level II).
- Shift + F: ability 3 (requires Level III).
- Core activation works with the Race Core in either hand.
- Each ability has its own cooldown. Ability 2 and 3 use longer cooldown multipliers.

## Race changes
- Every one of the 14 races now has three named abilities and descriptions.
- Added two new active abilities per race and enhanced several original abilities.
- Strengthened several passive effects and added minor passive effects for selected races.
- Race menus now show the three abilities and their unlock levels.

## Build
Run `mvn package` with JDK 21 and Maven installed. The plugin jar will be created at `target/RaceSMP.jar`.
