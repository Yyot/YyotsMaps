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
        try {
            if (!Files.exists(file)) return OptionalLong.empty();
            String value = Files.readString(file).trim();
            if (value.isEmpty() || value.startsWith("#")) return OptionalLong.empty();
            return OptionalLong.of(Long.parseLong(value));
        } catch (IOException | NumberFormatException ignored) {
            return OptionalLong.empty();
        }
    }

    public static Path ensureManualSeedFile() throws IOException {
        Path file = manualSeedFile();
        Files.createDirectories(file.getParent());
        if (!Files.exists(file)) Files.writeString(file, "# Enter the numeric world seed on the next line, then save.\\n");
        return file;
    }

    public static Path manualSeedFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config")
                .resolve("voxelradar3d").resolve("manual-seed.txt");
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
