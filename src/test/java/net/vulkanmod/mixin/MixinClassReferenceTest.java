package net.vulkanmod.mixin;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-11-30 (audit): GL11FacadeM, GL45M and GlFunctionRegistry called static methods of other mixin classes (GL11M, GL40M, GL41M).
 * Mixin refuses to load a mixin class, so the first such call (GL11.glDrawElements, RenderSystem.drawElements, glGenTextures(int[]),
 * the typed glTexImage2D overloads, ...) threw and every later one did too. A mixin's members are reached through its target
 * (GL11C for GL11M); only accessor and duck interfaces may be named.
 */
class MixinClassReferenceTest {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";

    @Test
    void noClassNamesAMixinClass() throws Exception {
        Map<String, ClassNode> classes = compiledClasses();
        Set<String> mixinClasses = new HashSet<>();
        for (ClassNode node : classes.values()) {
            if ((node.access & Opcodes.ACC_INTERFACE) == 0 && hasMixinAnnotation(node)) mixinClasses.add(node.name);
        }
        assertFalse(mixinClasses.isEmpty(), "no mixin classes found");

        List<String> references = new ArrayList<>();
        for (ClassNode node : classes.values()) {
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode insn : method.instructions) {
                    for (String owner : owners(insn)) {
                        if (mixinClasses.contains(owner) && !owner.equals(node.name)) {
                            references.add(node.name + "." + method.name + " -> " + owner);
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), references);
    }

    private static boolean hasMixinAnnotation(ClassNode node) {
        return Stream.concat(Optional.ofNullable(node.invisibleAnnotations).stream().flatMap(List::stream),
                        Optional.ofNullable(node.visibleAnnotations).stream().flatMap(List::stream))
                .anyMatch(a -> a.desc.equals(MIXIN));
    }

    private static List<String> owners(AbstractInsnNode insn) {
        List<String> owners = new ArrayList<>();
        if (insn instanceof MethodInsnNode m) owners.add(m.owner);
        else if (insn instanceof FieldInsnNode f) owners.add(f.owner);
        else if (insn instanceof TypeInsnNode t) owners.add(t.desc);
        else if (insn instanceof LdcInsnNode l && l.cst instanceof Type t && t.getSort() == Type.OBJECT) owners.add(t.getInternalName());
        else if (insn instanceof InvokeDynamicInsnNode d) {
            for (Object arg : d.bsmArgs) {
                if (arg instanceof Handle h) owners.add(h.getOwner());
            }
        }
        return owners;
    }

    private static Map<String, ClassNode> compiledClasses() throws Exception {
        URL marker = MixinClassReferenceTest.class.getClassLoader().getResource("net/vulkanmod/Initializer.class");
        assertNotNull(marker, "main classes not on the test classpath");
        Path root = Path.of(marker.toURI()).getParent().getParent().getParent();
        Map<String, ClassNode> classes = new HashMap<>();
        try (Stream<Path> files = Files.walk(root.resolve("net/vulkanmod"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".class")).toList()) {
                ClassNode node = new ClassNode();
                try (InputStream in = Files.newInputStream(file)) {
                    new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                }
                classes.put(node.name, node);
            }
        }
        return classes;
    }
}
