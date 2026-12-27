# BuildPilot 1.2.10

BuildPilot is a client-side Fabric assistant for building visible BuildPrint schematics. It searches nearby schematic work around the player, plans routes in small steps, clears safe obstructions before placement, and provides survival preparation and restocking tools.

## Requirements

- Minecraft **26.3**
- Java **25**
- Fabric Loader **0.19.5** or newer
- Fabric API **0.170.0+26.3** or compatible
- BuildPrint installed and a schematic loaded and visible in the current dimension

## Installation

1. Install Fabric Loader for Minecraft 26.3.
2. Install Fabric API and BuildPrint.
3. Put the BuildPilot JAR in your `mods` folder.
4. Launch Minecraft and load/show a schematic in BuildPrint.
5. Press **O** to open BuildPilot settings. Use **Start** to begin.

The `O` key opens settings. The mod can also be controlled with `/buildpilot` commands.

## First start in Survival

By default, BuildPilot performs a supply setup before its first Survival build start in each world session:

1. Load and show the schematic in BuildPrint.
2. Stand near a chest, trapped chest, barrel, or ender chest that contains supplies.
3. Run `/buildpilot start` or press Start in the settings screen.
4. Open the supply container. BuildPilot checks nearby schematic demand and transfers useful supplies using normal inventory quick-move actions.
5. Close the container. BuildPilot automatically starts the build.

The setup pass looks for required building blocks, temporary-pillar blocks, usable tools, better armor, a weapon, a shield, totems, food, golden apples, and configured utility items. It does not empty the chest; unrelated items are left alone. The setup runs even when automatic restocking is disabled, because it is the initial Survival preparation step.

Click **Skip setup** in the chat prompt or run `/buildpilot setup skip` to start without a chest. Turn the first-start setup off with `/buildpilot setupchest false`, or use the settings screen. After the first setup has completed in a world session, later starts do not require another setup pass.

## Creative mode

Creative mode skips the Survival chest setup and survival-only food, armor, durability, and supply checks. By default, BuildPilot opens the vanilla Creative inventory when a build starts and prepares a small loadout:

- Common building tools: netherite pickaxe, axe, shovel, hoe, sword, and shears.
- Building utilities: torches, water bucket, scaffolding, and cobblestone.
- Block types reported as missing in the nearby visible BuildPrint schematic area (20 blocks horizontally and 8 vertically).

BuildPilot opens the vanilla Creative inventory and navigates its Search tab to find common tools, building utilities, and each unique block item still missing in the nearby visible schematic area. It calculates tab and slot screen positions through a small accessor for the vanilla container-screen origin, then sends ordinary left-click events to the screen. It copies items into empty hotbar slots first, then empty main-inventory slots. If a needed item is already in the main inventory, it moves that item to an empty hotbar slot when possible. The scan is spread across ticks to limit frame spikes. When the loadout is ready, close the Creative inventory to resume building. Disable this behavior with `/buildpilot creativeloadout false` or the settings screen.

All Creative loadout transfers are driven through the vanilla inventory screen's keyboard/text and left-mouse UI event handlers. BuildPilot does not write to inventory containers, call low-level container-click APIs, construct packets, or inject custom packets. In multiplayer, vanilla Minecraft still performs normal server synchronization for ordinary GUI clicks; changing server-visible inventory without that normal synchronization is not possible. Existing occupied slots are preserved, and the automation does not drop items. Schematic placement remains delegated to BuildPrint; Creative mode does not bypass BuildPrint or server permissions.

## Building behavior

- The target finder searches a **20-block horizontal** and **8-block vertical** area around the player.
- Target selection and route planning are split across ticks to reduce frame spikes.
- With **Clear nearby blocks before placing** enabled, safe extra or incorrect schematic blocks in the nearby work area are prioritized before placing missing blocks.
- Smooth aiming is used for block work and combat.
- The normal configured vanilla attack and use bindings are used for breaking, placement, shields, and consumables.
- Opening a screen pauses movement and building. Close the screen to resume.

## Underground checks

Cave and hole inspection runs only when **both** conditions are met:

- The player's current position is not exposed to the sky.
- At least three of five sampled points one block above the top of a visible nearby schematic are not exposed to the sky.

If either condition is false, the cave/hole scan is skipped. When enabled in an underground location, the scanner checks loaded blocks around the nearby schematic for dark air cavities and deep vertical openings. Warnings are heuristic; inspect the site yourself before building near a detected opening.

