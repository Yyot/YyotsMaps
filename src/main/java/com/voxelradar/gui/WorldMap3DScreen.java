package com.voxelradar.gui;

import com.voxelradar.map.CachedColumn;
import com.voxelradar.gui.MinimapSettingsScreen;
import com.voxelradar.map.WorldCacheManager;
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;

public class WorldMap3DScreen extends Screen {

    private final WorldCacheManager cacheManager;
    private final WaypointManager waypointManager;

    private double cameraX;
    private double cameraZ;
    private float rotationDeg = 45.0f;
    private float zoom = 3.0f;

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
    private boolean flatTopDown = false;
    private int activeTab = 0;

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
            this.cameraZ = mc.player.getZ();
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
        }).bounds(12, 12, 105, 20).build())
        };

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Center Player"), btn -> {
            if (mc.player != null) {
                this.cameraX = mc.player.getX();
                this.cameraZ = mc.player.getZ();
            }
        }).bounds(122, 12, 100, 20).build())
        };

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
        }).bounds(227, 12, 95, 20).build())
        };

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
        }).bounds(327, 12, 115, 20).build())
        };

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Find"), btn ->
                mc.setScreenAndShow(new ExplorerToolsScreen(this)))
                .bounds(447, 12, 64, 20).build())
        };

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Pins: ON"), btn -> {
            showWaypoints = !showWaypoints;
            btn.setMessage(Component.literal(showWaypoints ? "Pins: ON" : "Pins: OFF"));
        }).bounds(516, 12, 78, 20).build())
        };

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Copy Coords"), btn -> {
            mc.keyboardHandler.setClipboard(hoveredWorldX + " " + (hoveredWorldY + 1) + " " + hoveredWorldZ);
            if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Cursor coordinates copied"));
        }).bounds(599, 12, 100, 20).build())
        };

        if (activeTab == 0) {
        this.addRenderableWidget(Button.builder(Component.literal("Dimension: " + dimensionLabel(selectedDimension)), btn -> {
            dimensionIndex = (dimensionIndex + 1) % DIMENSIONS.length;
            selectedDimension = DIMENSIONS[dimensionIndex];
            btn.setMessage(Component.literal("Dimension: " + dimensionLabel(selectedDimension)));
            showSlimeChunks = false;
        }).bounds(705, 36, 120, 20).build())
        };

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Biomes: OFF"), btn -> {
            showBiomeOverlay = !showBiomeOverlay;
            btn.setMessage(Component.literal(showBiomeOverlay ? "Biomes: ON" : "Biomes: OFF"));
        }).bounds(12, 38, 92, 20).build())
        };

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Height: OFF"), btn -> {
            heightSliceEnabled = !heightSliceEnabled;
            if (mc.player != null) heightSliceY = mc.player.getBlockY();
            btn.setMessage(Component.literal(heightSliceEnabled ? "Height: " + heightSliceY : "Height: OFF"));
        }).bounds(109, 38, 110, 20).build())
        };

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Y -16"), btn -> {
            heightSliceY -= 16;
            heightSliceEnabled = true;
        }).bounds(224, 38, 55, 20).build())
        };
        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Y +16"), btn -> {
            heightSliceY += 16;
            heightSliceEnabled = true;
        }).bounds(282, 38, 55, 20).build())
        };

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Export Map"), btn -> {
            try {
                var file = cacheManager.exportCurrentDimension(selectedDimension);
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Exported map: " + file.getFileName()));
            } catch (Exception ex) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Export failed: " + ex.getMessage()));
            }
        }).bounds(342, 38, 92, 20).build())
        };

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Import Latest"), btn -> {
            try {
                int count = cacheManager.importLatestExport(selectedDimension);
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Imported " + count + " map columns."));
            } catch (Exception ex) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Import failed: " + ex.getMessage()));
            }
        }).bounds(439, 38, 105, 20).build())
        };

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
        }).bounds(550, 38, 145, 20).build())
        };

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("5x5 Cluster Search"), btn -> {
            if (!"minecraft:overworld".equals(selectedDimension) || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] 5x5 slime clusters are Overworld-only."));
                return;
            }
            OptionalLong seed = SeedWorldInfo.getWorldSeed();
            if (seed.isEmpty()) {
                try {
                    var seedFile = SeedWorldInfo.ensureManualSeedFile();
                    mc.keyboardHandler.setClipboard(seedFile.toAbsolutePath().toString());
                    mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Add the numeric seed to config/voxelradar3d/manual-seed.txt, then retry."));
                } catch (Exception ex) {
                    mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Could not create manual seed file."));
                }
                return;
            }
            int chunkX = Math.floorDiv(mc.player.getBlockX(), 16);
            int chunkZ = Math.floorDiv(mc.player.getBlockZ(), 16);
            List<SlimeClusterFinder.Cluster> clusters =
                    SlimeClusterFinder.findPatterns(seed.getAsLong(), chunkX, chunkZ, 48, 5);
            if (clusters.isEmpty()) {
                mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] No slime chunks found in the search window."));
                return;
            }
            SlimeClusterFinder.Cluster best = clusters.get(0);
            StringBuilder pattern = new StringBuilder();
            for (int z = 0; z < 5; z++) {
                if (z > 0) pattern.append("/");
                for (int x = 0; x < 5; x++) pattern.append(best.isSlimeAt(x, z) ? "#" : ".");
            }
            mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Best 5x5 pattern: " + best.slimeCount()
                    + "/25 slime chunks | center " + best.centerBlockX() + ", " + best.centerBlockZ()
                    + " | " + pattern));
        }).bounds(705, 60, 145, 20).build())
        };

        if (activeTab == 2) {
        this.addRenderableWidget(Button.builder(Component.literal("Seed Structures"), btn -> {
            var server = mc.getSingleplayerServer();
            if (server == null || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Native structure prediction requires the matching singleplayer world."));
                return;
            }
            int originX = mc.player.getBlockX();
            int originY = mc.player.getBlockY();
            int originZ = mc.player.getBlockZ();
            String targetDimension = selectedDimension;
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Searching native structure placements..."));
            server.execute(() -> {
                int found = 0;
                try {
                    Object dimensionKey = switch (targetDimension) {
                        case "minecraft:the_nether" -> Level.NETHER;
                        case "minecraft:the_end" -> Level.END;
                        default -> Level.OVERWORLD;
                    };
                    Object level = server.getClass().getMethod("getLevel", net.minecraft.resources.ResourceKey.class)
                            .invoke(server, dimensionKey);
                    Class<?> tagClass = Class.forName("net.minecraft.tags.StructureTags");
                    var locate = level.getClass().getMethod("findNearestMapStructure",
                            net.minecraft.tags.TagKey.class, BlockPos.class, int.class, boolean.class);
                    String[][] tags = {
                            {"VILLAGE", "Village"}, {"MINESHAFT", "Mineshaft"},
                            {"SHIPWRECK", "Shipwreck"}, {"RUINED_PORTAL", "Ruined Portal"},
                            {"OCEAN_RUIN", "Ocean Ruin"}, {"ABANDONED_CAMP", "Abandoned Camp"},
                            {"ON_WOODLAND_MANSION_MAPS", "Woodland Mansion"},
                            {"ON_OCEAN_MONUMENT_MAPS", "Ocean Monument"},
                            {"ON_TREASURE_MAPS", "Buried Treasure"},
                            {"ON_TRIAL_CHAMBERS_MAPS", "Trial Chambers"},
                            {"ON_ANCIENT_CITY_MAPS", "Ancient City"},
                            {"ON_MINESHAFT_MAPS", "Mineshaft"}
                    };
                    for (String[] entry : tags) {
                        try {
                            Object tag = tagClass.getField(entry[0]).get(null);
                            Object result = locate.invoke(level, tag, new BlockPos(originX, originY, originZ), 1000, false);
                            if (result instanceof BlockPos pos) {
                                int index = waypointManager.getWaypointsForDimension(targetDimension).size() + 1;
                                waypointManager.addWaypoint(new Waypoint(entry[1], pos.getX(), pos.getY(), pos.getZ(),
                                        WaypointManager.pickColor(index), targetDimension, true, "Seed Structures"));
                                found++;
                            }
                        } catch (NoSuchFieldException ignored) {
                            // A tag not present in this game version is simply skipped.
                        }
                    }
                    int total = found;
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Added " + total
                                + " predicted structure locations as map pins."));
                    });
                } catch (Exception ex) {
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Structure prediction failed: " + ex.getMessage()));
                    });
                }
            });
        }).bounds(12, 40, 166, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Seed Biomes"), btn -> {
            var server = mc.getSingleplayerServer();
            if (server == null || mc.player == null) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Native seed biome sampling currently requires the matching singleplayer world."));
                return;
            }
            int originX = mc.player.getBlockX();
            int originZ = mc.player.getBlockZ();
            mc.player.sendOverlayMessage(Component.literal("§b[VoxelRadar] Sampling Java world-generator biomes around you..."));
            server.execute(() -> {
                int samples = 0;
                try {
                    Object level = server.getClass().getMethod("getLevel", net.minecraft.resources.ResourceKey.class)
                            .invoke(server, Level.OVERWORLD);
                    var getBiome = level.getClass().getMethod("getBiome", BlockPos.class);
                    for (int gx = -48; gx <= 48; gx++) {
                        for (int gz = -48; gz <= 48; gz++) {
                            int x = originX + gx * 4;
                            int z = originZ + gz * 4;
                            Object holder = getBiome.invoke(level, new BlockPos(x, 64, z));
                            Object optional = holder.getClass().getMethod("unwrapKey").invoke(holder);
                            String biome = "unknown";
                            if (optional instanceof java.util.Optional<?> value && value.isPresent()) {
                                Object key = value.get();
                                biome = key.getClass().getMethod("identifier").invoke(key).toString();
                            }
                            cacheManager.cacheSeedBiomePatch("minecraft:overworld", x, z, 4, biome);
                            samples++;
                        }
                    }
                    cacheManager.saveAll();
                    int finalSamples = samples;
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§a[VoxelRadar] Sampled " + finalSamples
                                + " native Java biome locations. This includes unvisited terrain."));
                    });
                } catch (Exception ex) {
                    mc.execute(() -> {
                        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§c[VoxelRadar] Seed biome sampling failed: " + ex.getMessage()));
                    });
                }
            });
        }).bounds(705, 84, 145, 20).build())
        };
        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("View: 3D"), btn -> {
            flatTopDown = !flatTopDown;
            btn.setMessage(Component.literal(flatTopDown ? "View: Flat" : "View: 3D"));
        }).bounds(12, 62, 90, 20).build())
        };

        if (activeTab == 1) {
        this.addRenderableWidget(Button.builder(Component.literal("Minimap Settings"), btn ->
                mc.setScreenAndShow(new MinimapSettingsScreen(this)))
                .bounds(12, 184, 166, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Slime: OFF"), btn -> {
            if (!"minecraft:overworld".equals(selectedDimension)) {
                if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("§e[VoxelRadar] Slime chunks are an Overworld-only overlay."));
                return;
            }
            OptionalLong seed = SeedWorldInfo.getWorldSeed();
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
        }).bounds(705, 12, 90, 20).build())
        };
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xEE0B0E14);
        graphics.fill(0, 0, 190, this.height - 22, 0xF0141922);
        graphics.fill(0, 0, 190, 34, 0xFF202A38);

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        String dim = selectedDimension;
        float rad = (float) Math.toRadians(rotationDeg);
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
        for (CachedColumn col : cacheManager.getColumnsInBounds(dim, minWorldX, minWorldZ, maxWorldX, maxWorldZ)) {
            double dx = col.worldX() - cameraX;
            double dz = col.worldZ() - cameraZ;

            float rx = (float) (dx * cos - dz * sin);
            float rz = (float) (dx * sin + dz * cos);
            visibleTiles.add(new MapTile(rx, rz, col));
        }

        visibleTiles.sort(Comparator.comparingDouble(t -> (t.rx + t.rz)));

        int blockHalf = Math.max(1, Math.round(zoom * 0.65f));
        double closestMouseDist = Double.MAX_VALUE;

        for (MapTile tile : visibleTiles) {
            if (heightSliceEnabled && Math.abs(tile.col.y() - heightSliceY) > 8) continue;
            int relY = Math.clamp(tile.col.y() - 64, -30, 80);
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
                        int sx = flatTopDown ? centerX + Math.round(rx * zoom) : centerX + Math.round((rx - rz) * zoom);
                        int sy = flatTopDown ? centerY + Math.round(rz * zoom) : centerY + Math.round((rx + rz) * 0.5f * zoom);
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
            int relY = Math.clamp(wp.getY() - 64, -30, 80);

            int sx = flatTopDown ? centerX + Math.round(rx * zoom) : centerX + Math.round((rx - rz) * zoom);
            int sy = flatTopDown ? centerY + Math.round(rz * zoom)
                    : centerY + Math.round(((rx + rz) * 0.5f - relY * 0.55f) * zoom);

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
            int prelY = Math.clamp(mc.player.getBlockY() - 64, -30, 80);
            int psx = flatTopDown ? centerX + Math.round(prx * zoom) : centerX + Math.round((prx - prz) * zoom);
            int psy = flatTopDown ? centerY + Math.round(prz * zoom)
                    : centerY + Math.round(((prx + prz) * 0.5f - prelY * 0.55f) * zoom);
            graphics.fill(psx - 3, psy - 3, psx + 3, psy + 3, 0xFFFF3B30);
        }

        // Footer Info Bar
        graphics.fill(0, this.height - 22, this.width, this.height, 0xCC111622);
        String footer = String.format(
                "%s | Cursor: %d, %d, %d  |  %s%s%s  |  Drag: Pan  |  Right-Drag: Rotate  |  Scroll: Zoom",
                flatTopDown ? "Flat top-down" : "3D isometric",
                hoveredWorldX, hoveredWorldY, hoveredWorldZ,
                dimensionLabel(selectedDimension), showBiomeOverlay ? " | " + hoveredBiome : "",
                heightSliceEnabled ? " | Y " + heightSliceY + " ±8" : ""
        );
        graphics.centeredText(this.font, footer, this.width / 2, this.height - 15, 0xFFD0D8E4);

        super.extractRenderState(graphics);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (event.button() == 0) {
            float rad = (float) Math.toRadians(-rotationDeg);
            float cos = Mth.cos(rad);
            float sin = Mth.sin(rad);
            if (flatTopDown) {
                cameraX -= (dragX / zoom) * cos - (dragY / zoom) * sin;
                cameraZ -= (dragX / zoom) * sin + (dragY / zoom) * cos;
            } else {
                double isoDx = (dragX / zoom) * 0.5 + (dragY / zoom);
                double isoDz = -(dragX / zoom) * 0.5 + (dragY / zoom);
                cameraX -= (isoDx * cos - isoDz * sin);
                cameraZ -= (isoDx * sin + isoDz * cos);
            }
            return true;
        } else if (event.button() == 1) {
            rotationDeg = (rotationDeg + (float) dragX * 0.6f) % 360.0f;
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        zoom = Math.clamp(zoom + (float) scrollY * 0.45f, 1.2f, 9.0f);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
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
