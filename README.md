# BuildPilot (Minecraft 26.3, Fabric Loader 0.19.5)

## Build
Needs JDK 25 and Gradle 9.9.4. In this folder run `gradle build`.
The mod is `build/libs/buildpilot-1.0.0.jar`.

## Install
Put it in `mods` with Fabric API and BuildPrint for 26.3.

## Use
1. In BuildPrint, load and place a schematic. Leave BuildPrint's own Excavator OFF.
2. Stand near the build with blocks and tools in your inventory.
3. `/buildpilot start`, or press O for the menu.

Commands: start, stop, status, gui, food <n>, health <n>, reserve <n>, place <true|false>, break <true|false>, speed <60-720>, hand <true|false>

## Looking, placing and breaking
- Breaking holds your attack button, placing presses your use button, and slots are changed with number keys.
  Set Attack, Use and Sneak to "Hold" (not "Toggle") in Controls. For items outside the hotbar it opens the inventory, points at the stack and presses a number key.
  Do not touch the mouse while the inventory is open.
- Blocks left to BuildPrint's printer are placed by BuildPrint, not by clicks. Use `hand true` to keep that to turned blocks.
- The head eases toward each target every frame. `speed` sets the fastest turn (degrees per second, default 300).
- A block is broken or placed only when the crosshair is on a visible face.
- With `hand` on, simple blocks, logs and single slabs are clicked onto a neighbouring block.
  Stairs, doors and other turned blocks still use BuildPrint's printer.
- A block with no neighbour to click waits until one is built.

It stops on: low food or health, death, leaving the world, no needed blocks, no usable tools,
a BuildPrint server rule forbidding it, or nothing reachable left.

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