## Survival assistance

When enabled, BuildPilot can:

- Eat safe food when hunger is low.
- Use golden apples when health is low.
- Equip better vanilla armor and select a suitable weapon.
- Keep a shield or totem in the offhand depending on health and threats.
- Defend against nearby hostile mobs and avoid unsafe movement where possible.
- Move supplies between inventory and hotbar through the normal inventory menu.

Combat assistance is a survival aid, not a guarantee against death. It does not target other players or provide a complete PvP system.

## Chest restocking

With **Chest restock** enabled, opening a chest-style container triggers a rate-limited restock pass. It can retrieve useful schematic blocks, temporary-pillar blocks, replacement tools, better armor or weapons, shields, totems, food, golden apples, and selected utilities. Only items that match configured needs are transferred.

Run `/buildpilot restocknow` to request another pass in the currently open or next opened chest. Supported containers are chest-style menus such as chests, trapped chests, barrels, and ender chests.

## Chat, links, and actionbar

BuildPilot uses colored chat messages for important events. Help and setup messages include clickable command links. The actionbar displays the current state—such as setup, scanning, routing, excavation, placement, combat, or restocking—so routine progress does not flood chat.

Run `/buildpilot help` for clickable quick actions.

## Commands

| Command | Description |
|---|---|
| `/buildpilot start` | Start building, or begin first-start Survival preparation. |
| `/buildpilot stop` | Stop automation and release held controls. |
| `/buildpilot status` | Show the current status. |
| `/buildpilot help` | Show clickable quick actions. |
| `/buildpilot gui` | Open settings. |
| `/buildpilot setup skip` | Skip the pending Survival chest setup. |
| `/buildpilot setupchest true|false` | Enable or disable first-start Survival setup. |
| `/buildpilot creativeloadout true|false` | Enable or disable Creative inventory loadout preparation. |
| `/buildpilot place true|false` | Enable or disable schematic placement. |
| `/buildpilot break true|false` | Enable or disable schematic breaking. |
| `/buildpilot clearpath true|false` | Enable or disable safe path clearing. |
| `/buildpilot fight true|false` | Enable or disable hostile-mob defense. |
| `/buildpilot autoeat true|false` | Enable or disable automatic food use. |
| `/buildpilot autogap true|false` | Enable or disable automatic golden-apple use. |
| `/buildpilot autoarmor true|false` | Enable or disable armor upgrades. |
| `/buildpilot autoshield true|false` | Enable or disable shield management. |
| `/buildpilot autototem true|false` | Enable or disable totem management. |
| `/buildpilot restock true|false` | Enable or disable chest restocking after initial setup. |
| `/buildpilot restockblocks true|false` | Enable or disable schematic block restocking. |
| `/buildpilot restockutilities true|false` | Enable or disable utility restocking. |
| `/buildpilot restocknow` | Request another chest restock pass. |
| `/buildpilot excavatefirst true|false` | Prioritize nearby safe excavation before placement. |
| `/buildpilot cavewarnings true|false` | Enable or disable underground cave/hole warnings. |
| `/buildpilot food <0-20>` | Set the food threshold. |
| `/buildpilot health <0-20>` | Set the health threshold. |
| `/buildpilot reserve <0-55>` | Set the minimum tool durability reserve. |

Settings are saved in `config/buildpilot.json`.

## Limitations and safety

- Use automation only in worlds/servers where it is permitted. BuildPrint rules and server permissions remain authoritative.
- The player and world must be loaded, and the schematic must be visible in the same dimension.
- Underground detection samples loaded world positions. Unloaded chunks are ignored; cave/hole detection can miss hidden or water-filled cavities.
- Excavation-first applies to the active nearby search area, not the entire distant schematic. Obstacle clearing avoids block entities and nearby fluids but can still remove ordinary terrain; disable it near areas you want to preserve.
- Creative mode uses the vanilla Creative inventory UI to collect a bounded loadout; it preserves occupied slots and does not bypass BuildPrint placement rules.
- Route, scan, combat, and inventory actions are incremental/rate-limited, but lag, world changes, server latency, and difficult terrain can still delay actions.

## Build from source

1. Install JDK 25.
2. Open a terminal in the project folder.
3. Run `gradle clean build` with Gradle 9.9.4 or the compatible Gradle version required by Fabric Loom.
4. Find the mod JAR in `build/libs/`.
