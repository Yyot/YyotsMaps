package com.voxelradar.render;

import com.voxelradar.map.WorldExplorerMeshCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-thread capture of vanilla baked block-model geometry for the near LOD.
 * Only immutable vertex positions and representative sprite texels leave the
 * render thread; the preview worker can then rasterize the geometry safely.
 */
public final class BakedBlockModelRasterizer {
    public record Vertex(float x, float y, float z, int color) {}
    public record Triangle(Vertex a, Vertex b, Vertex c) {}
    public record ModelShape(List<Triangle> triangles) {
        public ModelShape { triangles = List.copyOf(triangles); }
    }

    private static final Map<String, ModelShape> SHAPES = new ConcurrentHashMap<>();
    private BakedBlockModelRasterizer() {}

    public static Map<String, ModelShape> captureShapes(WorldExplorerMeshCache.Mesh mesh) {
        if (mesh == null || mesh.lod() != 1 || mesh.sourceBlocks().isEmpty()) return Map.of();
        Minecraft client = Minecraft.getInstance();
        Map<String, ModelShape> captured = new HashMap<>();
        for (WorldExplorerMeshCache.Block block : mesh.sourceBlocks()) {
            captured.computeIfAbsent(block.stateKey(), key -> SHAPES.computeIfAbsent(key, ignored -> bake(client, block.blockId(), key)));
        }
        return Map.copyOf(captured);
    }

    private static ModelShape bake(Minecraft client, String blockId, String stateKey) {
        try {
            var identifier = Identifier.parse(blockId);
            var block = BuiltInRegistries.BLOCK.getValue(identifier);
            if (block == null) return new ModelShape(List.of());
            BlockState state = applyProperties(block.defaultBlockState(), stateKey);
            BlockModelRenderState renderState = new BlockModelRenderState();
            getResolver(client).update(renderState, state, DisplayRenderer.BLOCK_DISPLAY_CONTEXT);
            List<BlockStateModelPart> parts = renderState.setupModel(null, false);
            LinkedHashSet<BakedQuad> quads = new LinkedHashSet<>();
            for (BlockStateModelPart part : parts) {
                for (Direction direction : Direction.values()) quads.addAll(part.getQuads(direction));
                quads.addAll(part.getQuads(null));
            }
            List<Triangle> triangles = new ArrayList<>(quads.size() * 2);
            for (BakedQuad quad : quads) {
                int color = fallbackColor(blockId);
                if (quad.direction() != null) {
                    float shade = quad.direction() == Direction.UP ? 1.0f
                            : quad.direction() == Direction.DOWN ? 0.55f
                            : (quad.direction() == Direction.NORTH || quad.direction() == Direction.SOUTH) ? 0.78f : 0.88f;
                    color = shade(color, shade);
                }
                Vertex v0 = vertex(quad.position(0), color);
                Vertex v1 = vertex(quad.position(1), color);
                Vertex v2 = vertex(quad.position(2), color);
                Vertex v3 = vertex(quad.position(3), color);
                triangles.add(new Triangle(v0, v1, v2));
                triangles.add(new Triangle(v0, v2, v3));
            }
            return new ModelShape(triangles);
        } catch (Throwable ignored) {
            return new ModelShape(List.of());
        }
    }

    private static Vertex vertex(org.joml.Vector3fc p, int color) {
        return new Vertex(p.x(), p.y(), p.z(), color);
    }

