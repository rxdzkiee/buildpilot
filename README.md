# BuildPilot (Minecraft 1.21.1, Fabric Loader 0.19.5)

## Build
Needs JDK 21 and Gradle 8.14. In this folder run `gradle build`.
The mod is `build/libs/buildpilot-1.0.0.jar`.

## Install
Put it in `mods` with Fabric API and BuildPrint for 1.21.1.

## Use
1. In BuildPrint, load and place a schematic. Leave BuildPrint's own Excavator OFF.
2. Stand near the build with blocks and tools in your inventory.
3. `/buildpilot start`, or press O for the menu.

Commands: start, stop, status, gui, food <n>, health <n>, reserve <n>, place <true|false>, break <true|false>

It stops on: low food or health, death, leaving the world, no needed blocks, no usable tools,
a BuildPrint server rule forbidding it, or nothing reachable left.

## Limits
- Walks, steps up and drops down only. It does not pillar, bridge, swim across or open doors.
- Searches 20 blocks sideways and 8 up or down.
- Does not eat or restock.
- Skips containers and blocks next to water or lava.
- In singleplayer, press F3+P once so it keeps running when the window loses focus.

## Rules
No anticheat evasion. Use it only where the server allows automation.
