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
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;

/** Top-down minimap with stable roof-triggered cave slices and height-aware radar. */
public class Minimap3DRenderer {
    private static final int PADDING = 12;
    private static final int[] RADII = {8, 12, 16, 24, 32, 40};
    private final WorldCacheManager cacheManager;
    private final WaypointManager waypointManager;
    private int zoomIndex = 1;
    private int caveModeSetting = 0; // 0 auto, 1 on, 2 off
    private boolean activeCaveMode;
    private boolean pendingCaveMode;
    private long pendingCaveSince = Long.MIN_VALUE;
    private long lastModeToggle = Long.MIN_VALUE;
    private final List<RenderColumn> columns = new ArrayList<>();
    private final List<RadarBlip> radar = new ArrayList<>();

    private record RenderColumn(int dx, int dz, int dy, int color) {}
    private record RadarBlip(double dx, double dz, double dy, int color, boolean player) {}

    public Minimap3DRenderer(WorldCacheManager cacheManager, WaypointManager waypointManager) {
        this.cacheManager = cacheManager;
        this.waypointManager = waypointManager;
    }

    public void cycleZoom() { zoomIndex = (zoomIndex + 1) % RADII.length; }

    public String cycleCaveMode() {
        caveModeSetting = (caveModeSetting + 1) % 3;
        pendingCaveSince = Long.MIN_VALUE;
        return switch (caveModeSetting) {
            case 1 -> { activeCaveMode = true; yield "ON"; }
            case 2 -> { activeCaveMode = false; yield "OFF"; }
            default -> "AUTO";
        };
    }