    private static BlockState applyProperties(BlockState state, String stateKey) {
        int open = stateKey.indexOf('['), close = stateKey.lastIndexOf(']');
        if (open < 0 || close <= open) return state;
        String encoded = stateKey.substring(open + 1, close);
        for (String pair : encoded.split(",")) {
            int split = pair.indexOf('=');
            if (split <= 0 || split == pair.length() - 1) continue;
            var property = state.getBlock().getStateDefinition().getProperty(pair.substring(0, split).trim());
            if (property != null) state = applyProperty(state, property, pair.substring(split + 1).trim());
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(
            BlockState state, net.minecraft.world.level.block.state.properties.Property<T> property, String value) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(state);
    }

    private static int fallbackColor(String id) {
        String path = id.substring(id.indexOf(':') + 1);
        int hash = path.hashCode();
        int r = 72 + Math.floorMod(hash, 150);
        int g = 72 + Math.floorMod(hash >>> 8, 150);
        int b = 72 + Math.floorMod(hash >>> 16, 150);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static BlockModelResolver getResolver(Minecraft client) {
        return ((com.voxelradar.mixin.EntityRenderDispatcherAccessor)
                client.getEntityRenderDispatcher()).voxelradar$getBlockModelResolver();
    }

    public static int[] rasterize(WorldExplorerMeshCache.Mesh mesh, int rotationDeg,
                                  Map<String, ModelShape> shapes) {
        if (mesh.lod() != 1 || shapes == null || shapes.isEmpty()) {
            return WorldExplorerMeshTextureCache.rasterizeCubePixels(mesh, rotationDeg);
        }
        int[] pixels = new int[256 * 256];
        double angle = Math.toRadians(rotationDeg), cos = Math.cos(angle), sin = Math.sin(angle);
        List<WorldExplorerMeshCache.Block> blocks = new ArrayList<>(mesh.sourceBlocks());
        blocks.sort(Comparator.comparingInt(WorldExplorerMeshCache.Block::y)
                .thenComparingInt(WorldExplorerMeshCache.Block::x)
                .thenComparingInt(WorldExplorerMeshCache.Block::z));
        for (WorldExplorerMeshCache.Block block : blocks) {
            ModelShape shape = shapes.get(block.stateKey());
            if (shape == null || shape.triangles().isEmpty()) continue;
            for (Triangle triangle : shape.triangles()) {
                float[] a = project(triangle.a(), block, cos, sin);
                float[] b = project(triangle.b(), block, cos, sin);
                float[] c = project(triangle.c(), block, cos, sin);
                fillTriangle(pixels, a, b, c, triangle.a().color());
            }
        }
        return pixels;
    }

    private static float[] project(Vertex v, WorldExplorerMeshCache.Block block, double cos, double sin) {
        double x = block.x() + v.x(), y = block.y() + v.y(), z = block.z() + v.z();
        double dx = x - 8.0, dz = z - 8.0;
        double rx = dx * cos - dz * sin, rz = dx * sin + dz * cos;
        return new float[]{(float) (128 + (rx - rz) * 7.0),
                (float) (128 + (rx + rz) * 3.5 - (y - 8.0) * 5.0)};
    }

    private static void fillTriangle(int[] pixels, float[] a, float[] b, float[] c, int color) {
        float area = edge(a[0], a[1], b[0], b[1], c[0], c[1]);
        if (Math.abs(area) < 0.0001f || (color >>> 24) < 24) return;
        int minX = Math.clamp((int) Math.floor(Math.min(a[0], Math.min(b[0], c[0]))), 0, 255);
        int maxX = Math.clamp((int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))), 0, 255);
        int minY = Math.clamp((int) Math.floor(Math.min(a[1], Math.min(b[1], c[1]))), 0, 255);
        int maxY = Math.clamp((int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))), 0, 255);
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            float px = x + 0.5f, py = y + 0.5f;
            float w0 = edge(b[0], b[1], c[0], c[1], px, py);
            float w1 = edge(c[0], c[1], a[0], a[1], px, py);
            float w2 = edge(a[0], a[1], b[0], b[1], px, py);
            if ((area > 0 && w0 >= 0 && w1 >= 0 && w2 >= 0)
                    || (area < 0 && w0 <= 0 && w1 <= 0 && w2 <= 0)) pixels[y * 256 + x] = color;
        }
    }

    private static float edge(float ax, float ay, float bx, float by, float px, float py) {
        return (px - ax) * (by - ay) - (py - ay) * (bx - ax);
    }

    private static int multiply(int a, int b) {
        int r = (((a >>> 16) & 255) * ((b >>> 16) & 255)) / 255;
        int g = (((a >>> 8) & 255) * ((b >>> 8) & 255)) / 255;
        int bl = ((a & 255) * (b & 255)) / 255;
        return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
    }

    private static int shade(int color, float factor) {
        int r = Math.clamp((int) (((color >>> 16) & 255) * factor), 0, 255);
        int g = Math.clamp((int) (((color >>> 8) & 255) * factor), 0, 255);
        int b = Math.clamp((int) ((color & 255) * factor), 0, 255);
        return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    public static void clearCache() { SHAPES.clear(); }
}
