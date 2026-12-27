# BuildPilot

BuildPilot is a client-side building assistant for **Minecraft Java Edition 26.3**. With a schematic loaded in BuildPrint, it finds nearby work, walks to the next block, places required blocks, removes incorrect or extra blocks, clears permitted obstacles, and uses temporary pillars for difficult climbs.

Optional survival assistance can eat food, use golden apples, equip armor, move weapons and supplies from the main inventory into the hotbar, and defend against nearby hostile mobs with swords, axes, shields, and totems. When chest restocking is enabled, opening a chest-style container also lets BuildPilot collect only the building and survival supplies it currently needs.

## Requirements

- Minecraft Java Edition 26.3
- Java 25
- Fabric Loader 0.19.5 or newer for Minecraft 26.3
- Fabric API 0.170.0+26.3
- BuildPrint for Minecraft 26.3

Use matching versions of Minecraft, Fabric Loader, Fabric API, and BuildPrint. BuildPilot requires BuildPrint to be installed.

## Installation

1. Install Fabric Loader for Minecraft 26.3.
2. Put Fabric API and BuildPrint in your Minecraft `mods` folder.
3. Put the BuildPilot JAR in the same `mods` folder.
4. Start Minecraft using your Fabric 26.3 profile.

## Getting started

1. Enter a world or server where automation is allowed.
2. Load a schematic in BuildPrint and turn BuildPrint's Excavator feature off.
3. Carry the blocks needed for the schematic and suitable tools. Dirt, cobblestone, cobbled deepslate, and netherrack can be used for temporary pillars.
4. Carry food, golden apples, a sword or axe, armor, a shield, and a totem when available.
5. Stand near the schematic and run `/buildpilot start`, or press **O** to open the control screen.

BuildPilot searches within 20 blocks horizontally and 8 blocks vertically around the player. Target scanning and route planning are split into small per-tick work batches, and the next nearby task is prepared while the current task is underway. This limits large single-tick workloads on slower computers.

For underground bases, BuildPilot checks the nearby loaded schematic area for dark air cavities and deep vertical holes. It warns in chat when a cave-like opening or drop shaft touches or overlaps the schematic. With **Clear nearby blocks before placing** enabled, it prioritizes safe extra and incorrect blocks in the current nearby search area before placing new blocks. This is a local excavation-first workflow: it does not scan or act on distant schematic sections outside the normal player-centered search range.

## Controls and settings

Press **O** or run `/buildpilot gui` to open the control screen.

| Setting | What it does |
|---|---|
| Placing | Enables schematic block placement through BuildPrint's supported printer integration. |
| Breaking | Allows extra, incorrect, or incorrectly oriented blocks to be removed. |
| Food stop | Hunger threshold for auto-eating. If no suitable food is available and hunger reaches this level, building stops. |
| Health stop | Health threshold for golden-apple use. It is also the low-health threshold for totem preference and the stop limit when no apple is available. |
| Keep tool durability | Reserves the configured amount of tool durability. |
| Break blocks in the way | Allows safe ordinary obstacles to be mined when an open route is unavailable. |
| Mob defense | Pauses building for nearby hostile mobs. BuildPilot selects a sword or axe, approaches or retreats as appropriate, strafes where there is safe footing, and attacks only when the crosshair is on the target and the vanilla attack cooldown is ready. |
| Auto eat | Uses suitable food from the hotbar or main inventory when hunger reaches the food threshold. It avoids known harmful foods and items that cannot be eaten directly from the hand. |
| Auto gaps | Uses a normal golden apple when health reaches the health threshold; an enchanted golden apple is saved for critical health when both types are available. |
| Auto armor | Equips better available helmets, chestplates, leggings, and boots from the inventory. |
| Auto shield | Keeps a shield in the offhand when health is not in the low-health totem range and raises it against nearby threats. |
| Auto totem | Moves a totem into the offhand when health is low. Minecraft activates it automatically if it prevents a fatal hit. |
| Chest restock | When a chest-style container is open, transfers needed building blocks, replacement tools, better armor, totems, shields, food, golden apples, and selected utility supplies into the player inventory. Unneeded items are left in the container. |
| Clear nearby blocks before placing | Prioritizes safe extra or incorrect blocks in the nearby schematic search window before placing blocks in that same area. This is especially useful when preparing an underground room. |
| Cave and hole warnings | Performs a low-priority incremental scan around the nearby schematic area and warns about cave-like air cavities or deep holes/drop shafts. |

