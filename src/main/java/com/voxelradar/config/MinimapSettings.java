package com.voxelradar.config;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class MinimapSettings {
    private static final Properties VALUES = new Properties();
    private static final Path FILE = Minecraft.getInstance().gameDirectory.toPath()
            .resolve("config").resolve("voxelradar3d").resolve("minimap.properties");

    public static int size = 136;
    /** 0 top-right, 1 top-left, 2 bottom-right, 3 bottom-left. */
    public static int position = 0;
    public static boolean circle = false;
    public static boolean northLocked = false;
    public static boolean radarPlayers = true;
    public static boolean radarHostile = true;
    public static boolean radarPassive = true;

    private MinimapSettings() {}

    public static void load() {
        if (!Files.exists(FILE)) return;
        try (Reader reader = Files.newBufferedReader(FILE)) {
            VALUES.load(reader);
            size = clamp(parseInt("size", 136), 96, 220);
            position = Math.floorMod(parseInt("position", 0), 4);
            circle = Boolean.parseBoolean(VALUES.getProperty("circle", "false"));
            northLocked = Boolean.parseBoolean(VALUES.getProperty("northLocked", "false"));
            radarPlayers = Boolean.parseBoolean(VALUES.getProperty("radarPlayers", "true"));
            radarHostile = Boolean.parseBoolean(VALUES.getProperty("radarHostile", "true"));
            radarPassive = Boolean.parseBoolean(VALUES.getProperty("radarPassive", "true"));
        } catch (IOException ignored) {}
    }

    private static int parseInt(String key, int fallback) {
        try { return Integer.parseInt(VALUES.getProperty(key, String.valueOf(fallback))); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    public static void save() {
        VALUES.setProperty("size", String.valueOf(size));
        VALUES.setProperty("position", String.valueOf(position));
        VALUES.setProperty("circle", String.valueOf(circle));
        VALUES.setProperty("northLocked", String.valueOf(northLocked));
        VALUES.setProperty("radarPlayers", String.valueOf(radarPlayers));
        VALUES.setProperty("radarHostile", String.valueOf(radarHostile));
        VALUES.setProperty("radarPassive", String.valueOf(radarPassive));
        try {
            Files.createDirectories(FILE.getParent());
            try (Writer writer = Files.newBufferedWriter(FILE)) {
                VALUES.store(writer, "VoxelRadar minimap settings");
            }
        } catch (IOException ignored) {}
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    public static String positionLabel() {
        return switch (position) {
            case 1 -> "Top left";
            case 2 -> "Bottom right";
            case 3 -> "Bottom left";
            default -> "Top right";
        };
    }
}
