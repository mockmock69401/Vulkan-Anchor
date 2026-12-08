package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The post passes run in spec 2.1's order, a program's compute stages (name.csh, then name_a.csh to name_z.csh) before its draw. */
class PackPostOrderTest {
    @Test
    void computeStagesRunBeforeTheirProgramsDraw() {
        List<String> names = new ArrayList<>(List.of("final", "composite2", "composite10", "composite2_a.csh", "deferred", "composite2.csh",
                "prepare.csh", "composite99.csh", "composite99", "composite", "prepare1", "setup1.csh", "setup.csh"));
        names.sort(java.util.Comparator.comparingLong(PackPost::passKey));
        assertEquals(List.of("setup.csh", "setup1.csh", "prepare.csh", "prepare1", "deferred", "composite", "composite2.csh", "composite2_a.csh",
                "composite2", "composite10", "composite99.csh", "composite99", "final"), names);
        assertEquals(Long.MAX_VALUE, PackPost.passKey("shadowcomp.csh"));
        assertEquals(Long.MAX_VALUE, PackPost.passKey("begin.csh"));
    }

    @Test
    void onlyColorimgImagesBind() {
        assertEquals(5, PackPost.storageImage(new PackGlslTranslator.Opaque("colorimg5", "image2D", 0)));
        assertEquals(-1, PackPost.storageImage(new PackGlslTranslator.Opaque("skyViewLUT", "image2D", 0)));
        assertEquals(-1, PackPost.storageImage(new PackGlslTranslator.Opaque("colorimg5", "image3D", 0)));
    }
}
