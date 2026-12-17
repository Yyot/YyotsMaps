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
        int x = this.width / 2 - 110;
        int y = Math.max(38, this.height / 2 - 166);
        addToggle(x, y, "Size: " + MinimapSettings.size, () -> {
            MinimapSettings.size = MinimapSettings.size >= 220 ? 96 : Math.min(220, MinimapSettings.size + 16);
            return "Size: " + MinimapSettings.size;
        });
        addToggle(x, y + 25, "Position: " + MinimapSettings.positionLabel(), () -> {
            MinimapSettings.position = (MinimapSettings.position + 1) % 4;
            return "Position: " + MinimapSettings.positionLabel();
        });
        addToggle(x, y + 50, "Shape: " + (MinimapSettings.circle ? "Circle" : "Square"), () -> {
            MinimapSettings.circle = !MinimapSettings.circle;
            return "Shape: " + (MinimapSettings.circle ? "Circle" : "Square");
        });
        addToggle(x, y + 75, "North lock: " + onOff(MinimapSettings.northLocked), () -> {
            MinimapSettings.northLocked = !MinimapSettings.northLocked;
            return "North lock: " + onOff(MinimapSettings.northLocked);
        });
        addToggle(x, y + 100, "Cave roof: " + MinimapSettings.caveRoofSize + "x" + MinimapSettings.caveRoofSize, () -> {
            MinimapSettings.caveRoofSize = MinimapSettings.caveRoofSize == 1 ? 3
                    : MinimapSettings.caveRoofSize == 3 ? 5 : 1;
            return "Cave roof: " + MinimapSettings.caveRoofSize + "x" + MinimapSettings.caveRoofSize;
        });
        addToggle(x, y + 125, "Cave depth: " + MinimapSettings.caveDepth + " blocks", () -> {
            MinimapSettings.caveDepth = MinimapSettings.caveDepth >= 64 ? 16 : MinimapSettings.caveDepth + 16;
            return "Cave depth: " + MinimapSettings.caveDepth + " blocks";
        });
        addToggle(x, y + 150, "Cave zoom: " + onOff(MinimapSettings.caveZoom), () -> {
            MinimapSettings.caveZoom = !MinimapSettings.caveZoom;
            return "Cave zoom: " + onOff(MinimapSettings.caveZoom);
        });
        addToggle(x, y + 175, "Radar vertical range: " + MinimapSettings.radarVerticalRange, () -> {
            MinimapSettings.radarVerticalRange = MinimapSettings.radarVerticalRange >= 128 ? 16
                    : MinimapSettings.radarVerticalRange * 2;
            return "Radar vertical range: " + MinimapSettings.radarVerticalRange;
        });
        addToggle(x, y + 200, "Radar edge markers: " + onOff(MinimapSettings.radarEdgeMarkers), () -> {
            MinimapSettings.radarEdgeMarkers = !MinimapSettings.radarEdgeMarkers;
            return "Radar edge markers: " + onOff(MinimapSettings.radarEdgeMarkers);
        });
        addToggle(x, y + 225, "Players: " + onOff(MinimapSettings.radarPlayers), () -> {
            MinimapSettings.radarPlayers = !MinimapSettings.radarPlayers;
            return "Players: " + onOff(MinimapSettings.radarPlayers);
        });
        addToggle(x, y + 250, "Hostiles: " + onOff(MinimapSettings.radarHostile), () -> {
            MinimapSettings.radarHostile = !MinimapSettings.radarHostile;
            return "Hostiles: " + onOff(MinimapSettings.radarHostile);
        });
        addToggle(x, y + 275, "Passive/neutral: " + onOff(MinimapSettings.radarPassive), () -> {
            MinimapSettings.radarPassive = !MinimapSettings.radarPassive;
            return "Passive/neutral: " + onOff(MinimapSettings.radarPassive);
        });
        this.addRenderableWidget(Button.builder(Component.literal("Done"), btn -> Minecraft.getInstance().setScreenAndShow(parent))
                .bounds(x, y + 305, 220, 20).build());
    }

    private void addToggle(int x, int y, String initial, java.util.function.Supplier<String> action) {
        this.addRenderableWidget(Button.builder(Component.literal(initial), btn -> {
            btn.setMessage(Component.literal(action.get()));
            MinimapSettings.save();
        }).bounds(x, y, 220, 20).build());
    }

    private static String onOff(boolean value) { return value ? "ON" : "OFF"; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xEE0B0E14);
        graphics.centeredText(this.font, this.title, this.width / 2, 16, 0xFFFFFFFF);
        graphics.centeredText(this.font, "Cave mapping, transition and radar controls", this.width / 2, 27, 0xFF9AA5B4);
        super.extractRenderState(graphics);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}