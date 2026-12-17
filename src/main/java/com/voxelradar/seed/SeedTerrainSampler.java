package com.voxelradar.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.List;

/**
 * Seed-backed base-noise preview using the active world's actual ChunkGenerator.
 * This does not request/load chunks and does not write to the save. It represents
 * terrain noise and fluid fill only; surface decoration, trees and structures
 * require full chunk generation and are intentionally not fabricated here.
 */
public final class SeedTerrainSampler {
    private SeedTerrainSampler() {}

    public record TerrainBlock(int x, int y, int z, int color, String blockId) {}
    public record Preview(List<TerrainBlock> blocks, int sampledColumns, int minY, int maxY) {
        public Preview { blocks = List.copyOf(blocks); }
    }

    public static Preview sampleBaseTerrain(ServerLevel level, int centerX, int centerZ,
                                             int radius, int topY, int depth, int stride) {
        int safeRadius = Math.clamp(radius, 4, 48);
        int safeDepth = Math.clamp(depth, 16, 192);
        int safeStride = Math.clamp(stride, 1, 8);
        var generator = level.getChunkSource().getGenerator();
        var randomState = level.getChunkSource().randomState();
        int minY = Math.max(level.getMinY(), topY - safeDepth);
        int maxY = Math.min(level.getMaxY() - 1, topY);
        List<TerrainBlock> blocks = new ArrayList<>();
        int columns = 0;

        for (int x = centerX - safeRadius; x <= centerX + safeRadius; x += safeStride) {
            for (int z = centerZ - safeRadius; z <= centerZ + safeRadius; z += safeStride) {
                NoiseColumn column = generator.getBaseColumn(x, z, level, randomState);
                columns++;
                for (int y = maxY; y >= minY; y--) {
                    BlockState state = column.getBlock(y);
                    if (state == null || state.isAir()) continue;
                    MapColor color = state.getMapColor(level, new BlockPos(x, y, z));
                    if (color == MapColor.NONE) continue;
                    String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                            .getKey(state.getBlock()).toString();
                    blocks.add(new TerrainBlock(x, y, z, 0xFF000000 | (color.col & 0xFFFFFF), id));
                }
            }
        }
        return new Preview(blocks, columns, minY, maxY);
    }
}
