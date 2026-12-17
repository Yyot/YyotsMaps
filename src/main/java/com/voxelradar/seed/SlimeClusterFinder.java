package com.voxelradar.seed;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Searches a local seed window for dense 5x5 slime-chunk arrangements.
 * Each result describes one 5x5 chunk window; duplicate bit patterns are
 * collapsed while retaining the closest occurrence to the search origin.
 */
public final class SlimeClusterFinder {
    private static final int WINDOW = 5;

    private SlimeClusterFinder() {}

    public record Cluster(int originChunkX, int originChunkZ, int slimeCount,
                          long pattern, double distanceSquared) {
        public int centerBlockX() { return (originChunkX + 2) * 16 + 8; }
        public int centerBlockZ() { return (originChunkZ + 2) * 16 + 8; }

        /** Returns true when the local (x,z) cell in this 5x5 window is slime. */
        public boolean isSlimeAt(int x, int z) {
            if (x < 0 || x >= WINDOW || z < 0 || z >= WINDOW) return false;
            return (pattern & (1L << (z * WINDOW + x))) != 0;
        }
    }

    public static java.util.concurrent.CompletableFuture<List<Cluster>> searchAndSave(
            long seed, int centerChunkX, int centerChunkZ, int radiusChunks, int maxResults, Path catalogFile) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            List<Cluster> results = findPatterns(seed, centerChunkX, centerChunkZ, radiusChunks, maxResults);
            StringBuilder output = new StringBuilder("originChunkX,originChunkZ,centerBlockX,centerBlockZ,slimeCount,pattern\\n");
            for (Cluster cluster : results) {
                output.append(cluster.originChunkX()).append(',')
                        .append(cluster.originChunkZ()).append(',')
                        .append(cluster.centerBlockX()).append(',')
                        .append(cluster.centerBlockZ()).append(',')
                        .append(cluster.slimeCount()).append(',')
                        .append(Long.toUnsignedString(cluster.pattern(), 16)).append('\\n');
            }
            try {
                Files.createDirectories(catalogFile.getParent());
                Files.writeString(catalogFile, output);
            } catch (IOException ex) {
                throw new java.util.concurrent.CompletionException(ex);
            }
            return results;
        });
    }

    public static List<Cluster> findPatterns(long seed, int centerChunkX, int centerChunkZ,
                                              int radiusChunks, int maxResults) {
        if (radiusChunks < 0 || maxResults <= 0) return List.of();
        int radius = Math.min(radiusChunks, 512);
        Map<Long, Cluster> unique = new LinkedHashMap<>();

        for (int originX = centerChunkX - radius; originX <= centerChunkX + radius; originX++) {
            for (int originZ = centerChunkZ - radius; originZ <= centerChunkZ + radius; originZ++) {
                long pattern = 0L;
                int count = 0;
                for (int z = 0; z < WINDOW; z++) {
                    for (int x = 0; x < WINDOW; x++) {
                        if (SlimeChunkFinder.isSlimeChunk(seed, originX + x, originZ + z)) {
                            pattern |= 1L << (z * WINDOW + x);
                            count++;
                        }
                    }
                }
                if (count == 0) continue;
                double dx = originX + 2.0 - centerChunkX;
                double dz = originZ + 2.0 - centerChunkZ;
                Cluster candidate = new Cluster(originX, originZ, count, pattern, dx * dx + dz * dz);
                Cluster previous = unique.get(pattern);
                if (previous == null || candidate.distanceSquared() < previous.distanceSquared()) {
                    unique.put(pattern, candidate);
                }
            }
        }

        List<Cluster> results = new ArrayList<>(unique.values());
        results.sort(Comparator.comparingInt(Cluster::slimeCount).reversed()
                .thenComparingDouble(Cluster::distanceSquared)
                .thenComparingInt(Cluster::originChunkX)
                .thenComparingInt(Cluster::originChunkZ));
        return results.subList(0, Math.min(maxResults, results.size()));
    }
}
