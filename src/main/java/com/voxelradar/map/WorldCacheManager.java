package com.voxelradar.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class WorldCacheManager {

    private final Map<String, Map<Long, CachedColumn>> dimensionCaches = new ConcurrentHashMap<>();
    private String currentWorldId = "default";
    private boolean dirty = false;

    public String resolveWorldIdentifier(Minecraft client) {
        if (client.getSingleplayerServer() != null) {
            return "sp_" + sanitize(client.getSingleplayerServer().getWorldData().getLevelName());
        }
        ServerData server = client.getCurrentServer();
        if (server != null) {
            return "mp_" + sanitize(server.ip);
        }
        return "local_world";
    }

    private String sanitize(String raw) {
        return raw.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private Path getCacheFile(String dimensionKey) {
        Path dir = Minecraft.getInstance().gameDirectory.toPath()
                .resolve("config")
                .resolve("voxelradar3d")
                .resolve("cache")
                .resolve(currentWorldId);
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {}
        return dir.resolve(sanitize(dimensionKey) + ".bin");
    }

    public void loadWorld(String worldId) {
        this.currentWorldId = worldId;
        this.dimensionCaches.clear();
        this.dirty = false;
    }

    public Map<Long, CachedColumn> getDimensionMap(String dimensionKey) {
        return dimensionCaches.computeIfAbsent(dimensionKey, key -> {
            Map<Long, CachedColumn> loaded = new ConcurrentHashMap<>();
            Path file = getCacheFile(key);
            if (Files.exists(file)) {
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
                    int count = in.readInt();
                    for (int i = 0; i < count; i++) {
                        int x = in.readInt();
                        int z = in.readInt();
                        int y = in.readInt();
                        int rgb = in.readInt();
                        boolean cave = in.readBoolean();
                        loaded.put(packXZ(x, z), new CachedColumn(x, z, y, rgb, cave));
                    }
                } catch (IOException ignored) {}
            }
            return loaded;
        });
    }

    public CachedColumn sampleAndCacheColumn(ClientLevel level, int worldX, int worldZ, int playerY, boolean caveSlice) {
        String dimKey = level.dimension().identifier().toString();
        Map<Long, CachedColumn> map = getDimensionMap(dimKey);
        long key = packXZ(worldX, worldZ);

        if (!level.hasChunk(worldX >> 4, worldZ >> 4)) {
            return map.get(key);
        }

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int sampleY;

        if (caveSlice) {
            // Find nearest open air pocket ceiling/floor near player's Y level
            sampleY = findCaveFloorY(level, worldX, playerY, worldZ, pos);
        } else {
            sampleY = level.getHeight(Heightmap.Types.WORLD_SURFACE, worldX, worldZ) - 1;
        }

        if (sampleY < level.getMinY()) {
            return map.get(key);
        }

        pos.set(worldX, sampleY, worldZ);
        BlockState state = level.getBlockState(pos);
        MapColor mapColor = state.getMapColor(level, pos);

        if (mapColor == MapColor.NONE) {
            return map.get(key);
        }

        CachedColumn col = new CachedColumn(worldX, worldZ, sampleY, mapColor.col, caveSlice);
        if (!caveSlice) {
            CachedColumn prev = map.put(key, col);
            if (prev == null || prev.y() != col.y() || prev.rgb() != col.rgb()) {
                dirty = true;
            }
        }
        return col;
    }

    private int findCaveFloorY(ClientLevel level, int x, int startY, int z, BlockPos.MutableBlockPos pos) {
        int minY = Math.max(level.getMinY(), startY - 16);
        int maxY = Math.min(level.getMaxY() - 1, startY + 12);

        // Search downward from slightly above player for first solid block below an air block
        for (int y = maxY; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState current = level.getBlockState(pos);
            pos.set(x, y + 1, z);
            BlockState above = level.getBlockState(pos);
            if (!current.isAir() && above.isAir()) {
                return y;
            }
        }
        return -9999;
    }

    public Collection<CachedColumn> getAllExplored(String dimensionKey) {
        return getDimensionMap(dimensionKey).values();
    }

    public void saveAll() {
        if (!dirty) return;
        for (Map.Entry<String, Map<Long, CachedColumn>> entry : dimensionCaches.entrySet()) {
            Path file = getCacheFile(entry.getKey());
            Collection<CachedColumn> cols = entry.getValue().values();
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
                out.writeInt(cols.size());
                for (CachedColumn c : cols) {
                    out.writeInt(c.worldX());
                    out.writeInt(c.worldZ());
                    out.writeInt(c.y());
                    out.writeInt(c.rgb());
                    out.writeBoolean(c.cave());
                }
            } catch (IOException ignored) {}
        }
        dirty = false;
    }

    public static long packXZ(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }
}
