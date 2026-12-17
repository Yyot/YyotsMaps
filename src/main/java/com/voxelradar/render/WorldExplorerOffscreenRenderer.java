package com.voxelradar.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import com.voxelradar.map.PreviewGenerationEngine;
import com.voxelradar.map.WorldExplorerMeshCache;

import java.util.List;
import java.util.OptionalDouble;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Offscreen map compositor. CPU section meshes are projected and composited
 * into a NativeImage on the preview pool, uploaded into a dedicated GPU
 * TextureTarget, then sampled by the GUI render graph as one texture.
 *
 * The target is a genuine GPU render attachment (not a per-section GUI blit).
 * The existing GUI pipeline remains responsible for waypoint, selection,
 * tooltip, and side-panel overlays after the terrain texture is submitted.
 */
public final class WorldExplorerOffscreenRenderer {
    public record Draw(WorldExplorerMeshCache.Mesh mesh, int x, int y, int size, int rotation,
                       java.util.Map<String, BakedBlockModelRasterizer.ModelShape> modelShapes) {
        public Draw(WorldExplorerMeshCache.Mesh mesh, int x, int y, int size, int rotation) {
            this(mesh, x, y, size, rotation, java.util.Map.of());
        }
    }

    private static final AtomicBoolean BUILDING = new AtomicBoolean();
    private static volatile TextureTarget target;
    private static volatile GpuSampler sampler;
    private static volatile boolean uploaded;
    private static volatile int targetWidth;
    private static volatile int targetHeight;
    private static volatile long generation;
    private static volatile int lastFrameHash;

    private WorldExplorerOffscreenRenderer() {}

    public static void submitFrame(List<Draw> draws, int width, int height, Minecraft client) {
        if (draws == null || draws.isEmpty() || width < 1 || height < 1) return;
        List<Draw> frame = List.copyOf(draws);
        int frameHash = 31 * frame.hashCode() + 31 * width + height;
        if (frameHash == lastFrameHash || !BUILDING.compareAndSet(false, true)) return;
        lastFrameHash = frameHash;
        long requestGeneration = generation;
        try {
            PreviewGenerationEngine.submit(() -> compose(frame, width, height))
                    .whenComplete((image, error) -> client.execute(() -> {
                        BUILDING.set(false);
                        if (requestGeneration != generation || error != null || image == null) {
                            if (image != null) image.close();
                            if (error != null) lastFrameHash = 0;
                            return;
                        }
                        try {
                            ensureTarget(width, height);
                            GpuTexture color = target.getColorTexture();
                            if (color == null) throw new IllegalStateException("Offscreen color attachment was not allocated");
                            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
                            encoder.writeToTexture(color, image.getPixelBytes(), 0, 0, 0, 0, width, height);
                            encoder.submit();
                            uploaded = true;
                        } catch (Throwable uploadFailure) {
                            uploaded = false;
                            lastFrameHash = 0;
                        } finally {
                            image.close();
                        }
                    }));
        } catch (RejectedExecutionException overloaded) {
            BUILDING.set(false);
            lastFrameHash = 0;
        }
    }

    private static NativeImage compose(List<Draw> draws, int width, int height) {
        NativeImage image = new NativeImage(width, height, false);
        try {
            for (Draw draw : draws) {
                int[] source = WorldExplorerMeshTextureCache.rasterizePixels(draw.mesh(), draw.rotation(), draw.modelShapes());
                int half = draw.size() / 2;
                int left = draw.x() - half, top = draw.y() - half;
                int right = left + draw.size(), bottom = top + draw.size();
                int clipLeft = Math.max(0, left), clipTop = Math.max(0, top);
                int clipRight = Math.min(width, right), clipBottom = Math.min(height, bottom);
                if (clipLeft >= clipRight || clipTop >= clipBottom) continue;
                for (int y = clipTop; y < clipBottom; y++) {
                    int sy = Math.clamp((int) ((long) (y - top) * 256 / Math.max(1, draw.size())), 0, 255);
                    for (int x = clipLeft; x < clipRight; x++) {
                        int sx = Math.clamp((int) ((long) (x - left) * 256 / Math.max(1, draw.size())), 0, 255);
                        int color = source[sy * 256 + sx];
                        if ((color >>> 24) != 0) image.setPixel(x, y, color);
                    }
                }
            }
            return image;
        } catch (Throwable failure) {
            image.close();
            throw failure;
        }
    }

    private static void ensureTarget(int width, int height) {
        if (target == null) {
            target = new TextureTarget("voxelradar-world-explorer", width, height,
                    GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
            targetWidth = width;
            targetHeight = height;
            uploaded = false;
        } else if (targetWidth != width || targetHeight != height) {
            target.resize(width, height);
            targetWidth = width;
            targetHeight = height;
            uploaded = false;
        }
        if (sampler == null) {
            sampler = RenderSystem.getDevice().createSampler(
                    AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                    FilterMode.NEAREST, FilterMode.NEAREST, 1, OptionalDouble.empty());
        }
    }

    public static void blit(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        TextureTarget current = target;
        GpuSampler currentSampler = sampler;
        if (!uploaded || current == null || currentSampler == null) return;
        GpuTextureView view = current.getColorTextureView();
        if (view != null) graphics.blit(view, currentSampler, x0, y0, x1, y1,
                0.0f, 1.0f, 0.0f, 1.0f);
    }

    public static void release() {
        generation++;
        lastFrameHash = 0;
        uploaded = false;
        BUILDING.set(false);
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
        if (sampler != null) {
            sampler.close();
            sampler = null;
        }
        targetWidth = 0;
        targetHeight = 0;
    }
}
