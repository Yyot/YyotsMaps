package com.voxelradar.gui;

import com.voxelradar.config.MinimapSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class MinimapSettingsScreen extends Screen {
    private final Screen parent;

    public MinimapSettingsScreen(Screen parent) {
        super(Component.literal("VoxelRadar Minimap Settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = this.width / 2 - 105;
        int y = 48;
        this.addRenderableWidget(Button.builder(Component.literal("Size: " + MinimapSettings.size), btn -> {
            MinimapSettings.size = MinimapSettings.size >= 220 ? 96 : Math.min(220, MinimapSettings.size + 16);
            btn.setMessage(Component.literal("Size: " + MinimapSettings.size));
            MinimapSettings.save();
        }).bounds(x, y, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Position: " + MinimapSettings.positionLabel()), btn -> {
            MinimapSettings.position = (MinimapSettings.position + 1) % 4;
            btn.setMessage(Component.literal("Position: " + MinimapSettings.positionLabel()));
            MinimapSettings.save();
        }).bounds(x, y + 26, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Shape: " + (MinimapSettings.circle ? "Circle" : "Square")), btn -> {
            MinimapSettings.circle = !MinimapSettings.circle;
            btn.setMessage(Component.literal("Shape: " + (MinimapSettings.circle ? "Circle" : "Square")));
            MinimapSettings.save();
        }).bounds(x, y + 52, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("North lock: " + (MinimapSettings.northLocked ? "ON" : "OFF")), btn -> {
            MinimapSettings.northLocked = !MinimapSettings.northLocked;
            btn.setMessage(Component.literal("North lock: " + (MinimapSettings.northLocked ? "ON" : "OFF")));
            MinimapSettings.save();
        }).bounds(x, y + 78, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Players: " + (MinimapSettings.radarPlayers ? "ON" : "OFF")), btn -> {
            MinimapSettings.radarPlayers = !MinimapSettings.radarPlayers;
            btn.setMessage(Component.literal("Players: " + (MinimapSettings.radarPlayers ? "ON" : "OFF")));
            MinimapSettings.save();
        }).bounds(x, y + 104, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Hostiles: " + (MinimapSettings.radarHostile ? "ON" : "OFF")), btn -> {
            MinimapSettings.radarHostile = !MinimapSettings.radarHostile;
            btn.setMessage(Component.literal("Hostiles: " + (MinimapSettings.radarHostile ? "ON" : "OFF")));
            MinimapSettings.save();
        }).bounds(x, y + 130, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Passive/neutral: " + (MinimapSettings.radarPassive ? "ON" : "OFF")), btn -> {
            MinimapSettings.radarPassive = !MinimapSettings.radarPassive;
            btn.setMessage(Component.literal("Passive/neutral: " + (MinimapSettings.radarPassive ? "ON" : "OFF")));
            MinimapSettings.save();
        }).bounds(x, y + 156, 210, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Done"), btn -> Minecraft.getInstance().setScreenAndShow(parent))
                .bounds(x, y + 190, 210, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xEE0B0E14);
        graphics.centeredText(this.font, this.title, this.width / 2, 18, 0xFFFFFFFF);
        graphics.centeredText(this.font, "Settings are saved automatically.", this.width / 2, 30, 0xFF9AA5B4);
        super.extractRenderState(graphics);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
