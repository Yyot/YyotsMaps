package com.voxelradar;

import com.mojang.blaze3d.platform.InputConstants;
import com.voxelradar.gui.WaypointManagerScreen;
import com.voxelradar.gui.WorldMap3DScreen;
import com.voxelradar.map.WorldCacheManager;
import com.voxelradar.render.Minimap3DRenderer;
import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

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

    @Override
    public void onInitializeClient() {
        keyWorldMap = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voxelradar3d.world_map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, "category.voxelradar3d"
        ));
        keyQuickWaypoint = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voxelradar3d.quick_waypoint", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, "category.voxelradar3d"
        ));
        keyWaypointMenu = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voxelradar3d.waypoint_menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U, "category.voxelradar3d"
        ));
        keyZoom = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voxelradar3d.zoom", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, "category.voxelradar3d"
        ));
        keyCaveMode = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voxelradar3d.cave_mode", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, "category.voxelradar3d"
        ));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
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
                    String dim = client.level.dimension().location().toString();
                    WAYPOINT_MANAGER.addWaypoint(new Waypoint(
                            "Death",
                            client.player.getBlockX(),
                            client.player.getBlockY(),
                            client.player.getBlockZ(),
                            0xFFFF2A2A,
                            dim,
                            true
                    ));
                    client.player.displayClientMessage(
                            Component.literal("§c[VoxelRadar 3D] Death waypoint saved at "
                                    + client.player.getBlockX() + ", " + client.player.getBlockY() + ", " + client.player.getBlockZ()),
                            false
                    );
                }
            } else {
                wasDead = false;
            }

            // Keybind handlers
            while (keyWorldMap.consumeClick()) {
                client.setScreen(new WorldMap3DScreen(CACHE_MANAGER, WAYPOINT_MANAGER));
            }
            while (keyQuickWaypoint.consumeClick()) {
                String dim = client.level.dimension().location().toString();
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
                client.player.displayClientMessage(
                        Component.literal("§a[VoxelRadar 3D] Saved Waypoint #" + count + " (Press U to manage/teleport)"),
                        true
                );
            }
            while (keyWaypointMenu.consumeClick()) {
                client.setScreen(new WaypointManagerScreen(WAYPOINT_MANAGER, null));
            }
            while (keyZoom.consumeClick()) {
                MINIMAP_RENDERER.cycleZoom();
            }
            while (keyCaveMode.consumeClick()) {
                String mode = MINIMAP_RENDERER.cycleCaveMode();
                client.player.displayClientMessage(Component.literal("§b[VoxelRadar 3D] Cave Mode: " + mode), true);
            }

            // Scan local chunks & entities every 4 ticks
            tickCounter++;
            if (tickCounter >= 4) {
                tickCounter = 0;
                MINIMAP_RENDERER.updateScan(client.level, client.player);
            }
            // Save explored map cache periodically
            if (client.level.getGameTime() % 600 == 0) {
                CACHE_MANAGER.saveAll();
            }
        });

        ResourceLocation hudId = ResourceLocation.fromNamespaceAndPath(MOD_ID, "minimap_3d");
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                hudId,
                (graphics) -> {
                    Minecraft client = Minecraft.getInstance();
                    if (client.level == null || client.player == null || client.options.hideGui) {
                        return;
                    }
                    if (client.screen instanceof WorldMap3DScreen) {
                        return;
                    }
                    MINIMAP_RENDERER.render(graphics, client.player);
                }
        );
    }
}
