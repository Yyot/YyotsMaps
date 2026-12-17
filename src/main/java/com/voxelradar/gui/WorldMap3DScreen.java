package com.voxelradar.gui;

import com.voxelradar.map.CachedColumn;
import com.voxelradar.map.AnvilRegionReader;
import com.voxelradar.map.MapRegionTextureCache;
import com.voxelradar.gui.MinimapSettingsScreen;
import com.voxelradar.map.WorldCacheManager;
import com.voxelradar.map.WorldExplorerSampler;
import com.voxelradar.map.WorldExplorerMeshCache;
import com.voxelradar.render.WorldExplorerMeshTextureCache;
import net.minecraft.client.multiplayer.ClientLevel;
import com.voxelradar.seed.SeedWorldInfo;
import com.voxelradar.seed.SlimeChunkFinder;
import com.voxelradar.seed.SlimeClusterFinder;
import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.client.input.MouseButtonEvent;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.OptionalLong;

public class WorldMap3DScreen extends Screen {

    private final WorldCacheManager cacheManager;
    private final WaypointManager waypointManager;

    private double cameraX;
    private double cameraY = 64.0;
    private double cameraZ;
    private float rotationDeg = 45.0f;
    private float zoom = 4.5f;
    private final MapCamera mapCamera = new MapCamera();
    private boolean detachedCamera;
    private boolean flatTopDownBeforeCamera = true;
    private boolean cameraForward, cameraBackward, cameraLeft, cameraRight, cameraUp, cameraDown;
    private long lastCameraTickNanos;

    private int hoveredWorldX = 0;
    private int hoveredWorldY = 64;
    private int hoveredWorldZ = 0;
    private long lastClickTime = 0;
    private boolean showWaypoints = true;
    private boolean showSlimeChunks = false;
    private long activeSlimeSeed = 0L;
    private String hoveredBiome = "unknown";
    private boolean showBiomeOverlay = false;
    private boolean heightSliceEnabled = false;
    private int heightSliceY = 64;
    private String selectedDimension = "minecraft:overworld";
    private static final String[] DIMENSIONS = {"minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"};
    private int dimensionIndex = 0;
    private boolean flatTopDown = true;
    private int activeTab = 0;
    private boolean showLiveBlocks = true;
    private boolean showSpawnerMarkers = true;
    private int detailDepth = 64;
    private WorldExplorerSampler.Snapshot detailSnapshot;
    private long detailSnapshotAt;
    private int detailCenterX = Integer.MIN_VALUE;
    private int detailCenterZ = Integer.MIN_VALUE;
    private int detailCutY = Integer.MIN_VALUE;
    private String hoveredBlockId = "unknown";
    private boolean seedPreviewActive = false;
    private String seedPreviewDimension = "";
    private record DetailSection(WorldExplorerMeshCache.SectionKey key, WorldExplorerMeshCache.Mesh mesh,
                                 int centerX, int centerY, int centerZ) {}
    private List<DetailSection> detailSections = List.of();
    private int detailMeshLod = 0;
    private long detailMeshRequestId = 0L;
    private long seedPreviewRequestId = 0L;

