package com.voxelradar.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyStructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.CarverOutput;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.WorldCarver;
import net.minecraft.core.QuartPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.RandomState;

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
                          LevelHeightAccessor height, PalettedContainerFactory containerFactory,
                          String dimension) {}

    public static Context captureContext(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Seed preview context must be captured on the server thread");
        }
        var noiseRegistry = level.registryAccess().lookupOrThrow(Registries.NOISE);
        LevelHeightAccessor height = LevelHeightAccessor.create(level.getMinY(), level.getHeight());
        return new Context(level.getChunkSource().getGenerator(), noiseRegistry, height,
                level.palettedContainerFactory(), level.dimension().identifier().toString());
    }

    public record BiomeSample(int x, int z, String biome) {}
    public record BiomePreview(List<BiomeSample> samples, long seed, String dimension) {
        public BiomePreview { samples = List.copyOf(samples); }
    }

    /**
     * Samples the selected dimension's actual seeded BiomeSource at each
     * generated base-terrain surface. This is independent of loaded chunks and
     * uses a fresh climate sampler for the requested seed.
     */
    public static BiomePreview sampleBiomes(Context context, long seed, int centerX, int centerZ,
                                             int radius, int stride) {
        int safeRadius = Math.clamp(radius, 8, 128);
        int safeStride = Math.clamp(stride, 4, 16);
        RandomState randomState = RandomState.createForGenerator(
                context.noises(), seed, context.generator(), context.height());
        var climateSampler = randomState.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
        var biomeSource = context.generator().getBiomeSource();
        var biomeResolver = biomeSource.createResolver(climateSampler);
        List<BiomeSample> samples = new ArrayList<>();
        try {
            for (int x = centerX - safeRadius; x <= centerX + safeRadius; x += safeStride) {
                for (int z = centerZ - safeRadius; z <= centerZ + safeRadius; z += safeStride) {
                    var column = context.generator().getBaseColumn(x, z, context.height(), randomState);
                    int surfaceY = context.height().getMinY();
                    for (int y = context.height().getMaxY() - 1; y >= context.height().getMinY(); y--) {
                        BlockState state = column.getBlock(y);
                        if (state != null && !state.isAir()) {
                            surfaceY = y;
                            break;
                        }
                    }
                    var holder = biomeResolver.getNoiseBiome(Math.floorDiv(x, 4),
                            Math.floorDiv(surfaceY, 4), Math.floorDiv(z, 4));
                    String id = holder.unwrapKey().map(key -> key.identifier().toString()).orElse("unknown");
                    samples.add(new BiomeSample(x, z, id));
                }
            }
        } finally {
            randomState.garbageCollect();
        }
        return new BiomePreview(samples, seed, context.dimension());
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
        var climateSampler = randomState.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
        var biomeResolver = generator.getBiomeSource().createResolver(climateSampler);
        var carverRandoms = randomState.getOrCreateRandomFactory(
                Identifier.fromNamespaceAndPath("minecraft", "carver"));
        int minChunkX = Math.floorDiv(centerX - safeRadius, 16);
        int maxChunkX = Math.floorDiv(centerX + safeRadius, 16);
        int minChunkZ = Math.floorDiv(centerZ - safeRadius, 16);
        int maxChunkZ = Math.floorDiv(centerZ + safeRadius, 16);

        try {
            // Serialize access to the live generator object while keeping all work
            // on the bounded preview pool. Each chunk and RandomState is private.
            synchronized (generator) {
                for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                    for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
                        ProtoChunk proto = new ProtoChunk(chunkPos, UpgradeData.EMPTY,
                                context.height(), context.containerFactory(), null);
                        generator.createNoiseBiomes(randomState, Blender.empty(), proto,
                                context.containerFactory()).join();
                        generator.buildTerrain(proto, Blender.empty(), randomState,
                                EmptyStructureManager.INSTANCE, null,
                                generator.getBiomeSource().possibleBiomes()).join();

                        applyPreviewCarvers(proto, chunkPos, generator, randomState,
                                biomeResolver, carverRandoms, context.height());

                        int chunkMinX = chunkPos.getMinBlockX();
                        int chunkMinZ = chunkPos.getMinBlockZ();
                        int chunkMaxX = chunkMinX + 15;
                        int chunkMaxZ = chunkMinZ + 15;
                        int fromX = Math.max(centerX - safeRadius, chunkMinX);
                        int toX = Math.min(centerX + safeRadius, chunkMaxX);
                        int fromZ = Math.max(centerZ - safeRadius, chunkMinZ);
                        int toZ = Math.min(centerZ + safeRadius, chunkMaxZ);
                        int firstX = fromX + Math.floorMod(-fromX, safeStride);
                        int firstZ = fromZ + Math.floorMod(-fromZ, safeStride);
                        for (int x = firstX; x <= toX; x += safeStride) {
                            for (int z = firstZ; z <= toZ; z += safeStride) {
                                columns++;
                                for (int y = maxY; y >= minY; y--) {
                                    pos.set(x, y, z);
                                    BlockState state = proto.getBlockState(pos);
                                    if (state == null || state.isAir()) continue;
                                    String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                                    int color = fallbackColor(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
                                    blocks.add(new TerrainBlock(x, y, z, color, id));
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            randomState.garbageCollect();
        }
        return new Preview(blocks, columns, minY, maxY, seed, context.dimension());
    }

    /**
     * Runs the actual biome-registered carvers for source chunks in the
     * generator's influence radius. The output is a private write-through sink:
     * it applies carved positions only to this preview ProtoChunk.
     */
    private static void applyPreviewCarvers(ProtoChunk target, ChunkPos targetPos,
                                             ChunkGenerator generator, RandomState randomState,
                                             net.minecraft.world.level.biome.NoiseBiomeResolver biomeResolver,
                                             net.minecraft.world.level.levelgen.PositionalRandomFactory randomFactory,
                                             LevelHeightAccessor height) {
        WorldGenerationContext generationContext = new WorldGenerationContext(generator, height);
        CarverOutput output = new CarverOutput() {
            @Override public int minY() { return height.getMinY(); }
            @Override public int maxY() { return height.getMaxY(); }
            @Override public void carve(int localX, int y, int localZ) {
                if (localX < 0 || localX > 15 || localZ < 0 || localZ > 15
                        || y < height.getMinY() || y >= height.getMaxY()) return;
                BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos(
                        targetPos.getMinBlockX() + localX, y, targetPos.getMinBlockZ() + localZ);
                BlockState existing = target.getBlockState(blockPos);
                if (existing == null || existing.isAir() || !existing.getFluidState().isEmpty()
                        || existing.is(Blocks.BEDROCK)) return;
                target.setBlockState(blockPos, Blocks.CAVE_AIR.defaultBlockState(), 0);
            }
        };

        int range = 8;
        for (int sourceX = targetPos.x - range; sourceX <= targetPos.x + range; sourceX++) {
            for (int sourceZ = targetPos.z - range; sourceZ <= targetPos.z + range; sourceZ++) {
                int biomeX = QuartPos.fromBlock(sourceX * 16 + 8);
                int biomeY = QuartPos.fromBlock(generator.getSeaLevel());
                int biomeZ = QuartPos.fromBlock(sourceZ * 16 + 8);
                var biome = biomeResolver.getNoiseBiome(biomeX, biomeY, biomeZ);
                for (var carverHolder : biome.value().getGenerationSettings().getCarvers()) {
                    WorldCarver carver = carverHolder.value();
                    var random = randomFactory.at(sourceX, 0, sourceZ);
                    if (!carver.isStartChunk(random)) continue;
                    carver.carve(generationContext, random, targetPos,
                            new ChunkPos(sourceX, sourceZ), output);
                }
            }
        }
    }

    private static int fallbackColor(String id) {
        if (id.contains("water")) return 0xFF397CA8;
        if (id.contains("lava") || id.contains("magma")) return 0xFFD96B32;
        if (id.contains("grass") || id.contains("leaves") || id.contains("moss")) return 0xFF5C984F;
        if (id.contains("sand") || id.contains("sandstone")) return 0xFFD5BE82;
        if (id.contains("snow") || id.contains("ice")) return 0xFFB9D9E8;
        if (id.contains("deepslate")) return 0xFF555B63;
        if (id.contains("stone") || id.contains("tuff")) return 0xFF777D82;
        return 0xFF8C8C86;
    }
}
