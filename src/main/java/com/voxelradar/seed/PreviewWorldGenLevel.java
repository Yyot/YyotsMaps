package com.voxelradar.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldBorder;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.util.RandomSource;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A detached WorldGenLevel adapter over preview-only ProtoChunks. It intentionally
 * has no ServerLevel, ChunkSource, entity store, tick system, or save path. Vanilla
 * PlacedFeature and StructureStart code can read/write terrain in the bounded
 * preview region without ever receiving the live world.
 */
public final class PreviewWorldGenLevel implements InvocationHandler {
    private final Map<Long, ProtoChunk> chunks;
    private final LevelHeightAccessor height;
    private final NoiseBiomeResolver biomes;
    private final RegistryAccess registries;
    private final ResourceKey<Level> dimension;
    private final Holder<DimensionType> dimensionType;
    private final FeatureFlagSet enabledFeatures;
    private final long seed;
    private final int seaLevel;
    private final RandomSource random;
    private final WorldBorder border = new WorldBorder();
    private final net.minecraft.world.level.WorldGenLevel proxy;

    private PreviewWorldGenLevel(Map<Long, ProtoChunk> chunks, LevelHeightAccessor height,
                                 NoiseBiomeResolver biomes, RegistryAccess registries,
                                 ResourceKey<Level> dimension, Holder<DimensionType> dimensionType,
                                 FeatureFlagSet enabledFeatures, long seed, int seaLevel) {
        this.chunks = chunks;
        this.height = height;
        this.biomes = biomes;
        this.registries = registries;
        this.dimension = dimension;
        this.dimensionType = dimensionType;
        this.enabledFeatures = enabledFeatures;
        this.seed = seed;
        this.seaLevel = seaLevel;
        this.random = RandomSource.create(seed);
        this.proxy = (net.minecraft.world.level.WorldGenLevel) Proxy.newProxyInstance(
                net.minecraft.world.level.WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{net.minecraft.world.level.WorldGenLevel.class}, this);
    }

    public static net.minecraft.world.level.WorldGenLevel create(
            Map<Long, ProtoChunk> chunks, LevelHeightAccessor height, NoiseBiomeResolver biomes,
            RegistryAccess registries, ResourceKey<Level> dimension, Holder<DimensionType> dimensionType,
            FeatureFlagSet enabledFeatures, long seed, int seaLevel) {
        return new PreviewWorldGenLevel(chunks, height, biomes, registries, dimension,
                dimensionType, enabledFeatures, seed, seaLevel).proxyWorld();
    }

    private net.minecraft.world.level.WorldGenLevel proxyWorld() {
        return proxy;
    }

    private ProtoChunk chunkAt(int x, int z) {
        return chunks.get(net.minecraft.world.level.ChunkPos.asLong(Math.floorDiv(x, 16), Math.floorDiv(z, 16)));
    }

    private BlockState block(BlockPos pos) {
        ProtoChunk chunk = chunkAt(pos.getX(), pos.getZ());
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    private boolean set(BlockPos pos, BlockState state) {
        if (!height.isInsideBuildHeight(pos.getY())) return false;
        ProtoChunk chunk = chunkAt(pos.getX(), pos.getZ());
        return chunk != null && chunk.setBlockState(pos, state, 0) != null;
    }

    private int surface(int x, int z) {
        ProtoChunk chunk = chunkAt(x, z);
        if (chunk == null) return height.getMinY();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, height.getMaxY() - 1, z);
        for (int y = height.getMaxY() - 1; y >= height.getMinY(); y--) {
            pos.setY(y);
            if (!chunk.getBlockState(pos).isAir()) return y + 1;
        }
        return height.getMinY();
    }

