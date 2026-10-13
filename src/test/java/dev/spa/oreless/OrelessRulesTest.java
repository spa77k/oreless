package dev.spa.oreless;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Pure rules and region-index tests; no Paper server or production world is started. */
class OrelessRulesTest {
    @TempDir Path temporary;

    @ParameterizedTest
    @ValueSource(strings = {"COAL", "COPPER", "IRON", "GOLD", "REDSTONE", "EMERALD", "LAPIS", "DIAMOND"})
    void replacesBothOverworldOreVariants(String ore) throws Exception {
        assertEquals(Material.STONE, replacement(Material.valueOf(ore + "_ORE")));
        assertEquals(Material.DEEPSLATE, replacement(Material.valueOf("DEEPSLATE_" + ore + "_ORE")));
    }

    @Test
    void preservesAllOtherMaterials() throws Exception {
        List<String> names = List.of("COAL", "COPPER", "IRON", "GOLD", "REDSTONE", "EMERALD", "LAPIS", "DIAMOND");
        for (Material material : Material.values()) {
            boolean target = names.stream().anyMatch(name -> material.name().equals(name + "_ORE")
                    || material.name().equals("DEEPSLATE_" + name + "_ORE"));
            if (!target) assertNull(replacement(material), material.name());
        }
    }

    @Test
    void readsSparseRegionLocationsAndNegativeCoordinates() throws Exception {
        byte[] header = new byte[6 * 4096];
        location(header, 0, 2, 1);
        location(header, 31, 3, 1);
        location(header, 32, 4, 1);
        location(header, 1023, 5, 1);
        Path region = temporary.resolve("r.-2.3.mca");
        Files.write(region, header);
        List<?> chunks = readHeader(region, -2, 3);
        assertEquals(4, chunks.size());
        assertCoordinate(chunks.get(0), -64, 96);
        assertCoordinate(chunks.get(1), -33, 96);
        assertCoordinate(chunks.get(2), -64, 97);
        assertCoordinate(chunks.get(3), -33, 127);
    }

    @Test
    void acceptsAnEmptyValidHeader() throws Exception {
        Path region = temporary.resolve("r.0.0.mca");
        Files.write(region, new byte[8192]);
        assertTrue(readHeader(region, 0, 0).isEmpty());
    }

    @Test
    void readsUnsignedSectorCounts() throws Exception {
        byte[] header = new byte[257 * 4096];
        location(header, 9, 2, 255);
        Path region = temporary.resolve("r.0.0.mca");
        Files.write(region, header);
        List<?> chunks = readHeader(region, 0, 0);
        assertEquals(1, chunks.size());
        assertCoordinate(chunks.getFirst(), 9, 0);
    }

    @Test
    void rejectsTruncatedHeaders() throws Exception {
        Path region = temporary.resolve("truncated.mca");
        Files.write(region, new byte[8191]);
        assertThrows(IOException.class, () -> readHeader(region, 0, 0));
    }

    @Test
    void rejectsOffsetCountMismatchAndOutOfFileLocations() throws Exception {
        int[][] invalid = {{0, 1}, {2, 0}, {1, 1}, {3, 1}, {0x80ff02, 1}};
        Path region = temporary.resolve("invalid.mca");
        for (int[] entry : invalid) {
            byte[] header = new byte[3 * 4096];
            location(header, 0, entry[0], entry[1]);
            Files.write(region, header);
            assertThrows(IOException.class, () -> readHeader(region, 0, 0));
        }
    }

    @Test
    void rejectsOverlappingSectors() throws Exception {
        byte[] header = new byte[3 * 4096];
        location(header, 0, 2, 1);
        location(header, 1, 2, 1);
        Path region = temporary.resolve("overlapping.mca");
        Files.write(region, header);
        assertThrows(IOException.class, () -> readHeader(region, 0, 0));
    }

    @Test
    void acceptsUnpaddedButCompleteFinalChunkRecord() throws Exception {
        byte[] bytes = new byte[8192 + 9];
        location(bytes, 0, 2, 1);
        Path region = temporary.resolve("unpadded.mca");
        Files.write(region, bytes);
        assertEquals(1, readHeader(region, 0, 0).size());
    }

    @Test
    void rejectsTruncatedActualPayload() throws Exception {
        byte[] bytes = new byte[8192 + 9];
        location(bytes, 0, 2, 1);
        Path region = temporary.resolve("payload.mca");
        Files.write(region, java.util.Arrays.copyOf(bytes, bytes.length - 1));
        assertThrows(IOException.class, () -> readHeader(region, 0, 0));
    }

    @Test
    void acceptsExternalChunkMarkerWithoutInternalPayload() throws Exception {
        byte[] bytes = new byte[8192 + 5];
        location(bytes, 0, 2, 1);
        java.nio.ByteBuffer.wrap(bytes).putInt(8192, 1);
        bytes[8196] = (byte) 0x83;
        Path region = temporary.resolve("external.mca");
        Files.write(region, bytes);
        assertThrows(IOException.class, () -> readHeader(region, 0, 0));
        Files.write(temporary.resolve("c.0.0.mcc"), new byte[]{10, 0, 0, 0});
        assertEquals(1, readHeader(region, 0, 0).size());
    }