    public WorldMap3DScreen(WorldCacheManager cacheManager, WaypointManager waypointManager) {
        super(Component.literal("VoxelRadar 3D World Map"));
        this.cacheManager = cacheManager;
        this.waypointManager = waypointManager;
    }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            this.cameraX = mc.player.getX();
            this.cameraY = mc.player.getY();
            this.cameraZ = mc.player.getZ();
            mapCamera.setPosition(cameraX, cameraY, cameraZ);
            mapCamera.setRotation(rotationDeg, -35.0f);
            String current = mc.level == null ? "minecraft:overworld" : mc.level.dimension().identifier().toString();
            for (int i = 0; i < DIMENSIONS.length; i++) if (DIMENSIONS[i].equals(current)) dimensionIndex = i;
            selectedDimension = current;
        }

        this.addRenderableWidget(Button.builder(Component.literal("Map"), btn -> {
            activeTab = 0;
            rebuildWidgets();
        }).bounds(12, 12, 52, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Layers"), btn -> {
            activeTab = 1;
            rebuildWidgets();
        }).bounds(68, 12, 52, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Data"), btn -> {
            activeTab = 2;
            rebuildWidgets();
        }).bounds(124, 12, 52, 20).build());

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Waypoints (U)"), btn -> {
            mc.setScreenAndShow(new WaypointManagerScreen(waypointManager, this));
        }).bounds(12, 40, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Center Player"), btn -> {
            if (mc.player != null) {
                this.cameraX = mc.player.getX();
                this.cameraZ = mc.player.getZ();
            }
        }).bounds(12, 64, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("TP Here (T)"), btn -> {
            if (mc.player != null && !selectedDimension.equals(mc.level.dimension().identifier().toString())) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Teleporting across dimensions is not supported by this map action."));
                return;
            }
            if (mc.player != null) {
                waypointManager.teleportTo(mc.player, hoveredWorldX, hoveredWorldY + 1, hoveredWorldZ);
                this.onClose();
            }
        }).bounds(12, 88, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("+ Waypoint Here"), btn -> {
            if (mc.level != null) {
                String dim = selectedDimension;
                int idx = waypointManager.getWaypointsForDimension(dim).size() + 1;
                waypointManager.addWaypoint(new Waypoint(
                        "Map Pin #" + idx, hoveredWorldX, hoveredWorldY + 1, hoveredWorldZ,
                        WaypointManager.pickColor(idx), dim, true
                ));
            }
        }).bounds(12, 112, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Find"), btn ->
                mc.setScreenAndShow(new ExplorerToolsScreen(this)))
                .bounds(12, 136, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Pins: ON"), btn -> {
            showWaypoints = !showWaypoints;
            btn.setMessage(Component.literal(showWaypoints ? "Pins: ON" : "Pins: OFF"));
        }).bounds(12, 160, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Copy Coords"), btn -> {
            mc.keyboardHandler.setClipboard(hoveredWorldX + " " + (hoveredWorldY + 1) + " " + hoveredWorldZ);
            if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Cursor coordinates copied"));
        }).bounds(12, 184, 166, 20).build());
        }

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Dimension: " + dimensionLabel(selectedDimension)), btn -> {
            dimensionIndex = (dimensionIndex + 1) % DIMENSIONS.length;
            selectedDimension = DIMENSIONS[dimensionIndex];
            btn.setMessage(Component.literal("Dimension: " + dimensionLabel(selectedDimension)));
            showSlimeChunks = false;
            seedPreviewActive = false;
            detailSnapshot = null;
            detailSections = List.of();
        }).bounds(12, 208, 166, 20).build());
        }

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Biomes: OFF"), btn -> {
            showBiomeOverlay = !showBiomeOverlay;
            btn.setMessage(Component.literal(showBiomeOverlay ? "Biomes: ON" : "Biomes: OFF"));
        }).bounds(12, 40, 166, 20).build());
        }

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Height: OFF"), btn -> {
            heightSliceEnabled = !heightSliceEnabled;
            if (mc.player != null) heightSliceY = mc.player.getBlockY();
            btn.setMessage(Component.literal(heightSliceEnabled ? "Height: " + heightSliceY : "Height: OFF"));
        }).bounds(12, 64, 166, 20).build());
        }

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Y -16"), btn -> {
            heightSliceY -= 16;
            heightSliceEnabled = true;
        }).bounds(12, 88, 166, 20).build());
        }
        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Y +16"), btn -> {
            heightSliceY += 16;
            heightSliceEnabled = true;
        }).bounds(12, 112, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Export Map"), btn -> {
            try {
                var file = cacheManager.exportCurrentDimension(selectedDimension);
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Exported map: " + file.getFileName()));
            } catch (Exception ex) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Export failed: " + ex.getMessage()));
            }
        }).bounds(12, 40, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Import Latest"), btn -> {
            try {
                int count = cacheManager.importLatestExport(selectedDimension);
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Imported " + count + " map columns."));
            } catch (Exception ex) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Import failed: " + ex.getMessage()));
            }
        }).bounds(12, 64, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Import Local Save"), btn -> {
            var regionDirectory = SeedWorldInfo.getRegionDirectory(selectedDimension);
            if (regionDirectory.isEmpty()) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Local Anvil import requires the matching singleplayer world to be open."));
                return;
            }
            String importDimension = selectedDimension;
            var importPath = regionDirectory.get();
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Reading local region files in the background..."));
            java.util.concurrent.CompletableFuture
                    .supplyAsync(() -> {
                        try {
                            return cacheManager.importLocalAnvilSave(importDimension, importPath);
                        } catch (Exception ex) {
                            throw new java.util.concurrent.CompletionException(ex);
                        }
                    })
                    .whenComplete((count, error) -> mc.execute(() -> {
                        if (mc.player == null) return;
                        if (error != null) {
                            Throwable cause = error.getCause() == null ? error : error.getCause();
                            mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Local save import failed: " + cause.getMessage()));
                        } else {
                            mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Imported " + count
                                    + " surface columns from local region files. Biome colors are approximate."));
                        }
                    }));
        }).bounds(12, 88, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Seed 3D Terrain Preview"), btn -> {
            var server = mc.getSingleplayerServer();
            if (server == null || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Native seed terrain preview requires the matching singleplayer world."));
                return;
            }
            String dimension = selectedDimension;
            int originX = mc.player.getBlockX();
            int originY = mc.player.getBlockY();
            int originZ = mc.player.getBlockZ();
            var key = switch (dimension) {
                case "minecraft:the_nether" -> Level.NETHER;
                case "minecraft:the_end" -> Level.END;
                default -> Level.OVERWORLD;
            };
            var seed = SeedWorldInfo.getPreviewSeed();
            if (seed.isEmpty()) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] No world seed is available. Add it to config/voxelradar3d/seeds/<world>.txt to preview it."));
                return;
            }
            long previewSeed = seed.getAsLong();
            long requestId = ++seedPreviewRequestId;
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Building an isolated seed/dimension preview (no live chunks will be touched)..."));
            server.execute(() -> {
                try {
                    var level = server.getLevel(key);
                    if (level == null) throw new IllegalStateException("Dimension is not available");
                    var context = com.voxelradar.seed.SeedTerrainSampler.captureContext(level);
                    com.voxelradar.map.PreviewGenerationEngine.submit(() ->
                            com.voxelradar.seed.SeedTerrainSampler.sampleBaseTerrain(
                                    context, previewSeed, originX, originZ, 24, originY + 48, 96, 2))
                            .whenComplete((preview, error) -> mc.execute(() -> {
                                if (requestId != seedPreviewRequestId || mc.gui.screen() != this) return;
                                if (error != null) {
                                    Throwable cause = error.getCause() == null ? error : error.getCause();
                                    if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                            "§c[VoxelRadar] Isolated seed preview failed: " + cause.getMessage()));
                                    return;
                                }
                                List<WorldExplorerSampler.BlockColumn> display = new ArrayList<>(preview.blocks().size());
                                for (var block : preview.blocks()) {
                                    String path = block.blockId().substring(block.blockId().indexOf(':') + 1);
                                    display.add(new WorldExplorerSampler.BlockColumn(block.x(), block.y(), block.z(),
                                            block.color(), block.blockId(), block.stateKey(), path.contains("leaves"),
                                            path.contains("log") || path.contains("stem"), path.contains("water")));
                                }
                                var snapshot = new WorldExplorerSampler.Snapshot(display, List.of(),
                                        preview.sampledColumns(), 0, preview.minY(), preview.maxY());
                                detailSnapshot = snapshot;
                                detailSnapshotAt = System.nanoTime();
                                detailMeshLod = desiredDetailLod();
                                detailSections = buildDetailSections(snapshot, dimension, detailMeshLod);
                                detailCenterX = originX;
                                detailCenterZ = originZ;
                                detailCutY = originY + 48;
                                detailDepth = 96;
                                seedPreviewActive = true;
                                seedPreviewDimension = dimension;
                                showLiveBlocks = true;
                                flatTopDown = false;
                                zoom = Math.max(zoom, 7.0f);
                                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Generated "
                                        + snapshot.columns().size() + " base-terrain blocks from seed " + preview.seed()
                                        + ". Surface decoration, caves, and structures are separate generation stages."));
                            }));
                } catch (Exception ex) {
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                "§c[VoxelRadar] Seed terrain preview failed: " + ex.getMessage()));
                    });
                }
            });
        }).bounds(12, 184, 166, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Inspect Saved Region"), btn -> {
            if (mc.player == null) return;
            var directory = SeedWorldInfo.getRegionDirectory(selectedDimension);
            if (directory.isEmpty()) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Open the matching singleplayer save to inspect its Anvil data."));
                return;
            }
            int x = mc.player.getBlockX(), y = mc.player.getBlockY(), z = mc.player.getBlockZ();
            String dimension = selectedDimension;
            var bounds = new AnvilRegionReader.BlockBounds(x - 24, y - 64, z - 24, x + 24, y + 48, z + 24);
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Loading exact saved blocks and spawner data into the 3D explorer..."));
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    List<AnvilRegionReader.DetailedChunk> chunks = new ArrayList<>();
                    int minRegionX = Math.floorDiv(bounds.minX(), 512);
                    int maxRegionX = Math.floorDiv(bounds.maxX(), 512);
                    int minRegionZ = Math.floorDiv(bounds.minZ(), 512);
                    int maxRegionZ = Math.floorDiv(bounds.maxZ(), 512);
                    for (int rx = minRegionX; rx <= maxRegionX; rx++) {
                        for (int rz = minRegionZ; rz <= maxRegionZ; rz++) {
                            var regionFile = directory.get().resolve("r." + rx + "." + rz + ".mca");
                            if (java.nio.file.Files.isRegularFile(regionFile))
                                chunks.addAll(AnvilRegionReader.readDetailedRegion(regionFile, bounds));
                        }
                    }
                    List<WorldExplorerSampler.BlockColumn> display = new ArrayList<>();
                    List<WorldExplorerSampler.Spawner> poi = new ArrayList<>();
                    java.util.Set<String> blockTypes = new java.util.TreeSet<>();
                    for (var chunk : chunks) {
                        for (var block : chunk.blocks()) {
                            String path = block.blockId().substring(block.blockId().indexOf(':') + 1);
                            display.add(new WorldExplorerSampler.BlockColumn(block.x(), block.y(), block.z(),
                                    savedBlockColor(block.blockId()), block.blockId(),
                                    path.contains("leaves"), path.contains("log") || path.contains("stem"),
                                    path.contains("water")));
                            if (blockTypes.size() < 32) blockTypes.add(block.blockId());
                        }
                        for (var entity : chunk.blockEntities()) {
                            if (entity.type().contains("spawner")) {
                                poi.add(new WorldExplorerSampler.Spawner(entity.x(), entity.y(), entity.z(),
                                        "minecraft:spawner", entity.mobId()));
                            }
                        }
                    }
                    String mobs = poi.isEmpty() ? "none found" : poi.stream().limit(5)
                            .map(p -> p.mobId() + " @ " + p.x() + " " + p.y() + " " + p.z())
                            .collect(java.util.stream.Collectors.joining(" | "));
                    String types = String.join(", ", blockTypes.stream().limit(6).toList());
                    var snapshot = new WorldExplorerSampler.Snapshot(display, poi, display.size(), 0,
                            bounds.minY(), bounds.maxY());
                    return new Object[]{snapshot, mobs, types, dimension, x, z, y};
                } catch (Exception ex) {
                    throw new java.util.concurrent.CompletionException(ex);
                }
            }).whenComplete((result, error) -> mc.execute(() -> {
                if (mc.player == null) return;
                if (error != null) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Saved-region inspection failed: " + cause.getMessage()));
                } else {
                    Object[] values = (Object[]) result;
                    var snapshot = (WorldExplorerSampler.Snapshot) values[0];
                    detailSnapshot = snapshot;
                    detailSnapshotAt = System.nanoTime();
                    detailMeshLod = desiredDetailLod();
                    detailSections = buildDetailSections(snapshot, (String) values[3], detailMeshLod);
                    detailCenterX = (int) values[4];
                    detailCenterZ = (int) values[5];
                    detailCutY = (int) values[6] + 48;
                    detailDepth = 128;
                    seedPreviewActive = true;
                    seedPreviewDimension = (String) values[3];
                    showLiveBlocks = true;
                    flatTopDown = false;
                    zoom = Math.max(zoom, 7.0f);
                    mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Loaded " + snapshot.columns().size()
                            + " exact saved blocks. Types: " + values[2]));
                    mc.player.sendOverlayMessage(Component.literal("§d[VoxelRadar] Saved spawners: " + values[1]));
                }
            }));
        }).bounds(12, 208, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Set Preview Seed"), btn -> {
            try {
                var seedFile = SeedWorldInfo.ensureManualSeedFile();
                mc.keyboardHandler.setClipboard(seedFile.toAbsolutePath().toString());
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                        "§b[VoxelRadar] Copied seed override file path. Put a numeric seed on its first non-comment line; blank/comment-only uses the current world seed."));
            } catch (Exception ex) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                        "§c[VoxelRadar] Could not create the preview seed file: " + ex.getMessage()));
            }
        }).bounds(12, 232, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("5x5 Cluster Search"), btn -> {
            if (!"minecraft:overworld".equals(selectedDimension) || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] 5x5 slime clusters are Overworld-only."));
                return;
            }
            OptionalLong seed = SeedWorldInfo.getPreviewSeed();
            if (seed.isEmpty()) {
                try {
                    var seedFile = SeedWorldInfo.ensureManualSeedFile();
                    mc.keyboardHandler.setClipboard(seedFile.toAbsolutePath().toString());
                    mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Enter the numeric seed in " + seedFile));
                } catch (Exception ex) {
                    mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Could not create this world's seed file."));
                }
                return;
            }
            int chunkX = Math.floorDiv(mc.player.getBlockX(), 16);
            int chunkZ = Math.floorDiv(mc.player.getBlockZ(), 16);
            long worldSeed = seed.getAsLong();
            var catalog = SeedWorldInfo.slimeCatalogFile(worldSeed);
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Searching a 513×513 chunk-origin area in the background..."));
            SlimeClusterFinder.searchAndSave(worldSeed, chunkX, chunkZ, 256, 256, catalog)
                    .whenComplete((clusters, error) -> mc.execute(() -> {
                        if (mc.player == null) return;
                        if (error != null) {
                            mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Slime search failed: " + error.getMessage()));
                            return;
                        }
                        if (clusters.isEmpty()) {
                            mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] No slime patterns found in this search area."));
                            return;
                        }
                        SlimeClusterFinder.Cluster best = clusters.get(0);
                        StringBuilder pattern = new StringBuilder();
                        for (int z = 0; z < 5; z++) {
                            if (z > 0) pattern.append("/");
                            for (int x = 0; x < 5; x++) pattern.append(best.isSlimeAt(x, z) ? "#" : ".");
                        }
                        mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Saved " + clusters.size()
                                + " unique patterns. Best: " + best.slimeCount() + "/25 at "
                                + best.centerBlockX() + ", " + best.centerBlockZ() + " | " + pattern));
                        mc.player.sendOverlayMessage(Component.literal("§7Catalog: " + catalog.getFileName()));
                    }));
        }).bounds(12, 112, 166, 20).build());
        }

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Seed Structures"), btn -> {
            var server = mc.getSingleplayerServer();
            if (server == null || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Native structure prediction requires singleplayer."));
                return;
            }
            String targetDimension = selectedDimension;
            BlockPos origin = mc.player.blockPosition();
            OptionalLong structureSeed = SeedWorldInfo.getPreviewSeed();
            if (structureSeed.isEmpty()) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] No preview seed is available. Set it with the Data tab seed-file button."));
                return;
            }
            long seedValue = structureSeed.getAsLong();
            var dimensionKey = switch (targetDimension) {
                case "minecraft:the_nether" -> Level.NETHER;
                case "minecraft:the_end" -> Level.END;
                default -> Level.OVERWORLD;
            };
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Generating and validating structure starts for seed " + seedValue + "..."));
            server.execute(() -> {
                try {
                    var targetLevel = server.getLevel(dimensionKey);
                    if (targetLevel == null) throw new IllegalStateException("Selected dimension is not available");
                    var context = com.voxelradar.seed.SeedTerrainSampler.captureContext(targetLevel);
                    com.voxelradar.map.PreviewGenerationEngine.submit(() ->
                            com.voxelradar.seed.SeedStructureFinder.findSeedCandidates(
                                    context, seedValue, origin, 48))
                            .whenComplete((preview, error) -> mc.execute(() -> {
                                if (error != null) {
                                    Throwable cause = error.getCause() == null ? error : error.getCause();
                                    if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                            "§c[VoxelRadar] Structure prediction failed: " + cause.getMessage()));
                                    return;
                                }
                                int found = 0;
                                for (var structure : preview.structures()) {
                                    var bounds = structure.bounds();
                                    int index = waypointManager.getWaypointsForDimension(preview.dimension()).size() + 1;
                                    waypointManager.addWaypoint(new Waypoint(structure.label(),
                                            (bounds.minX() + bounds.maxX()) / 2, bounds.minY(),
                                            (bounds.minZ() + bounds.maxZ()) / 2,
                                            WaypointManager.pickColor(index), preview.dimension(),
                                            true, "Validated Seed Structures"));
                                    found++;
                                }
                                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                        "§a[VoxelRadar] Validated " + found + " real structure starts and their pieces for seed "
                                                + seedValue + ". Bounds are drawn on the map."));
                            }));
                } catch (Exception ex) {
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                "§c[VoxelRadar] Structure prediction failed: " + ex.getMessage()));
                    });
                }
            });
        }).bounds(12, 160, 166, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Seed Biomes"), btn -> {
            var server = mc.getSingleplayerServer();
            if (server == null || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Seed biome sampling needs a singleplayer world for its dimension registries."));
                return;
            }
            OptionalLong biomeSeed = SeedWorldInfo.getPreviewSeed();
            if (biomeSeed.isEmpty()) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] No preview seed is available. Set it with the Data tab seed-file button."));
                return;
            }
            int originX = mc.player.getBlockX();
            int originZ = mc.player.getBlockZ();
            String biomeDimension = selectedDimension;
            var dimensionKey = switch (biomeDimension) {
                case "minecraft:the_nether" -> Level.NETHER;
                case "minecraft:the_end" -> Level.END;
                default -> Level.OVERWORLD;
            };
            long seedValue = biomeSeed.getAsLong();
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Sampling biome-source data for seed " + seedValue + "..."));
            server.execute(() -> {
                try {
                    var level = server.getLevel(dimensionKey);
                    if (level == null) throw new IllegalStateException("Selected dimension is not available");
                    var context = com.voxelradar.seed.SeedTerrainSampler.captureContext(level);
                    com.voxelradar.map.PreviewGenerationEngine.submit(() ->
                            com.voxelradar.seed.SeedTerrainSampler.sampleBiomes(
                                    context, seedValue, originX, originZ, 96, 4))
                            .whenComplete((preview, error) -> {
                                if (error != null) {
                                    Throwable cause = error.getCause() == null ? error : error.getCause();
                                    mc.execute(() -> {
                                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                                                "§c[VoxelRadar] Seed biome sampling failed: " + cause.getMessage()));
                                    });
                                    return;
                                }
                                for (var sample : preview.samples()) {
                                    cacheManager.cacheSeedBiomePatch(preview.dimension(),
                                            sample.x(), sample.z(), 4, sample.biome());
                                }
                                cacheManager.saveAll();
                                mc.execute(() -> {
                                    if (mc.player != null && mc.gui.screen() == this) mc.player.sendOverlayMessage(Component.literal(
                                            "§a[VoxelRadar] Sampled " + preview.samples().size()
                                                    + " seeded biome locations in " + preview.dimension()
                                                    + ". This includes unvisited terrain."));
                                });
                            });
                } catch (Exception ex) {
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Seed biome sampling failed: " + ex.getMessage()));
                    });
                }
            });
        }).bounds(12, 136, 166, 20).build());
        }
        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("View: 3D"), btn -> {
            flatTopDown = !flatTopDown;
            btn.setMessage(Component.literal(flatTopDown ? "View: Flat" : "View: 3D"));
        }).bounds(12, 136, 166, 20).build());
        }

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Slime: OFF"), btn -> {
            if (!"minecraft:overworld".equals(selectedDimension)) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Slime chunks are an Overworld-only overlay."));
                return;
            }
            OptionalLong seed = SeedWorldInfo.getPreviewSeed();
            if (seed.isEmpty()) {
                try {
                    var seedFile = SeedWorldInfo.ensureManualSeedFile();
                    mc.keyboardHandler.setClipboard(seedFile.toAbsolutePath().toString());
                    if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(
                            "§e[VoxelRadar] No automatic seed found. Seed-file path copied to clipboard: " + seedFile.getFileName()));
                } catch (Exception ex) {
                    if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Could not create manual seed file."));
                }
                return;
            }
            activeSlimeSeed = seed.getAsLong();
            showSlimeChunks = !showSlimeChunks;
            btn.setMessage(Component.literal(showSlimeChunks ? "Slime: ON" : "Slime: OFF"));
        }).bounds(12, 160, 166, 20).build());
        if (activeTab == 1) {
            this.addRenderableWidget(Button.builder(Component.literal("Minimap Settings"), btn ->
                    mc.setScreenAndShow(new MinimapSettingsScreen(this)))
                    .bounds(12, 184, 166, 20).build());
        }
        if (activeTab == 1) {
            this.addRenderableWidget(Button.builder(Component.literal("Live Blocks: ON"), btn -> {
                showLiveBlocks = !showLiveBlocks;
                btn.setMessage(Component.literal(showLiveBlocks ? "Live Blocks: ON" : "Live Blocks: OFF"));
                detailSnapshot = null;
                seedPreviewActive = false;
            }).bounds(12, 208, 166, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("POIs: ON"), btn -> {
                showSpawnerMarkers = !showSpawnerMarkers;
                btn.setMessage(Component.literal(showSpawnerMarkers ? "Spawners: ON" : "POIs: OFF"));
                detailSnapshot = null;
            }).bounds(12, 232, 166, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("Detail Depth: 64"), btn -> {
                detailDepth = detailDepth == 64 ? 128 : detailDepth == 128 ? 192 : 64;
                btn.setMessage(Component.literal("Detail Depth: " + detailDepth));
                detailSnapshot = null;
            }).bounds(12, 256, 166, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("Cut Y -1"), btn -> {
                heightSliceEnabled = true;
                heightSliceY--;
                detailSnapshot = null;
            }).bounds(12, 280, 80, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("Cut Y +1"), btn -> {
                heightSliceEnabled = true;
                heightSliceY++;
                detailSnapshot = null;
            }).bounds(98, 280, 80, 20).build());
        }

        }
    }

    /**
     * Toggles the map's independent free-fly camera. The player's position,
     * rotation, and vanilla camera are never modified.
     */
    public void toggleDetachedCamera() {
        detachedCamera = !detachedCamera;
        clearCameraInput();
        lastCameraTickNanos = System.nanoTime();
        if (detachedCamera) {
            flatTopDownBeforeCamera = flatTopDown;
            flatTopDown = false;
            mapCamera.setPosition(cameraX, cameraY, cameraZ);
            mapCamera.setRotation(rotationDeg, 35.0f);
        } else {
            cameraX = mapCamera.x();
            cameraY = mapCamera.y();
            cameraZ = mapCamera.z();
            rotationDeg = mapCamera.yaw();
            flatTopDown = flatTopDownBeforeCamera;
        }
    }

    private void clearCameraInput() {
        cameraForward = cameraBackward = cameraLeft = cameraRight = cameraUp = cameraDown = false;
    }

    @Override
    public void tick() {
        super.tick();
        if (!detachedCamera) return;
        long now = System.nanoTime();
        double delta = lastCameraTickNanos == 0L ? 1.0 / 60.0
                : (now - lastCameraTickNanos) / 1_000_000_000.0;
        lastCameraTickNanos = now;
        mapCamera.update(cameraForward, cameraBackward, cameraLeft, cameraRight,
                cameraUp, cameraDown, delta);
        cameraX = mapCamera.x();
        cameraY = mapCamera.y();
        cameraZ = mapCamera.z();
        rotationDeg = mapCamera.yaw();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int keyCode = event.key();
        if (detachedCamera) {
            if (keyCode == InputConstants.KEY_ESCAPE) {
                toggleDetachedCamera();
                return true;
            }
            switch (keyCode) {
                case InputConstants.KEY_W -> cameraForward = true;
                case InputConstants.KEY_S -> cameraBackward = true;
                case InputConstants.KEY_A -> cameraLeft = true;
                case InputConstants.KEY_D -> cameraRight = true;
                case InputConstants.KEY_SPACE -> cameraUp = true;
                case InputConstants.KEY_LSHIFT -> cameraDown = true;
                default -> { return super.keyPressed(event); }
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        int keyCode = event.key();
        switch (keyCode) {
            case InputConstants.KEY_W -> cameraForward = false;
            case InputConstants.KEY_S -> cameraBackward = false;
            case InputConstants.KEY_A -> cameraLeft = false;
            case InputConstants.KEY_D -> cameraRight = false;
            case InputConstants.KEY_SPACE -> cameraUp = false;
            case InputConstants.KEY_LSHIFT -> cameraDown = false;
            default -> { }
        }
        return super.keyReleased(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xEE0B0E14);
        graphics.fill(0, 0, 190, this.height - 22, 0xF0141922);
        graphics.fill(0, 0, 190, 34, 0xFF202A38);

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        String dim = selectedDimension;
        float rad = flatTopDown ? 0.0f : (float) Math.toRadians(rotationDeg);
        float cos = Mth.cos(rad);
        float sin = Mth.sin(rad);

        int centerX = this.width / 2 + 70;
        int centerY = this.height / 2 + 20;
        int viewRadiusBlocks = (int) Math.min(110, (Math.max(this.width, this.height) / (zoom * 1.4f)));

        record MapTile(float rx, float rz, CachedColumn col) {}
        List<MapTile> visibleTiles = new ArrayList<>();

        int minWorldX = (int) Math.floor(cameraX - viewRadiusBlocks);
        int maxWorldX = (int) Math.ceil(cameraX + viewRadiusBlocks);
        int minWorldZ = (int) Math.floor(cameraZ - viewRadiusBlocks);
        int maxWorldZ = (int) Math.ceil(cameraZ + viewRadiusBlocks);
        boolean liveDetailView = !flatTopDown && showLiveBlocks && zoom >= 7.0f
                && ((seedPreviewActive && dim.equals(seedPreviewDimension))
                || (!seedPreviewActive && mc.level instanceof ClientLevel
                && dim.equals(mc.level.dimension().identifier().toString())));
        if (!flatTopDown) {
            int detailStride = zoom < 1.5f ? 4 : zoom < 2.5f ? 2 : 1;
            for (CachedColumn col : cacheManager.getColumnsInBounds(dim, minWorldX, minWorldZ, maxWorldX, maxWorldZ, detailStride)) {
                double dx = col.worldX() - cameraX;
                double dz = col.worldZ() - cameraZ;
                float rx = (float) (dx * cos - dz * sin);
                float rz = (float) (dx * sin + dz * cos);
                visibleTiles.add(new MapTile(rx, rz, col));
            }
            visibleTiles.sort(Comparator.comparingDouble(t -> (t.rx + t.rz)));
        } else {
            int minRx = Math.floorDiv(minWorldX, 256), maxRx = Math.floorDiv(maxWorldX, 256);
            int minRz = Math.floorDiv(minWorldZ, 256), maxRz = Math.floorDiv(maxWorldZ, 256);
            for (int rx = minRx; rx <= maxRx; rx++) {
                for (int rz = minRz; rz <= maxRz; rz++) {
                    var columns = cacheManager.getRegionColumns(dim, rx, rz);
                    if (columns.isEmpty()) continue;
                    long revision = cacheManager.getRegionRevision(dim, rx, rz);
                    var texture = MapRegionTextureCache.getTexture(dim, rx, rz, revision, showBiomeOverlay, columns);
                    int x0 = centerX + (int) Math.round((rx * 256.0 - cameraX) * zoom);
                    int y0 = centerY + (int) Math.round((rz * 256.0 - cameraZ) * zoom);
                    int x1 = x0 + Math.round(256 * zoom);
                    int y1 = y0 + Math.round(256 * zoom);
                    int clipX0 = Math.max(190, x0), clipY0 = Math.max(34, y0);
                    int clipX1 = Math.min(this.width, x1), clipY1 = Math.min(this.height - 22, y1);
                    if (clipX0 >= clipX1 || clipY0 >= clipY1) continue;
                    float u0 = (clipX0 - x0) / (float) (x1 - x0);
                    float u1 = (clipX1 - x0) / (float) (x1 - x0);
                    float v0 = (clipY0 - y0) / (float) (y1 - y0);
                    float v1 = (clipY1 - y0) / (float) (y1 - y0);
                    graphics.blit(texture, clipX0, clipY0, clipX1, clipY1, u0, u1, v0, v1);
                }
            }
            hoveredWorldX = (int) Math.floor(cameraX + (graphics.mouseX() - centerX) / zoom);
            hoveredWorldZ = (int) Math.floor(cameraZ + (graphics.mouseY() - centerY) / zoom);
            CachedColumn hovered = cacheManager.getColumn(dim, hoveredWorldX, hoveredWorldZ);
            hoveredWorldY = hovered == null ? 64 : hovered.y();
            hoveredBiome = hovered == null ? "unknown" : hovered.biome();
        }

        int blockHalf = Math.max(1, Math.round(zoom * 0.65f));
        double closestMouseDist = Double.MAX_VALUE;

        for (MapTile tile : visibleTiles) {
            if (heightSliceEnabled && Math.abs(tile.col.y() - heightSliceY) > 8) continue;
            int relY = (int) Math.clamp(tile.col.y() - cameraY, -30, 80);
            int sx = flatTopDown
                    ? centerX + Math.round(tile.rx * zoom)
                    : centerX + Math.round((tile.rx - tile.rz) * zoom);
            int sy = flatTopDown
                    ? centerY + Math.round(tile.rz * zoom)
                    : centerY + Math.round(((tile.rx + tile.rz) * 0.5f - relY * 0.55f) * zoom);

            if (sx < 190 || sx > this.width + 20 || sy < 35 || sy > this.height - 20) continue;

            int sourceColor = showBiomeOverlay ? biomeColor(tile.col.biome()) : tile.col.rgb();
            if (flatTopDown) {
                int pixel = Math.max(1, Math.round(zoom));
                graphics.fill(sx - pixel / 2, sy - pixel / 2, sx + (pixel + 1) / 2, sy + (pixel + 1) / 2, sourceColor);
            } else {
                int h = Math.max(2, Math.round((relY + 32) * 0.25f * (zoom / 2.5f)));
                int topCol = applyShade(sourceColor, 1.06f);
                int leftCol = applyShade(sourceColor, 0.78f);
                int rightCol = applyShade(sourceColor, 0.58f);
                graphics.fill(sx - blockHalf, sy, sx, sy + h, leftCol);
                graphics.fill(sx, sy, sx + blockHalf, sy + h, rightCol);
                graphics.fill(sx - blockHalf, sy - blockHalf, sx + blockHalf, sy, topCol);
            }

            double distSq = Math.pow(graphics.mouseX() - sx, 2) + Math.pow(graphics.mouseY() - sy, 2);
            if (distSq < closestMouseDist) {
                closestMouseDist = distSq;
                hoveredWorldX = tile.col.worldX();
                hoveredWorldY = tile.col.y();
                hoveredWorldZ = tile.col.worldZ();
                hoveredBiome = tile.col.biome();
            }
        }


        // Close-zoom live explorer: sample real block states from loaded client chunks.
        if (liveDetailView) {
            int sampleX = (int) Math.floor(cameraX);
            int sampleZ = (int) Math.floor(cameraZ);
            int cutY = heightSliceEnabled ? heightSliceY : (int) Math.floor(cameraY) + 96;
            long now = System.nanoTime();
            boolean refresh = !seedPreviewActive && (detailSnapshot == null || now - detailSnapshotAt > 750_000_000L
                    || Math.abs(sampleX - detailCenterX) >= 2 || Math.abs(sampleZ - detailCenterZ) >= 2
                    || cutY != detailCutY);
            if (refresh) {
                int radius = Math.clamp(viewRadiusBlocks, 8, 20);
                detailSnapshot = WorldExplorerSampler.capture((ClientLevel) mc.level, sampleX, sampleZ,
                        radius, cutY, detailDepth, showSpawnerMarkers);
                detailSnapshotAt = now;
                detailMeshLod = desiredDetailLod();
                detailSections = buildDetailSections(detailSnapshot, dim, detailMeshLod);
                detailCenterX = sampleX;
                detailCenterZ = sampleZ;
                detailCutY = cutY;
            }
            if (detailSnapshot != null) {
                int wantedLod = desiredDetailLod();
                if (wantedLod != detailMeshLod) {
                    detailMeshLod = wantedLod;
                    detailSections = buildDetailSections(detailSnapshot, dim, detailMeshLod);
                }
                drawDetailMeshTextures(graphics, centerX, centerY, cos, sin, dim);
                double nearest = Double.MAX_VALUE;
                for (WorldExplorerSampler.BlockColumn block : detailSnapshot.columns()) {
                    double dx = block.x() - cameraX;
                    double dz = block.z() - cameraZ;
                    float rx = (float) (dx * cos - dz * sin);
                    float rz = (float) (dx * sin + dz * cos);
                    int sx = centerX + Math.round((rx - rz) * zoom);
                    int relY = (int) Math.clamp(block.y() - cameraY, -96, 160);
                    int sy = centerY + (int) Math.round(((rx + rz) * (detachedCamera ? mapCamera.pitchProjection() : 0.5f) - relY * 0.55f) * zoom);
                    int half = Math.max(2, Math.round(zoom * 0.42f));
                    if (sx < 190 || sx > this.width + 24 || sy < 35 || sy > this.height - 20) continue;
                    double distance = Math.pow(graphics.mouseX() - sx, 2) + Math.pow(graphics.mouseY() - sy, 2);
                    if (distance < nearest) {
                        nearest = distance;
                        hoveredWorldX = block.x();
                        hoveredWorldY = block.y();
                        hoveredWorldZ = block.z();
                        hoveredBlockId = block.blockId();
                    }
                }
                if (showSpawnerMarkers) {
                    for (WorldExplorerSampler.Spawner spawner : detailSnapshot.spawners()) {
                        double dx = spawner.x() - cameraX;
                        double dz = spawner.z() - cameraZ;
                        float rx = (float) (dx * cos - dz * sin);
                        float rz = (float) (dx * sin + dz * cos);
                        int sx = centerX + Math.round((rx - rz) * zoom);
                        int sy = centerY + (int) Math.round(((rx + rz) * (detachedCamera ? mapCamera.pitchProjection() : 0.5f)
                                - Math.clamp(spawner.y() - cameraY, -96, 160) * 0.55f) * zoom);
                        int marker = Math.max(4, Math.round(zoom * 0.45f));
                        int poiColor = spawner.blockId().endsWith(":spawner") || spawner.blockId().endsWith(":trial_spawner")
                                ? 0xFFFF55D8
                                : spawner.blockId().contains("portal") || spawner.blockId().endsWith(":end_gateway")
                                ? 0xFFB66BFF : 0xFFFFC857;
                        graphics.fill(sx - marker - 1, sy - marker - 1, sx + marker + 1, sy + marker + 1, 0xFF14091F);
                        graphics.fill(sx - marker, sy - marker, sx + marker, sy + marker, poiColor);
                        graphics.fill(sx - 1, sy - marker - 2, sx + 1, sy + marker + 2, 0xFFFFFFFF);
                        double distance = Math.pow(graphics.mouseX() - sx, 2) + Math.pow(graphics.mouseY() - sy, 2);
                        if (distance < Math.pow(marker + 3, 2)) {
                            hoveredWorldX = spawner.x();
                            hoveredWorldY = spawner.y();
                            hoveredWorldZ = spawner.z();
                            hoveredBlockId = spawner.blockId() + (spawner.mobId().equals("unknown") ? "" : " → " + spawner.mobId());
                        }
                    }
                }
            }
        } else if (!liveDetailView) {
            hoveredBlockId = "cached surface";
        }

        // Seed-predicted Java slime chunks. This overlay is available only when
        // the integrated singleplayer server exposes the world seed.
        if (showSlimeChunks && "minecraft:overworld".equals(dim)) {
            {
                int minChunkX = Math.floorDiv((int) Math.floor(cameraX - viewRadiusBlocks), 16);
                int maxChunkX = Math.floorDiv((int) Math.ceil(cameraX + viewRadiusBlocks), 16);
                int minChunkZ = Math.floorDiv((int) Math.floor(cameraZ - viewRadiusBlocks), 16);
                int maxChunkZ = Math.floorDiv((int) Math.ceil(cameraZ + viewRadiusBlocks), 16);
                for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                    for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                        if (!SlimeChunkFinder.isSlimeChunk(activeSlimeSeed, chunkX, chunkZ)) continue;
                        double blockX = chunkX * 16.0 + 8.0;
                        double blockZ = chunkZ * 16.0 + 8.0;
                        double dx = blockX - cameraX;
                        double dz = blockZ - cameraZ;
                        float rx = (float) (dx * cos - dz * sin);
                        float rz = (float) (dx * sin + dz * cos);
                        int sx = centerX + Math.round((rx - rz) * zoom);
                        int sy = centerY + Math.round((rx + rz) * (detachedCamera ? mapCamera.pitchProjection() : 0.5f) * zoom);
                        int marker = Math.max(3, Math.round(5 * zoom / 3.0f));
                        graphics.fill(sx - marker, sy - marker, sx + marker, sy + marker, 0xAA35E66B);
                        graphics.fill(sx - marker + 1, sy - marker + 1, sx + marker - 1, sy + marker - 1, 0x6635E66B);
                    }
                }
            }
        }

        // Render Waypoints on World Map
        if (showWaypoints) for (Waypoint wp : waypointManager.getWaypointsForDimension(dim)) {
            if (!wp.isEnabled()) continue;
            double dx = wp.getX() - cameraX;
            double dz = wp.getZ() - cameraZ;
            float rx = (float) (dx * cos - dz * sin);
            float rz = (float) (dx * sin + dz * cos);
            int relY = (int) Math.clamp(wp.getY() - cameraY, -30, 80);

            int sx = centerX + Math.round((rx - rz) * zoom);
            int sy = centerY + (int) Math.round(((rx + rz) * (detachedCamera ? mapCamera.pitchProjection() : 0.5f) - relY * 0.55f) * zoom);

            graphics.fill(sx - 4, sy - 4, sx + 4, sy + 4, 0xFF000000);
            graphics.fill(sx - 3, sy - 3, sx + 3, sy + 3, wp.getColor());
            graphics.centeredText(this.font, wp.getName(), sx, sy - 14, 0xFFFFFFFF);
        }

        // Render Player on World Map
        if (dim.equals(mc.level.dimension().identifier().toString())) {
            double pdx = mc.player.getX() - cameraX;
            double pdz = mc.player.getZ() - cameraZ;
            float prx = (float) (pdx * cos - pdz * sin);
            float prz = (float) (pdx * sin + pdz * cos);
            int prelY = (int) Math.clamp(mc.player.getBlockY() - cameraY, -30, 80);
            int psx = centerX + Math.round((prx - prz) * zoom);
            int psy = centerY + Math.round(((prx + prz) * 0.5f - prelY * 0.55f) * zoom);
            graphics.fill(psx - 3, psy - 3, psx + 3, psy + 3, 0xFFFF3B30);
        }

        // Camera HUD is deliberately confined to the map viewport; it does not touch the vanilla HUD.
        String cameraBiome = "unknown";
        if (mc.level != null && dim.equals(mc.level.dimension().identifier().toString())) {
            var biomeKey = mc.level.getBiome(BlockPos.containing(cameraX, cameraY, cameraZ)).unwrapKey();
            if (biomeKey.isPresent()) cameraBiome = biomeKey.get().identifier().toString();
        } else {
            CachedColumn cameraColumn = cacheManager.getColumn(dim,
                    (int) Math.floor(cameraX), (int) Math.floor(cameraZ));
            if (cameraColumn != null) cameraBiome = cameraColumn.biome();
        }
        if (detachedCamera) {
            String cameraHud = String.format(java.util.Locale.ROOT,
                    "FREE CAMERA  |  X %.1f  Y %.1f  Z %.1f  |  %s  |  %.1f blocks/s  |  Zoom %.1fx",
                    cameraX, cameraY, cameraZ, cameraBiome, mapCamera.speed(), zoom);
            graphics.fill(198, 7, this.width - 10, 27, 0xCC101722);
            graphics.centeredText(this.font, cameraHud, (this.width + 190) / 2, 13, 0xFFFFFFFF);
        }

        // Footer Info Bar
        graphics.fill(0, this.height - 22, this.width, this.height, 0xCC111622);
        String footer = String.format(
                "%s | Cursor: %d, %d, %d  |  %s%s%s%s  |  Drag: Pan  |  Right-Drag: Rotate  |  Scroll: Zoom",
                flatTopDown ? "Flat top-down" : "3D isometric",
                hoveredWorldX, hoveredWorldY, hoveredWorldZ,
                dimensionLabel(selectedDimension), showBiomeOverlay ? " | " + hoveredBiome : "",
                heightSliceEnabled ? " | Y " + heightSliceY : "", liveDetailView ? " | " + hoveredBlockId : ""
        );
        graphics.centeredText(this.font, footer, this.width / 2, this.height - 15, 0xFFD0D8E4);

        super.extractRenderState(graphics);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (detachedCamera && event.button() == 1) {
            mapCamera.rotate(dragX * 0.22, dragY * 0.22);
            rotationDeg = mapCamera.yaw();
            return true;
        }
        // Detached mode uses WASD for translation; do not let the legacy
        // drag-to-pan handler desynchronize the viewport from MapCamera.
        if (detachedCamera && event.button() == 0) return true;
        if (event.button() == 0) {
            float rad = (float) Math.toRadians(-rotationDeg);
            float cos = Mth.cos(rad);
            float sin = Mth.sin(rad);
            double isoDx = (dragX / zoom) * 0.5 + (dragY / zoom);
            double isoDz = -(dragX / zoom) * 0.5 + (dragY / zoom);
            cameraX -= (isoDx * cos - isoDz * sin);
            cameraZ -= (isoDx * sin + isoDz * cos);
            return true;
        } else if (event.button() == 1) {
            rotationDeg = (rotationDeg + (float) dragX * 0.6f) % 360.0f;
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (detachedCamera) {
            zoom = Math.clamp(zoom * (float) Math.pow(1.12, scrollY), 0.5f, 18.0f);
        } else {
            zoom = Math.clamp(zoom + (float) scrollY * 0.65f, 0.5f, 18.0f);
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (detachedCamera && event.button() == 1) return true;
        if (event.button() == 1 && event.y() > 36 && event.y() < this.height - 24) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                String dim = selectedDimension;
                int idx = waypointManager.getWaypointsForDimension(dim).size() + 1;
                waypointManager.addWaypoint(new Waypoint(
                        "Map Pin #" + idx, hoveredWorldX, hoveredWorldY + 1, hoveredWorldZ,
                        WaypointManager.pickColor(idx), dim, true
                ));
                return true;
            }
        }
        if (event.button() == 0 && event.y() > 36 && event.y() < this.height - 24 && doubleClick) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                if (!selectedDimension.equals(mc.level.dimension().identifier().toString())) {
                    mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Teleporting across dimensions is not supported by this map action."));
                    return true;
                }
                waypointManager.teleportTo(mc.player, hoveredWorldX, hoveredWorldY + 1, hoveredWorldZ);
                this.onClose();
                return true;
            }
        }
        return false;
    }

    @Override
    public void onClose() {
        com.voxelradar.render.WorldExplorerOffscreenRenderer.release();
        detailMeshRequestId++;
        seedPreviewRequestId++;
        if (detachedCamera) flatTopDown = flatTopDownBeforeCamera;
        detachedCamera = false;
        clearCameraInput();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static int biomeColor(String biome) {
        if (biome == null || biome.equals("unknown")) return 0xFF777777;
        String id = biome.toLowerCase(java.util.Locale.ROOT);
        if (id.contains("ocean") || id.contains("river")) return 0xFF397CA8;
        if (id.contains("desert")) return 0xFFD5B66B;
        if (id.contains("badlands")) return 0xFFB96D43;
        if (id.contains("snow") || id.contains("frozen") || id.contains("ice")) return 0xFFB9D9E8;
        if (id.contains("cherry")) return 0xFFDB9DB7;
        if (id.contains("pale_garden")) return 0xFF9DA99B;
        if (id.contains("mushroom")) return 0xFF9C76A8;
        if (id.contains("jungle") || id.contains("bamboo")) return 0xFF397B43;
        if (id.contains("swamp") || id.contains("mangrove")) return 0xFF526D43;
        if (id.contains("taiga") || id.contains("grove")) return 0xFF547D68;
        if (id.contains("forest")) return 0xFF4F8B4D;
        if (id.contains("savanna")) return 0xFFB6A052;
        if (id.contains("nether") || id.contains("crimson") || id.contains("warped")) return 0xFF92534C;
        if (id.contains("end")) return 0xFFB3A96A;
        if (id.contains("mountain") || id.contains("peak") || id.contains("windswept")) return 0xFF858F8A;
        if (id.contains("plains") || id.contains("meadow")) return 0xFF8EAE63;
        if (id.contains("beach")) return 0xFFC6B77D;
        return 0xFF7D9B68;
    }


    private static int savedBlockColor(String blockId) {
        String id = blockId == null ? "" : blockId.toLowerCase(java.util.Locale.ROOT);
        if (id.contains("water") || id.contains("bubble_column")) return 0xFF397CA8;
        if (id.contains("leaves") || id.contains("moss") || id.contains("grass") || id.contains("fern")) return 0xFF5C984F;
        if (id.contains("log") || id.contains("stem") || id.contains("hyphae") || id.contains("planks")) return 0xFF9B7448;
        if (id.contains("sand") || id.contains("sandstone")) return 0xFFD5BE82;
        if (id.contains("snow") || id.contains("ice")) return 0xFFB9D9E8;
        if (id.contains("ore") || id.contains("ancient_debris")) return 0xFF9A8B83;
        if (id.contains("deepslate") || id.contains("stone") || id.contains("tuff")) return 0xFF777D82;
        if (id.contains("lava") || id.contains("magma")) return 0xFFD96B32;
        return 0xFF8C8C86;
    }

    private int desiredDetailLod() {
        return zoom < 9.0f ? 4 : zoom < 13.0f ? 2 : 1;
    }

    /**
     * Schedules immutable snapshot meshing away from the client thread.
     * Results are published only if this screen still owns the same snapshot
     * and request generation; stale camera/LOD work is silently discarded.
     */
    private List<DetailSection> buildDetailSections(WorldExplorerSampler.Snapshot snapshot,
                                                     String dimension, int lod) {
        if (snapshot == null) return detailSections;
        final long revision = detailSnapshotAt == 0 ? System.nanoTime() : detailSnapshotAt;
        final long requestId = ++detailMeshRequestId;
        final int requestedLod = lod;
        final String requestedDimension = dimension;
        final Minecraft client = Minecraft.getInstance();
        try {
            com.voxelradar.map.PreviewGenerationEngine.buildLodMeshes(
                    snapshot, requestedDimension, revision)
                    .whenComplete((built, error) -> client.execute(() -> {
                        if (error != null || requestId != detailMeshRequestId
                                || detailSnapshot != snapshot || detailSnapshotAt != revision
                                || client.gui.screen() != this) return;
                        List<DetailSection> sections = new ArrayList<>(built.size());
                        for (var section : built) {
                            sections.add(new DetailSection(section.key(), section.mesh(),
                                    section.centerX(), section.centerY(), section.centerZ()));
                        }
                        detailSections = List.copyOf(sections);
                    }));
        } catch (java.util.concurrent.RejectedExecutionException overloaded) {
            // Keep the previous frame's meshes; never fall back to doing heavy work on the render thread.
        }
        return detailSections;
    }

    private void drawDetailMeshTextures(GuiGraphicsExtractor graphics, int centerX, int centerY,
                                        float cos, float sin, String dimension) {
        List<DetailSection> ordered = new ArrayList<>(detailSections);
        ordered.sort(Comparator.comparingDouble(section -> {
            double dx = section.centerX() - cameraX;
            double dz = section.centerZ() - cameraZ;
            return (dx * cos - dz * sin) + (dx * sin + dz * cos)
                    + (section.centerY() - cameraY) * 0.25;
        }));
        float scale = zoom / 7.0f;
        int imageSize = Math.max(8, Math.round(256 * scale));
        List<com.voxelradar.render.WorldExplorerOffscreenRenderer.Draw> frame = new ArrayList<>();
        for (DetailSection section : ordered) {
            if (section.mesh().isEmpty()) continue;
            double dx = section.centerX() - cameraX;
            double dz = section.centerZ() - cameraZ;
            double dy = section.centerY() - cameraY;
            double distance = Math.sqrt(dx * dx + dz * dz + dy * dy);
            int desiredLod = distance < 16.0 ? 1 : distance < 36.0 ? 4 : 8;
            if (section.mesh().lod() != desiredLod) continue;
            float rx = (float) (dx * cos - dz * sin);
            float rz = (float) (dx * sin + dz * cos);
            int sx = centerX + Math.round((rx - rz) * zoom);
            int sy = centerY + (int) Math.round(((rx + rz)
                    * (detachedCamera ? mapCamera.pitchProjection() : 0.5f)
                    - (section.centerY() - cameraY) * 0.55f) * zoom);
            if (sx < 180 - imageSize || sx > width + imageSize
                    || sy < 28 - imageSize || sy > height - 20 + imageSize) continue;
            var modelShapes = section.mesh().lod() == 1
                    ? com.voxelradar.render.BakedBlockModelRasterizer.captureShapes(section.mesh())
                    : java.util.Map.<String, com.voxelradar.render.BakedBlockModelRasterizer.ModelShape>of();
            frame.add(new com.voxelradar.render.WorldExplorerOffscreenRenderer.Draw(
                    section.mesh(), sx, sy, imageSize, Math.round(rotationDeg), modelShapes));
        }
        Minecraft client = Minecraft.getInstance();
        com.voxelradar.render.WorldExplorerOffscreenRenderer.submitFrame(frame, width, height, client);
        com.voxelradar.render.WorldExplorerOffscreenRenderer.blit(graphics, 0, 0, width, height);
        drawStructureOverlays(graphics, centerX, centerY, cos, sin, dimension);
    }

    private void drawStructureOverlays(GuiGraphicsExtractor graphics, int centerX, int centerY,
                                       float cos, float sin, String dimension) {
        var preview = com.voxelradar.seed.SeedStructureFinder.latestPreview();
        if (preview.structures().isEmpty() || !preview.dimension().equals(dimension)) return;
        for (var structure : preview.structures()) {
            var box = structure.bounds();
            int color = 0xE6F4C45E;
            drawStructureBox(graphics, centerX, centerY, cos, sin,
                    box.minX(), box.minY(), box.minZ(), box.maxX() + 1, box.maxY() + 1, box.maxZ() + 1, color);
            for (var piece : structure.pieces()) {
                drawStructureBox(graphics, centerX, centerY, cos, sin,
                        piece.minX(), piece.minY(), piece.minZ(),
                        piece.maxX() + 1, piece.maxY() + 1, piece.maxZ() + 1, 0xA6E8A95A);
            }
        }
    }

    private void drawStructureBox(GuiGraphicsExtractor graphics, int centerX, int centerY,
                                  float cos, float sin, int minX, int minY, int minZ,
                                  int maxX, int maxY, int maxZ, int color) {
        int y = (minY + maxY) / 2;
        int[][] corners = {{minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}};
        int[] sx = new int[4], sy = new int[4];
        for (int i = 0; i < 4; i++) {
            double dx = corners[i][0] - cameraX;
            double dz = corners[i][1] - cameraZ;
            float rx = (float) (dx * cos - dz * sin);
            float rz = (float) (dx * sin + dz * cos);
            sx[i] = centerX + Math.round((rx - rz) * zoom);
            sy[i] = centerY + Math.round(((rx + rz) * (detachedCamera
                    ? mapCamera.pitchProjection() : 0.5f) - (y - cameraY) * 0.55f) * zoom);
        }
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) & 3;
            drawOverlayLine(graphics, sx[i], sy[i], sx[next], sy[next], color);
        }
    }

    private void drawOverlayLine(GuiGraphicsExtractor graphics, int x0, int y0,
                                 int x1, int y1, int color) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps <= 0) {
            graphics.fill(x0, y0, x0 + 1, y0 + 1, color);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int x = x0 + (x1 - x0) * i / steps;
            int y = y0 + (y1 - y0) * i / steps;
            if (x >= 190 && x < width && y >= 28 && y < height - 22) {
                graphics.fill(x, y, x + 2, y + 2, color);
            }
        }
    }

    private static String dimensionLabel(String dimension) {
        return switch (dimension) {
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "The End";
            default -> "Overworld";
        };
    }

    private int applyShade(int rgb, float factor) {
        int r = Math.clamp((int) (((rgb >> 16) & 0xFF) * factor), 0, 255);
        int g = Math.clamp((int) (((rgb >> 8) & 0xFF) * factor), 0, 255);
        int b = Math.clamp((int) ((rgb & 0xFF) * factor), 0, 255);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
