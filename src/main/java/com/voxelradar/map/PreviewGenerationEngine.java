package com.voxelradar.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded preview-only CPU pipeline. Workers may sample immutable, dimension-
 * scoped generator inputs with a fresh per-seed RandomState, or mesh immutable
 * block snapshots. They never access live chunks/world state or OpenGL.
 * GPU texture creation remains on the client/render thread.
 */
public final class PreviewGenerationEngine {
    public record SectionMesh(WorldExplorerMeshCache.SectionKey key,
                              WorldExplorerMeshCache.Mesh mesh,
                              int centerX, int centerY, int centerZ) {}

    private static final int WORKERS = Math.max(2, Math.min(8,
            Runtime.getRuntime().availableProcessors() - 1));
    private static final AtomicInteger THREAD_IDS = new AtomicInteger();
    private static final ThreadFactory THREAD_FACTORY = task -> {
        Thread thread = new Thread(task, "VoxelRadar-Preview-" + THREAD_IDS.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    };
    private static final ThreadPoolExecutor EXECUTOR = new ThreadPoolExecutor(
            WORKERS, WORKERS, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(96), THREAD_FACTORY, new ThreadPoolExecutor.AbortPolicy());

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(PreviewGenerationEngine::shutdown,
                "VoxelRadar-Preview-Shutdown"));
    }

    private PreviewGenerationEngine() {}

    public static CompletableFuture<List<SectionMesh>> buildMeshes(
            WorldExplorerSampler.Snapshot snapshot, String dimension, int lod, long revision) {
        if (snapshot == null) return CompletableFuture.completedFuture(List.of());
        return CompletableFuture.supplyAsync(() -> build(snapshot, dimension, lod, revision), EXECUTOR);
    }

    /**
     * Builds all three terrain detail tiers from one immutable capture. The
     * caller selects the tier per section at draw time; no client-world reads
     * or GPU work occur on these workers.
     */
    public static CompletableFuture<List<SectionMesh>> buildLodMeshes(
            WorldExplorerSampler.Snapshot snapshot, String dimension, long revision) {
        if (snapshot == null) return CompletableFuture.completedFuture(List.of());
        return CompletableFuture.supplyAsync(() -> {
            List<SectionMesh> result = new ArrayList<>();
            for (int lod : new int[]{8, 4, 1}) {
                result.addAll(build(snapshot, dimension, lod, revision));
            }
            return List.copyOf(result);
        }, EXECUTOR);
    }

    private static List<SectionMesh> build(WorldExplorerSampler.Snapshot snapshot,
                                           String dimension, int lod, long revision) {
        Map<WorldExplorerMeshCache.SectionKey, List<WorldExplorerMeshCache.Block>> grouped = new HashMap<>();
        for (WorldExplorerSampler.BlockColumn block : snapshot.columns()) {
            int sx = Math.floorDiv(block.x(), 16);
            int sy = Math.floorDiv(block.y(), 16);
            int sz = Math.floorDiv(block.z(), 16);
            var key = new WorldExplorerMeshCache.SectionKey(dimension, sx, sy, sz);
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(
                    new WorldExplorerMeshCache.Block(Math.floorMod(block.x(), 16),
                            Math.floorMod(block.y(), 16), Math.floorMod(block.z(), 16),
                            block.color(), block.blockId(), block.stateKey(), !block.water()));
        }
        List<SectionMesh> result = new ArrayList<>(grouped.size());
        for (var entry : grouped.entrySet()) {
            var key = entry.getKey();
            var mesh = WorldExplorerMeshCache.getOrBuild(key, revision, entry.getValue(), lod);
            result.add(new SectionMesh(key, mesh, key.sectionX() * 16 + 8,
                    key.sectionY() * 16 + 8, key.sectionZ() * 16 + 8));
        }
        return List.copyOf(result);
    }

    public static <T> CompletableFuture<T> submit(java.util.function.Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, EXECUTOR);
    }
    public static int workerCount() { return WORKERS; }
    public static int queuedTasks() { return EXECUTOR.getQueue().size(); }
    public static void shutdown() { EXECUTOR.shutdown(); }
}
