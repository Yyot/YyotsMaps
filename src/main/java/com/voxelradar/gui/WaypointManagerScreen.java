package com.voxelradar.gui;

import com.voxelradar.waypoint.Waypoint;
import com.voxelradar.waypoint.WaypointManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

public class WaypointManagerScreen extends Screen {

    private final WaypointManager waypointManager;
    private final Screen parent;

    private EditBox nameInput;
    private EditBox xInput;
    private EditBox yInput;
    private EditBox zInput;
    private EditBox tpCmdInput;
    private EditBox groupInput;

    public WaypointManagerScreen(WaypointManager waypointManager, Screen parent) {
        super(Component.literal("VoxelRadar 3D — Waypoints & Teleport"));
        this.waypointManager = waypointManager;
        this.parent = parent;
    }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        int px = mc.player != null ? mc.player.getBlockX() : 0;
        int py = mc.player != null ? mc.player.getBlockY() : 64;
        int pz = mc.player != null ? mc.player.getBlockZ() : 0;

        int topY = 28;
        int startX = this.width / 2 - 210;

        nameInput = new EditBox(this.font, startX, topY, 120, 20, Component.literal("Name"));
        nameInput.setValue("Base");
        this.addRenderableWidget(nameInput);

        xInput = new EditBox(this.font, startX + 125, topY, 55, 20, Component.literal("X"));
        xInput.setValue(String.valueOf(px));
        this.addRenderableWidget(xInput);

        yInput = new EditBox(this.font, startX + 185, topY, 45, 20, Component.literal("Y"));
        yInput.setValue(String.valueOf(py));
        this.addRenderableWidget(yInput);

        zInput = new EditBox(this.font, startX + 235, topY, 55, 20, Component.literal("Z"));
        zInput.setValue(String.valueOf(pz));
        this.addRenderableWidget(zInput);

        this.addRenderableWidget(Button.builder(Component.literal("+ Add"), btn -> {
            if (mc.level == null) return;
            try {
                String name = nameInput.getValue().isBlank() ? "Waypoint" : nameInput.getValue().trim();
                int x = Integer.parseInt(xInput.getValue().trim());
                int y = Integer.parseInt(yInput.getValue().trim());
                int z = Integer.parseInt(zInput.getValue().trim());
                String dim = mc.level.dimension().identifier().toString();
                int idx = waypointManager.getAllWaypoints().size() + 1;
                String group = groupInput.getValue().isBlank() ? "Default" : groupInput.getValue().trim();
                waypointManager.addWaypoint(new Waypoint(name, x, y, z, WaypointManager.pickColor(idx), dim, true, group));
                this.rebuildWidgets();
            } catch (NumberFormatException ignored) {}
        }).bounds(startX + 295, topY, 55, 20).build());

        groupInput = new EditBox(this.font, startX, topY + 25, 180, 20, Component.literal("Group"));
        groupInput.setValue("Default");
        this.addRenderableWidget(groupInput);

        this.addRenderableWidget(Button.builder(Component.literal("Done"), btn -> {
            waypointManager.setTeleportCommandTemplate(tpCmdInput.getValue());
            mc.setScreenAndShow(parent);
        }).bounds(startX + 355, topY, 65, 20).build());

        // Waypoint List Rows
        List<Waypoint> all = waypointManager.getAllWaypoints();
        int rowY = 88;
        for (int i = 0; i < Math.min(all.size(), 9); i++) {
            Waypoint wp = all.get(i);
            int currentRowY = rowY + (i * 24);

            // Toggle visibility
            this.addRenderableWidget(Button.builder(Component.literal(wp.isEnabled() ? "ON" : "OFF"), btn -> {
                wp.setEnabled(!wp.isEnabled());
                waypointManager.save();
                this.rebuildWidgets();
            }).bounds(startX + 230, currentRowY, 36, 20).build());

            // Teleport Button
            this.addRenderableWidget(Button.builder(Component.literal("Teleport"), btn -> {
                waypointManager.setTeleportCommandTemplate(tpCmdInput.getValue());
                if (mc.player != null) {
                    waypointManager.teleportTo(mc.player, wp.getX(), wp.getY(), wp.getZ());
                }
                mc.setScreenAndShow(null);
            }).bounds(startX + 271, currentRowY, 65, 20).build());

            this.addRenderableWidget(Button.builder(Component.literal("Share"), btn -> {
                if (mc.player != null) waypointManager.shareWaypoint(mc.player, wp);
            }).bounds(startX + 341, currentRowY, 52, 20).build());

            // Delete Button
            this.addRenderableWidget(Button.builder(Component.literal("Delete"), btn -> {
                waypointManager.removeWaypoint(wp);
                this.rebuildWidgets();
            }).bounds(startX + 398, currentRowY, 52, 20).build());
        }

        // Teleport Command Format Footer Input
        tpCmdInput = new EditBox(this.font, startX + 120, this.height - 30, 300, 20, Component.literal("TP Command"));
        tpCmdInput.setValue(waypointManager.getTeleportCommandTemplate());
        this.addRenderableWidget(tpCmdInput);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xDD0D1017);
        graphics.centeredText(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

        int startX = this.width / 2 - 210;
        List<Waypoint> all = waypointManager.getAllWaypoints();
        int rowY = 62;

        for (int i = 0; i < Math.min(all.size(), 9); i++) {
            Waypoint wp = all.get(i);
            int currentRowY = rowY + (i * 24);

            graphics.fill(startX, currentRowY + 4, startX + 12, currentRowY + 16, wp.getColor());
            String label = String.format("%s (%d, %d, %d)", wp.getName(), wp.getX(), wp.getY(), wp.getZ());
            graphics.text(this.font, label + "  [" + wp.getGroup() + "]", startX + 18, currentRowY + 6, 0xFFEAEAEA);
        }

        graphics.text(this.font, "TP Command Format:", startX, this.height - 24, 0xFF9AA5B4);
        super.extractRenderState(graphics);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
