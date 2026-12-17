package com.voxelradar.map;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import net.jpountz.lz4.LZ4BlockInputStream;

/**
 * Minimal read-only Anvil (.mca) importer. It reads region headers and the
 * vanilla chunk NBT heightmap/biome palette without modifying world files.
 */
public final class AnvilRegionReader {
    private static final int SECTOR_BYTES = 4096;
    private static final int HEADER_BYTES = 8192;
    private static final int MAX_CHUNK_BYTES = 16 * 1024 * 1024;

    private AnvilRegionReader() {}

    public record SurfaceColumn(int x, int z, int y, String biome) {}

    public static List<SurfaceColumn> readRegionDirectory(Path directory, int minY, int heightmapBits) throws IOException {
        if (!Files.isDirectory(directory)) throw new IOException("Region directory does not exist: " + directory);
        List<SurfaceColumn> result = new ArrayList<>();
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(p -> p.getFileName().toString().matches("r\\.(-?\\d+)\\.(-?\\d+)\\.mca")).toList()) {
                result.addAll(readRegion(file, minY, heightmapBits));
            }
        }
        return result;
    }

    /** Processes one region at a time so large saves do not retain every imported column in memory. */
    public static long forEachRegionColumn(Path directory, int minY, int heightmapBits,
                                           Consumer<SurfaceColumn> consumer) throws IOException {
        if (!Files.isDirectory(directory)) throw new IOException("Region directory does not exist: " + directory);
        long total = 0;
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(p -> p.getFileName().toString().matches("r\\.(-?\\d+)\\.(-?\\d+)\\.mca")).toList()) {
                try {
                    List<SurfaceColumn> regionColumns = readRegion(file, minY, heightmapBits);
                    for (SurfaceColumn column : regionColumns) consumer.accept(column);
                    total += regionColumns.size();
                } catch (IOException ignored) {
                    // A damaged region file does not prevent importing healthy regions.
                }
            }
        }
        return total;
    }

    public static List<SurfaceColumn> readRegion(Path file, int minY, int heightmapBits) throws IOException {
        String name = file.getFileName().toString();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca").matcher(name);
        if (!matcher.matches()) throw new IOException("Not an Anvil region filename: " + name);
        int regionX = Integer.parseInt(matcher.group(1));
        int regionZ = Integer.parseInt(matcher.group(2));
        if (Files.size(file) > 128L * 1024 * 1024) throw new IOException("Region file exceeds safety limit: " + name);
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length < HEADER_BYTES) throw new IOException("Truncated region header: " + name);

        List<SurfaceColumn> columns = new ArrayList<>();
        try (DataInputStream header = new DataInputStream(new ByteArrayInputStream(bytes))) {
            for (int index = 0; index < 1024; index++) {
                int location = header.readInt();
                int sectorOffset = location >>> 8;
                int sectorCount = location & 0xFF;
                if (sectorOffset == 0 || sectorCount == 0) continue;
                long start = (long) sectorOffset * SECTOR_BYTES;
                if (start + 5 > bytes.length) continue;
                try (DataInputStream chunkHeader = new DataInputStream(new ByteArrayInputStream(bytes, (int) start, bytes.length - (int) start))) {
                    int length = chunkHeader.readInt();
                    int compression = chunkHeader.readUnsignedByte();
                    if (length < 1 || length > MAX_CHUNK_BYTES || length > sectorCount * SECTOR_BYTES - 4) continue;
                    byte[] compressed = chunkHeader.readNBytes(length - 1);
                    if (compressed.length != length - 1) continue;
                    byte[] nbt = decompress(compressed, compression);
                    Object root = readRoot(nbt);
                    if (!(root instanceof Map<?, ?> compound)) continue;
                    int localX = index & 31;
                    int localZ = index >>> 5;
                    int chunkX = number(compound.get("xPos"), regionX * 32 + localX);
                    int chunkZ = number(compound.get("zPos"), regionZ * 32 + localZ);
                    Object heightsObject = compound.get("Heightmaps");
                    if (!(heightsObject instanceof Map<?, ?> heights)) continue;
                    Object worldSurface = heights.get("WORLD_SURFACE");
                    if (!(worldSurface instanceof long[] packed) || packed.length < (256 + (64 / heightmapBits) - 1) / (64 / heightmapBits)) continue;
                    String biome = findSurfaceBiome(compound, minY, heightmapBits);
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int packedIndex = z * 16 + x;
                            int value = unpack(packed, packedIndex, heightmapBits);
                            int surfaceY = value == 0 ? minY : value + minY - 1;
                            columns.add(new SurfaceColumn(chunkX * 16 + x, chunkZ * 16 + z, surfaceY, biome));
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // One damaged/unsupported chunk must not abort the rest of a region.
                }
            }
        }
        return columns;
    }


    /** Exact block data decoded from a saved chunk section. */
    public record SavedBlock(int x, int y, int z, String blockId, Map<String, String> properties) {}
    /** Block-entity data is retained as a bounded, immutable string map for inspection. */
    public record SavedBlockEntity(int x, int y, int z, String type, String mobId, String rawSummary) {}
    public record BlockBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
    }
    public record DetailedChunk(List<SavedBlock> blocks, List<SavedBlockEntity> blockEntities) {
        public DetailedChunk {
            blocks = List.copyOf(blocks);
            blockEntities = List.copyOf(blockEntities);
        }
    }

    /**
     * Reads actual block palettes and block entities from one region file.
     * The reader is read-only and skips unsupported/global palettes rather than
     * guessing registry IDs. Coordinates are absolute world coordinates.
     */
    public static List<DetailedChunk> readDetailedRegion(Path file) throws IOException {
        return readDetailedRegion(file, null);
    }

    /** Reads only the requested world-space cuboid, keeping region inspection memory-bounded. */
    public static List<DetailedChunk> readDetailedRegion(Path file, BlockBounds bounds) throws IOException {
        String name = file.getFileName().toString();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca").matcher(name);
        if (!matcher.matches()) throw new IOException("Not an Anvil region filename: " + name);
        int regionX = Integer.parseInt(matcher.group(1));
        int regionZ = Integer.parseInt(matcher.group(2));
        if (Files.size(file) > 128L * 1024 * 1024) throw new IOException("Region file exceeds safety limit: " + name);
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length < HEADER_BYTES) throw new IOException("Truncated region header: " + name);
        List<DetailedChunk> result = new ArrayList<>();
        try (DataInputStream header = new DataInputStream(new ByteArrayInputStream(bytes))) {
            for (int index = 0; index < 1024; index++) {
                int location = header.readInt();
                int sectorOffset = location >>> 8, sectorCount = location & 0xFF;
                if (sectorOffset == 0 || sectorCount == 0) continue;
                long start = (long) sectorOffset * SECTOR_BYTES;
                if (start + 5 > bytes.length) continue;
                try (DataInputStream chunkHeader = new DataInputStream(
                        new ByteArrayInputStream(bytes, (int) start, bytes.length - (int) start))) {
                    int length = chunkHeader.readInt();
                    int compression = chunkHeader.readUnsignedByte();
                    if (length < 1 || length > MAX_CHUNK_BYTES || length > sectorCount * SECTOR_BYTES - 4) continue;
                    byte[] compressed = chunkHeader.readNBytes(length - 1);
                    if (compressed.length != length - 1) continue;
                    Object root = readRoot(decompress(compressed, compression));
                    if (!(root instanceof Map<?, ?> chunk)) continue;
                    int chunkX = number(chunk.get("xPos"), regionX * 32 + (index & 31));
                    int chunkZ = number(chunk.get("zPos"), regionZ * 32 + (index >>> 5));
                    List<SavedBlock> blocks = new ArrayList<>();
                    Object sectionsValue = chunk.get("sections");
                    if (sectionsValue instanceof List<?> sections) {
                        for (Object sectionValue : sections) {
                            if (!(sectionValue instanceof Map<?, ?> section)) continue;
                            int sectionY = number(section.get("Y"), Integer.MIN_VALUE);
                            if (sectionY == Integer.MIN_VALUE) continue;
                            Object statesValue = section.get("block_states");
                            Map<?, ?> states;
                            if (statesValue instanceof Map<?, ?> modernStates) {
                                states = modernStates;
                            } else {
                                statesValue = section.get("BlockStates");
                                if (!(statesValue instanceof Map<?, ?> legacyStates)) continue;
                                states = legacyStates;
                            }
                            Object paletteValue = states.get("palette");
                            if (!(paletteValue instanceof List<?> palette) || palette.isEmpty()) continue;
                            List<String> names = new ArrayList<>(palette.size());
                            List<Map<String, String>> properties = new ArrayList<>(palette.size());
                            for (Object entry : palette) {
                                if (!(entry instanceof Map<?, ?> item)) { names.add("minecraft:air"); properties.add(Map.of()); continue; }
                                Object blockName = item.get("Name");
                                names.add(blockName instanceof String value ? value : "minecraft:air");
                                Map<String, String> props = new HashMap<>();
                                if (item.get("Properties") instanceof Map<?, ?> p) {
                                    for (Map.Entry<?, ?> prop : p.entrySet())
                                        if (prop.getKey() instanceof String k && prop.getValue() instanceof String v) props.put(k, v);
                                }
                                properties.add(Map.copyOf(props));
                            }
                            Object dataValue = states.get("data");
                            long[] packed = dataValue instanceof long[] values ? values : new long[0];
                            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
                            int perLong = 64 / bits;
                            if (palette.size() > 1 && packed.length < (4096 + perLong - 1) / perLong) continue;
                            for (int i = 0; i < 4096; i++) {
                                int paletteIndex = palette.size() == 1 ? 0
                                        : (int) ((packed[i / perLong] >>> ((i % perLong) * bits)) & ((1L << bits) - 1));
                                if (paletteIndex < 0 || paletteIndex >= names.size()) continue;
                                String blockId = names.get(paletteIndex);
                                if ("minecraft:air".equals(blockId) || "minecraft:cave_air".equals(blockId)
                                        || "minecraft:void_air".equals(blockId)) continue;
                                int localX = i & 15, localZ = (i >>> 4) & 15, localY = (i >>> 8) & 15;
                                int worldX = chunkX * 16 + localX;
                                int worldY = sectionY * 16 + localY;
                                int worldZ = chunkZ * 16 + localZ;
                                if (bounds == null || bounds.contains(worldX, worldY, worldZ)) {
                                    blocks.add(new SavedBlock(worldX, worldY, worldZ, blockId, properties.get(paletteIndex)));
                                }
                            }
                        }
                    }
                    List<SavedBlockEntity> entities = new ArrayList<>();
                    Object beValue = chunk.get("block_entities");
                    if (!(beValue instanceof List<?>)) beValue = chunk.get("TileEntities");
                    if (beValue instanceof List<?> blockEntities) {
                        for (Object be : blockEntities) {
                            if (!(be instanceof Map<?, ?> entity)) continue;
                            int x = number(entity.get("x"), 0), y = number(entity.get("y"), 0), z = number(entity.get("z"), 0);
                            String type = entity.get("id") instanceof String id ? id : "unknown";
                            String mob = findSpawnerEntity(entity);
                            String summary = summarizeEntity(entity);
                            if (bounds == null || bounds.contains(x, y, z))
                                entities.add(new SavedBlockEntity(x, y, z, type, mob, summary));
                        }
                    }
                    if (!blocks.isEmpty() || !entities.isEmpty()) result.add(new DetailedChunk(blocks, entities));
                } catch (IOException | RuntimeException ignored) {
                    // Continue past individual malformed chunks.
                }
            }
        }
        return result;
    }

    private static String findSpawnerEntity(Map<?, ?> entity) {
        Object spawnData = entity.get("SpawnData");
        if (spawnData instanceof Map<?, ?> data) {
            Object nested = data.get("entity");
            if (nested instanceof Map<?, ?> n && n.get("id") instanceof String id) return id;
            if (data.get("id") instanceof String id) return id;
        }
        Object potentials = entity.get("SpawnPotentials");
        if (potentials instanceof List<?> list) {
            for (Object value : list) if (value instanceof Map<?, ?> potential) {
                Object data = potential.get("data");
                if (data instanceof Map<?, ?> d) {
                    Object nested = d.get("entity");
                    if (nested instanceof Map<?, ?> n && n.get("id") instanceof String id) return id;
                    if (d.get("id") instanceof String id) return id;
                }
            }
        }
        return "unknown";
    }

    private static String summarizeEntity(Map<?, ?> entity) {
        StringBuilder out = new StringBuilder();
        for (String key : List.of("CustomName", "LootTable", "Lock", "Delay", "SpawnRange", "RequiredPlayerRange")) {
            Object value = entity.get(key);
            if (value != null) {
                if (!out.isEmpty()) out.append(", ");
                out.append(key).append('=').append(String.valueOf(value));
            }
        }
        return out.toString();
    }

    private static byte[] decompress(byte[] input, int type) throws IOException {
        java.io.InputStream stream = switch (type) {
            case 1 -> new GZIPInputStream(new ByteArrayInputStream(input));
            case 2 -> new InflaterInputStream(new ByteArrayInputStream(input));
            case 3 -> new ByteArrayInputStream(input);
            case 4 -> new LZ4BlockInputStream(new ByteArrayInputStream(input));
            default -> throw new IOException("Unsupported Anvil compression type " + type);
        };
        try (stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                if (out.size() + read > MAX_CHUNK_BYTES) throw new IOException("Chunk NBT exceeds safety limit");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static Object readRoot(byte[] bytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int type = in.readUnsignedByte();
            if (type != 10) throw new IOException("Chunk root is not a compound");
            in.readUTF();
            return readPayload(in, type, 0);
        }
    }

    private static Object readPayload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 64) throw new IOException("NBT nesting limit exceeded");
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                int length = checkedLength(in.readInt());
                yield in.readNBytes(length);
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int childType = in.readUnsignedByte();
                int length = checkedLength(in.readInt());
                List<Object> list = new ArrayList<>(Math.min(length, 65536));
                for (int i = 0; i < length; i++) list.add(readPayload(in, childType, depth + 1));
                yield list;
            }
            case 10 -> {
                Map<String, Object> compound = new HashMap<>();
                while (true) {
                    int childType = in.readUnsignedByte();
                    if (childType == 0) break;
                    String name = in.readUTF();
                    compound.put(name, readPayload(in, childType, depth + 1));
                }
                yield compound;
            }
            case 11 -> {
                int length = checkedLength(in.readInt());
                int[] values = new int[length];
                for (int i = 0; i < length; i++) values[i] = in.readInt();
                yield values;
            }
            case 12 -> {
                int length = checkedLength(in.readInt());
                long[] values = new long[length];
                for (int i = 0; i < length; i++) values[i] = in.readLong();
                yield values;
            }
            default -> throw new IOException("Unknown NBT tag type " + type);
        };
    }

    private static int checkedLength(int length) throws IOException {
        if (length < 0 || length > 1_000_000) throw new IOException("Invalid NBT array/list length");
        return length;
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    private static int unpack(long[] data, int index, int bits) {
        // Heightmaps use padded long storage (floor(64 / bits) values per long),
        // unlike the continuous bit packing used by some older palette formats.
        int valuesPerLong = 64 / bits;
        int longIndex = index / valuesPerLong;
        int offset = (index % valuesPerLong) * bits;
        return (int) ((data[longIndex] >>> offset) & ((1L << bits) - 1));
    }

    private static String findSurfaceBiome(Map<?, ?> chunk, int minY, int heightmapBits) {
        Object sectionsObject = chunk.get("sections");
        if (!(sectionsObject instanceof List<?> sections)) return "unknown";
        String best = "unknown";
        int bestSectionY = Integer.MIN_VALUE;
        Object heightsObject = chunk.get("Heightmaps");
        int surfaceSection = minY >> 4;
        if (heightsObject instanceof Map<?, ?> heights && heights.get("WORLD_SURFACE") instanceof long[] packed && packed.length > 0) {
            surfaceSection = (unpack(packed, 0, heightmapBits) + minY - 1) >> 4;
        }
        for (Object item : sections) {
            if (!(item instanceof Map<?, ?> section)) continue;
            int sectionY = number(section.get("Y"), Integer.MIN_VALUE);
            if (sectionY > surfaceSection || sectionY <= bestSectionY) continue;
            Object biomesObject = section.get("biomes");
            if (!(biomesObject instanceof Map<?, ?> biomes)) continue;
            Object paletteObject = biomes.get("palette");
            if (!(paletteObject instanceof List<?> palette) || palette.isEmpty()) continue;
            Object candidate = palette.get(0);
            if (candidate instanceof String value) {
                best = value;
                bestSectionY = sectionY;
            }
        }
        return best;
    }
}
