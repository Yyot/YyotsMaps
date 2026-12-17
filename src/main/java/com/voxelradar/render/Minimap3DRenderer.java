package com.voxelradar.render;

import com.voxelradar.config.MinimapSettings;
import com.voxelradar.map.CachedColumn;
import com.voxelradar.map.WorldCacheManager;
import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class Minimap3DRenderer {

    private final WorldCacheManager cacheManager;
    private final WaypointManager waypointManager;

    private static final int PADDING = 12;
    private static final int[] ZOOM_RADII = {18, 26, 36};
    private static final float[] ZOOM_SCALES = {2.9f, 2.1f, 1.55f};

    private int zoomIndex = 1;
    private int caveModeSetting = 0; // 0 = Auto, 1 = Forced On, 2 = Off
    private boolean activeCaveMode = false;

    private final List<RenderColumn> activeColumns = new ArrayList<>();
    private final List<RadarBlip> radarBlips = new ArrayList<>();

    private record RenderColumn(int dx, int dz, int dy, int topColor, int leftColor, int rightColor) {}
    private record RadarBlip(double dx, double dz, int color, boolean isPlayer) {}

    public Minimap3DRenderer(WorldCacheManager cacheManager, WaypointManager waypointManager) {
        this.cacheManager = cacheManager;
        this.waypointManager = waypointManager;
    }

    public void cycleZoom() {
        zoomIndex = (zoomIndex + 1) % ZOOM_RADII.length;
    }

    public String cycleCaveMode() {
        caveModeSetting = (caveModeSetting + 1) % 3;
        return switch (caveModeSetting) {
            case 1 -> "ON";
            case 2 -> "OFF";
            default -> "AUTO";
        };
    }

    public void updateScan(ClientLevel level, LocalPlayer player) {
        activeColumns.clear();
        radarBlips.clear();

        int px = player.getBlockX();
        int py = player.getBlockY();
        int pz = player.getBlockZ();

        // Determine cave mode automatically (like Xaero's)
        if (caveModeSetting == 1) {
            activeCaveMode = true;
        } else if (caveModeSetting == 2) {
            activeCaveMode = false;
        } else {
            BlockPos headPos = player.blockPosition().above();
            int skyLight = level.getBrightness(LightLayer.SKY, headPos);
            int surfaceY = level.getHeight(Heightmap.Types.WORLD_SURFACE, px, pz);
            activeCaveMode = (skyLight == 0 && py < surfaceY - 4);
        }

        int radius = ZOOM_RADII[zoomIndex];

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;

                int worldX = px + dx;
                int worldZ = pz + dz;

                CachedColumn col = cacheManager.sampleAndCacheColumn(level, worldX, worldZ, py, activeCaveMode);
                if (col == null) continue;

                // Keep the live cave slice centered on the player's current Y, with more room below.
                int caveDepth = Math.clamp(24 + (py - level.getMinY()) / 8, 24, 48);
                int dy = Math.clamp(col.y() - py, -caveDepth, 8);
                int topColor = applyShade(col.rgb(), activeCaveMode ? 0.92f : 1.06f);
                int leftColor = applyShade(col.rgb(), 0.78f);
                int rightColor = applyShade(col.rgb(), 0.58f);

                activeColumns.add(new RenderColumn(dx, dz, dy, topColor, leftColor, rightColor));
            }
        }

        // Scan nearby entities for radar blips
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == player || !(entity instanceof LivingEntity)) continue;
            double dx = entity.getX() - player.getX();
            double dz = entity.getZ() - player.getZ();
            if (dx * dx + dz * dz > radius * radius) continue;

            int blipColor;
            boolean isPlayer = false;
            if (entity instanceof Player) {
                blipColor = 0xFFFFFFFF; // White for players
                isPlayer = true;
            } else if (entity instanceof Enemy) {
                blipColor = 0xFFFF3B30; // Red for hostile mobs
            } else {
                blipColor = 0xFFFFCC00; // Yellow for passive/neutral mobs
            }
            radarBlips.add(new RadarBlip(dx, dz, blipColor, isPlayer));
        }
    }

    public void render(GuiGraphicsExtractor graphics, LocalPlayer player) {
        Minecraft mc = Minecraft.getInstance();
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();
        int mapSize = Math.min(MinimapSettings.size, Math.min(screenWidth - 24, screenHeight - 42));
        int boxX = switch (MinimapSettings.position) {
            case 1, 3 -> PADDING;
            default -> screenWidth - mapSize - PADDING;
        };
        int boxY = switch (MinimapSettings.position) {
            case 2, 3 -> screenHeight - mapSize - 30;
            default -> PADDING;
        };

        // Outer frame
        int borderColor = activeCaveMode ? 0xFF9B59B6 : 0xFF4A90E2;
        if (!MinimapSettings.circle) {
            graphics.fill(boxX - 2, boxY - 2, boxX + mapSize + 2, boxY + mapSize + 2, 0xD4101318);
            graphics.outline(boxX - 2, boxY - 2, mapSize + 4, mapSize + 4, borderColor);
        } else {
            int circleX = boxX + mapSize / 2;
            int circleY = boxY + mapSize / 2;
            int radius = mapSize / 2 + 1;
            for (int angle = 0; angle < 360; angle++) {
                double radians = Math.toRadians(angle);
                int px = circleX + (int) Math.round(Math.cos(radians) * radius);
                int py = circleY + (int) Math.round(Math.sin(radians) * radius);
                graphics.fill(px, py, px + 2, py + 2, borderColor);
            }
        }

        float yawRad = MinimapSettings.northLocked ? 0.0f
                : (float) Math.toRadians(-player.getYRot() + 180.0f);
        float cos = Mth.cos(yawRad);
        float sin = Mth.sin(yawRad);

        record Projected(float rx, float rz, RenderColumn col) {}
        List<Projected> projected = new ArrayList<>(activeColumns.size());

        for (RenderColumn col : activeColumns) {
            float rx = col.dx * cos - col.dz * sin;
            float rz = col.dx * sin + col.dz * cos;
            projected.add(new Projected(rx, rz, col));
        }

        projected.sort(Comparator.comparingDouble(p -> (p.rx + p.rz)));

        int centerX = boxX + mapSize / 2;
        int centerY = boxY + mapSize / 2 + 8;
        float scale = ZOOM_SCALES[zoomIndex] * (mapSize / 136.0f);

        for (Projected p : projected) {
            int isoX = centerX + Math.round((p.rx - p.rz) * scale);
            int isoY = centerY + Math.round(((p.rx + p.rz) * 0.5f - p.col.dy * 0.85f) * scale);

            if (!insideMap(isoX, isoY, centerX, centerY, mapSize)) {
                continue;
            }

            int columnHeight = Math.clamp(Math.round((p.col.dy + (activeCaveMode ? 40 : 26)) * 0.32f), 2, 16);

            graphics.fill(isoX - 2, isoY, isoX, isoY + columnHeight, p.col.leftColor);
            graphics.fill(isoX, isoY, isoX + 2, isoY + columnHeight, p.col.rightColor);
            graphics.fill(isoX - 2, isoY - 2, isoX + 2, isoY, p.col.topColor);
        }

        // Render Entity Radar Dots
        for (RadarBlip blip : radarBlips) {
            float rx = (float) (blip.dx * cos - blip.dz * sin);
            float rz = (float) (blip.dx * sin + blip.dz * cos);
            int bx = centerX + Math.round((rx - rz) * scale);
            int by = centerY + Math.round(((rx + rz) * 0.5f) * scale);

            if (insideMap(bx, by, centerX, centerY, mapSize)) {
                int r = blip.isPlayer ? 2 : 1;
                graphics.fill(bx - r, by - r, bx + r + 1, by + r + 1, blip.color);
            }
        }

        // Render Waypoint Pins & Edge Pointers
        if (mc.level != null) {
            String dim = mc.level.dimension().identifier().toString();
            for (Waypoint wp : waypointManager.getWaypointsForDimension(dim)) {
                if (!wp.isEnabled()) continue;
                double dx = wp.getX() - player.getX();
                double dz = wp.getZ() - player.getZ();
                float rx = (float) (dx * cos - dz * sin);
                float rz = (float) (dx * sin + dz * cos);

                int wx = centerX + Math.round((rx - rz) * scale);
                int wy = centerY + Math.round(((rx + rz) * 0.5f) * scale);

                // Clamp waypoint icon to minimap border if far away (like Xaero's)
                int clampedX = Math.clamp(wx, boxX + 5, boxX + mapSize - 5);
                int clampedY = Math.clamp(wy, boxY + 5, boxY + mapSize - 5);
                if (!insideMap(clampedX, clampedY, centerX, centerY, mapSize)) continue;

                graphics.fill(clampedX - 3, clampedY - 3, clampedX + 3, clampedY + 3, 0xFF000000);
                graphics.fill(clampedX - 2, clampedY - 2, clampedX + 2, clampedY + 2, wp.getColor());
            }
        }

        // Center Player Arrow
        graphics.fill(centerX - 2, centerY - 2, centerX + 2, centerY + 2, 0xFFFFFFFF);
        graphics.fill(centerX - 1, centerY - 4, centerX + 1, centerY - 2, 0xFFFF3B30);

        // North indicator badge
        float nRx = 0 * cos - (-18) * sin;
        float nRz = 0 * sin + (-18) * cos;
        int nx = Math.clamp(centerX + Math.round((nRx - nRz) * 2.1f), boxX + 6, boxX + mapSize - 6);
        int ny = Math.clamp(centerY + Math.round(((nRx + nRz) * 0.5f) * 2.1f), boxY + 6, boxY + mapSize - 6);
        if (insideMap(nx, ny, centerX, centerY, mapSize)) graphics.centeredText(mc.font, "N", nx, ny - 4, 0xFFFF5555);

        // Coordinates & Biome Footer
        String coords = String.format("%d, %d, %d", player.getBlockX(), player.getBlockY(), player.getBlockZ());
        graphics.centeredText(mc.font, coords, boxX + mapSize / 2, boxY + mapSize + 5, 0xFFEAEAEA);

        String subInfo = (activeCaveMode ? "[CAVE] " : "") + "M: Map | U: Waypoints";
        graphics.centeredText(mc.font, subInfo, boxX + mapSize / 2, boxY + mapSize + 16, 0xFF9AA5B4);
    }

    private boolean insideMap(int x, int y, int centerX, int centerY, int size) {
        if (!MinimapSettings.circle) {
            int left = centerX - size / 2, top = centerY - size / 2;
            return x >= left + 3 && x <= left + size - 3 && y >= top + 3 && y <= top + size - 3;
        }
        int radius = size / 2 - 3;
        int dx = x - centerX, dy = y - (centerY - 8);
        return dx * dx + dy * dy <= radius * radius;
    }

    private int applyShade(int rgb, float factor) {
        int r = Math.clamp((int) (((rgb >> 16) & 0xFF) * factor), 0, 255);
        int g = Math.clamp((int) (((rgb >> 8) & 0xFF) * factor), 0, 255);
        int b = Math.clamp((int) ((rgb & 0xFF) * factor), 0, 255);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
