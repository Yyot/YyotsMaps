package com.voxelradar.map;

public record CachedColumn(int worldX, int worldZ, int y, int rgb, boolean cave, String biome) {
    public CachedColumn(int worldX, int worldZ, int y, int rgb, boolean cave) {
        this(worldX, worldZ, y, rgb, cave, "unknown");
    }
}
