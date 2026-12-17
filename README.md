# VoxelRadar 3D — Full Suite (Minecraft 26.4)

A 100% local, client-side **3D isometric minimap + full-screen world map + waypoint & teleportation system** for **Minecraft: Java Edition 26.4 (Fabric)**.

## Features (Xaero's Minimap + World Map Style in 3D)
- **3D Isometric Minimap HUD:** Rotating 3D terrain relief with directional block face shading, live entity/mob/player radar dots, directional waypoint edge indicators, and automatic cave-mode slicing when underground.
- **Full-Screen World Map (`M`):** Interactive 3D isometric and flat top-down modes, pan, zoom, rotation in 3D mode, double-click teleport, right-click waypoint creation, and cursor-coordinate copy. Flat mode draws cached 256×256-block regions as GPU-backed image tiles.
- **Tabbed Side Panel:** Map, Layers, and Data tabs keep controls inside a compact side panel instead of spreading fixed-position buttons across the screen.
- **Region Cache & Background Saving:** Explored map data is indexed by 256×256-block regions. Only changed regions are written asynchronously; existing whole-dimension cache files are read and migrated region-by-region.
- **Minimap Settings:** Change size, screen corner, square/circle shape, north lock, and player/hostile/passive radar filters.
- **Dimension Browser:** Switch the map between Overworld, Nether, and End caches. Each dimension keeps its own explored map and waypoint layer. Teleport actions remain limited to the player's current dimension.
- **Biome Overlay:** Cached columns retain their biome identifier; toggle biome-based colors in the full-screen map.
- **Height Slice:** Filter cached map columns around a selectable Y level in 16-block increments.
- **Map Sharing:** Export the selected dimension to a `.vrmap` file and import the newest exported map snapshot.
- **Local Anvil Import:** In singleplayer, read existing `.mca` region files from the active save and import surface heightmaps plus biome identifiers, including chunks the player has not visited in this session. This is read-only and does not modify save files.
- **5×5 Slime Cluster Search:** Search a 513×513 chunk-origin area around the player in the background, collapse duplicate patterns, rank results, and save a per-world CSV catalog.
- **Seed-Predicted Slime Overlay:** Java slime-chunk prediction from the active preview seed (manual override first, integrated-world seed otherwise), drawn independently of explored terrain.
- **Explorer Tools:** Existing structure/biome `/locate` tools remain available. Seed placement candidates are generated locally and added as waypoint icons; the server's `/locate` command is not used for those candidates.
- **Seed-Isolated Terrain Preview:** Captures the selected dimension's immutable generator/registry inputs on the server thread, then samples base terrain for a fresh preview seed on the bounded worker pool without requesting, loading, modifying, or saving live chunks. A per-world numeric override can preview a different seed.
- **Seed Biome Overlay:** Uses a fresh climate sampler and the dimension's `BiomeSource` to sample surface biomes for the selected preview seed, including unvisited coordinates, then caches the resulting map patches.
- **Seed Structure Candidates:** Scans registered structure placements against a seed-specific placement state and adds candidate locations as waypoint overlays. These are placement candidates, not proof that a structure start passes every local biome/start check.
- **Live Client Integration:** Player marker and live coordinates on the map, with map pins synchronized to the existing per-world waypoint store.
- **Local-First Design:** Explored terrain and waypoint data remain on the player's machine; no external map account or website is required.
- **Persistent World Exploration Cache:** Saves explored 3D height & map color data per world/server into `.minecraft/config/voxelradar3d/cache/` so your explored map stays saved across sessions. Detail meshes have independent far/mid/near LOD caches; section meshing and CPU texture rasterization run off-thread, while texture registration stays on the client thread.
- **Waypoints & One-Click Teleport (`B` / `U`):** Create color-coded, grouped waypoints per dimension, edit/delete/share them through chat, and teleport directly via `/tp` (or server `/tpa` / custom command format). Nearby waypoints show refreshed in-world particle beams.
- **Automatic Death Waypoints:** Automatically records a red `[Death]` waypoint whenever you die.

## Explorer Tools

