package com.voxelradar.waypoint;

public class Waypoint {
    private String name;
    private int x;
    private int y;
    private int z;
    private int color;
    private String dimension;
    private boolean enabled;

    public Waypoint(String name, int x, int y, int z, int color, String dimension, boolean enabled) {
        this.name = name;
        this.x = x;
        this.y = y;
        this.z = z;
        this.color = color;
        this.dimension = dimension;
        this.enabled = enabled;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public int getX() { return x; }
    public void setX(int x) { this.x = x; }
    public int getY() { return y; }
    public void setY(int y) { this.y = y; }
    public int getZ() { return z; }
    public void setZ(int z) { this.z = z; }
    public int getColor() { return color; }
    public void setColor(int color) { this.color = color; }
    public String getDimension() { return dimension; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
