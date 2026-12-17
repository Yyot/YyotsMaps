package com.voxelradar;

import com.mojang.blaze3d.platform.InputConstants;
import com.voxelradar.config.MinimapSettings;
import com.voxelradar.gui.WaypointManagerScreen;
import com.voxelradar.gui.WorldMap3DScreen;
import com.voxelradar.map.MapRegionTextureCache;
import com.voxelradar.map.WorldCacheManager;
import com.voxelradar.render.Minimap3DRenderer;
import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;

public class VoxelRadarClient implements ClientModInitializer {

    public static final String MOD_ID = "voxelradar3d";
    public static final WorldCacheManager CACHE_MANAGER = new WorldCacheManager();
    public static final WaypointManager WAYPOINT_MANAGER = new WaypointManager();
    public static final Minimap3DRenderer MINIMAP_RENDERER = new Minimap3DRenderer(CACHE_MANAGER, WAYPOINT_MANAGER);

    private static KeyMapping keyWorldMap;
    private static KeyMapping keyQuickWaypoint;
    private static KeyMapping keyWaypointMenu;
    private static KeyMapping keyZoom;
    private static KeyMapping keyCaveMode;

    private int tickCounter = 0;
    private boolean wasDead = false;
    private int worldMapScanCursor = 0;
    private int worldMapScanCenterX = Integer.MIN_VALUE;
    private int worldMapScanCenterZ = Integer.MIN_VALUE;

