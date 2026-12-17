package com.voxelradar.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.voxelradar.map.WorldExplorerMeshCache;
import com.voxelradar.map.PreviewGenerationEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GPU texture cache for prebuilt chunk-section meshes.
 * Mesh construction is CPU-side; section images are uploaded once and then
 * composited by the GUI renderer, avoiding thousands of per-block GUI calls.
 */
public final class WorldExplorerMeshTextureCache {
    private static final int SIZE = 256;
    private static final int MAX_TEXTURES = 96;
    private static final Map<String, Entry> TEXTURES = new LinkedHashMap<>(128, 0.75f, true);
    private static long generation;

    private record Entry(long revision, int rotationBucket, int lod, Identifier id) {}
    private WorldExplorerMeshTextureCache() {}

    /**
     * Returns the stable texture identifier immediately and rasterizes its CPU
     * pixels on the bounded preview pool. Texture registration/upload is
     * marshalled back to the client thread; the first frame may show the
     * missing-texture placeholder until the upload completes.
     */
    public static synchronized Identifier getTexture(WorldExplorerMeshCache.SectionKey key, long revision,
                                                       WorldExplorerMeshCache.Mesh mesh, float rotationDeg) {
        int rotation = Math.floorMod(Math.round(rotationDeg), 360);
        String cacheKey = key.dimension() + "|" + key.sectionX() + "|" + key.sectionY() + "|" + key.sectionZ() + "|lod" + mesh.lod();
        Entry old = TEXTURES.get(cacheKey);
        if (old != null && old.revision == revision && old.rotationBucket == rotation && old.lod == mesh.lod()) return old.id;
        Minecraft client = Minecraft.getInstance();
        if (old != null) client.getTextureManager().release(old.id);
        Identifier id = Identifier.fromNamespaceAndPath("voxelradar3d",
                "explorer_sections/" + sanitize(cacheKey) + "_" + revision + "_" + rotation + "_" + mesh.lod());
        Entry entry = new Entry(revision, rotation, mesh.lod(), id);
        TEXTURES.put(cacheKey, entry);
        long requestedGeneration = generation;
        try {
            PreviewGenerationEngine.submit(() -> rasterize(mesh, rotation))
                    .whenComplete((pixels, error) -> client.execute(() -> registerIfCurrent(
                            cacheKey, entry, requestedGeneration, pixels, error)));
        } catch (java.util.concurrent.RejectedExecutionException overloaded) {
            TEXTURES.remove(cacheKey);
            return null;
        }
        while (TEXTURES.size() > MAX_TEXTURES) {
            String oldest = TEXTURES.keySet().iterator().next();
            Entry removed = TEXTURES.remove(oldest);
            client.getTextureManager().release(removed.id);
        }
        return id;
    }

    private static synchronized void registerIfCurrent(String cacheKey, Entry entry, long requestedGeneration,
                                                        int[] pixels, Throwable error) {
        if (requestedGeneration != generation || TEXTURES.get(cacheKey) != entry) return;
        if (error != null || pixels == null) {
            TEXTURES.remove(cacheKey);
            return;
        }
        Minecraft.getInstance().getTextureManager().registerProvider(entry.id, new ImageProvider(pixels));
    }

    public static synchronized void releaseAll() {
        generation++;
        Minecraft client = Minecraft.getInstance();
        for (Entry entry : TEXTURES.values()) client.getTextureManager().release(entry.id);
        TEXTURES.clear();
    }

    public static int[] rasterizePixels(WorldExplorerMeshCache.Mesh mesh, int rotationDeg) {
        return rasterize(mesh, rotationDeg);
    }

    public static int[] rasterizePixels(WorldExplorerMeshCache.Mesh mesh, int rotationDeg,
                                        java.util.Map<String, BakedBlockModelRasterizer.ModelShape> shapes) {
        if (mesh.lod() == 1 && shapes != null && !shapes.isEmpty()) {
            return BakedBlockModelRasterizer.rasterize(mesh, rotationDeg, shapes);
        }
        return rasterize(mesh, rotationDeg);
    }

