package com.voxelradar.map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class AnvilRegionReaderTest {
    @TempDir
    Path tempDir;

    @Test
    void readsSurfaceHeightAndBiomeFromAnvilChunk() throws Exception {
        byte[] nbt = makeChunkNbt();
        ByteArrayOutputStream compressedBytes = new ByteArrayOutputStream();
        try (DeflaterOutputStream compressor = new DeflaterOutputStream(compressedBytes)) {
            compressor.write(nbt);
        }
        byte[] compressed = compressedBytes.toByteArray();

        byte[] region = new byte[8192 + 4096];
        ByteBuffer buffer = ByteBuffer.wrap(region);
        buffer.putInt(0, (2 << 8) | 1);
        buffer.position(8192);
        buffer.putInt(compressed.length + 1);
        buffer.put((byte) 2); // zlib
        buffer.put(compressed);
        Path file = tempDir.resolve("r.0.0.mca");
        Files.write(file, region);

        List<AnvilRegionReader.SurfaceColumn> columns =
                AnvilRegionReader.readRegion(file, -64, 9);

        assertEquals(256, columns.size());
        assertEquals(0, columns.get(0).x());
        assertEquals(0, columns.get(0).z());
        assertEquals(65, columns.get(0).y());
        assertEquals("minecraft:plains", columns.get(0).biome());
        assertEquals(15, columns.get(255).x());
        assertEquals(15, columns.get(255).z());
    }

    private static byte[] makeChunkNbt() throws Exception {
        long[] heightmap = new long[37];
        for (int i = 0; i < 256; i++) {
            int longIndex = i / 7;
            int offset = (i % 7) * 9;
            heightmap[longIndex] |= 130L << offset;
        }

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(10); out.writeUTF(""); // root compound
            out.writeByte(3); out.writeUTF("xPos"); out.writeInt(0);
            out.writeByte(3); out.writeUTF("zPos"); out.writeInt(0);

            out.writeByte(10); out.writeUTF("Heightmaps");
            out.writeByte(12); out.writeUTF("WORLD_SURFACE");
            out.writeInt(heightmap.length);
            for (long value : heightmap) out.writeLong(value);
            out.writeByte(0); // end Heightmaps

            out.writeByte(9); out.writeUTF("sections");
            out.writeByte(10); out.writeInt(1); // list of one compound
            out.writeByte(1); out.writeUTF("Y"); out.writeByte(4);
            out.writeByte(10); out.writeUTF("biomes");
            out.writeByte(9); out.writeUTF("palette");
            out.writeByte(8); out.writeInt(1); out.writeUTF("minecraft:plains");
            out.writeByte(0); // end biomes
            out.writeByte(0); // end section
            out.writeByte(0); // end root
        }
        return bytes.toByteArray();
    }
}
