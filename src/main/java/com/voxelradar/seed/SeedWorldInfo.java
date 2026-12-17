package com.voxelradar.seed;

import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;
import java.util.OptionalLong;

/**
 * Reads the integrated world's seed without exposing it on multiplayer.
 *
 * Reflection keeps this client helper insulated from minor mapped method
 * name changes between Minecraft releases. If a world does not expose its
 * seed (for example, a remote server), the feature reports unavailable.
 */
public final class SeedWorldInfo {
    private SeedWorldInfo() {}

    public static OptionalLong getIntegratedWorldSeed() {
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() == null) {
            return OptionalLong.empty();
        }

        try {
            Object server = client.getSingleplayerServer();
            Object worldData = invokeNoArgs(server, "getWorldData");
            Object worldGenOptions = invokeNoArgs(worldData, "worldGenOptions");
            Object seed = invokeNoArgs(worldGenOptions, "seed");
            if (seed instanceof Number number) {
                return OptionalLong.of(number.longValue());
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // The seed is optional; never break the map if mappings change.
        }
        return OptionalLong.empty();
    }

    private static Object invokeNoArgs(Object target, String methodName)
            throws ReflectiveOperationException {
        if (target == null) {
            throw new NoSuchMethodException(methodName + " target unavailable");
        }
        Method method = target.getClass().getMethod(methodName);
        return method.invoke(target);
    }
}
