package com.voxelradar.seed;

import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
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