    @Test
    void acceptsLegacyOversizedSectorCountSentinel() throws Exception {
        int payloadLength = 256 * 4096;
        byte[] bytes = new byte[8192 + 4 + payloadLength];
        location(bytes, 0, 2, 255);
        java.nio.ByteBuffer.wrap(bytes).putInt(8192, payloadLength);
        bytes[8196] = 3;
        Path region = temporary.resolve("oversized.mca");
        Files.write(region, bytes);
        assertEquals(1, readHeader(region, 0, 0).size());
    }

    @Test
    void rejectsUnknownCompressionAndPayloadBeyondAllocation() throws Exception {
        Path region = temporary.resolve("bad-record.mca");
        byte[] bytes = new byte[4 * 4096];
        location(bytes, 0, 2, 1);
        for (int compression : new int[]{0, 5, 127}) {
            bytes[8196] = (byte) compression;
            Files.write(region, bytes);
            assertThrows(IOException.class, () -> readHeader(region, 0, 0));
        }
        bytes[8196] = 3;
        java.nio.ByteBuffer.wrap(bytes).putInt(8192, 4097);
        Files.write(region, bytes);
        assertThrows(IOException.class, () -> readHeader(region, 0, 0));
    }

    @Test
    void missingRegionFileFailsInsteadOfReturningAnEmptyIndex() {
        assertThrows(IOException.class, () -> readHeader(temporary.resolve("missing.mca"), 0, 0));
    }

    @Test
    void calculatesInclusiveBlockBoundsAcrossOrigin() throws Exception {
        Class<?> coordinate = inner("ChunkCoordinate");
        Constructor<?> constructor = coordinate.getDeclaredConstructor(int.class, int.class);
        constructor.setAccessible(true);
        List<?> chunks = List.of(constructor.newInstance(-2, 4), constructor.newInstance(0, -3));
        Object bounds = invoke(method(inner("ChunkBounds"), "from", List.class), null, chunks);
        assertEquals(-32, invoke(method(inner("ChunkBounds"), "minBlockX"), bounds));
        assertEquals(15, invoke(method(inner("ChunkBounds"), "maxBlockX"), bounds));
        assertEquals(-48, invoke(method(inner("ChunkBounds"), "minBlockZ"), bounds));
        assertEquals(79, invoke(method(inner("ChunkBounds"), "maxBlockZ"), bounds));
    }

    @Test
    void emptyBoundsHaveAnExplicitDescription() throws Exception {
        assertNull(invoke(method(inner("ChunkBounds"), "from", List.class), null, List.of()));
        assertEquals("生成済みチャンクはありません。",
                invoke(method(inner("ChunkBounds"), "describe", List.class), null, List.of()));
    }

    private static Material replacement(Material material) throws Exception {
        return (Material) invoke(method(OrelessPlugin.class, "replacementFor", Material.class), null, material);
    }

    private static List<?> readHeader(Path path, int regionX, int regionZ) throws Exception {
        List<Object> chunks = new ArrayList<>();
        invoke(method(inner("ExistingChunkIndex"), "readRegionHeader", Path.class, int.class, int.class, List.class),
                null, path, regionX, regionZ, chunks);
        return chunks;
    }

    private static void location(byte[] header, int index, int sectorOffset, int count) {
        int position = index * 4;
        header[position] = (byte) (sectorOffset >>> 16);
        header[position + 1] = (byte) (sectorOffset >>> 8);
        header[position + 2] = (byte) sectorOffset;
        header[position + 3] = (byte) count;
        long record = (long) sectorOffset * 4096;
        if (sectorOffset >= 2 && record + 9 <= header.length) {
            // Minimal uncompressed NBT root compound: length includes compression byte.
            java.nio.ByteBuffer.wrap(header).putInt((int) record, 5);
            header[(int) record + 4] = 3;
            header[(int) record + 5] = 10;
        }
    }

    private static void assertCoordinate(Object coordinate, int x, int z) throws Exception {
        assertEquals(x, invoke(method(coordinate.getClass(), "x"), coordinate));
        assertEquals(z, invoke(method(coordinate.getClass(), "z"), coordinate));
    }

    private static Class<?> inner(String name) throws ClassNotFoundException {
        return Class.forName(OrelessPlugin.class.getName() + "$" + name);
    }

    private static Method method(Class<?> owner, String name, Class<?>... arguments) throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, arguments);
        method.setAccessible(true);
        return method;
    }

    private static Object invoke(Method method, Object instance, Object... arguments) throws Exception {
        try {
            return method.invoke(instance, arguments);
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof Exception cause) throw cause;
            throw exception;
        }
    }
}
