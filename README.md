# BuildPilot

BuildPilot is a client-side helper for building a loaded BuildPrint schematic in **Minecraft Java Edition 26.3** with Fabric.

## Requirements

- Minecraft Java Edition 26.3
- Fabric Loader 0.19.5 or newer for Minecraft 26.3
- Fabric API 0.170.0+26.3
- BuildPrint for Minecraft 26.3
- Java 25
- Gradle 9.9.4 (when building from source)

Install matching versions of the required mods. BuildPilot will not work without BuildPrint.

## Build from source

1. Install JDK 25 and Gradle 9.9.4.
2. Open a terminal in the project folder (the folder containing `build.gradle`).
3. Run `gradle build`.
4. The mod file will be created at `build/libs/buildpilot-1.0.0.jar`.

## Installation

1. Install Fabric Loader for Minecraft 26.3.
2. Add Fabric API and BuildPrint to your Minecraft `mods` folder.
3. Copy `buildpilot-1.0.0.jar` into the same folder.
4. Launch Minecraft with your Fabric 26.3 profile.

## Getting started

1. Open your world or server and load the schematic in BuildPrint.
2. Keep BuildPrint's Excavator feature turned off.
3. Bring the blocks required by the schematic and suitable tools. Dirt, cobblestone, cobbled deepslate, or netherrack can be used for temporary pillars.
4. Stand near the schematic and make sure you have enough food and health. Run `/buildpilot start`, or press **O** and select **Start** in the control screen.

BuildPilot searches within 20 blocks horizontally and 8 blocks vertically from the player, using the same nearby-work selection and priority rules as BuildPilot 26.3. The search and route planning run in small steps across game ticks to reduce frame spikes, and the next nearby-work scan can run while the current task is underway. It walks to reachable work, places available blocks, and removes blocks that need to be cleared when breaking is enabled.

## Controls

Open the control screen with **O** or `/buildpilot gui`.

- **Start / Stop** — start or stop BuildPilot.
- **Placing** — allow schematic blocks to be placed.
- **Breaking** — allow extra or incorrect blocks to be removed.
- **Break blocks in the way** — allow safe obstacles to be mined when no clear route is available. This also requires Breaking to be enabled.
- **Food stop / Health stop** — set the minimum food and health levels.
- **Keep tool durability** — reserve durability on tools instead of using them until they break.

Opening a screen pauses movement and mining. Close it to continue. BuildPilot may briefly wait while it finds an initial target or plans a new route; the work is split into small steps to avoid a long client-thread freeze.

## Commands

Run these commands in chat:

| Command | Description |
|---|---|
| `/buildpilot start` | Start building. |
| `/buildpilot stop` | Stop building. |
| `/buildpilot status` | Show the current status. |
| `/buildpilot gui` | Open the control screen. |
| `/buildpilot food <value>` | Set the minimum food level. |
| `/buildpilot health <value>` | Set the minimum health level. |
| `/buildpilot reserve <value>` | Set the tool-durability reserve. |
| `/buildpilot place true` or `/buildpilot place false` | Enable or disable placing. |
| `/buildpilot break true` or `/buildpilot break false` | Enable or disable breaking. |
| `/buildpilot clearpath true` or `/buildpilot clearpath false` | Enable or disable mining obstacles in the route. |

Settings changed in the control screen or with commands are saved automatically.

## Safety and limitations

- Use BuildPilot only in worlds and on servers where automation is allowed. BuildPilot follows the BuildPrint server rules for placing and breaking.
- Obstacle clearing avoids containers, blocks with block entities, blocks beside fluids, and blocks that the schematic already needs in the correct state. It may still remove ordinary terrain or walls outside the schematic; disable **Break blocks in the way** near areas you want to preserve.
- Temporary pillars use the supported blocks listed above and are removed when BuildPilot descends. Keep enough blocks available for the climb.
- BuildPilot does not eat, restock inventory, bridge gaps, swim across water, or open doors. It may skip work it cannot safely reach or complete.
- It stops when health or food falls below the configured limits, the player dies or leaves the world, required tools are unavailable, the server denies a required BuildPrint action, or no remaining work is reachable nearby.
- In single-player, press **F3 + P** once to keep the game running when its window loses focus.
