# BuildPilot

A client-side Fabric mod that walks, builds and breaks along a [BuildPrint](#requirements) schematic, and keeps you fed and defended while it works.

## Features

- **Building:** places missing blocks, corrects wrong ones and clears extras.
- **Movement:** finds its own way, using temporary pillars, bridges and stairs that it removes afterwards.
- **Mob defense:** melee, shield, totem and ranged weapons against hostile mobs.
- **Auto eat:** food when hungry, golden apples when health is low.
- **Restocking:** blocks and food from chests you mark.
- **In-game settings:** saved between sessions.
- **Deterministic work order:** stable priority and coordinate tie-breaking; no randomized block selection.
- **Lag-conscious planning:** schematic scans and BuildPilot's building-path searches are spread across client ticks.

## Requirements

| Component | Version |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | 0.19.5 or newer |
| Java | 25 |
| Fabric API | build for 26.3 |
| BuildPrint | build for 26.3 |

## Installation

Put the BuildPilot, Fabric API and BuildPrint jars in your `mods` folder.

## Quick start

1. In **Controls**, set Attack, Use and Sneak to **Hold**.
2. In BuildPrint, load and place a schematic. Leave BuildPrint's Excavator **off**.
3. Stand near the build with blocks, tools and food in your inventory.
4. Press **O** and choose **Start**, or run `/buildpilot start`.

BuildPilot works in Survival mode. Opening a menu pauses it. Do not move the mouse while it is using your inventory.

In singleplayer, press **F3+P** once so the game keeps running when the window loses focus.

## Controls

| Action | Default key |
|---|---|
| Open menu | O |
| Start / stop | Unbound |

## Commands

All commands start with `/buildpilot`.

| Command | Purpose |
|---|---|
| `start`, `stop`, `status`, `gui` | Control the mod |
| `place <true\|false>` | Place blocks |
| `break <true\|false>` | Break blocks |
| `hand <true\|false>` | Place simple blocks by clicking them into position |
| `defense <true\|false>` | Mob defense |
| `autoeat <true\|false>` | Auto eat |
| `chest` | Mark or unmark the chest you are looking at |
| `food <0-100>` | Hunger level at which to stop when out of food |
| `health <0-100>` | Health level at which to stop or recover |
| `reserve <0-100>` | Durability to keep on tools and weapons |
| `speed <60-720>` | Fastest head turn, in degrees per second |

## Configuration

Use the in-game menu. Settings are stored in `config/buildpilot.json`. Health is counted in half hearts (20 is full).

### General

| Setting | Default |
|---|---|
| Placing / Breaking | On |
| By hand | On |
| Scaffold | On |
| Temp blocks | Dirt, cobblestone, cobbled deepslate, netherrack |
| Max temporary blocks per route | 32 |
| Food stop | 8 |
| Health stop | 10 |
| Tool durability reserve | 5 |
| Turn speed | 300 |

### Defense

| Setting | Default |
|---|---|
| Mob defense, shield, totem, ranged, chase | On |
| Throw tridents | Off |
| Use inventory items | On |
| Totem replaces shield at health | 8 |
| Detection range (4–16 blocks) | 10 |

### Food

| Setting | Default |
|---|---|
| Auto eat, golden apples, take from inventory | On |
| Enchanted golden apples | Off |
| Eat at hunger | 14 |
| Golden apple at health | 10 |

### More

| Setting | Default |
|---|---|
| Swimming, doors, restock, spears, flee | On |
| Flee at health | 6 |
| Search range, wide / high | 20 / 8 blocks (up to 32 / 16) |
| Break next to water | Off |
| Break containers (contents spill) | Off |

## Performance and progress

BuildPilot does not scan an entire schematic or finish a large route search in one client tick. It limits schematic scanning to about 1.5 ms (and at most 768 cells) per tick, and expands at most 128 building-pathfinding nodes per tick. BuildPrint API reflection lookups are cached, and the scanner reuses its block-position cursor to reduce allocation and garbage-collection pressure.

The status field reports `Scanning build: ...%`, `Finding path...`, or the current `Breaking` / `Placing` coordinates. This incremental approach can add a short planning delay before the next action, but avoids large single-tick CPU spikes. Actual block-breaking speed is still governed by Minecraft's normal mining rules and the server/world tick rate; a server with poor TPS or network delay can still slow the visible result.

## Behaviour

### Movement and cleanup

- Swims on the surface and wades. Opens wooden doors and fence gates, and leaves them open.
- Temporary blocks are remembered. A later run removes any left behind once they are in range.

### Restocking

- Mark chests, barrels or shulker boxes with `/buildpilot chest` or the **More...** menu.
- Only marked containers within 64 blocks are opened.
- When blocks or food run out, takes up to 4 stacks, walks back and carries on.

### Building

- Clicks only when the crosshair is on the intended block face.
- With **By hand** on, stairs, doors and other oriented blocks are still placed by BuildPrint's printer.
- A block with no neighbour to click waits until one exists.

### Mob defense

- A visible hostile mob in range pauses building until it is dealt with.
- Uses hotbar melee weapons first. Crossbows and bows are used beyond 5 blocks and need arrows.
- Uses a totem when there is no shield or health is low.
- Never targets players, name-tagged mobs, wardens, withers or the ender dragon.
- Endermen, piglins, zombified piglins and spiders are left alone until they attack.
- A mob it cannot get closer to is ignored for 30 seconds.
- Runs from mobs at health 6 or lower, if there is a safe way out.
- Uses a spear only when there is no other melee weapon.

### Auto eat

- Also eats when hurt and too hungry to regenerate.
- Plain food waits until a fight ends, unless you are starving. Golden apples do not wait.
- Skips food that poisons, causes hunger or teleports, and suspicious stew.

### When it stops

- No food left while hungry, or low health that cannot be recovered
- Death or leaving the world
- Missing blocks or usable tools
- A BuildPrint server rule forbids placing or breaking
- Nothing reachable is left

Food and health stops are held back during a fight.

## Limitations

- No diving, ladders or boats. Iron doors stay shut.
- Restocks blocks and food only, not tools, arrows or totems.
- Never breaks blocks next to lava.
- Skips waterlogged blocks.
- Leftover temporary blocks are removed only while breaking is on and they can be reached.

## Building from source

Requires JDK 25 and Gradle 9.9.4.

```bash
gradle build
```

The jar is written to `build/libs/buildpilot-1.3.1.jar`.

The included GitHub Actions workflow builds every push and pull request. Pushing a `v*` tag also publishes a release.

## Fair use

BuildPilot makes no attempt to evade anticheat. Use it only where automation is allowed; many servers ban automated building and combat.
