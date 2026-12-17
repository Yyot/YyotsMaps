package com.voxelradar.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Client-side launcher for vanilla /locate queries. The server performs the
 * actual search, so this works with the active world's datapacks and avoids
 * pretending that client-side seed predictions are always available.
 */
public class ExplorerToolsScreen extends Screen {
    private final Screen parent;

    private record LocateEntry(String label, String command, String kind) {}

    // The finder mirrors the structure families exposed by WKD World Explorer.
    // These are vanilla /locate identifiers, so the active game/server remains authoritative.
    private static final List<LocateEntry> STRUCTURES = List.of(
            new LocateEntry("Village (Plains)", "locate structure minecraft:village_plains", "Structure"),
            new LocateEntry("Village (Desert)", "locate structure minecraft:village_desert", "Structure"),
            new LocateEntry("Village (Savanna)", "locate structure minecraft:village_savanna", "Structure"),
            new LocateEntry("Village (Snowy)", "locate structure minecraft:village_snowy", "Structure"),
            new LocateEntry("Village (Taiga)", "locate structure minecraft:village_taiga", "Structure"),
            new LocateEntry("Stronghold", "locate structure minecraft:stronghold", "Structure"),
            new LocateEntry("Woodland Mansion", "locate structure minecraft:mansion", "Structure"),
            new LocateEntry("Ocean Monument", "locate structure minecraft:monument", "Structure"),
            new LocateEntry("Pillager Outpost", "locate structure minecraft:pillager_outpost", "Structure"),
            new LocateEntry("Ancient City", "locate structure minecraft:ancient_city", "Structure"),
            new LocateEntry("Trial Chambers", "locate structure minecraft:trial_chambers", "Structure"),
            new LocateEntry("Trail Ruins", "locate structure minecraft:trail_ruins", "Structure"),
            new LocateEntry("Desert Pyramid", "locate structure minecraft:desert_pyramid", "Structure"),
            new LocateEntry("Jungle Temple", "locate structure minecraft:jungle_pyramid", "Structure"),
            new LocateEntry("Witch Hut", "locate structure minecraft:swamp_hut", "Structure"),
            new LocateEntry("Igloo", "locate structure minecraft:igloo", "Structure"),
            new LocateEntry("Shipwreck", "locate structure minecraft:shipwreck", "Structure"),
            new LocateEntry("Ocean Ruin (Cold)", "locate structure minecraft:ocean_ruin_cold", "Structure"),
            new LocateEntry("Ocean Ruin (Warm)", "locate structure minecraft:ocean_ruin_warm", "Structure"),
            new LocateEntry("Buried Treasure", "locate structure minecraft:buried_treasure", "Structure"),
            new LocateEntry("Mineshaft", "locate structure minecraft:mineshaft", "Structure"),
            new LocateEntry("Mesa Mineshaft", "locate structure minecraft:mineshaft_mesa", "Structure"),
            new LocateEntry("Ruined Portal", "locate structure minecraft:ruined_portal", "Structure"),
            new LocateEntry("Nether Fortress", "locate structure minecraft:fortress", "Structure"),
            new LocateEntry("Bastion Remnant", "locate structure minecraft:bastion_remnant", "Structure"),
            new LocateEntry("Nether Fossil", "locate structure minecraft:nether_fossil", "Structure"),
            new LocateEntry("End City", "locate structure minecraft:end_city", "Structure")
    );