Mining and combat swings use the configured vanilla attack binding (left-click by default). Pillar placement, shield blocking, and consumables use the configured vanilla use binding (right-click by default), so custom mouse bindings are respected. These actions are driven through Minecraft's key mappings rather than direct block-interaction packets. Camera rotation eases toward block and mob targets rather than snapping. Weapons, food, shields, totems, and armor are moved through Minecraft's normal player-inventory menu actions. Schematic placement remains managed by BuildPrint so its placement rules and block-state handling are preserved.

Opening a menu pauses building and combat automation. Chest restocking is the exception: while a chest-style container is open, BuildPilot checks its contents and uses one normal quick-move action every two ticks. Close the container to resume building and combat. Run `/buildpilot stop` to stop automation and release held controls.

### Underground bases and excavation

1. Load the underground schematic in BuildPrint and make sure it is visible in the current dimension.
2. Stand near the schematic, preferably at the entrance or a safe position with solid footing.
3. Keep **Breaking** and **Clear nearby blocks before placing** enabled. Carry a suitable pickaxe and enough building blocks.
4. Start BuildPilot. It validates that a visible schematic with usable bounds is available, then starts a gradual nearby site scan.
5. Read any chat warnings before letting the builder proceed. A cave warning means a dark air cavity may touch the schematic; a hole warning means a deep air shaft or drop was found near the schematic floor. Inspect the area and add supports or barriers yourself where needed.

During building, the target search prefers safe `EXTRA` and `WRONG_BLOCK` excavation targets over `MISSING` placement targets in its active player-centered search window. Once no safe excavation target remains in that nearby window, it can begin placing there. It repeats this as the player and active search area move. It does not excavate the entire distant schematic in one pass, and it will not intentionally break blocks with block entities or blocks next to fluids.

Use `/buildpilot excavatefirst false` to disable the excavation-first priority, or `/buildpilot cavewarnings false` to disable the site warnings. Both settings are saved.

## Chest restocking

Leave **Chest restock** enabled and open a normal chest, trapped chest, barrel, or ender chest. BuildPilot moves only useful items, and does not empty the container:

- **Building blocks:** checks missing schematic blocks within 20 blocks horizontally and 8 blocks vertically of the player, then tops up matching block types toward one stack each. It also keeps a supply of dirt, cobblestone, cobbled deepslate, or netherrack for temporary climbing pillars.
- **Tools:** brings in a missing pickaxe, axe, shovel, or hoe, or a more durable replacement when the current tool of that type is nearly worn out.
- **Armor and combat gear:** brings better vanilla armor, an improved sword or axe, a shield when none is available, and totems when the player has fewer than two.
- **Food and recovery:** tops up safe food, golden apples, and other useful supplies when the related survival options are enabled.
- **Utilities:** can collect arrows when a bow or crossbow is carried, plus torches, ender pearls, ladders, water buckets, and fireworks for an elytra.

Transfers are rate-limited and use the container's normal quick-move action. Build-item detection is incremental, so a large schematic does not trigger a single large scan on one game tick. If you add items to the chest after the pass finishes, run `/buildpilot restocknow` to request another pass. Use `/buildpilot restock false` to disable chest restocking, `/buildpilot restockblocks false` to stop schematic block collection, or `/buildpilot restockutilities false` to stop utility collection.

## Commands