    public static int[] rasterizeCubePixels(WorldExplorerMeshCache.Mesh mesh, int rotationDeg) {
        return rasterize(mesh, rotationDeg);
    }

    private static int[] rasterize(WorldExplorerMeshCache.Mesh mesh, int rotationDeg) {
        int[] pixels = new int[SIZE * SIZE];
        double angle = Math.toRadians(rotationDeg);
        double cos = Math.cos(angle), sin = Math.sin(angle);
        var vertices = mesh.vertices();
        for (int i = 0; i + 2 < vertices.size(); i += 3) {
            var a = vertices.get(i);
            var b = vertices.get(i + 1);
            var c = vertices.get(i + 2);
            float[] pa = project(a.x(), a.y(), a.z(), cos, sin);
            float[] pb = project(b.x(), b.y(), b.z(), cos, sin);
            float[] pc = project(c.x(), c.y(), c.z(), cos, sin);
            fillTriangle(pixels, pa, pb, pc, a.color());
        }
        return pixels;
    }

    private static float[] project(float x, float y, float z, double cos, double sin) {
        double dx = x - 8.0, dz = z - 8.0;
        double rx = dx * cos - dz * sin;
        double rz = dx * sin + dz * cos;
        return new float[]{(float) (128 + (rx - rz) * 7.0),
                (float) (128 + (rx + rz) * 3.5 - (y - 8.0) * 5.0)};
    }

    private static void fillTriangle(int[] pixels, float[] a, float[] b, float[] c, int color) {
        float area = edge(a[0], a[1], b[0], b[1], c[0], c[1]);
        if (Math.abs(area) < 0.0001f) return;
        int minX = Math.clamp((int) Math.floor(Math.min(a[0], Math.min(b[0], c[0]))), 0, SIZE - 1);
        int maxX = Math.clamp((int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))), 0, SIZE - 1);
        int minY = Math.clamp((int) Math.floor(Math.min(a[1], Math.min(b[1], c[1]))), 0, SIZE - 1);
        int maxY = Math.clamp((int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))), 0, SIZE - 1);
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            float px = x + 0.5f, py = y + 0.5f;
            float w0 = edge(b[0], b[1], c[0], c[1], px, py);
            float w1 = edge(c[0], c[1], a[0], a[1], px, py);
            float w2 = edge(a[0], a[1], b[0], b[1], px, py);
            if ((area > 0 && w0 >= 0 && w1 >= 0 && w2 >= 0)
                    || (area < 0 && w0 <= 0 && w1 <= 0 && w2 <= 0)) pixels[y * SIZE + x] = color;
        }
    }

    private static float edge(float ax, float ay, float bx, float by, float px, float py) {
        return (px - ax) * (by - ay) - (py - ay) * (bx - ax);
    }

    private static String sanitize(String value) {
        return value.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private record ImageProvider(int[] pixels)
            implements TextureProvider<TextureContents, TextureResources> {
        @Override
        public TextureContents prepareState(ResourceManager resourceManager, Identifier identifier) {
            NativeImage image = new NativeImage(SIZE, SIZE, false);
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++)
                image.setPixel(x, y, pixels[y * SIZE + x]);
            return new TextureContents(image, null);
        }
        @Override public TextureContents missingState() { return TextureContents.createMissing(); }
        @Override public TextureResources createTexture(TextureContents state, Identifier identifier) {
            return TextureResources.from2dImage(identifier::toString, state.image());
        }
        @Override public void dumpContents(Identifier identifier, Path outputDirectory, TextureResources texture) {
            texture.dumpContents(identifier, outputDirectory);
        }
        @Override public void releaseTexture(TextureResources texture) { texture.close(); }
    }
}
