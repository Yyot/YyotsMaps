package com.voxelradar.waypoint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class WaypointManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int[] PALETTE = {
            0xFF34C759, 0xFF007AFF, 0xFFFF9500, 0xFFAF52DE,
            0xFF5AC8FA, 0xFFFFCC00, 0xFFFF2D55, 0xFF30B0C7
    };

    private final List<Waypoint> waypoints = new ArrayList<>();
    private String currentWorldId = "default";
    private String teleportCommandTemplate = "tp @s {x} {y} {z}";

    public static int pickColor(int index) {
        return PALETTE[Math.abs(index) % PALETTE.length];
    }

    private Path getWaypointFile() {
        Path dir = Minecraft.getInstance().gameDirectory.toPath()
                .resolve("config")
                .resolve("voxelradar3d")
                .resolve("waypoints");
        try {
            Files.createDirectories(dir);
        } catch (IOException ignored) {}
        return dir.resolve(currentWorldId + ".json");
    }

    public void loadWorld(String worldId) {
        this.currentWorldId = worldId;
        this.waypoints.clear();
        Path file = getWaypointFile();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                Type listType = new TypeToken<ArrayList<Waypoint>>() {}.getType();
                List<Waypoint> loaded = GSON.fromJson(reader, listType);
                if (loaded != null) {
                    waypoints.addAll(loaded);
                }
            } catch (IOException ignored) {}
        }
    }

    public void save() {
        Path file = getWaypointFile();
        try (Writer writer = Files.newBufferedWriter(file)) {
            GSON.toJson(waypoints, writer);
        } catch (IOException ignored) {}
    }

    public void addWaypoint(Waypoint wp) {
        waypoints.add(wp);
        save();
    }

    public void removeWaypoint(Waypoint wp) {
        waypoints.remove(wp);
        save();
    }

    public List<Waypoint> getAllWaypoints() {
        return waypoints;
    }

    public List<String> getGroups() {
        return waypoints.stream().map(Waypoint::getGroup).distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    public List<Waypoint> getWaypointsInGroup(String group) {
        return waypoints.stream().filter(w -> w.getGroup().equalsIgnoreCase(group)).toList();
    }

    public void setGroup(Waypoint waypoint, String group) {
        waypoint.setGroup(group);
        save();
    }

    public void shareWaypoint(LocalPlayer player, Waypoint waypoint) {
        if (player == null || player.connection == null || waypoint == null) return;
        String message = "[VoxelRadar] " + waypoint.getName() + " (" + waypoint.getX() + ", "
                + waypoint.getY() + ", " + waypoint.getZ() + ") [" + waypoint.getDimension() + "]";
        player.connection.sendChat(message);
    }

    public List<Waypoint> getWaypointsForDimension(String dimension) {
        return waypoints.stream()
                .filter(w -> w.getDimension().equals(dimension))
                .collect(Collectors.toList());
    }

    public String getTeleportCommandTemplate() {
        return teleportCommandTemplate;
    }

    public void setTeleportCommandTemplate(String template) {
        this.teleportCommandTemplate = template;
    }

    public void teleportTo(LocalPlayer player, int x, int y, int z) {
        if (player == null || player.connection == null) return;
        String cmd = teleportCommandTemplate
                .replace("{x}", String.valueOf(x))
                .replace("{y}", String.valueOf(y))
                .replace("{z}", String.valueOf(z));
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1);
        }
        player.connection.sendCommand(cmd);
        player.sendOverlayMessage(Component.literal("§b[VoxelRadar 3D] Teleporting to " + x + ", " + y + ", " + z));
    }
}
