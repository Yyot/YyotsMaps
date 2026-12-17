package com.voxelradar.seed;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SlimeClusterFinderTest {
    @Test
    void resultsAreDeterministicAndPatternsMatchVanillaChunkTest() {
        long seed = 123456789L;
        List<SlimeClusterFinder.Cluster> first =
                SlimeClusterFinder.findPatterns(seed, -3, 7, 12, 20);
        List<SlimeClusterFinder.Cluster> second =
                SlimeClusterFinder.findPatterns(seed, -3, 7, 12, 20);

        assertEquals(first, second);
        assertFalse(first.isEmpty());
        assertEquals(first.size(), new HashSet<>(first.stream()
                .map(SlimeClusterFinder.Cluster::pattern).toList()).size());

        for (SlimeClusterFinder.Cluster cluster : first) {
            int counted = 0;
            for (int z = 0; z < 5; z++) {
                for (int x = 0; x < 5; x++) {
                    boolean expected = SlimeChunkFinder.isSlimeChunk(
                            seed, cluster.originChunkX() + x, cluster.originChunkZ() + z);
                    assertEquals(expected, cluster.isSlimeAt(x, z));
                    if (expected) counted++;
                }
            }
            assertEquals(counted, cluster.slimeCount());
        }
        for (int i = 1; i < first.size(); i++) {
            assertTrue(first.get(i - 1).slimeCount() >= first.get(i).slimeCount());
        }
    }

    @Test
    void invalidSearchArgumentsReturnNoResults() {
        assertTrue(SlimeClusterFinder.findPatterns(1L, 0, 0, -1, 10).isEmpty());
        assertTrue(SlimeClusterFinder.findPatterns(1L, 0, 0, 10, 0).isEmpty());
    }
}
