package com.voxelradar.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyStructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.nbt.NbtOps;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.core.Holder;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.Structure;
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

    public record TerrainBlock(int x, int y, int z, int color, String blockId, String stateKey) {
        public TerrainBlock(int x, int y, int z, int color, String blockId) {
            this(x, y, z, color, blockId, blockId);
        }
    }
    public record Preview(List<TerrainBlock> blocks, int sampledColumns, int minY, int maxY,
                          long seed, String dimension, int generatedChunks,
                          int decoratedChunks, int structureStarts) {
        public Preview { blocks = List.copyOf(blocks); }
    }

    /** Immutable, dimension-specific inputs captured on the server thread. */
    public record Context(ChunkGenerator generator, HolderGetter<NormalNoise> noises,
                          LevelHeightAccessor height, PalettedContainerFactory containerFactory,
                          RegistryAccess registries, ResourceKey<Level> dimensionKey,
                          Holder<DimensionType> dimensionType, FeatureFlagSet enabledFeatures,
                          net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager templates,
                          String dimension) {}

    public static Context captureContext(ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Seed preview context must be captured on the server thread");
        }
        return captureContext(level.getServer(), level.dimension());
    }

    /**
     * Builds a detached dimension context from the server's saved worldgen
     * settings and dynamic registries. No ServerLevel, live ChunkSource, or
     * loaded dimension instance is required for preview generation.
     */
    public static Context captureContext(MinecraftServer server, ResourceKey<Level> dimensionKey) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Seed preview context must be captured on the server thread");
        }
        RegistryAccess registries = server.registryAccess();
        ResourceKey<LevelStem> stemKey = switch (dimensionKey) {
            case var key when key == Level.NETHER -> LevelStem.NETHER;
            case var key when key == Level.END -> LevelStem.END;
            default -> LevelStem.OVERWORLD;
        };
        LevelStem stem = server.getWorldGenSettings().dimensions().get(stemKey)
                .orElseThrow(() -> new IllegalStateException("No saved dimension stem for " + dimensionKey.identifier()));
        ChunkGenerator liveGenerator = stem.generator();
        var noiseRegistry = registries.lookupOrThrow(Registries.NOISE);
        LevelHeightAccessor height = LevelHeightAccessor.create(liveGenerator.getMinY(), liveGenerator.getGenDepth());
        var registryOps = RegistryOps.create(NbtOps.INSTANCE, registries);
        var encodedGenerator = ChunkGenerator.CODEC.encodeStart(registryOps, liveGenerator).getOrThrow();
        ChunkGenerator isolatedGenerator = ChunkGenerator.CODEC.parse(registryOps, encodedGenerator).getOrThrow();
        isolatedGenerator.validate();
        return new Context(isolatedGenerator, noiseRegistry, height,
                PalettedContainerFactory.create(registries), registries, dimensionKey,
                stem.type(), server.getWorldData().enabledFeatures(), server.getStructureTemplateManager(),
                dimensionKey.identifier().toString());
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
        int safeRadius = Math.clamp(radius, 4, 40);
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
        int minChunkX = Math.floorDiv(centerX - safeRadius, 16);
        int maxChunkX = Math.floorDiv(centerX + safeRadius, 16);
        int minChunkZ = Math.floorDiv(centerZ - safeRadius, 16);
        int maxChunkZ = Math.floorDiv(centerZ + safeRadius, 16);
        // One generated chunk of border gives vanilla tree/ore/feature placement
        // neighboring terrain to inspect without touching the integrated world.
        int buildMinX = minChunkX - 1, buildMaxX = maxChunkX + 1;
        int buildMinZ = minChunkZ - 1, buildMaxZ = maxChunkZ + 1;
        java.util.Map<Long, ProtoChunk> chunks = new java.util.LinkedHashMap<>();
        int decoratedChunks = 0;
        int structureStarts = 0;

        try {
            synchronized (generator) {
                for (int chunkX = buildMinX; chunkX <= buildMaxX; chunkX++) {
                    for (int chunkZ = buildMinZ; chunkZ <= buildMaxZ; chunkZ++) {
                        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
                        ProtoChunk proto = new ProtoChunk(chunkPos, UpgradeData.EMPTY,
                                context.height(), context.containerFactory(), null);
                        generator.createNoiseBiomes(randomState, Blender.empty(), proto,
                                context.containerFactory()).join();
                        generator.buildTerrain(proto, Blender.empty(), randomState,
                                EmptyStructureManager.INSTANCE, null,
                                generator.getBiomeSource().possibleBiomes()).join();
                        chunks.put(ChunkPos.pack(chunkX, chunkZ), proto);
                    }
                }

                var previewBiomes = generator.getBiomeSource().createResolver(
                        randomState.createClimateSampler(SamplerContext.EMPTY_UNCACHED));
                var previewWorld = PreviewWorldGenLevel.create(chunks, context.height(), previewBiomes,
                        context.registries(), context.dimensionKey(), context.dimensionType(),
                        context.enabledFeatures(), seed, generator.getSeaLevel());

                // Run vanilla's registered structure placement + start validation
                // against detached proto chunks. The returned starts are genuine
                // StructureStart instances with their generated piece lists.
                var structureSets = context.registries().lookupOrThrow(Registries.STRUCTURE_SET);
                var structureState = generator.createState(structureSets, randomState, seed);
                List<StructureStart> starts = new ArrayList<>();
                java.util.Set<String> seenStarts = new java.util.HashSet<>();
                for (int chunkX = buildMinX; chunkX <= buildMaxX; chunkX++) {
                    for (int chunkZ = buildMinZ; chunkZ <= buildMaxZ; chunkZ++) {
                        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
                        ProtoChunk proto = chunks.get(ChunkPos.pack(chunkX, chunkZ));
                        for (var setHolder : structureState.possibleStructureSets()) {
                            var set = setHolder.value();
                            if (!set.placement().isStructureChunk(structureState, chunkX, chunkZ)
                                    || !set.placement().applyAdditionalChunkRestrictions(chunkX, chunkZ, seed)) continue;
                            StructureStart start = set.tryGenerateStartInChunk(generator, context.registries(),
                                    structureState, chunkPos, context.height(), context.templates(),
                                    context.dimensionKey(), randomState.createClimateSampler(SamplerContext.EMPTY_UNCACHED));
                            if (start == null || start.getPieces().isEmpty()) continue;
                            String key = start.getStructure().toString() + "@" + chunkX + "," + chunkZ;
                            if (!seenStarts.add(key)) continue;
                            proto.setStartForStructure(start.getStructure(), start);
                            starts.add(start);
                        }
                    }
                }
                structureStarts = starts.size();

                // Place real structure pieces into every detached preview chunk
                // intersecting the generated structure's bounding box.
                for (StructureStart start : starts) {
                    BoundingBox bounds = start.getBoundingBox();
                    for (int chunkX = buildMinX; chunkX <= buildMaxX; chunkX++) {
                        for (int chunkZ = buildMinZ; chunkZ <= buildMaxZ; chunkZ++) {
                            ChunkPos targetPos = new ChunkPos(chunkX, chunkZ);
                            int x0 = targetPos.getMinBlockX(), z0 = targetPos.getMinBlockZ();
                            BoundingBox chunkBounds = new BoundingBox(x0, context.height().getMinY(), z0,
                                    x0 + 15, context.height().getMaxY() - 1, z0 + 15);
                            if (!bounds.intersects(chunkBounds)) continue;
                            var random = randomState.getOrCreateRandomFactory(
                                    Identifier.fromNamespaceAndPath("minecraft", "structure"))
                                    .at(start.getChunkPos().x(), 0, start.getChunkPos().z());
                            start.placeInChunk(previewWorld, EmptyStructureManager.INSTANCE, generator,
                                    random, chunkBounds, targetPos);
                        }
                    }
                }

                // ChunkGenerator.applyBiomeDecoration executes the dimension's
                // actual placed-feature graph (ores, trees, vegetation, lakes,
                // springs, geodes, etc.) against our detached WorldGenLevel.
                for (int chunkX = buildMinX; chunkX <= buildMaxX; chunkX++) {
                    for (int chunkZ = buildMinZ; chunkZ <= buildMaxZ; chunkZ++) {
                        ProtoChunk proto = chunks.get(ChunkPos.pack(chunkX, chunkZ));
                        try {
                            generator.applyBiomeDecoration(previewWorld, proto, EmptyStructureManager.INSTANCE);
                            decoratedChunks++;
                        } catch (RuntimeException featureFailure) {
                            // A feature that requires a live server service is
                            // skipped; its exception never escapes into the game.
                        }
                    }
                }

                for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                    for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
                        ProtoChunk proto = chunks.get(ChunkPos.pack(chunkX, chunkZ));
                        int chunkMinX = chunkPos.getMinBlockX();
                        int chunkMinZ = chunkPos.getMinBlockZ();
                        int fromX = Math.max(centerX - safeRadius, chunkMinX);
                        int toX = Math.min(centerX + safeRadius, chunkMinX + 15);
                        int fromZ = Math.max(centerZ - safeRadius, chunkMinZ);
                        int toZ = Math.min(centerZ + safeRadius, chunkMinZ + 15);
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
                                    blocks.add(new TerrainBlock(x, y, z, color, id, state.toString()));
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            randomState.garbageCollect();
        }
        return new Preview(blocks, columns, minY, maxY, seed, context.dimension(),
                chunks.size(), decoratedChunks, structureStarts);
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
