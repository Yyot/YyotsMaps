package com.voxelradar.seed;

import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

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

    /**
     * Seed-only structure placement scan. It evaluates the dimension's registered
     * structure placements against a freshly seeded placement state; it does not
     * query generated chunks or call /locate. Results are explicitly named
     * "Potential" because placement + regional biome eligibility is not proof
     * that every candidate has completed structure-start validation.
     */
    public static int findSeedCandidates(ServerLevel level, long seed, BlockPos origin,
                                         int radiusChunks, WaypointManager waypoints) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Structure placement context must be built on the server thread");
        }
        var generator = level.getChunkSource().getGenerator();
        var registryAccess = level.registryAccess();
        var noises = registryAccess.lookupOrThrow(net.minecraft.core.registries.Registries.NOISE);
        var height = net.minecraft.world.level.LevelHeightAccessor.create(level.getMinY(), level.getHeight());
        var randomState = net.minecraft.world.level.levelgen.RandomState.createForGenerator(
                noises, seed, generator, height);
        try {
            var structureSets = registryAccess.lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE_SET);
            var placementState = generator.createState(structureSets, randomState, seed);
            var sets = structureSets.listElements().toList();
            int centerChunkX = Math.floorDiv(origin.getX(), 16);
            int centerChunkZ = Math.floorDiv(origin.getZ(), 16);
            int radius = Math.clamp(radiusChunks, 8, 96);
            java.util.Set<String> emitted = new java.util.HashSet<>();
            int found = 0;
            for (int cx = centerChunkX - radius; cx <= centerChunkX + radius; cx++) {
                for (int cz = centerChunkZ - radius; cz <= centerChunkZ + radius; cz++) {
                    for (var setHolder : sets) {
                        var set = setHolder.value();
                        var placement = set.placement();
                        if (!placement.isStructureChunk(placementState, cx, cz)
                                || !placement.applyAdditionalChunkRestrictions(cx, cz, seed)) continue;
                        var locate = placement.getLocatePos(new net.minecraft.world.level.ChunkPos(cx, cz));
                        for (var entry : set.structures()) {
                            String id = entry.structure().unwrapKey()
                                    .map(key -> key.identifier().toString()).orElse("minecraft:unknown");
                            String unique = id + "@" + locate.getX() + "," + locate.getZ();
                            if (!emitted.add(unique)) continue;
                            String path = id.substring(id.indexOf(':') + 1);
                            String name = "Potential " + java.util.Arrays.stream(path.split("_"))
                                    .filter(part -> !part.isBlank())
                                    .map(part -> Character.toUpperCase(part.charAt(0)) + part.substring(1))
                                    .collect(java.util.stream.Collectors.joining(" "));
                            int index = waypoints.getWaypointsForDimension(level.dimension().identifier().toString()).size() + 1;
                            waypoints.addWaypoint(new Waypoint(name, locate.getX(), level.getSeaLevel(),
                                    locate.getZ(), WaypointManager.pickColor(index),
                                    level.dimension().identifier().toString(), true, "Seed Structure Candidates"));
                            if (++found >= 256) return found;
                        }
                    }
                }
            }
            return found;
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
