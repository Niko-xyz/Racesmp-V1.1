# RaceSMP (Paper / Purpur 1.21.11, Java 21)

## Build
- On your computer: install JDK 21 and Maven, run `mvn package` in this folder. The jar is `target/RaceSMP.jar`.
- On GitHub (nothing to install): upload this folder to a repository, including the hidden `.github` folder,
  then open Actions > build and download the `RaceSMP` artifact.

Put the jar in `plugins/` and restart the server.

## Playing
New players spin the wheel. It is drawn on a map in their hand.
Each race receives its own named Race Core (for example, Phantom Core). Cores have three levels:
- Level I: right-click for ability 1.
- Level II: Shift + right-click for ability 2.
- Level III: Shift + F for ability 3.

The core works in either hand. Each ability has its own cooldown.

### Core Upgrader
Craft a Core Upgrader with a Totem of Undying, a Netherite Upgrade Smithing Template and four Netherite Ingots. The recipe is:

```text
N T N
N O N
```

`N` = Netherite Ingot, `T` = Netherite Upgrade Smithing Template, `O` = Totem of Undying.
Right-click the Core Upgrader while your Race Core is in your inventory or offhand. Each upgrader raises the core by one level, up to Level III.

## Commands
- `/race`, `/race list`, `/race info <race>`, `/race select` (only if you have no race)
- `/race core` (get or refresh your named Race Core), `/race ability` (use ability 1)
- Admin (`racesmp.admin`, ops by default): `/race set <player> <race>`, `/race reset <player>`, `/race reload`

## First test
1. Join with a fresh player, disconnect mid-spin, rejoin, spin again: you must land on the same race.
2. Try `/race set` for each race and use its ability, with a second player nearby.
3. Check PvP-off and claimed areas with your protection plugin.

Races, chances, cooldowns and most stats are in `config.yml`. Player data is in `data.yml`.