    private static final List<LocateEntry> BIOMES = List.of(
            new LocateEntry("Plains", "locate biome minecraft:plains", "Biome"),
            new LocateEntry("Forest", "locate biome minecraft:forest", "Biome"),
            new LocateEntry("Flower Forest", "locate biome minecraft:flower_forest", "Biome"),
            new LocateEntry("Birch Forest", "locate biome minecraft:birch_forest", "Biome"),
            new LocateEntry("Dark Forest", "locate biome minecraft:dark_forest", "Biome"),
            new LocateEntry("Taiga", "locate biome minecraft:taiga", "Biome"),
            new LocateEntry("Snowy Plains", "locate biome minecraft:snowy_plains", "Biome"),
            new LocateEntry("Ice Spikes", "locate biome minecraft:ice_spikes", "Biome"),
            new LocateEntry("Jungle", "locate biome minecraft:jungle", "Biome"),
            new LocateEntry("Sparse Jungle", "locate biome minecraft:sparse_jungle", "Biome"),
            new LocateEntry("Bamboo Jungle", "locate biome minecraft:bamboo_jungle", "Biome"),
            new LocateEntry("Savanna", "locate biome minecraft:savanna", "Biome"),
            new LocateEntry("Windswept Hills", "locate biome minecraft:windswept_hills", "Biome"),
            new LocateEntry("Meadow", "locate biome minecraft:meadow", "Biome"),
            new LocateEntry("Grove", "locate biome minecraft:grove", "Biome"),
            new LocateEntry("Snowy Slopes", "locate biome minecraft:snowy_slopes", "Biome"),
            new LocateEntry("Jagged Peaks", "locate biome minecraft:jagged_peaks", "Biome"),
            new LocateEntry("Stony Peaks", "locate biome minecraft:stony_peaks", "Biome"),
            new LocateEntry("Cherry Grove", "locate biome minecraft:cherry_grove", "Biome"),
            new LocateEntry("Pale Garden", "locate biome minecraft:pale_garden", "Biome"),
            new LocateEntry("Swamp", "locate biome minecraft:swamp", "Biome"),
            new LocateEntry("Mangrove Swamp", "locate biome minecraft:mangrove_swamp", "Biome"),
            new LocateEntry("Mushroom Fields", "locate biome minecraft:mushroom_fields", "Biome"),
            new LocateEntry("Badlands", "locate biome minecraft:badlands", "Biome"),
            new LocateEntry("Eroded Badlands", "locate biome minecraft:eroded_badlands", "Biome"),
            new LocateEntry("Wooded Badlands", "locate biome minecraft:wooded_badlands", "Biome"),
            new LocateEntry("Beach", "locate biome minecraft:beach", "Biome"),
            new LocateEntry("Stony Shore", "locate biome minecraft:stony_shore", "Biome"),
            new LocateEntry("River", "locate biome minecraft:river", "Biome"),
            new LocateEntry("Frozen River", "locate biome minecraft:frozen_river", "Biome"),
            new LocateEntry("Warm Ocean", "locate biome minecraft:warm_ocean", "Biome"),
            new LocateEntry("Lukewarm Ocean", "locate biome minecraft:lukewarm_ocean", "Biome"),
            new LocateEntry("Cold Ocean", "locate biome minecraft:cold_ocean", "Biome"),
            new LocateEntry("Frozen Ocean", "locate biome minecraft:frozen_ocean", "Biome"),
            new LocateEntry("Lush Caves", "locate biome minecraft:lush_caves", "Biome"),
            new LocateEntry("Dripstone Caves", "locate biome minecraft:dripstone_caves", "Biome"),
            new LocateEntry("Deep Dark", "locate biome minecraft:deep_dark", "Biome")
    );

    public ExplorerToolsScreen(Screen parent) {
        super(Component.literal("VoxelRadar 3D — Explorer Tools"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 225;
        int top = 48;
        int buttonW = 142;
        int buttonH = 20;
        int gapX = 8;
        int gapY = 24;

        this.addRenderableWidget(Button.builder(Component.literal("Back to Map"), b ->
                Minecraft.getInstance().setScreenAndShow(parent))
                .bounds(12, 12, 110, 20).build());

        int index = 0;
        for (LocateEntry entry : STRUCTURES) {
            int col = index % 3;
            int row = index / 3;
            int x = left + col * (buttonW + gapX);
            int y = top + row * gapY;
            this.addRenderableWidget(Button.builder(Component.literal(entry.label()), b -> runLocate(entry))
                    .bounds(x, y, buttonW, buttonH).build());
            index++;
        }

        int biomeTop = top + ((STRUCTURES.size() + 2) / 3) * gapY + 28;
        index = 0;
        for (LocateEntry entry : BIOMES) {
            int col = index % 3;
            int row = index / 3;
            int x = left + col * (buttonW + gapX);
            int y = biomeTop + row * gapY;
            this.addRenderableWidget(Button.builder(Component.literal(entry.label()), b -> runLocate(entry))
                    .bounds(x, y, buttonW, buttonH).build());
            index++;
        }
    }

    private void runLocate(LocateEntry entry) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.connection == null) return;
        mc.player.connection.sendCommand(entry.command());
        mc.player.sendOverlayMessage(Component.literal(
                "§b[VoxelRadar] Searching for " + entry.label() + "…"));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, 0xEE0B1018);
        graphics.centeredText(this.font, this.title, this.width / 2, 18, 0xFFFFFFFF);
        graphics.centeredText(this.font, "STRUCTURE FINDER", this.width / 2, 34, 0xFF78B7FF);
        int biomeHeadingY = 48 + ((STRUCTURES.size() + 2) / 3) * 24 + 10;
        graphics.centeredText(this.font, "BIOME FINDER", this.width / 2, biomeHeadingY, 0xFF78D6A3);
        graphics.centeredText(this.font,
                "Uses the active world's /locate command and datapacks. Server permissions may apply.",
                this.width / 2, this.height - 18, 0xFF9AA5B4);
        super.extractRenderState(graphics);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