    @Override
    public Object invoke(Object ignored, Method method, Object[] args) {
        String name = method.getName();
        Object[] a = args == null ? new Object[0] : args;
        if (name.equals("toString")) return "VoxelRadarPreviewWorld[" + dimension.identifier() + "]";
        if (name.equals("hashCode")) return System.identityHashCode(proxy);
        if (name.equals("equals")) return proxy == a[0];
        if (method.isDefault()) {
            try { return InvocationHandler.invokeDefault(proxy, method, a); }
            catch (Throwable ignoredDefault) { /* use the safe fallback below */ }
        }

        return switch (name) {
            case "getBlockState" -> block((BlockPos) a[0]);
            case "getFluidState" -> block((BlockPos) a[0]).getFluidState();
            case "setBlock", "setBlockAndUpdate" -> set((BlockPos) a[0], (BlockState) a[1]);
            case "removeBlock", "destroyBlock" -> set((BlockPos) a[0], Blocks.AIR.defaultBlockState());
            case "getBiome" -> a[0] instanceof BlockPos p
                    ? biomes.getNoiseBiome(Math.floorDiv(p.getX(), 4), Math.floorDiv(p.getY(), 4), Math.floorDiv(p.getZ(), 4))
                    : biomes.getNoiseBiome((int) a[0], (int) a[1], (int) a[2]);
            case "getMinY" -> height.getMinY();
            case "getMaxY" -> height.getMaxY();
            case "getHeight" -> {
                if (a.length == 0) yield height.getHeight();
                yield surface((int) a[1], (int) a[2]);
            }
            case "getHeightmapPos" -> {
                BlockPos p = (BlockPos) a[1];
                yield new BlockPos(p.getX(), surface(p.getX(), p.getZ()), p.getZ());
            }
            case "getSeaLevel" -> seaLevel;
            case "getSeed" -> seed;
            case "dimension" -> dimension;
            case "dimensionType" -> dimensionType.value();
            case "dimensionTypeRegistration" -> dimensionType;
            case "registryAccess" -> registries;
            case "enabledFeatures" -> enabledFeatures;
            case "isClientSide" -> false;
            case "isDebug" -> false;
            case "getRandom" -> random;
            case "getGameTime", "getDayTime", "nextSubTickCount" -> 0L;
            case "getDifficulty" -> Difficulty.NORMAL;
            case "getWorldBorder" -> border;
            case "getSkyDarken", "getRawBrightness", "getBrightness" -> 15;
            case "hasChunk", "hasChunkAt" -> {
                int x = (int) a[0], z = (int) a[1];
                if (name.equals("hasChunkAt")) { BlockPos p = (BlockPos) a[0]; x = p.getX(); z = p.getZ(); }
                yield chunkAt(x, z) != null;
            }
            case "isAreaLoaded" -> true;
            case "isInWorldBounds", "isInValidBounds", "isInSpawnableBounds" -> true;
            case "isEmptyBlock" -> block((BlockPos) a[0]).isAir();
            case "isStateAtPosition" -> ((java.util.function.Predicate<BlockState>) a[1]).test(block((BlockPos) a[0]));
            case "isFluidAtPosition" -> ((java.util.function.Predicate<net.minecraft.world.level.material.FluidState>) a[1])
                    .test(block((BlockPos) a[0]).getFluidState());
            case "getChunk" -> {
                int x = (int) a[0], z = (int) a[1];
                yield chunkAt(x * 16, z * 16);
            }
            case "getBlockEntity", "getEntity", "getServer", "getLevelData", "getChunkSource",
                    "getLightEngine", "getBlockTicks", "getFluidTicks", "getBiomeManager",
                    "environmentAttributes", "clockManager", "recipeAccess", "getCurrentDifficultyAt" -> null;
            case "players", "getEntities", "getEntitiesOfClass", "getEntitiesOfType" -> List.of();
            case "getPlayerByUUID", "getNearestPlayer" -> null;
            default -> defaultValue(method.getReturnType());
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            if (List.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) return List.of();
            if (Set.class.isAssignableFrom(type)) return Set.of();
            if (Optional.class.isAssignableFrom(type)) return Optional.empty();
            if (Map.class.isAssignableFrom(type)) return Map.of();
            return null;
        }
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;
        if (type == char.class) return '\0';
        return null;
    }
}
