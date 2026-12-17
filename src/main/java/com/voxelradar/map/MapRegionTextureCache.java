package com.voxelradar.map;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;

/** GPU-backed 256x256 map images, regenerated only when a region changes. */
public final class MapRegionTextureCache {
    private static final Map<String, Entry> TEXTURES = new LinkedHashMap<>(128, 0.75f, true);
    private static final int MAX_GPU_TILES = 64;

    private record Entry(long revision, boolean biomeOverlay, Identifier id) {}

    private MapRegionTextureCache() {}

    public static synchronized Identifier getTexture(String dimension, int regionX, int regionZ,
                                         long revision, boolean biomeOverlay,
                                         Collection<CachedColumn> columns) {
        String key = dimension + "|" + regionX + "|" + regionZ;
        Entry cached = TEXTURES.get(key);
        if (cached != null && cached.revision == revision && cached.biomeOverlay == biomeOverlay) return cached.id;

        Minecraft client = Minecraft.getInstance();
        if (cached != null) client.getTextureManager().release(cached.id);

        int[] pixels = new int[256 * 256];
        Map<Long, CachedColumn> heightLookup = new HashMap<>(columns.size() * 2);
        for (CachedColumn column : columns) {
            heightLookup.put(WorldCacheManager.packXZ(column.worldX(), column.worldZ()), column);
        }
        for (CachedColumn column : columns) {
            int x = Math.floorMod(column.worldX(), 256);
            int z = Math.floorMod(column.worldZ(), 256);
            int west = neighborY(heightLookup, column.worldX() - 1, column.worldZ(), column.y());
            int east = neighborY(heightLookup, column.worldX() + 1, column.worldZ(), column.y());
            int north = neighborY(heightLookup, column.worldX(), column.worldZ() - 1, column.y());
            int south = neighborY(heightLookup, column.worldX(), column.worldZ() + 1, column.y());
            float relief = 1.0f + (west - east) * 0.028f + (north - south) * 0.028f;
            relief = Math.max(0.70f, Math.min(1.30f, relief));
            if (Math.floorMod(column.y(), 8) == 0) relief *= 0.94f;
            int rgb = biomeOverlay ? biomeColor(column.biome()) : column.rgb();
            pixels[z * 256 + x] = shade(rgb, relief);
        }

        Identifier id = Identifier.fromNamespaceAndPath("voxelradar3d",
                "map_tiles/" + sanitize(dimension) + "_" + regionX + "_" + regionZ + "_" + revision + (biomeOverlay ? "_biome" : ""));
        client.getTextureManager().registerProvider(id, new RegionImageProvider(pixels));
        TEXTURES.put(key, new Entry(revision, biomeOverlay, id));
        while (TEXTURES.size() > MAX_GPU_TILES) {
            String oldestKey = TEXTURES.keySet().iterator().next();
            Entry oldest = TEXTURES.remove(oldestKey);
            client.getTextureManager().release(oldest.id);
        }
        return id;
    }

    public static synchronized void releaseAll() {
        Minecraft client = Minecraft.getInstance();
        for (Entry entry : TEXTURES.values()) client.getTextureManager().release(entry.id);
        TEXTURES.clear();
    }

    private static int neighborY(Map<Long, CachedColumn> lookup, int x, int z, int fallback) {
        CachedColumn neighbor = lookup.get(WorldCacheManager.packXZ(x, z));
        return neighbor == null ? fallback : neighbor.y();
    }

    private static int shade(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(((rgb >> 16) & 255) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(((rgb >> 8) & 255) * factor)));
        int b = Math.max(0, Math.min(255, Math.round((rgb & 255) * factor)));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static String sanitize(String value) {
        return value.replace(':', '_').replace('/', '_');
    }

    private static int biomeColor(String biome) {
        if (biome == null) return 0xFF777777;
        String id = biome.toLowerCase(java.util.Locale.ROOT);
        if (id.contains("ocean") || id.contains("river")) return 0xFF397CA8;
        if (id.contains("desert")) return 0xFFD5B66B;
        if (id.contains("badlands")) return 0xFFB96D43;
        if (id.contains("snow") || id.contains("frozen") || id.contains("ice")) return 0xFFB9D9E8;
        if (id.contains("cherry")) return 0xFFDB9DB7;
        if (id.contains("pale_garden")) return 0xFF9DA99B;
        if (id.contains("mushroom")) return 0xFF9C76A8;
        if (id.contains("jungle") || id.contains("bamboo")) return 0xFF397B43;
        if (id.contains("swamp") || id.contains("mangrove")) return 0xFF526D43;
        if (id.contains("taiga") || id.contains("grove")) return 0xFF547D68;
        if (id.contains("forest")) return 0xFF4F8B4D;
        if (id.contains("savanna")) return 0xFFB6A052;
        if (id.contains("nether") || id.contains("crimson") || id.contains("warped")) return 0xFF92534C;
        if (id.contains("end")) return 0xFFB3A96A;
        if (id.contains("mountain") || id.contains("peak") || id.contains("windswept")) return 0xFF858F8A;
        if (id.contains("plains") || id.contains("meadow")) return 0xFF8EAE63;
        if (id.contains("beach")) return 0xFFC6B77D;
        return 0xFF7D9B68;
    }

    private record RegionImageProvider(int[] pixels)
            implements TextureProvider<TextureContents, TextureResources> {
        @Override
        public TextureContents prepareState(ResourceManager resourceManager, Identifier identifier) {
            NativeImage image = new NativeImage(256, 256, false);
            for (int z = 0; z < 256; z++) {
                for (int x = 0; x < 256; x++) image.setPixel(x, z, pixels[z * 256 + x]);
            }
            return new TextureContents(image, null);
        }

        @Override
        public TextureContents missingState() {
            return TextureContents.createMissing();
        }

        @Override
        public TextureResources createTexture(TextureContents state, Identifier identifier) {
            return TextureResources.from2dImage(identifier::toString, state.image());
        }

        @Override
        public void dumpContents(Identifier identifier, Path outputDirectory, TextureResources texture) {
            texture.dumpContents(identifier, outputDirectory);
        }

        @Override
        public void releaseTexture(TextureResources texture) {
            texture.close();
        }
    }
}