    @Override
    public void onInitializeClient() {
        MinimapSettings.load();
        keyWorldMap = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.voxelradar3d.world_map", InputConstants.Type.KEYBOARD, InputConstants.KEY_M, KeyMapping.Category.MISC
        ));
        keyQuickWaypoint = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.voxelradar3d.quick_waypoint", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, KeyMapping.Category.MISC
        ));
        keyWaypointMenu = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.voxelradar3d.waypoint_menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_U, KeyMapping.Category.MISC
        ));
        keyZoom = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.voxelradar3d.zoom", InputConstants.Type.KEYBOARD, InputConstants.KEY_Z, KeyMapping.Category.MISC
        ));
        keyCaveMode = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.voxelradar3d.cave_mode", InputConstants.Type.KEYBOARD, InputConstants.KEY_C, KeyMapping.Category.MISC
        ));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            MapRegionTextureCache.releaseAll();
            String worldId = CACHE_MANAGER.resolveWorldIdentifier(client);
            CACHE_MANAGER.loadWorld(worldId);
            WAYPOINT_MANAGER.loadWorld(worldId);
            wasDead = false;
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            CACHE_MANAGER.saveAll();
            WAYPOINT_MANAGER.save();
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null || client.player == null) return;

            // Automatic Death Waypoint
            if (client.player.isDeadOrDying()) {
                if (!wasDead) {
                    wasDead = true;
                    String dim = client.level.dimension().identifier().toString();
                    WAYPOINT_MANAGER.addWaypoint(new Waypoint(
                            "Death",
                            client.player.getBlockX(),
                            client.player.getBlockY(),
                            client.player.getBlockZ(),
                            0xFFFF2A2A,
                            dim,
                            true
                    ));
                    client.player.sendOverlayMessage(
                            Component.literal("§c[VoxelRadar 3D] Death waypoint saved at "
                                    + client.player.getBlockX() + ", " + client.player.getBlockY() + ", " + client.player.getBlockZ())
                    );
                }
            } else {
                wasDead = false;
            }

            // Keybind handlers
            while (keyWorldMap.consumeClick()) {
                if (client.gui.screen() instanceof WorldMap3DScreen mapScreen) {
                    mapScreen.toggleDetachedCamera();
                } else {
                    client.setScreenAndShow(new WorldMap3DScreen(CACHE_MANAGER, WAYPOINT_MANAGER));
                }
            }
            while (keyQuickWaypoint.consumeClick()) {
                String dim = client.level.dimension().identifier().toString();
                int count = WAYPOINT_MANAGER.getWaypointsForDimension(dim).size() + 1;
                WAYPOINT_MANAGER.addWaypoint(new Waypoint(
                        "Waypoint #" + count,
                        client.player.getBlockX(),
                        client.player.getBlockY(),
                        client.player.getBlockZ(),
                        WaypointManager.pickColor(count),
                        dim,
                        true
                ));
                client.player.sendOverlayMessage(
                        Component.literal("§a[VoxelRadar 3D] Saved Waypoint #" + count + " (Press U to manage/teleport)")
                );
            }
            while (keyWaypointMenu.consumeClick()) {
                client.setScreenAndShow(new WaypointManagerScreen(WAYPOINT_MANAGER, null));
            }
            while (keyZoom.consumeClick()) {
                MINIMAP_RENDERER.cycleZoom();
            }
            while (keyCaveMode.consumeClick()) {
                String mode = MINIMAP_RENDERER.cycleCaveMode();
                client.player.sendOverlayMessage(Component.literal("§b[VoxelRadar 3D] Cave Mode: " + mode));
            }

            // Refresh map columns at 2.5 Hz; the HUD renderer reuses the latest scan between updates.
            tickCounter++;
            if (tickCounter >= 8) {
                tickCounter = 0;
                MINIMAP_RENDERER.updateScan(client.level, client.player);
            }
            // When the full map is open, gradually map nearby already-loaded terrain.
            // This fills the world map independently of the tiny HUD minimap scan.
            if (client.gui.screen() instanceof WorldMap3DScreen) {
                int playerX = client.player.getBlockX();
                int playerZ = client.player.getBlockZ();
                if (worldMapScanCenterX == Integer.MIN_VALUE
                        || Math.abs(playerX - worldMapScanCenterX) >= 32
                        || Math.abs(playerZ - worldMapScanCenterZ) >= 32) {
                    worldMapScanCenterX = playerX;
                    worldMapScanCenterZ = playerZ;
                    worldMapScanCursor = 0;
                }
                worldMapScanCursor = CACHE_MANAGER.scanLoadedArea(
                        client.level, worldMapScanCenterX, worldMapScanCenterZ, 128,
                        worldMapScanCursor, 192);
            } else {
                worldMapScanCenterX = Integer.MIN_VALUE;
                worldMapScanCenterZ = Integer.MIN_VALUE;
                worldMapScanCursor = 0;
            }

            // Lightweight waypoint beams: refresh short END_ROD columns every half second.
            if (client.level.getGameTime() % 10 == 0) {
                String dimension = client.level.dimension().identifier().toString();
                WAYPOINT_MANAGER.getWaypointsForDimension(dimension).stream()
                        .filter(Waypoint::isEnabled)
                        .filter(wp -> client.player.distanceToSqr(wp.getX() + 0.5, wp.getY(), wp.getZ() + 0.5) < 192.0 * 192.0)
                        .limit(8)
                        .forEach(wp -> {
                            for (int step = 0; step < 16; step++) {
                                client.level.addParticle(ParticleTypes.END_ROD,
                                        wp.getX() + 0.5, wp.getY() + 1.0 + step * 1.5,
                                        wp.getZ() + 0.5, 0.0, 0.0, 0.0);
                            }
                        });
            }

            // Save explored map cache periodically
            if (client.level.getGameTime() % 600 == 0) {
                CACHE_MANAGER.saveAll();
            }
        });

        Identifier hudId = Identifier.fromNamespaceAndPath(MOD_ID, "minimap_3d");
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                hudId,
                (graphics) -> {
                    Minecraft client = Minecraft.getInstance();
                    if (client.level == null || client.player == null) {
                        return;
                    }
                    if (client.gui.screen() instanceof WorldMap3DScreen) {
                        return;
                    }
                    MINIMAP_RENDERER.render(graphics, client.player);
                }
        );
    }
}
