package com.voxelradar.map;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Reads a bounded snapshot from chunks already present on the client.
 * All world access is performed by the caller on the client/render thread;
 * the returned records contain no live BlockState references.
 */
public final class WorldExplorerSampler {
    private WorldExplorerSampler() {}

    public record BlockColumn(int x, int y, int z, int color, String blockId, String stateKey,
                              boolean leaves, boolean log, boolean water) {
        public BlockColumn(int x, int y, int z, int color, String blockId,
                           boolean leaves, boolean log, boolean water) {
            this(x, y, z, color, blockId, blockId, leaves, log, water);
        }
    }
    public record Spawner(int x, int y, int z, String blockId, String mobId) {}
    public record Snapshot(List<BlockColumn> columns, List<Spawner> spawners,
                           int loadedColumns, int missingColumns, int minY, int maxY) {
        public Snapshot {
            columns = List.copyOf(columns);
            spawners = List.copyOf(spawners);
        }
    }

    public static Snapshot capture(ClientLevel level, int centerX, int centerZ,
                                    int radius, int cutY, int depth, boolean findSpawners) {
        int safeRadius = Math.clamp(radius, 4, 40);
        int safeDepth = Math.clamp(depth, 16, 192);
        int minY = level.getMinY();
        int maxY = level.getMaxY() - 1;
        int scanTop = Math.clamp(cutY, minY, maxY);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        List<BlockColumn> columns = new ArrayList<>((safeRadius * 2 + 1) * (safeRadius * 2 + 1));
        List<Spawner> spawners = new ArrayList<>();
        int loaded = 0;
        int missing = 0;

        for (int x = centerX - safeRadius; x <= centerX + safeRadius; x++) {
            for (int z = centerZ - safeRadius; z <= centerZ + safeRadius; z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) {
                    missing++;
                    continue;
                }
                loaded++;
                int surfaceY = Math.min(level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, scanTop);
                int floorY = Math.max(minY, scanTop - safeDepth);
                int capturedLayers = 0;
                for (int y = surfaceY; y >= floorY && capturedLayers < 40; y--) {
                    pos.set(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    MapColor mapColor = state.getMapColor(level, pos);
                    if (mapColor == MapColor.NONE) continue;

                    String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    String path = id.substring(id.indexOf(':') + 1);
                    BlockColumn block = new BlockColumn(x, y, z, 0xFF000000 | (mapColor.col & 0xFFFFFF),
                            id, state.toString(), path.contains("leaves") || path.contains("leaf"),
                            path.contains("log") || path.contains("stem") || path.contains("hyphae"),
                            !state.getFluidState().isEmpty());
                    columns.add(block);
                    capturedLayers++;
                }
                if (findSpawners) {
                    int spawnerFloor = Math.max(minY, scanTop - Math.min(safeDepth, 64));
                    for (int y = surfaceY; y >= spawnerFloor; y--) {
                        pos.set(x, y, z);
                        BlockState state = level.getBlockState(pos);
                        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                        if (isPointOfInterest(id)) {
                            String mobId = "unknown";
                            if (state.is(net.minecraft.world.level.block.Blocks.SPAWNER)
                                    && level.getBlockEntity(pos) instanceof SpawnerBlockEntity spawnerEntity) {
                                Entity displayEntity = spawnerEntity.getSpawner().getOrCreateDisplayEntity(level, pos);
                                if (displayEntity != null) {
                                    mobId = BuiltInRegistries.ENTITY_TYPE.getKey(displayEntity.getType()).toString();
                                }
                            }
                            spawners.add(new Spawner(x, y, z, id, mobId));
                            break;
                        }
                    }
                }
            }
        }

        columns.sort(Comparator.comparingInt((BlockColumn c) -> c.x() + c.z())
                .thenComparingInt(BlockColumn::y));
        return new Snapshot(columns, spawners, loaded, missing, floorBound(minY, scanTop, safeDepth), scanTop);
    }

    private static boolean isPointOfInterest(String id) {
        return id.endsWith(":spawner") || id.endsWith(":trial_spawner") || id.endsWith(":vault")
                || id.endsWith(":chest") || id.endsWith(":trapped_chest") || id.endsWith(":ender_chest")
                || id.endsWith(":barrel") || id.endsWith(":beacon") || id.contains("portal")
                || id.endsWith(":end_gateway");
    }

    private static int floorBound(int minY, int top, int depth) {
        return Math.max(minY, top - depth);
    }
}
