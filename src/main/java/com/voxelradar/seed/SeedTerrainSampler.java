package com.voxelradar.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.List;

/**
 * Seed-isolated base-terrain preview.
 *
 * The live server is consulted only once, on its own thread, to capture the
 * immutable generator/registry inputs for the selected dimension. Each preview
 * request then creates a fresh RandomState for its requested seed and samples
 * columns on the preview executor. No live chunks are requested, loaded,
 * modified, or saved.
 *
 * This intentionally previews vanilla base terrain (noise + material rules +
 * aquifer fill). Surface features, carvers, and structures are later generation
 * stages and are not falsely represented as already generated block data.
 */
public final class SeedTerrainSampler {
    private SeedTerrainSampler() {}

    public record TerrainBlock(int x, int y, int z, int color, String blockId) {}
    public record Preview(List<TerrainBlock> blocks, int sampledColumns, int minY, int maxY,
                          long seed, String dimension) {
        public Preview { blocks = List.copyOf(blocks); }
    }

    /** Immutable, dimension-specific inputs captured on the server thread. */
    public record Context(ChunkGenerator generator, HolderGetter<NormalNoise> noises,
                          LevelHeightAccessor height, String dimension) {}

    public static Context captureContext(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Seed preview context must be captured on the server thread");
        }
        var noiseRegistry = level.registryAccess().lookupOrThrow(Registries.NOISE);
        LevelHeightAccessor height = LevelHeightAccessor.create(level.getMinY(), level.getHeight());
        return new Context(level.getChunkSource().getGenerator(), noiseRegistry, height,
                level.dimension().identifier().toString());
    }

    /**
     * Samples terrain using a newly seeded RandomState. Context creation must be
     * done on the server thread; this method is safe to run on a preview worker.
     */
    public static Preview sampleBaseTerrain(Context context, long seed, int centerX, int centerZ,
                                            int radius, int topY, int depth, int stride) {
        int safeRadius = Math.clamp(radius, 4, 64);
        int safeDepth = Math.clamp(depth, 16, 256);
        int safeStride = Math.clamp(stride, 1, 8);
        ChunkGenerator generator = context.generator();
        RandomState randomState = RandomState.createForGenerator(
                context.noises(), seed, generator, context.height());
        int minY = Math.max(context.height().getMinY(), topY - safeDepth);
        int maxY = Math.min(context.height().getMaxY() - 1, topY);
        List<TerrainBlock> blocks = new ArrayList<>();
        int columns = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        try {
            for (int x = centerX - safeRadius; x <= centerX + safeRadius; x += safeStride) {
                for (int z = centerZ - safeRadius; z <= centerZ + safeRadius; z += safeStride) {
                    var column = generator.getBaseColumn(x, z, context.height(), randomState);
                    columns++;
                    for (int y = maxY; y >= minY; y--) {
                        BlockState state = column.getBlock(y);
                        if (state == null || state.isAir()) continue;
                        pos.set(x, y, z);
                        MapColor mapColor = state.getMapColor(null, pos);
                        int color = mapColor == MapColor.NONE
                                ? fallbackColor(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath())
                                : 0xFF000000 | (mapColor.col & 0xFFFFFF);
                        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                        blocks.add(new TerrainBlock(x, y, z, color, id));
                    }
                }
            }
        } finally {
            randomState.garbageCollect();
        }
        return new Preview(blocks, columns, minY, maxY, seed, context.dimension());
    }

    private static int fallbackColor(String id) {
        if (id.contains("water")) return 0xFF397CA8;
        if (id.contains("lava") || id.contains("magma")) return 0xFFD96B32;
        if (id.contains("grass") || id.contains("leaves") || id.contains("moss")) return 0xFF5C984F;
        if (id.contains("sand") || id.contains(" sandstone")) return 0xFFD5BE82;
        if (id.contains("snow") || id.contains("ice")) return 0xFFB9D9E8;
        if (id.contains("deepslate")) return 0xFF555B63;
        if (id.contains("stone") || id.contains("tuff")) return 0xFF777D82;
        return 0xFF8C8C86;
    }
}
