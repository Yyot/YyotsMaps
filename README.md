# VoxelRadar 3D — Full Suite (Minecraft 26.4)

A 100% local, client-side **3D isometric minimap + full-screen world map + waypoint & teleportation system** for **Minecraft: Java Edition 26.4 (Fabric)**.

## Features (Xaero's Minimap + World Map Style in 3D)
- **3D Isometric Minimap HUD:** Rotating 3D terrain relief with directional block face shading, live entity/mob/player radar dots, directional waypoint edge indicators, and automatic cave-mode slicing when underground.
- **Full-Screen 3D World Map (`M`):** Interactive pan (`drag`), zoom (`scroll`), 3D rotation (`right-drag`), double-click teleport, right-click waypoint creation, pin visibility toggle, and cursor-coordinate copy.
- **Explorer Tools:** In-client structure and biome finder buttons for villages, strongholds, ancient cities, trial chambers, bastions, fortresses, End cities, rare biomes, and more. Searches use the active world's vanilla `/locate` command, so they respect datapacks and server permissions.
- **Live Client Integration:** Player marker and live coordinates on the map, with map pins synchronized to the existing per-world waypoint store.
- **Local-First Design:** Explored terrain and waypoint data remain on the player's machine; no external map account or website is required.
- **Persistent World Exploration Cache:** Saves explored 3D height & map color data per world/server into `.minecraft/config/voxelradar3d/cache/` so your explored map stays saved across sessions.
- **Waypoints & One-Click Teleport (`B` / `U`):** Create color-coded waypoints per dimension, toggle visibility, edit/delete waypoints, and teleport directly via `/tp` (or server `/tpa` / custom command format).
- **Automatic Death Waypoints:** Automatically records a red `[Death]` waypoint whenever you die.

## Explorer Tools

Open the full-screen map with `M`, then select **Find**. Choose a structure or biome to send the corresponding `/locate` query. The server must allow the command; in singleplayer, cheats/permissions may be required. Search results are returned by Minecraft in chat. This is a command-backed finder, not a seed-prediction engine: it works with custom datapacks and does not claim to predict hidden multiplayer seeds.

## Default Keybinds
| Key | Action |
| :--- | :--- |
| **`M`** | Open Full-Screen 3D World Map |
| **`B`** | Quick-Create Waypoint at Current Position |
| **`U`** | Open Waypoint Manager & Teleport Menu |
| **`Z`** | Cycle Minimap Zoom Level |
| **`C`** | Toggle Cave Mode (Auto / Forced On / Off) |

## Build & Run
1. Install Java 25 and Gradle 9.8.0. Generate the project wrapper once, then build with it:
   ```bash
   gradle wrapper --gradle-version 9.8.0
   ./gradlew clean build
   ```
2. Push to GitHub to let **GitHub Actions** generate the wrapper and compile the `.jar` automatically.
2. Drop `build/libs/voxelradar-3d-26.4-0.2.0.jar` + **Fabric API `0.169.4+26.4`** into `.minecraft/mods`.
