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

    private static final int CACHE_MAGIC = 0x56525832;
    private final Map<String, Map<Long, CachedColumn>> dimensionCaches = new ConcurrentHashMap<>();
    private String currentWorldId = "default";
    private volatile boolean dirty = false;

    public String resolveWorldIdentifier(Minecraft client) {
        if (client.getSingleplayerServer() != null) {
            return "sp_" + sanitize(client.getSingleplayerServer().getWorldData().getLevelName());
        }
        ServerData server = client.getCurrentServer();
        if (server != null) return "mp_" + sanitize(server.ip);
        return "local_world";
    }

    private String sanitize(String raw) { return raw.replaceAll("[^a-zA-Z0-9._-]", "_"); }

    private Path getCacheDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config")
                .resolve("voxelradar3d").resolve("cache").resolve(currentWorldId);
    }

    private Path getCacheFile(String dimensionKey) {
        Path dir = getCacheDirectory();
        try { Files.createDirectories(dir); } catch (IOException ignored) {}
        return dir.resolve(sanitize(dimensionKey) + ".bin");
    }

    public void loadWorld(String worldId) {
        saveAll();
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
                    int header = in.readInt();
                    boolean modern = header == CACHE_MAGIC;
                    int count = modern ? in.readInt() : header;
                    if (count < 0 || count > 20_000_000) throw new IOException("Invalid cache entry count");
                    for (int i = 0; i < count; i++) {
                        int x = in.readInt(), z = in.readInt(), y = in.readInt(), rgb = in.readInt();
                        boolean cave = in.readBoolean();
                        String biome = modern ? in.readUTF() : "unknown";
                        loaded.put(packXZ(x, z), new CachedColumn(x, z, y, rgb, cave, biome));
                    }
                } catch (IOException ignored) { loaded.clear(); }
            }
            return loaded;
        });
    }

    public CachedColumn sampleAndCacheColumn(ClientLevel level, int worldX, int worldZ, int playerY, boolean caveSlice) {
        String dimKey = level.dimension().identifier().toString();
        Map<Long, CachedColumn> map = getDimensionMap(dimKey);
        long key = packXZ(worldX, worldZ);
        if (!level.hasChunk(worldX >> 4, worldZ >> 4)) return map.get(key);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int sampleY = caveSlice ? findCaveFloorY(level, worldX, playerY, worldZ, pos)
                : level.getHeight(Heightmap.Types.WORLD_SURFACE, worldX, worldZ) - 1;
        if (sampleY < level.getMinY()) return map.get(key);

        pos.set(worldX, sampleY, worldZ);
        BlockState state = level.getBlockState(pos);
        MapColor mapColor = state.getMapColor(level, pos);
        if (mapColor == MapColor.NONE) return map.get(key);
        String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().toString()).orElse("unknown");
        CachedColumn col = new CachedColumn(worldX, worldZ, sampleY, mapColor.col, caveSlice, biome);
        if (!caveSlice) {
            CachedColumn prev = map.put(key, col);
            if (prev == null || prev.y() != col.y() || prev.rgb() != col.rgb() || !prev.biome().equals(col.biome())) dirty = true;
        }
        return col;
    }

    private int findCaveFloorY(ClientLevel level, int x, int startY, int z, BlockPos.MutableBlockPos pos) {
        int minY = Math.max(level.getMinY(), startY - 16);
        int maxY = Math.min(level.getMaxY() - 1, startY + 12);
        for (int y = maxY; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState current = level.getBlockState(pos);
            pos.set(x, y + 1, z);
            BlockState above = level.getBlockState(pos);
            if (!current.isAir() && above.isAir()) return y;
        }
        return -9999;
    }

    public Collection<CachedColumn> getAllExplored(String dimensionKey) { return getDimensionMap(dimensionKey).values(); }

    public synchronized void saveAll() {
        if (!dirty) return;
        for (Map.Entry<String, Map<Long, CachedColumn>> entry : dimensionCaches.entrySet()) {
            Path file = getCacheFile(entry.getKey());
            Collection<CachedColumn> cols = entry.getValue().values();
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
                out.writeInt(CACHE_MAGIC);
                out.writeInt(cols.size());
                for (CachedColumn c : cols) {
                    out.writeInt(c.worldX()); out.writeInt(c.worldZ()); out.writeInt(c.y()); out.writeInt(c.rgb());
                    out.writeBoolean(c.cave()); out.writeUTF(c.biome() == null ? "unknown" : c.biome());
                }
            } catch (IOException ignored) {}
        }
        dirty = false;
    }

    public synchronized Path exportCurrentDimension(String dimensionKey) throws IOException {
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("voxelradar-exports");
        Files.createDirectories(dir);
        Path target = dir.resolve(sanitize(currentWorldId + "_" + dimensionKey.replace(':', '_')) + ".vrmap");
        Map<Long, CachedColumn> map = getDimensionMap(dimensionKey);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(target)))) {
            out.writeInt(CACHE_MAGIC); out.writeInt(map.size());
            for (CachedColumn c : map.values()) {
                out.writeInt(c.worldX()); out.writeInt(c.worldZ()); out.writeInt(c.y()); out.writeInt(c.rgb());
                out.writeBoolean(c.cave()); out.writeUTF(c.biome() == null ? "unknown" : c.biome());
            }
        }
        return target;
    }

    public synchronized int importMap(Path source, String dimensionKey) throws IOException {
        Map<Long, CachedColumn> target = getDimensionMap(dimensionKey);
        int imported = 0;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(source)))) {
            int header = in.readInt();
            boolean modern = header == CACHE_MAGIC;
            int count = modern ? in.readInt() : header;
            if (count < 0 || count > 20_000_000) throw new IOException("Invalid VoxelRadar map file");
            for (int i = 0; i < count; i++) {
                int x=in.readInt(), z=in.readInt(), y=in.readInt(), rgb=in.readInt();
                boolean cave=in.readBoolean();
                String biome=modern ? in.readUTF() : "unknown";
                target.put(packXZ(x,z), new CachedColumn(x,z,y,rgb,cave,biome));
                imported++;
            }
        }
        dirty = true;
        saveAll();
        return imported;
    }

    /**
     * Imports already-generated local singleplayer chunks from vanilla Anvil region files.
     * Only heightmap and biome metadata are read; world files are never modified.
     */
    public synchronized int importLocalAnvilSave(String dimensionKey, Path regionDirectory) throws IOException {
        int minY = "minecraft:overworld".equals(dimensionKey) ? -64 : 0;
        int heightmapBits = "minecraft:the_nether".equals(dimensionKey) ? 8 : 9;
        var columns = AnvilRegionReader.readRegionDirectory(regionDirectory, minY, heightmapBits);
        Map<Long, CachedColumn> target = getDimensionMap(dimensionKey);
        int imported = 0;
        for (AnvilRegionReader.SurfaceColumn column : columns) {
            String biome = column.biome() == null ? "unknown" : column.biome();
            int rgb = approximateBiomeColor(biome);
            target.put(packXZ(column.x(), column.z()),
                    new CachedColumn(column.x(), column.z(), column.y(), rgb, false, biome));
            imported++;
        }
        if (imported > 0) {
            dirty = true;
            saveAll();
        }
        return imported;
    }

    private static int approximateBiomeColor(String biome) {
        String id = biome == null ? "" : biome.toLowerCase(java.util.Locale.ROOT);
        if (id.contains("ocean") || id.contains("river")) return 0xFF356B9A;
        if (id.contains("desert") || id.contains("badlands")) return 0xFFC5A35A;
        if (id.contains("snow") || id.contains("frozen") || id.contains("ice")) return 0xFFB8D5E8;
        if (id.contains("jungle") || id.contains("swamp") || id.contains("mangrove")) return 0xFF477B45;
        if (id.contains("nether") || id.contains("crimson") || id.contains("warped")) return 0xFF874B48;
        if (id.contains("end")) return 0xFFB8B16B;
        if (id.contains("forest") || id.contains("taiga") || id.contains("grove")) return 0xFF56834B;
        if (id.contains("mushroom")) return 0xFF9B718E;
        if (id.contains("savanna")) return 0xFFB7A15A;
        return 0xFF7B9B62;
    }

    public synchronized int importLatestExport(String dimensionKey) throws IOException {
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("voxelradar-exports");
        if (!Files.isDirectory(dir)) throw new FileNotFoundException("No VoxelRadar exports directory exists yet");
        Path latest;
        try (var files = Files.list(dir)) {
            latest = files.filter(p -> p.getFileName().toString().endsWith(".vrmap"))
                    .max(java.util.Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .orElseThrow(() -> new FileNotFoundException("No .vrmap files found in voxelradar-exports"));
        }
        return importMap(latest, dimensionKey);
    }

    public static long packXZ(int x, int z) { return (((long) x) << 32) | (z & 0xFFFFFFFFL); }
}
