package com.voxelradar.seed;

import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.List;

public final class SeedStructureFinder {
    private static final String[][] TAGS = {
            {"VILLAGE", "Village"}, {"MINESHAFT", "Mineshaft"}, {"SHIPWRECK", "Shipwreck"},
            {"RUINED_PORTAL", "Ruined Portal"}, {"OCEAN_RUIN", "Ocean Ruin"},
            {"ABANDONED_CAMP", "Abandoned Camp"}, {"ON_WOODLAND_MANSION_MAPS", "Woodland Mansion"},
            {"ON_OCEAN_MONUMENT_MAPS", "Ocean Monument"}, {"ON_TREASURE_MAPS", "Buried Treasure"},
            {"ON_TRIAL_CHAMBERS_MAPS", "Trial Chambers"}, {"ON_ANCIENT_CITY_MAPS", "Ancient City"},
            {"ON_MINESHAFT_MAPS", "Mineshaft"}
    };

    private SeedStructureFinder() {}

    public record PieceBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}
    public record StructurePreview(String id, String label, PieceBounds bounds, List<PieceBounds> pieces) {
        public StructurePreview { pieces = List.copyOf(pieces); }
    }
    public record Preview(long seed, String dimension, List<StructurePreview> structures) {
        public Preview { structures = List.copyOf(structures); }
    }

    private static volatile Preview latestPreview = new Preview(0L, "minecraft:overworld", List.of());

    public static Preview latestPreview() { return latestPreview; }

    /**
     * Generates real StructureStart objects for the requested seed and dimension.
     * StructureSet.tryGenerateStartInChunk performs the generator's structure
     * start and biome eligibility checks; only successful starts are returned.
     * This is still preview-only: no chunks are loaded, written, or decorated.
     */
    public static int findSeedCandidates(ServerLevel level, long seed, BlockPos origin,
                                         int radiusChunks, WaypointManager waypoints) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Structure preview context must be built on the server thread");
        }
        var generator = level.getChunkSource().getGenerator();
        var registryAccess = level.registryAccess();
        var noises = registryAccess.lookupOrThrow(net.minecraft.core.registries.Registries.NOISE);
        var height = net.minecraft.world.level.LevelHeightAccessor.create(level.getMinY(), level.getHeight());
        var randomState = net.minecraft.world.level.levelgen.RandomState.createForGenerator(
                noises, seed, generator, height);
        List<StructurePreview> previews = new java.util.ArrayList<>();
        java.util.Set<String> emitted = new java.util.HashSet<>();
        try {
            var structureSets = registryAccess.lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE_SET);
            var structureState = generator.createState(structureSets, randomState, seed);
            var climateSampler = randomState.createClimateSampler(
                    net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED);
            int centerChunkX = Math.floorDiv(origin.getX(), 16);
            int centerChunkZ = Math.floorDiv(origin.getZ(), 16);
            int radius = Math.clamp(radiusChunks, 8, 48);
            int examined = 0;
            for (int cx = centerChunkX - radius; cx <= centerChunkX + radius; cx++) {
                for (int cz = centerChunkZ - radius; cz <= centerChunkZ + radius; cz++) {
                    var chunkPos = new net.minecraft.world.level.ChunkPos(cx, cz);
                    for (var setHolder : structureState.possibleStructureSets()) {
                        var set = setHolder.value();
                        if (!set.placement().isStructureChunk(structureState, cx, cz)
                                || !set.placement().applyAdditionalChunkRestrictions(cx, cz, seed)) continue;
                        var start = set.tryGenerateStartInChunk(generator, registryAccess, structureState,
                                chunkPos, height, level.getStructureTemplateManager(), level.dimension(),
                                climateSampler);
                        if (start == null || start.getPieces().isEmpty()) continue;
                        var structure = start.getStructure();
                        var entry = set.structures().stream()
                                .filter(candidate -> candidate.structure().value() == structure)
                                .findFirst().orElse(null);
                        if (entry == null) continue;
                        String id = entry.structure().unwrapKey()
                                .map(key -> key.identifier().toString()).orElse("minecraft:unknown");
                        var box = start.getBoundingBox();
                        String unique = id + "@" + box.minX() + "," + box.minY() + "," + box.minZ();
                        if (!emitted.add(unique)) continue;
                        PieceBounds bounds = new PieceBounds(box.minX(), box.minY(), box.minZ(),
                                box.maxX(), box.maxY(), box.maxZ());
                        List<PieceBounds> pieces = start.getPieces().stream().map(piece -> {
                            var pieceBox = piece.getBoundingBox();
                            return new PieceBounds(pieceBox.minX(), pieceBox.minY(), pieceBox.minZ(),
                                    pieceBox.maxX(), pieceBox.maxY(), pieceBox.maxZ());
                        }).toList();
                        String pathName = id.substring(id.indexOf(':') + 1);
                        String label = java.util.Arrays.stream(pathName.split("_"))
                                .filter(part -> !part.isBlank())
                                .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1))
                                .collect(java.util.stream.Collectors.joining(" "));
                        previews.add(new StructurePreview(id, label, bounds, pieces));
                        int index = waypoints.getWaypointsForDimension(level.dimension().identifier().toString()).size() + 1;
                        waypoints.addWaypoint(new Waypoint(label, (box.minX() + box.maxX()) / 2,
                                box.minY(), (box.minZ() + box.maxZ()) / 2,
                                WaypointManager.pickColor(index), level.dimension().identifier().toString(),
                                true, "Validated Seed Structures"));
                        if (previews.size() >= 256) {
                            latestPreview = new Preview(seed, level.dimension().identifier().toString(), previews);
                            return previews.size();
                        }
                    }
                    // Bound the worst-case work if a datapack supplies many structure sets.
                    if (++examined > (radius * 2 + 1) * (radius * 2 + 1)) break;
                }
            }
            latestPreview = new Preview(seed, level.dimension().identifier().toString(), previews);
            return previews.size();
        } finally {
            randomState.garbageCollect();
        }
    }

    /** Uses the active Java generator's structure placement search, not the /locate command. */
    public static int findNearestForTags(MinecraftServer server, String dimension, BlockPos origin,
                                         WaypointManager waypoints) throws Exception {
        Object dimensionKey = switch (dimension) {
            case "minecraft:the_nether" -> Level.NETHER;
            case "minecraft:the_end" -> Level.END;
            default -> Level.OVERWORLD;
        };
        Object level = server.getClass().getMethod("getLevel", net.minecraft.resources.ResourceKey.class)
                .invoke(server, dimensionKey);
        Class<?> tags = Class.forName("net.minecraft.tags.StructureTags");
        var locate = level.getClass().getMethod("findNearestMapStructure",
                net.minecraft.tags.TagKey.class, BlockPos.class, int.class, boolean.class);
        int found = 0;
        for (String[] entry : TAGS) {
            try {
                Object tag = tags.getField(entry[0]).get(null);
                Object result = locate.invoke(level, tag, origin, 1000, false);
                if (result instanceof BlockPos pos) {
                    int index = waypoints.getWaypointsForDimension(dimension).size() + 1;
                    waypoints.addWaypoint(new Waypoint(entry[1], pos.getX(), pos.getY(), pos.getZ(),
                            WaypointManager.pickColor(index), dimension, true, "Seed Structures"));
                    found++;
                }
            } catch (NoSuchFieldException ignored) {
                // Version-specific tags are skipped.
            }
        }
        return found;
    }
}