    public void updateScan(ClientLevel level, LocalPlayer player) {
        int px = player.getBlockX(), py = player.getBlockY(), pz = player.getBlockZ();
        long gameTime = level.getGameTime();
        boolean roofDetected = cacheManager.hasCaveRoof(level, px, py, pz, MinimapSettings.caveRoofSize);
        boolean autoCandidate = roofDetected;
        if (caveModeSetting == 1) {
            activeCaveMode = true;
        } else if (caveModeSetting == 2) {
            activeCaveMode = false;
        } else if (autoCandidate != activeCaveMode) {
            if (pendingCaveSince == Long.MIN_VALUE || pendingCaveMode != autoCandidate) {
                pendingCaveMode = autoCandidate;
                pendingCaveSince = gameTime;
            } else if (gameTime - pendingCaveSince >= MinimapSettings.caveToggleDelayTicks
                    && (lastModeToggle == Long.MIN_VALUE
                    || gameTime - lastModeToggle >= MinimapSettings.caveToggleDelayTicks)) {
                activeCaveMode = autoCandidate;
                lastModeToggle = gameTime;
                pendingCaveSince = Long.MIN_VALUE;
            }
        } else {
            pendingCaveSince = Long.MIN_VALUE;
        }

        columns.clear();
        int radius = effectiveBlockRadius();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                CachedColumn col = cacheManager.sampleAndCacheColumn(level, px + dx, pz + dz, py,
                        activeCaveMode, MinimapSettings.caveDepth);
                if (col == null) continue;
                int delta = col.y() - py;
                int color = col.rgb();
                if (activeCaveMode) {
                    // Legible cave lighting: near-level floors stay bright; other layers recede.
                    float shade = delta > 3 ? 0.42f : delta < -24 ? 0.48f : delta < -12 ? 0.68f : 1.0f;
                    color = shade(color, shade);
                }
                columns.add(new RenderColumn(dx, dz, delta, color));
            }
        }

        radar.clear();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == player || !(entity instanceof LivingEntity)) continue;
            double dx = entity.getX() - player.getX(), dz = entity.getZ() - player.getZ();
            double dy = entity.getY() - player.getY();
            if (dx * dx + dz * dz > radius * radius
                    || Math.abs(dy) > MinimapSettings.radarVerticalRange) continue;
            if (entity instanceof Player) {
                if (MinimapSettings.radarPlayers) radar.add(new RadarBlip(dx, dz, dy, 0xFFFFFFFF, true));
            } else if (entity instanceof Enemy) {
                if (MinimapSettings.radarHostile) radar.add(new RadarBlip(dx, dz, dy, 0xFFFF4545, false));
            } else if (MinimapSettings.radarPassive) {
                radar.add(new RadarBlip(dx, dz, dy, 0xFFFFD45A, false));
            }
        }
    }

    private int effectiveBlockRadius() {
        int radius = RADII[zoomIndex];
        return activeCaveMode && MinimapSettings.caveZoom ? Math.max(8, radius * 2 / 3) : radius;
    }

    public void render(GuiGraphicsExtractor graphics, LocalPlayer player) {
        Minecraft mc = Minecraft.getInstance();
        int screenWidth = mc.getWindow().getGuiScaledWidth();
        int screenHeight = mc.getWindow().getGuiScaledHeight();
        int mapSize = Math.max(80, Math.min(MinimapSettings.size,
                Math.min(screenWidth - 24, screenHeight - 58)));
        int boxX = switch (MinimapSettings.position) {
            case 1, 3 -> PADDING;
            default -> screenWidth - mapSize - PADDING;
        };
        int boxY = switch (MinimapSettings.position) {
            case 2, 3 -> screenHeight - mapSize - 42;
            default -> PADDING;
        };
        int centerX = boxX + mapSize / 2;
        int centerY = boxY + mapSize / 2;
        int radiusPx = mapSize / 2 - 3;

        graphics.fill(boxX - 3, boxY - 3, boxX + mapSize + 3, boxY + mapSize + 3, 0xD910141B);
        if (!MinimapSettings.circle) {
            graphics.fill(boxX, boxY, boxX + mapSize, boxY + mapSize, 0xB20A1018);
            graphics.outline(boxX, boxY, mapSize, mapSize, 0xFF667384);
        } else {
            for (int angle = 0; angle < 360; angle += 2) {
                double a = Math.toRadians(angle);
                int x = centerX + (int) (Math.cos(a) * radiusPx);
                int y = centerY + (int) (Math.sin(a) * radiusPx);
                graphics.fill(x, y, x + 2, y + 2, 0xFF667384);
            }
        }

        float yaw = (float) Math.toRadians(player.getYRot());
        float cos = Mth.cos(yaw), sin = Mth.sin(yaw);
        int blockRadius = effectiveBlockRadius();
        float pixelsPerBlock = (float) (mapSize - 8) / (blockRadius * 2 + 1);

        // Build a tiny neighborhood lookup once, then apply directional relief shading.
        // This makes slopes, ridges, cliffs and ravines readable without extra world reads.
        java.util.Map<Integer, RenderColumn> heightLookup = new java.util.HashMap<>(columns.size() * 2);
        for (RenderColumn col : columns) {
            heightLookup.put((col.dx << 8) ^ (col.dz & 0xFF), col);
        }
        for (RenderColumn col : columns) {
            float rx = MinimapSettings.northLocked ? col.dx : col.dx * cos + col.dz * sin;
            float rz = MinimapSettings.northLocked ? -col.dz : col.dx * sin - col.dz * cos;
            int x = centerX + Math.round(rx * pixelsPerBlock);
            int y = centerY + Math.round(rz * pixelsPerBlock);
            int cell = Math.max(1, (int) Math.ceil(pixelsPerBlock));
            if (!insideMap(x, y, centerX, centerY, radiusPx)) continue;

            int west = neighborHeight(heightLookup, col.dx - 1, col.dz, col.dy);
            int east = neighborHeight(heightLookup, col.dx + 1, col.dz, col.dy);
            int north = neighborHeight(heightLookup, col.dx, col.dz - 1, col.dy);
            int south = neighborHeight(heightLookup, col.dx, col.dz + 1, col.dy);
            float relief = 1.0f + (west - east) * 0.035f + (north - south) * 0.035f;
            relief = Math.max(0.68f, Math.min(1.32f, relief));
            int shaded = shade(col.color, relief);

            // Subtle elevation bands add readable contour detail on broad, flat slopes.
            if (Math.floorMod(col.dy + player.getBlockY(), 8) == 0) {
                shaded = shade(shaded, 0.91f);
            }
            graphics.fill(x - cell / 2, y - cell / 2, x - cell / 2 + cell,
                    y - cell / 2 + cell, shaded);
        }

        for (RadarBlip blip : radar) {
            float rx = MinimapSettings.northLocked ? (float) blip.dx : (float) (blip.dx * cos + blip.dz * sin);
            float rz = MinimapSettings.northLocked ? (float) -blip.dz : (float) (blip.dx * sin - blip.dz * cos);
            float distancePx = Mth.sqrt(rx * rx + rz * rz) * pixelsPerBlock;
            float factor = MinimapSettings.radarEdgeMarkers && distancePx > radiusPx - 5
                    ? (radiusPx - 5) / Math.max(1.0f, distancePx) : 1.0f;
            int x = centerX + Math.round(rx * pixelsPerBlock * factor);
            int y = centerY + Math.round(rz * pixelsPerBlock * factor);
            if (!insideMap(x, y, centerX, centerY, radiusPx)) continue;
            int r = blip.player ? 2 : 1;
            float verticalFade = Math.max(0.35f, 1.0f - (float) Math.abs(blip.dy) / (MinimapSettings.radarVerticalRange * 1.5f));
            int color = shade(blip.color, verticalFade);
            graphics.fill(x - r - 1, y - r - 1, x + r + 2, y + r + 2, 0xFF111820);
            graphics.fill(x - r, y - r, x + r + 1, y + r + 1, color);
        }

        String dimension = mc.level == null ? "" : mc.level.dimension().identifier().toString();
        for (Waypoint wp : waypointManager.getWaypointsForDimension(dimension)) {
            if (!wp.isEnabled()) continue;
            double dx = wp.getX() + 0.5 - player.getX();
            double dz = wp.getZ() + 0.5 - player.getZ();
            float rx = MinimapSettings.northLocked ? (float) dx : (float) (dx * cos + dz * sin);
            float rz = MinimapSettings.northLocked ? (float) -dz : (float) (dx * sin - dz * cos);
            float distance = Mth.sqrt(rx * rx + rz * rz);
            float mapDistance = distance * pixelsPerBlock;
            float factor = mapDistance > radiusPx - 7 ? (radiusPx - 7) / Math.max(1.0f, mapDistance) : 1.0f;
            int x = centerX + Math.round(rx * pixelsPerBlock * factor);
            int y = centerY + Math.round(rz * pixelsPerBlock * factor);
            if (!insideMap(x, y, centerX, centerY, radiusPx)) continue;
            graphics.fill(x - 4, y - 4, x + 5, y + 5, 0xFF10151D);
            graphics.fill(x - 3, y - 3, x + 4, y + 4, wp.getColor());
        }

        graphics.fill(centerX - 4, centerY - 4, centerX + 5, centerY + 5, 0xFF10151D);
        graphics.fill(centerX - 2, centerY - 2, centerX + 3, centerY + 3, 0xFFFFFFFF);
        float arrowX = MinimapSettings.northLocked ? -Mth.sin(yaw) : 0.0f;
        float arrowY = MinimapSettings.northLocked ? Mth.cos(yaw) : -1.0f;
        int tipX = centerX + Math.round(arrowX * 7);
        int tipY = centerY + Math.round(arrowY * 7);
        graphics.fill(tipX - 1, tipY - 1, tipX + 2, tipY + 2, 0xFFFF554D);

        if (!MinimapSettings.northLocked) {
            int northX = centerX + Math.round(-sin * (radiusPx - 10));
            int northY = centerY + Math.round(cos * (radiusPx - 10));
            if (insideMap(northX, northY, centerX, centerY, radiusPx))
                graphics.centeredText(mc.font, "N", northX, northY - 4, 0xFFFF7777);
        }

        String coords = player.getBlockX() + ", " + player.getBlockY() + ", " + player.getBlockZ();
        graphics.centeredText(mc.font, coords, centerX, boxY + mapSize + 5, 0xFFEAEFF5);
        String mode = activeCaveMode ? "CAVE" : "SURFACE";
        graphics.centeredText(mc.font, mode + "  •  " + (blockRadius * 2 + 1) + " blocks",
                centerX, boxY + mapSize + 16, activeCaveMode ? 0xFFC99AE8 : 0xFF9AA5B4);
    }

    private int neighborHeight(java.util.Map<Integer, RenderColumn> lookup, int dx, int dz, int fallback) {
        RenderColumn neighbor = lookup.get((dx << 8) ^ (dz & 0xFF));
        return neighbor == null ? fallback : neighbor.dy;
    }

    private boolean insideMap(int x, int y, int centerX, int centerY, int radius) {
        if (!MinimapSettings.circle) {
            return Math.abs(x - centerX) <= radius && Math.abs(y - centerY) <= radius;
        }
        int dx = x - centerX, dy = y - centerY;
        return dx * dx + dy * dy <= radius * radius;
    }

    private int shade(int rgb, float factor) {
        int r = Math.clamp((int) (((rgb >> 16) & 255) * factor), 0, 255);
        int g = Math.clamp((int) (((rgb >> 8) & 255) * factor), 0, 255);
        int b = Math.clamp((int) ((rgb & 255) * factor), 0, 255);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}