| Command | Description |
|---|---|
| `/buildpilot start` | Start BuildPilot. |
| `/buildpilot stop` | Stop BuildPilot and release its controls. |
| `/buildpilot status` | Show the current status. |
| `/buildpilot gui` | Open the settings screen. |
| `/buildpilot food <value>` | Set the food threshold (0–20). |
| `/buildpilot health <value>` | Set the health threshold (0–20). |
| `/buildpilot reserve <value>` | Set the tool-durability reserve (0–55). |
| `/buildpilot place true|false` | Enable or disable schematic placing. |
| `/buildpilot break true|false` | Enable or disable block breaking. |
| `/buildpilot clearpath true|false` | Enable or disable safe obstacle clearing. |
| `/buildpilot fight true|false` | Enable or disable hostile-mob defense. |
| `/buildpilot autoeat true|false` | Enable or disable automatic food use. |
| `/buildpilot autogap true|false` | Enable or disable automatic golden-apple use. |
| `/buildpilot autoarmor true|false` | Enable or disable automatic armor equipment. |
| `/buildpilot autoshield true|false` | Enable or disable shield equipment and blocking. |
| `/buildpilot autototem true|false` | Enable or disable low-health totem preference. |
| `/buildpilot restock true|false` | Enable or disable chest restocking. |
| `/buildpilot restockblocks true|false` | Enable or disable schematic building-block restocking. |
| `/buildpilot restockutilities true|false` | Enable or disable utility-item restocking. |
| `/buildpilot restocknow` | Request another restock pass in the currently open or next opened chest-style container. |
| `/buildpilot excavatefirst true|false` | Prefer nearby safe excavation targets before block placement. |
| `/buildpilot cavewarnings true|false` | Enable or disable cave and hole warnings around the nearby schematic area. |

Settings are saved in `config/buildpilot.json`.

## Safety and limitations

- Use BuildPilot only in single-player worlds or on servers where automation is permitted. Server permissions and BuildPrint rules can still deny building or breaking.
- Hostile-mob defense is a survival aid, not a guarantee against death. Multiple mobs, bosses, creeper explosions, ranged attacks, hazards, lag, and server-side rules can overwhelm it. Keep good equipment and monitor the player.
- Combat targets hostile mobs, not other players. It uses vanilla key bindings, the crosshair target, and the vanilla attack cooldown. It is not a full PvP combat bot.
- Food, golden apples, weapons, shields, totems, and armor can be carried or collected from a chest-style container. Chest restocking does not take unrelated items and does not automatically empty storage. It currently targets chest-style menus (chests, trapped chests, barrels, and ender chests), not every workstation or shulker-box menu.
- Armor selection compares vanilla armor material tier and remaining durability. It does not fully evaluate every enchantment combination, custom item, or modded armor item.
- Obstacle clearing avoids containers, blocks with block entities, fluids, blocks adjacent to fluids, and blocks needed by the schematic. It can still remove ordinary terrain or walls outside the schematic. Disable **Break blocks in the way** near areas you want to preserve.
- Temporary pillars use dirt, cobblestone, cobbled deepslate, or netherrack and are removed during descent. Keep enough blocks available for the climb.
- Target scanning, route planning, and the underground site inspection are incremental, but world changes, aiming time, game performance, and network latency can still delay individual actions.
- Cave and hole detection is heuristic. It identifies dark connected air pockets and deep vertical air shafts near or overlapping the nearby schematic area; it cannot guarantee detection of every cave, water-filled cavity, concealed ravine, or hazard outside loaded chunks.
- Excavation-first priority applies to the current nearby player-centered search area (20 blocks horizontally and 8 vertically). A distant schematic section is checked when it comes into the normal nearby search range; BuildPilot does not do a global distant search.
- The schematic preflight requires at least one visible BuildPrint placement in the current dimension with valid bounds. If the schematic is hidden, unloaded, or belongs to another dimension, BuildPilot asks you to load/show the correct schematic before starting.

## Building from source

1. Install JDK 25 and Gradle 9.9.4.
2. Open a terminal in the project folder (the folder containing `build.gradle`).
3. Run `gradle build`.
4. Find the mod JAR in `build/libs/`.
