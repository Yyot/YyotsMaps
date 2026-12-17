package com.voxelradar.seed;

import java.util.Random;

/**
 * Vanilla Java Edition slime-chunk test used by the classic chunk RNG.
 * Coordinates are chunk coordinates, not block coordinates.
 */
public final class SlimeChunkFinder {
    private SlimeChunkFinder() {}

    public static boolean isSlimeChunk(long worldSeed, int chunkX, int chunkZ) {
        long mixedSeed = worldSeed
                + (long) chunkX * chunkX * 4_987_142L
                + (long) chunkX * 5_946_111L
                + (long) chunkZ * chunkZ * 4_392_871L
                + (long) chunkZ * 389_711L;
        return new Random(mixedSeed).nextInt(10) == 0;
    }
}
