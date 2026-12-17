package com.voxelradar.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class WorldCacheManager {
    private static final int CACHE_MAGIC = 0x56525832;
    private static final int REGION_MAGIC = 0x56525231;
    private static final int REGION_BLOCKS = 256;

    private final Map<String, Map<Long, CachedColumn>> dimensionCaches = new ConcurrentHashMap<>();
    private final Set<String> dirtyRegions = ConcurrentHashMap.newKeySet();
    private final Map<String, Map<Long, Map<Long, CachedColumn>>> regionIndex = new ConcurrentHashMap<>();
    private final Map<String, java.util.concurrent.atomic.AtomicLong> regionRevisions = new ConcurrentHashMap<>();
    private final ExecutorService saveExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "VoxelRadar-MapCache-Saver");
        thread.setDaemon(true);
        return thread;
    });
    private volatile String currentWorldId = "default";

    public WorldCacheManager() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            saveAll();
            saveExecutor.shutdown();
            try {
                saveExecutor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }, "VoxelRadar-MapCache-Shutdown"));
    }

    public String resolveWorldIdentifier(Minecraft client) {
        if (client.getSingleplayerServer() != null) {
            return "sp_" + sanitize(client.getSingleplayerServer().getWorldData().getLevelName());
        }
        ServerData server = client.getCurrentServer();
        if (server != null) {
            return "mp_" + sanitize(server.ip + "_" + server.name);
        }
        return "local_world";
    }

    private static String sanitize(String raw) {
        return raw.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private Path getCacheDirectory(String worldId) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config")
                .resolve("voxelradar3d").resolve("cache").resolve(worldId);
    }

    private Path getLegacyCacheFile(String worldId, String dimensionKey) {
        return getCacheDirectory(worldId).resolve(sanitize(dimensionKey) + ".bin");
    }

    private Path getRegionDirectory(String worldId, String dimensionKey) {
        return getCacheDirectory(worldId).resolve(sanitize(dimensionKey));
    }

    private static String regionKey(String dimension, int regionX, int regionZ) {
        return dimension + "|" + regionX + "|" + regionZ;
    }

    private static int regionCoordinate(int blockCoordinate) {
        return Math.floorDiv(blockCoordinate, REGION_BLOCKS);
    }

    public synchronized void loadWorld(String worldId) {
        saveAll();
        this.currentWorldId = worldId;
        this.dimensionCaches.clear();
        this.regionIndex.clear();
        this.regionRevisions.clear();
        this.dirtyRegions.clear();
    }

    public Map<Long, CachedColumn> getDimensionMap(String dimensionKey) {
        return dimensionCaches.computeIfAbsent(dimensionKey, key -> {
            Map<Long, CachedColumn> loaded = new ConcurrentHashMap<>();
            Path regionDir = getRegionDirectory(currentWorldId, key);
            if (Files.isDirectory(regionDir)) {
                try (var files = Files.list(regionDir)) {
                    for (Path file : files.filter(p -> p.getFileName().toString().matches("r_-?\\d+_-?\\d+\\.vrr")).toList()) {
                        try {
                            readRegionFile(file, loaded);
                        } catch (IOException ignored) {
                            // Skip an individual damaged tile; other regions remain usable.
                        }
                    }
                } catch (IOException ignored) {}
            } else {
                Path legacy = getLegacyCacheFile(currentWorldId, key);
                if (Files.exists(legacy)) {
                    try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(legacy)))) {
                        int header = in.readInt();
                        boolean modern = header == CACHE_MAGIC;
                        int count = modern ? in.readInt() : header;
                        if (count < 0 || count > 20_000_000) throw new IOException("Invalid cache entry count");
                        for (int i = 0; i < count; i++) {
                            int x = in.readInt(), z = in.readInt(), y = in.readInt(), rgb = in.readInt();
                            boolean cave = in.readBoolean();
                            String biome = modern ? in.readUTF() : "unknown";
                            CachedColumn col = new CachedColumn(x, z, y, rgb, cave, biome);
                            loaded.put(packXZ(x, z), col);
                            dirtyRegions.add(regionKey(key, regionCoordinate(x), regionCoordinate(z)));
                        }
                    } catch (IOException ignored) {
                        loaded.clear();
                        dirtyRegions.removeIf(k -> k.startsWith(key + "|"));
                    }
                }
            }
            indexDimension(key, loaded);
            return loaded;
        });
    }

    private void indexDimension(String dimension, Map<Long, CachedColumn> columns) {
        Map<Long, Map<Long, CachedColumn>> regions = regionIndex.computeIfAbsent(dimension, ignored -> new ConcurrentHashMap<>());
        for (CachedColumn column : columns.values()) {
            long regionKey = packXZ(regionCoordinate(column.worldX()), regionCoordinate(column.worldZ()));
            regions.computeIfAbsent(regionKey, ignored -> new ConcurrentHashMap<>())
                    .put(packXZ(column.worldX(), column.worldZ()), column);
            revisionCounter(dimension, regionCoordinate(column.worldX()), regionCoordinate(column.worldZ())).incrementAndGet();
        }
    }

    private void putColumn(String dimension, Map<Long, CachedColumn> columns, CachedColumn column) {
        long columnKey = packXZ(column.worldX(), column.worldZ());
        columns.put(columnKey, column);
        long regionKey = packXZ(regionCoordinate(column.worldX()), regionCoordinate(column.worldZ()));
        regionIndex.computeIfAbsent(dimension, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(regionKey, ignored -> new ConcurrentHashMap<>())
                .put(columnKey, column);
        revisionCounter(dimension, regionCoordinate(column.worldX()), regionCoordinate(column.worldZ())).incrementAndGet();
    }

    private static void readRegionFile(Path file, Map<Long, CachedColumn> target) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != REGION_MAGIC) throw new IOException("Unknown region cache format");
            int count = in.readInt();
            if (count < 0 || count > REGION_BLOCKS * REGION_BLOCKS) throw new IOException("Invalid region entry count");
            for (int i = 0; i < count; i++) {
                int x=in.readInt(), z=in.readInt(), y=in.readInt(), rgb=in.readInt();
                boolean cave=in.readBoolean();
                String biome=in.readUTF();
                target.put(packXZ(x,z), new CachedColumn(x,z,y,rgb,cave,biome));
            }
        }
    }

    public CachedColumn sampleAndCacheColumn(ClientLevel level, int worldX, int worldZ, int playerY, boolean caveSlice) {
        return sampleAndCacheColumn(level, worldX, worldZ, playerY, caveSlice, 32);
    }

    public CachedColumn sampleAndCacheColumn(ClientLevel level, int worldX, int worldZ, int playerY,
                                               boolean caveSlice, int caveDepth) {
        String dimKey = level.dimension().identifier().toString();
        Map<Long, CachedColumn> map = getDimensionMap(dimKey);
        long key = packXZ(worldX, worldZ);
        if (!level.hasChunk(worldX >> 4, worldZ >> 4)) return caveSlice ? null : map.get(key);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        if (caveSlice) return sampleCaveColumn(level, worldX, worldZ, playerY, caveDepth, pos);

        int sampleY = level.getHeight(Heightmap.Types.WORLD_SURFACE, worldX, worldZ) - 1;
        if (sampleY < level.getMinY()) return map.get(key);
        pos.set(worldX, sampleY, worldZ);
        BlockState state = level.getBlockState(pos);
        MapColor mapColor = state.getMapColor(level, pos);
        if (mapColor == MapColor.NONE) return map.get(key);
        String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().toString()).orElse("unknown");
        CachedColumn col = new CachedColumn(worldX, worldZ, sampleY, mapColor.col, false, biome);
        CachedColumn prev = map.get(key);
        if (!col.equals(prev)) {
            putColumn(dimKey, map, col);
            markDirty(dimKey, worldX, worldZ);
        }
        return col;
    }

    /**
     * Incrementally fills the explored map from already-loaded client chunks.
     * The cursor is a row-major index over a bounded square; callers spread the
     * work across ticks so opening the map never triggers a large synchronous scan.
     *
     * @return the next cursor, or zero when the scan window is complete
     */
    public int scanLoadedArea(ClientLevel level, int centerX, int centerZ,
                              int radius, int cursor, int budget) {
        if (cursor < 0) return -1;
        int safeRadius = Math.clamp(radius, 16, 192);
        int diameter = safeRadius * 2 + 1;
        int total = diameter * diameter;
        int start = Math.clamp(cursor, 0, total);
        int end = Math.min(total, start + Math.clamp(budget, 1, 1024));
        String dimension = level.dimension().identifier().toString();
        Map<Long, CachedColumn> map = getDimensionMap(dimension);
        for (int index = start; index < end; index++) {
            int dx = index % diameter - safeRadius;
            int dz = index / diameter - safeRadius;
            if (dx * dx + dz * dz > safeRadius * safeRadius) continue;
            int x = centerX + dx;
            int z = centerZ + dz;
            // Existing saved columns are already useful; avoid re-reading them
            // every time the map is opened.
            if (map.containsKey(packXZ(x, z))) continue;
            sampleAndCacheColumn(level, x, z, level.getMaxY() - 1, false);
        }
        return end >= total ? -1 : end;
    }

    /** Samples the nearest walkable cave floor within the configured vertical window. */
    private CachedColumn sampleCaveColumn(ClientLevel level, int x, int z, int playerY, int caveDepth,
                                           BlockPos.MutableBlockPos pos) {
        int minY = Math.max(level.getMinY() + 1, playerY - Math.clamp(caveDepth, 8, 64));
        int maxY = Math.min(level.getMaxY() - 3, playerY + 6);
        int bestY = Integer.MIN_VALUE;
        int bestDistance = Integer.MAX_VALUE;

        for (int y = maxY; y >= minY; y--) {
            pos.set(x, y, z);
            BlockState floor = level.getBlockState(pos);
            if (!floor.isSolid() || !floor.getFluidState().isEmpty()) continue;
            pos.set(x, y + 1, z);
            BlockState feet = level.getBlockState(pos);
            if (feet.isSolid() || !feet.getFluidState().isEmpty()) continue;
            pos.set(x, y + 2, z);
            BlockState head = level.getBlockState(pos);
            if (head.isSolid() || !head.getFluidState().isEmpty()) continue;
            if (level.canSeeSky(pos)) continue;

            int distance = Math.abs((y + 1) - playerY);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestY = y;
                if (distance <= 1) break;
            }
        }

        if (bestY == Integer.MIN_VALUE) return null;
        pos.set(x, bestY, z);
        BlockState state = level.getBlockState(pos);
        MapColor color = state.getMapColor(level, pos);
        if (color == MapColor.NONE) return null;
        String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().toString()).orElse("unknown");
        return new CachedColumn(x, z, bestY, color.col, true, biome);
    }

    /** Xaero-style roof test: a configurable square of columns must contain solid overhead cover. */
    public boolean hasCaveRoof(ClientLevel level, int centerX, int playerY, int centerZ, int roofSize) {
        int size = roofSize == 1 || roofSize == 5 ? roofSize : 3;
        int radius = size / 2;
        int covered = 0;
        int required = (int) Math.ceil(size * size * 0.70);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Open sky above the player means this is not a cave, even if nearby
        // trees or overhangs happen to cover most of the sample grid.
        pos.set(centerX, Math.min(level.getMaxY() - 1, playerY + 1), centerZ);
        if (level.canSeeSky(pos)) return false;

        // A cave ceiling should be relatively close. The old 24-block search
        // incorrectly treated forest canopies and distant overhangs as cave roofs.
        int top = Math.min(level.getMaxY() - 1, playerY + 16);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean found = false;
                for (int y = playerY + 2; y <= top; y++) {
                    pos.set(centerX + dx, y, centerZ + dz);
                    BlockState state = level.getBlockState(pos);
                    if (state.isSolid() && state.getFluidState().isEmpty()
                            && !state.is(net.minecraft.tags.BlockTags.LEAVES)) {
                        found = true;
                        break;
                    }
                }
                if (found && ++covered >= required) return true;
            }
        }
        return false;
    }

    private java.util.concurrent.atomic.AtomicLong revisionCounter(String dimension, int rx, int rz) {
        return regionRevisions.computeIfAbsent(regionKey(dimension, rx, rz), ignored -> new java.util.concurrent.atomic.AtomicLong());
    }

    public Collection<CachedColumn> getRegionColumns(String dimension, int regionX, int regionZ) {
        getDimensionMap(dimension);
        Map<Long, CachedColumn> bucket = regionIndex.getOrDefault(dimension, Map.of()).get(packXZ(regionX, regionZ));
        return bucket == null ? List.of() : bucket.values();
    }

    public long getRegionRevision(String dimension, int regionX, int regionZ) {
        getDimensionMap(dimension);
        return revisionCounter(dimension, regionX, regionZ).get();
    }

    private void markDirty(String dimension, int x, int z) {
        dirtyRegions.add(regionKey(dimension, regionCoordinate(x), regionCoordinate(z)));
    }

    public CachedColumn getColumn(String dimensionKey, int x, int z) {
        return getDimensionMap(dimensionKey).get(packXZ(x, z));
    }

    public Collection<CachedColumn> getAllExplored(String dimensionKey) {
        return getDimensionMap(dimensionKey).values();
    }

    public Collection<CachedColumn> getColumnsInBounds(String dimensionKey, int minX, int minZ, int maxX, int maxZ) {
        return getColumnsInBounds(dimensionKey, minX, minZ, maxX, maxZ, 1);
    }

    public Collection<CachedColumn> getColumnsInBounds(String dimensionKey, int minX, int minZ,
                                                        int maxX, int maxZ, int stride) {
        getDimensionMap(dimensionKey);
        Map<Long, Map<Long, CachedColumn>> regions = regionIndex.getOrDefault(dimensionKey, Map.of());
        List<CachedColumn> result = new ArrayList<>();
        int minRegionX = regionCoordinate(minX), maxRegionX = regionCoordinate(maxX);
        int minRegionZ = regionCoordinate(minZ), maxRegionZ = regionCoordinate(maxZ);
        int sampleStep = Math.max(1, stride);
        for (int rx = minRegionX; rx <= maxRegionX; rx++) {
            for (int rz = minRegionZ; rz <= maxRegionZ; rz++) {
                Map<Long, CachedColumn> bucket = regions.get(packXZ(rx, rz));
                if (bucket == null) continue;
                for (CachedColumn column : bucket.values()) {
                    if (column.worldX() >= minX && column.worldX() <= maxX
                            && column.worldZ() >= minZ && column.worldZ() <= maxZ
                            && Math.floorMod(column.worldX(), sampleStep) == 0
                            && Math.floorMod(column.worldZ(), sampleStep) == 0) result.add(column);
                }
            }
        }
        return result;
    }

    public void saveAll() {
        String saveWorld = currentWorldId;
        List<String> pending = new ArrayList<>(dirtyRegions);
        for (String key : pending) {
            if (!dirtyRegions.remove(key)) continue;
            String[] parts = key.split("\\|", 3);
            if (parts.length != 3) continue;
            String dimension = parts[0];
            int rx, rz;
            try {
                rx = Integer.parseInt(parts[1]);
                rz = Integer.parseInt(parts[2]);
            } catch (NumberFormatException ignored) { continue; }
            Map<Long, Map<Long, CachedColumn>> regions = regionIndex.get(dimension);
            if (regions == null) continue;
            Map<Long, CachedColumn> bucket = regions.get(packXZ(rx, rz));
            if (bucket == null) continue;
            List<CachedColumn> snapshot = new ArrayList<>(bucket.values());
            saveExecutor.execute(() -> writeRegion(saveWorld, dimension, rx, rz, snapshot));
        }
    }

    private void writeRegion(String worldId, String dimension, int rx, int rz, List<CachedColumn> columns) {
        Path directory = getRegionDirectory(worldId, dimension);
        Path target = directory.resolve("r_" + rx + "_" + rz + ".vrr");
        Path temp = directory.resolve(target.getFileName() + ".tmp");
        try {
            Files.createDirectories(directory);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(REGION_MAGIC);
                out.writeInt(columns.size());
                for (CachedColumn c : columns) {
                    out.writeInt(c.worldX()); out.writeInt(c.worldZ()); out.writeInt(c.y()); out.writeInt(c.rgb());
                    out.writeBoolean(c.cave()); out.writeUTF(c.biome() == null ? "unknown" : c.biome());
                }
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException unsupportedAtomicMove) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            if (currentWorldId.equals(worldId)) dirtyRegions.add(regionKey(dimension, rx, rz));
            try { Files.deleteIfExists(temp); } catch (IOException ignoredDelete) {}
        }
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
                putColumn(dimensionKey, target, new CachedColumn(x,z,y,rgb,cave,biome));
                markDirty(dimensionKey, x, z);
                imported++;
            }
        }
        saveAll();
        return imported;
    }

    public int importLocalAnvilSave(String dimensionKey, Path regionDirectory) throws IOException {
        int minY = "minecraft:overworld".equals(dimensionKey) ? -64 : 0;
        int heightmapBits = "minecraft:the_nether".equals(dimensionKey) ? 8 : 9;
        Map<Long, CachedColumn> target = getDimensionMap(dimensionKey);
        long imported = AnvilRegionReader.forEachRegionColumn(regionDirectory, minY, heightmapBits, column -> {
            String biome = column.biome() == null ? "unknown" : column.biome();
            int rgb = approximateBiomeColor(biome);
            putColumn(dimensionKey, target, new CachedColumn(column.x(), column.z(), column.y(), rgb, false, biome));
            markDirty(dimensionKey, column.x(), column.z());
        });
        saveAll();
        return (int) Math.min(Integer.MAX_VALUE, imported);
    }

    public void cacheSeedBiomePatch(String dimensionKey, int originX, int originZ, int step, String biome) {
        if (step < 1 || step > 16) return;
        Map<Long, CachedColumn> target = getDimensionMap(dimensionKey);
        int color = approximateBiomeColor(biome);
        for (int dx = 0; dx < step; dx++) {
            for (int dz = 0; dz < step; dz++) {
                int x = originX + dx, z = originZ + dz;
                putColumn(dimensionKey, target, new CachedColumn(x, z, 64, color, false, biome));
                markDirty(dimensionKey, x, z);
            }
        }
    }

    private static int approximateBiomeColor(String biome) {
        String id = biome == null ? "" : biome.toLowerCase(Locale.ROOT);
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
                    .max(Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .orElseThrow(() -> new FileNotFoundException("No .vrmap files found in voxelradar-exports"));
        }
        return importMap(latest, dimensionKey);
    }

    public static long packXZ(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }
}