# VoxelRadar 3D — Full Suite (Minecraft 26.4)

A 100% local, client-side **3D isometric minimap + full-screen world map + waypoint & teleportation system** for **Minecraft: Java Edition 26.4 (Fabric)**.

## Features (Xaero's Minimap + World Map Style in 3D)
- **3D Isometric Minimap HUD:** Rotating 3D terrain relief with directional block face shading, live entity/mob/player radar dots, directional waypoint edge indicators, and automatic cave-mode slicing when underground.
- **Full-Screen 3D World Map (`M`):** Interactive pan (`drag`), zoom (`scroll`), 3D rotation (`right-drag`), double-click teleport, right-click waypoint creation, pin visibility toggle, and cursor-coordinate copy.
- **Dimension Browser:** Switch the map between Overworld, Nether, and End caches. Each dimension keeps its own explored map and waypoint layer. Teleport actions remain limited to the player's current dimension.
- **Biome Overlay:** Cached columns retain their biome identifier; toggle biome-based colors in the full-screen map.
- **Height Slice:** Filter cached map columns around a selectable Y level in 16-block increments.
- **Map Sharing:** Export the selected dimension to a `.vrmap` file and import the newest exported map snapshot.
- **Local Anvil Import:** In singleplayer, read existing `.mca` region files from the active save and import surface heightmaps plus biome identifiers, including chunks the player has not visited in this session. This is read-only and does not modify save files.
- **5×5 Slime Cluster Search:** Scan a 97×97 chunk-origin window around the player, collapse duplicate 5×5 patterns, rank the strongest arrangements, and report the best pattern and its center coordinates.
- **Seed-Predicted Slime Overlay:** Java slime-chunk prediction from the integrated singleplayer world seed, drawn independently of explored terrain.
- **Explorer Tools:** In-client structure and biome finder buttons for villages, strongholds, ancient cities, trial chambers, bastions, fortresses, End cities, rare biomes, and more. Searches use the active world's vanilla `/locate` command, so they respect datapacks and server permissions.
- **Live Client Integration:** Player marker and live coordinates on the map, with map pins synchronized to the existing per-world waypoint store.
- **Local-First Design:** Explored terrain and waypoint data remain on the player's machine; no external map account or website is required.
- **Persistent World Exploration Cache:** Saves explored 3D height & map color data per world/server into `.minecraft/config/voxelradar3d/cache/` so your explored map stays saved across sessions.
- **Waypoints & One-Click Teleport (`B` / `U`):** Create color-coded waypoints per dimension, toggle visibility, edit/delete waypoints, and teleport directly via `/tp` (or server `/tpa` / custom command format).
- **Automatic Death Waypoints:** Automatically records a red `[Death]` waypoint whenever you die.

## Explorer Tools

Open the full-screen map with `M`, then select **Find**. Choose a structure or biome to send the corresponding `/locate` query. The server must allow the command; in singleplayer, cheats/permissions may be required. Search results are returned by Minecraft in chat. This is a command-backed finder, not a complete seed-prediction engine: it works with custom datapacks and does not claim to predict hidden multiplayer seeds. The slime overlay is a separate seed-based feature and currently requires the integrated singleplayer seed.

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


## Mapping modes and current scope

VoxelRadar keeps a local explored-terrain cache from chunks available to the client, so it can map multiplayer worlds without knowing their seed. The cache is populated as chunks are loaded around the player and persists locally per server/world and dimension. This does not reveal chunks a multiplayer server has never sent to the client. The cache now stores biome identifiers as well as surface color/height, supports a biome-color overlay and an adjustable height slice, and can export/import `.vrmap` snapshots. Exported maps are written to `voxelradar-exports` in the Minecraft game directory; Import Latest reads the newest `.vrmap` in that folder into the currently selected dimension. Singleplayer slime prediction is a separate seed-based layer. Full seed-generated terrain/biome/structure prediction and a complete 454-pattern global slime catalog remain future work—not features claimed as complete. Local Anvil import reads stored surface heightmaps and a representative biome palette per chunk; it does not reconstruct block-by-block terrain, cave layers, or chunks that were never generated and saved. Unsupported Anvil compression formats are skipped safely.


### Manual seed fallback

When VoxelRadar cannot read a seed automatically (such as on a multiplayer server), clicking the Slime overlay creates `config/voxelradar3d/manual-seed.txt` and copies its path to the clipboard. Put the numeric world seed in that file and save it. Automatic integrated-server seed detection takes precedence over the manual value.
