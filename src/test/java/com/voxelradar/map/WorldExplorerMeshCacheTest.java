package com.voxelradar.map;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WorldExplorerMeshCacheTest {
    @Test
    void removesInternalFacesBetweenAdjacentOpaqueBlocks() {
        var blocks = List.of(
                new WorldExplorerMeshCache.Block(0, 0, 0, 0xFF888888, "minecraft:stone", true),
                new WorldExplorerMeshCache.Block(1, 0, 0, 0xFF888888, "minecraft:stone", true));
        var mesh = WorldExplorerMeshCache.build(blocks, 1);
        assertEquals(2, mesh.blockCount());
        assertEquals(10, mesh.faceCount());
        assertEquals(60, mesh.vertices().size());
    }

    @Test
    void lodStrideReducesSampledBlocks() {
        var blocks = new java.util.ArrayList<WorldExplorerMeshCache.Block>();
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++)
            blocks.add(new WorldExplorerMeshCache.Block(x, y, z, 0xFF888888, "minecraft:stone", true));
        assertEquals(64, WorldExplorerMeshCache.build(blocks, 1).blockCount());
        assertEquals(8, WorldExplorerMeshCache.build(blocks, 2).blockCount());
    }

    @Test
    void retainsAllLodTiersForTheSameSection() {
        var key = new WorldExplorerMeshCache.SectionKey("minecraft:overworld", 1, 2, 3);
        var blocks = List.of(new WorldExplorerMeshCache.Block(0, 0, 0,
                0xFFFFFFFF, "minecraft:stone", true));
        WorldExplorerMeshCache.clear();
        var far = WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 8);
        var mid = WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 4);
        var near = WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 1);
        assertSame(far, WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 8));
        assertSame(mid, WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 4));
        assertSame(near, WorldExplorerMeshCache.getOrBuild(key, 7, blocks, 1));
        assertEquals(3, WorldExplorerMeshCache.cachedSectionCount());
    }

    @Test
    void cachesBySectionRevisionAndLod() {
        var key = new WorldExplorerMeshCache.SectionKey("minecraft:overworld", 0, 0, 0);
        var blocks = List.of(new WorldExplorerMeshCache.Block(0, 0, 0, 0xFFFFFFFF, "minecraft:stone", true));
        WorldExplorerMeshCache.clear();
        var first = WorldExplorerMeshCache.getOrBuild(key, 1, blocks, 1);
        var reused = WorldExplorerMeshCache.getOrBuild(key, 1, blocks, 1);
        var changed = WorldExplorerMeshCache.getOrBuild(key, 2, blocks, 1);
        assertSame(first, reused);
        assertNotSame(first, changed);
        assertEquals(1, WorldExplorerMeshCache.cachedSectionCount());
    }
}
