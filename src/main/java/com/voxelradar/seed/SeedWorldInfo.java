package com.voxelradar.seed;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalLong;

/** Resolves the active world seed, preferring the integrated server and then a user-supplied seed file. */
public final class SeedWorldInfo {
    private SeedWorldInfo() {}

    public static OptionalLong getWorldSeed() {
        OptionalLong integrated = getIntegratedWorldSeed();
        if (integrated.isPresent()) return integrated;
        Path file = manualSeedFile();
        return readSeedFile(file);
    }

    /**
     * Preview seed override: a numeric value in this world's manual seed file
     * takes precedence; otherwise the active integrated-world seed is used.
     * This lets the map preview a different seed without changing the save.
     */
    public static OptionalLong getPreviewSeed() {
        OptionalLong override = readSeedFile(manualSeedFile());
        return override.isPresent() ? override : getIntegratedWorldSeed();
    }

    private static OptionalLong readSeedFile(Path file) {
        try {
            if (!Files.exists(file)) return OptionalLong.empty();
            for (String line : Files.readAllLines(file)) {
                String value = line.trim();
                if (value.isEmpty() || value.startsWith("#")) continue;
                try {
                    return OptionalLong.of(Long.parseLong(value));
                } catch (NumberFormatException ignored) {
                    return OptionalLong.empty();
                }
            }
            return OptionalLong.empty();
        } catch (IOException | NumberFormatException ignored) {
            return OptionalLong.empty();
        }
    }

    public static Path ensureManualSeedFile() throws IOException {
        Path file = manualSeedFile();
        Files.createDirectories(file.getParent());
        if (!Files.exists(file)) {
            Path legacy = Minecraft.getInstance().gameDirectory.toPath().resolve("config")
                    .resolve("voxelradar3d").resolve("manual-seed.txt");
            if (Files.exists(legacy)) Files.copy(legacy, file);
            else Files.writeString(file, "# Enter the numeric world seed on the next line, then save.\n");
        }
        return file;
    }

    public static Path slimeCatalogFile(long seed) {
        Path seedFile = manualSeedFile();
        String identity = seedFile.getFileName().toString().replaceFirst("\\.txt$", "");
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config")
                .resolve("voxelradar3d").resolve("slime-results")
                .resolve(identity + "_" + Long.toUnsignedString(seed) + ".csv");
    }

    public static Path manualSeedFile() {
        Minecraft client = Minecraft.getInstance();
        String identity = "local_world";
        if (client.getSingleplayerServer() != null) {
            identity = "singleplayer_" + client.getSingleplayerServer().getWorldData().getLevelName();
        } else if (client.getCurrentServer() != null) {
            identity = client.getCurrentServer().ip + "_" + client.getCurrentServer().name;
        }
        String safe = identity.replaceAll("[^a-zA-Z0-9._-]", "_");
        return client.gameDirectory.toPath().resolve("config").resolve("voxelradar3d")
                .resolve("seeds").resolve(safe + ".txt");
    }

    /** Resolve the active singleplayer save root without opening or changing its files. */
    public static java.util.Optional<Path> getIntegratedWorldPath() {
        Minecraft client = Minecraft.getInstance();
        Object server = client.getSingleplayerServer();
        if (server == null) return java.util.Optional.empty();
        try {
            Class<?> resourceType = Class.forName("net.minecraft.world.level.storage.LevelResource");
            Object root = resourceType.getField("ROOT").get(null);
            Object path = server.getClass().getMethod("getWorldPath", resourceType).invoke(server, root);
            if (path instanceof Path resolved) return java.util.Optional.of(resolved);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Fall back to the conventional saves/<level-name> location.
        }
        try {
            String name = client.getSingleplayerServer().getWorldData().getLevelName();
            Path fallback = client.gameDirectory.toPath().resolve("saves").resolve(name);
            if (Files.isDirectory(fallback)) return java.util.Optional.of(fallback);
        } catch (RuntimeException ignored) {
            // The integrated server may be shutting down.
        }
        return java.util.Optional.empty();
    }

    public static java.util.Optional<Path> getRegionDirectory(String dimension) {
        return getIntegratedWorldPath().map(root -> {
            Path dimensionRoot = switch (dimension) {
                case "minecraft:the_nether" -> root.resolve("DIM-1");
                case "minecraft:the_end" -> root.resolve("DIM1");
                default -> root;
            };
            return dimensionRoot.resolve("region");
        }).filter(Files::isDirectory);
    }

    public static OptionalLong getIntegratedWorldSeed() {
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() == null) return OptionalLong.empty();
        try {
            Object server = client.getSingleplayerServer();
            Object worldData = invokeNoArgs(server, "getWorldData");
            Object worldGenOptions = invokeNoArgs(worldData, "worldGenOptions");
            Object seed = invokeNoArgs(worldGenOptions, "seed");
            if (seed instanceof Number number) return OptionalLong.of(number.longValue());
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Optional feature; mapping changes must never break the map.
        }
        return OptionalLong.empty();
    }

    private static Object invokeNoArgs(Object target, String methodName) throws ReflectiveOperationException {
        if (target == null) throw new NoSuchMethodException(methodName + " target unavailable");
        Method method = target.getClass().getMethod(methodName);
        return method.invoke(target);
    }
}
