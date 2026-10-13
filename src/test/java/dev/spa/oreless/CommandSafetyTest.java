package dev.spa.oreless;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CommandSafetyTest {
    @Test
    void destructiveConfirmationAlwaysRequiresAnExplicitWorld() {
        assertTrue(OrelessPlugin.isConfirmedScan(new String[]{"scan", "build", "confirm"}));
        assertTrue(OrelessPlugin.isConfirmedScan(new String[]{"rescan", "creative", "CONFIRM"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan", "build"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan", "confirm"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"rescan", "confirm"}));
    }

    @Test
    void worldNamedConfirmRemainsUnambiguous() {
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan", "confirm"}));
        assertTrue(OrelessPlugin.isConfirmedScan(new String[]{"scan", "confirm", "confirm"}));
    }

    @Test
    void previewAndMalformedCommandsCannotBecomeConfirmedScans() {
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"preview", "build", "confirm"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"status", "build", "confirm"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan", "build", "yes"}));
        assertFalse(OrelessPlugin.isConfirmedScan(new String[]{"scan", "build", "confirm", "extra"}));
    }
}