Open the full-screen map with `M`, then select **Find**. Choose a structure or biome to send the corresponding `/locate` query. The server must allow the command; in singleplayer, cheats/permissions may be required. Search results are returned by Minecraft in chat. This is a command-backed finder, not a complete seed-prediction engine: it works with custom datapacks and does not claim to predict hidden multiplayer seeds. The slime overlay and seed-preview tools can use a numeric manual override; blank/comment-only override files fall back to the integrated singleplayer seed. Seed generation still requires the selected dimension's generator/registry context from an open matching singleplayer world.

## Default Keybinds
| Key | Action |
| :--- | :--- |
| **`M`** | Open Full-Screen 3D World Map; while open, toggle detached free-fly camera |
| **`B`** | Quick-Create Waypoint at Current Position |
| **`U`** | Open Waypoint Manager & Teleport Menu |
| **`Z`** | Cycle Minimap Zoom Level |
| **`C`** | Toggle Cave Mode (Auto / Forced On / Off) |

### Detached map camera

Open the full-screen map with `M`, then press `M` again to detach or reattach the map camera. While detached, use `W/A/S/D` to fly, `Space` / `Left Shift` to move vertically, right-mouse drag to look around, and the scroll wheel to zoom. Press `Escape` to reattach. This camera moves only the map viewport; it does not move or rotate the player or replace Minecraft's first-person camera.

## Build & Run
1. Install Java 25 and Gradle 9.8.0. Generate the project wrapper once, then build with it:
   ```bash
   gradle wrapper --gradle-version 9.8.0
   ./gradlew clean build
   ```
2. Push to GitHub to let **GitHub Actions** generate the wrapper and compile the `.jar` automatically.
2. Drop `build/libs/voxelradar-3d-26.4-0.2.0.jar` + **Fabric API `0.169.4+26.4`** into `.minecraft/mods`.


## Mapping modes and current scope

VoxelRadar keeps a local explored-terrain cache from chunks available to the client, so it can map multiplayer worlds without knowing their seed. The cache is populated as chunks are loaded around the player and persists locally per server/world and dimension. This does not reveal chunks a multiplayer server has never sent to the client. The cache stores biome identifiers as well as surface color/height, supports biome-color and height-slice overlays, and can export/import `.vrmap` snapshots. It uses per-region files and background writes. The flat top-down view uses cached GPU images. The 3D explorer builds separate far/mid/near section-mesh tiers; near-range sections capture vanilla baked block-model geometry using the exact captured blockstate properties, while the section image is CPU-composited asynchronously and uploaded to a dedicated offscreen GPU texture target. The near-model pass currently uses deterministic material fallback colors rather than sampling the live atlas texels, and this is not yet a full GPU perspective/depth mesh renderer. Exported maps are written to `voxelradar-exports` in the Minecraft game directory; Import Latest reads the newest `.vrmap` in that folder into the currently selected dimension. Seed previews clone the selected dimension's generator through its registry-aware codec using the running singleplayer server's saved `LevelStem` settings; preview generation no longer needs a `ServerLevel`, live `ChunkSource`, or loaded chunks. Bounded preview-only `ProtoChunk`s are generated with vanilla terrain generation, validated `StructureStart`s and pieces, and the biome-decoration feature graph. Biome-source samples are cached as map overlay patches, and validated structure/piece bounds are drawn as overlays and waypoint pins. This remains a bounded preview, not a complete replacement for vanilla chunk generation: features that require full server services may be skipped, and exact lighting, entity spawning, ticking, and every cave/carver/datapack edge case are not reconstructed. The preview still needs the running singleplayer server's loaded worldgen registries and datapack configuration; it is not yet a title-screen standalone generator. Local Anvil import reads stored surface heightmaps and a representative biome palette per chunk; it does not reconstruct block-by-block terrain, cave layers, or chunks that were never generated and saved. Unsupported Anvil compression formats are skipped safely.


### Manual seed fallback

When VoxelRadar cannot read a seed automatically (such as on a multiplayer server), clicking a seed-powered tool creates a separate file under `config/voxelradar3d/seeds/` for the current singleplayer save or configured multiplayer server entry and copies its path to the clipboard. Put the numeric world seed in that file and save it. For seed preview, biome/structure overlays, and slime overlays, a numeric manual value takes precedence over the integrated-world seed; a blank/comment-only file falls back to the integrated-world seed. Slime search catalogs are stored separately under `config/voxelradar3d/slime-results/`.
