package dev.spa.oreless;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrelessRulesTest {
    @Test
    void replacesOresWithStoneOrDeepslate() {
        assertEquals(Material.STONE, OrelessPlugin.replacementFor(Material.DIAMOND_ORE));
        assertEquals(Material.DEEPSLATE, OrelessPlugin.replacementFor(Material.DEEPSLATE_IRON_ORE));
    }

    @Test
    void preservesAllOtherMaterials() {
        List<String> names = List.of("COAL", "COPPER", "IRON", "GOLD", "REDSTONE", "EMERALD", "LAPIS", "DIAMOND");
        for (Material material : Material.values()) {
            boolean target = names.stream().anyMatch(name -> material.name().equals(name + "_ORE")
                    || material.name().equals("DEEPSLATE_" + name + "_ORE"));
            if (target) {
                assertNotNull(OrelessPlugin.replacementFor(material), material.name());
            } else {
                assertNull(OrelessPlugin.replacementFor(material), material.name());
            }
        }
    }

    @Test
    void readsRegionFileNames() {
        assertArrayEquals(new int[]{-2, 3}, OrelessPlugin.regionOf("r.-2.3.mca"));
        assertArrayEquals(new int[]{0, 0}, OrelessPlugin.regionOf("r.0.0.mca"));
        assertNull(OrelessPlugin.regionOf("r.0.0.mca.tmp"));
        assertNull(OrelessPlugin.regionOf("c.1.2.mcc"));
        assertNull(OrelessPlugin.regionOf("r.99999999999.0.mca"));
    }

    @Test
    void readsSavedSlotsFromRegionHeader() {
        byte[] header = new byte[4096];
        header[3] = 1;                    // (0, 0)
        header[(5 + 2 * 32) * 4] = 2;     // (5, 2)
        header[1023 * 4 + 1] = 3;         // (31, 31)
        assertEquals(List.of(0, 5 + 2 * 32, 1023), OrelessPlugin.savedSlots(header));
        assertEquals(List.of(), OrelessPlugin.savedSlots(new byte[4096]));
    }
}
