package net.vulkanmod.config.gui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shader pack picked on the settings screen waits for Apply and goes back on Undo, as the screen's options do. */
class ShaderPackChoiceTest {
    @Test
    void aPickWaitsForApply() {
        List<String> written = new ArrayList<>();
        ShaderPackChoice choice = new ShaderPackChoice(null, written::add);
        assertFalse(choice.changed());
        choice.select("photon_v1.4.zip");
        assertTrue(choice.changed());
        assertNull(choice.applied());
        assertTrue(written.isEmpty());
        choice.apply();
        assertEquals(List.of("photon_v1.4.zip"), written);
        assertEquals("photon_v1.4.zip", choice.applied());
        assertFalse(choice.changed());
        // Applying again writes nothing
        choice.apply();
        assertEquals(1, written.size());
    }

    @Test
    void undoShowsTheAppliedPickAgain() {
        List<String> written = new ArrayList<>();
        ShaderPackChoice choice = new ShaderPackChoice("BSL_v10.1.1.zip", written::add);
        choice.select(null);
        assertTrue(choice.changed());
        choice.undo();
        assertEquals("BSL_v10.1.1.zip", choice.selected());
        assertFalse(choice.changed());
        // None is a pick too
        choice.select(null);
        choice.apply();
        assertEquals(1, written.size());
        assertNull(written.get(0));
    }

    @Test
    void namesLoseZipAndFormattingCodes() {
        assertEquals("photon_v1.4", ShaderPackChoice.displayName("photon_v1.4.zip"));
        assertEquals("AstraLex_By_LexBoosT_V93.0", ShaderPackChoice.displayName("§r§lAstra§4§lLex§r§l_By_LexBoosT_§4§lV93.0§r§l.zip"));
        assertEquals("MyPack", ShaderPackChoice.displayName("MyPack"));
    }
}
