package com.voxelradar.map;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * CPU-side chunk-section mesh builder and region/LOD cache.
 *
 * Produces exposed-face geometry in block-local coordinates, grouped by
 * 16x16x16 section. The cache is deliberately independent of Minecraft's
 * rendering classes so mesh generation can run off-thread; a render backend
 * can upload the immutable vertex arrays on the render thread.
 */
public final class WorldExplorerMeshCache {
    public static final int SECTION_SIZE = 16;
    private static final int MAX_MESHES = 1024;
    private static final Map<CacheKey, Entry> CACHE = new LinkedHashMap<>(512, 0.75f, true);

    private WorldExplorerMeshCache() {}

    public record Block(int x, int y, int z, int color, String blockId, String stateKey, boolean opaque) {
        public Block(int x, int y, int z, int color, String blockId, boolean opaque) {
            this(x, y, z, color, blockId, blockId, opaque);
        }
    }
    public record Vertex(float x, float y, float z, int color, float nx, float ny, float nz) {}
    public record Mesh(List<Vertex> vertices, int blockCount, int faceCount, int lod,
                       List<Block> sourceBlocks) {
        public Mesh {
            vertices = List.copyOf(vertices);
            sourceBlocks = List.copyOf(sourceBlocks);
        }
        public Mesh(List<Vertex> vertices, int blockCount, int faceCount, int lod) {
            this(vertices, blockCount, faceCount, lod, List.of());
        }
        public boolean isEmpty() { return vertices.isEmpty(); }
    }
    public record SectionKey(String dimension, int sectionX, int sectionY, int sectionZ) {}
    private record CacheKey(SectionKey section, int lod) {}
    private record Entry(long revision, int lod, Mesh mesh) {}

    /** Build/reuse one section mesh. A larger LOD stride reduces geometry with distance. */
    public static Mesh getOrBuild(SectionKey key, long revision,
                                  Collection<Block> source, int lod) {
        int stride = Math.max(1, Math.min(8, lod));
        CacheKey cacheKey = new CacheKey(key, stride);
        synchronized (CACHE) {
            Entry old = CACHE.get(cacheKey);
            if (old != null && old.revision == revision && old.lod == stride) return old.mesh;
        }

        // Expensive geometry work deliberately happens outside the cache lock:
        // independent sections can now mesh concurrently on the preview pool.
        Mesh mesh = build(source, stride);
        synchronized (CACHE) {
            Entry current = CACHE.get(cacheKey);
            if (current != null && current.revision == revision) return current.mesh;
            CACHE.put(cacheKey, new Entry(revision, stride, mesh));
            while (CACHE.size() > MAX_MESHES) CACHE.remove(CACHE.keySet().iterator().next());
        }
        return mesh;
    }

    public static void invalidate(SectionKey key) { synchronized (CACHE) { CACHE.keySet().removeIf(cacheKey -> cacheKey.section().equals(key)); } }
    public static void clear() { synchronized (CACHE) { CACHE.clear(); } }
    public static int cachedSectionCount() { synchronized (CACHE) { return CACHE.size(); } }

    public static Mesh build(Collection<Block> source, int lod) {
        int stride = Math.max(1, Math.min(8, lod));
        Map<Long, Block> blocks = new HashMap<>();
        for (Block block : source) {
            if (Math.floorMod(block.x(), stride) != 0 || Math.floorMod(block.y(), stride) != 0
                    || Math.floorMod(block.z(), stride) != 0) continue;
            blocks.put(pack(block.x(), block.y(), block.z()), block);
        }
        List<Vertex> vertices = new ArrayList<>(blocks.size() * 24);
        int faces = 0;
        for (Block block : blocks.values()) {
            float x = block.x(), y = block.y(), z = block.z();
            float size = stride;
            for (int face = 0; face < 6; face++) {
                int dx = face == 0 ? -stride : face == 1 ? stride : 0;
                int dy = face == 2 ? -stride : face == 3 ? stride : 0;
                int dz = face == 4 ? -stride : face == 5 ? stride : 0;
                Block neighbor = blocks.get(pack(block.x() + dx, block.y() + dy, block.z() + dz));
                if (block.opaque() && neighbor != null && neighbor.opaque()) continue;
                addFace(vertices, x, y, z, size, face, block.color());
                faces++;
            }
        }
        return new Mesh(vertices, blocks.size(), faces, stride, List.copyOf(blocks.values()));
    }

    private static void addFace(List<Vertex> out, float x, float y, float z, float s, int face, int color) {
        float[][] p = switch (face) {
            case 0 -> new float[][]{{x,y,z},{x,y,z+s},{x,y+s,z+s},{x,y+s,z}};
            case 1 -> new float[][]{{x+s,y,z+s},{x+s,y,z},{x+s,y+s,z},{x+s,y+s,z+s}};
            case 2 -> new float[][]{{x,y,z+s},{x,y,z},{x+s,y,z},{x+s,y,z+s}};
            case 3 -> new float[][]{{x,y+s,z},{x,y+s,z+s},{x+s,y+s,z+s},{x+s,y+s,z}};
            case 4 -> new float[][]{{x+s,y,z},{x,y,z},{x,y+s,z},{x+s,y+s,z}};
            default -> new float[][]{{x,y,z+s},{x+s,y,z+s},{x+s,y+s,z+s},{x,y+s,z+s}};
        };
        float nx = face == 0 ? -1 : face == 1 ? 1 : 0;
        float ny = face == 2 ? -1 : face == 3 ? 1 : 0;
        float nz = face == 4 ? -1 : face == 5 ? 1 : 0;
        int[][] triangles = {{0,1,2},{0,2,3}};
        for (int[] triangle : triangles) for (int index : triangle) {
            float shade = face == 3 ? 1.0f : face == 2 ? 0.82f : face < 2 ? 0.68f : 0.76f;
            out.add(new Vertex(p[index][0], p[index][1], p[index][2],
                    shade(color, shade), nx, ny, nz));
        }
    }

    private static int shade(int color, float factor) {
        int r = Math.clamp((int) (((color >>> 16) & 255) * factor), 0, 255);
        int g = Math.clamp((int) (((color >>> 8) & 255) * factor), 0, 255);
        int b = Math.clamp((int) ((color & 255) * factor), 0, 255);
        return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
