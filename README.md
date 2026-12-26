# BuildPilot (Minecraft 26.3, Fabric Loader 0.19.5)

## Build
Needs JDK 25 and Gradle 9.9.4. In this folder run `gradle build`.
The mod is `build/libs/buildpilot-1.1.0.jar`.

## Install
Put it in `mods` with Fabric API and BuildPrint for 26.3.

## Use
1. In BuildPrint, load and place a schematic. Leave BuildPrint's own Excavator OFF.
2. Stand near the build with blocks and tools in your inventory.
3. `/buildpilot start`, or press O for the menu.

Commands: start, stop, status, gui, food <n>, health <n>, reserve <n>, place <true|false>, break <true|false>, defense <true|false>, speed <60-720>, hand <true|false>

## Looking, placing and breaking
- Breaking holds your attack button, placing presses your use button, and slots are changed with number keys.
  Set Attack, Use and Sneak to "Hold" (not "Toggle") in Controls. For items outside the hotbar it opens the inventory, points at the stack and presses a number key.
  Do not touch the mouse while the inventory is open.
- Blocks left to BuildPrint's printer are placed by BuildPrint, not by clicks. Use `hand true` to keep that to turned blocks.
- The head turns toward the selected target using a consistent easing profile. `speed` sets the fastest turn (degrees per second, default 300).
- Face selection is deterministic: it chooses a visible face requiring the least adjustment from the current view, rather than adding random aim offsets.
- Work selection favors nearby connected tasks, corrects wrong blocks, places missing blocks from lower levels upward, and postpones unrelated extra-block cleanup.
- A block is broken or placed only when the crosshair is on the selected visible face.
- With `hand` on, simple blocks, logs and single slabs are clicked onto a neighbouring block.
  Stairs, doors and other turned blocks still use BuildPrint's printer.
- A block with no neighbour to click waits until one is built.

It stops on: low food or health, death, leaving the world, no needed blocks, no usable tools,
a BuildPrint server rule forbidding it, or nothing reachable left.

## Mob defense
Settings are under "Mob defense..." in the menu and are saved in `config/buildpilot.json`.

- While running, a hostile mob in sight and in range pauses building until it is dealt with.
- Melee uses the best sword, axe, mace or trident in the hotbar, and the inventory only if the hotbar has none.
- The shield goes in the off hand and is raised against arrows, aiming shooters and between swings.
  Without a shield, or at low health, a totem goes there instead.
- Ranged uses a crossbow or bow (with arrows) on mobs more than 5 blocks away. Trident throwing is off by default.
- Never attacks players or name-tagged mobs, or the warden, wither or ender dragon.
  Endermen, piglins, zombified piglins and spiders are left alone until they attack.
- Fighting continues below the food and health stops; they apply once it is over.
- Chase walks up to a mob without placing blocks. A mob it cannot get closer to is ignored for 30 seconds.
- Does not use spears, and does not flee.

## Limits
- Walks, steps up and drops down. With Scaffold on it also pillars, bridges and builds stairs with temporary blocks,
  then goes back and mines them. Choose the blocks in the menu under "Temp blocks...". No swimming or doors.
- If it stops or falls partway, temporary blocks stay placed.
- Searches 20 blocks sideways and 8 up or down.
- Does not eat or restock.
- Skips containers and blocks next to water or lava.
- In singleplayer, press F3+P once so it keeps running when the window loses focus.

## Rules
No anticheat evasion. Use it only where the server allows automation.
