package net.vulkanmod.loader;

import com.mojang.datafixers.util.Pair;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.Initializer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Other mods' injections into GameRenderer.reloadShaders, called by hand. GameRendererMixin loads the shaders itself and cancels the
 * method at its head, so what other mods inject further down never runs: on Fabric they load their own shaders there (watut's
 * screen particle, Satin's, owo's and Architectury's), and those stayed null (watut's crashed the game when a player opened a
 * screen). Mixin merges each handler into GameRenderer as handler$...$name with @MixinMerged but without its @Inject, so the @Inject
 * is read from the mixin's class file: one at RETURN or TAIL is called once the shaders are in place, one that captures the shader
 * list at a List.add is given ours before they are. Fabric API's is left out (ClientLoader fires its event).
 */
final class ReloadShadersHooks {
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String[] TARGET_NAMES = {"reloadShaders", "method_34538", "loadPrograms"};
    private static final String[] SKIPPED_MIXINS = {"net.vulkanmod.", "net.fabricmc.fabric."};

    private static List<Method> adders;
    private static List<Method> finishers;

    private ReloadShadersHooks() {
    }

    static void addShaders(GameRenderer renderer, ResourceProvider provider,
                           List<Pair<ShaderInstance, Consumer<ShaderInstance>>> shaders) throws IOException {
        find();
        for (Method m : adders) {
            CallbackInfo ci = new CallbackInfo("reloadShaders", true);
            Object[] args = m.getParameterCount() == 2
                    ? new Object[]{provider, ci}
                    : new Object[]{provider, ci, new ArrayList<>(), shaders};
            try {
                call(renderer, m, args);
            } catch (IOException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    static void afterReload(GameRenderer renderer, ResourceProvider provider) {
        find();
        for (Method m : finishers) {
            try {
                call(renderer, m, new Object[]{provider, new CallbackInfo("reloadShaders", false)});
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static void call(GameRenderer renderer, Method m, Object[] args) throws Exception {
        try {
            m.invoke(renderer, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw e;
        }
    }

    private static synchronized void find() {
        if (adders != null) return;

        List<Method> add = new ArrayList<>();
        List<Method> finish = new ArrayList<>();
        Map<String, ClassNode> mixins = new HashMap<>();
        for (Method m : GameRenderer.class.getDeclaredMethods()) {
            MixinMerged merged = m.getAnnotation(MixinMerged.class);
            if (merged == null || skipped(merged.mixin()) || !m.getName().startsWith("handler$")) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length < 2 || params[0] != ResourceProvider.class || params[1] != CallbackInfo.class) continue;

            AnnotationNode inject;
            try {
                inject = injectOf(mixins.computeIfAbsent(merged.mixin(), ReloadShadersHooks::read), m);
            } catch (RuntimeException e) {
                Initializer.LOGGER.warn("Could not read mixin {} for {}: {}", merged.mixin(), m.getName(), e.toString());
                continue;
            }
            if (inject == null || !targetsReload(inject)) continue;

            AnnotationNode at = firstAt(inject);
            String point = at != null ? String.valueOf(value(at, "value")) : "";
            String target = at != null && value(at, "target") != null ? String.valueOf(value(at, "target")) : "";
            boolean plain = params.length == 2;
            boolean withLists = params.length == 4 && params[2] == List.class && params[3] == List.class;

            if ((point.equals("RETURN") || point.equals("TAIL")) && plain) {
                finish.add(m);
            } else if (point.equals("INVOKE") && target.contains("List;add(") && (plain || withLists)) {
                add.add(m);
            } else {
                Initializer.LOGGER.warn("{}.{} injects into GameRenderer.reloadShaders at {}, which VulkanMod replaces; it is not called",
                        merged.mixin(), m.getName(), point);
                continue;
            }
            m.setAccessible(true);
            Initializer.LOGGER.info("Calls {}.{} ({}) from VulkanMod's GameRenderer.reloadShaders", merged.mixin(), m.getName(), point);
        }

        Comparator<Method> order = Comparator.comparingInt((Method m) -> m.getAnnotation(MixinMerged.class).priority())
                .thenComparing(m -> m.getAnnotation(MixinMerged.class).mixin());
        add.sort(order);
        finish.sort(order);
        finishers = finish;
        adders = add;
    }

    private static ClassNode read(String mixin) {
        String path = mixin.replace('.', '/') + ".class";
        ClassLoader loader = GameRenderer.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException(path + " not found");
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The @Inject of the mixin method a merged handler came from: handler$<id>$<mod>$<name>, the same descriptor. */
    private static AnnotationNode injectOf(ClassNode mixin, Method handler) {
        String name = handler.getName().substring(handler.getName().lastIndexOf('$') + 1);
        String desc = Type.getMethodDescriptor(handler);
        for (MethodNode mn : mixin.methods) {
            if (!mn.name.equals(name) || !mn.desc.equals(desc) || mn.visibleAnnotations == null) continue;
            for (AnnotationNode a : mn.visibleAnnotations) {
                if (a.desc.equals(INJECT)) return a;
            }
        }
        return null;
    }

    private static boolean targetsReload(AnnotationNode inject) {
        Object methods = value(inject, "method");
        if (!(methods instanceof List<?> list)) return false;
        for (Object o : list) {
            String method = String.valueOf(o);
            for (String name : TARGET_NAMES) {
                if (method.equals(name) || method.startsWith(name + "(") || method.contains(";" + name + "(")) return true;
            }
        }
        return false;
    }

    private static AnnotationNode firstAt(AnnotationNode inject) {
        Object at = value(inject, "at");
        if (at instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof AnnotationNode a) return a;
        return at instanceof AnnotationNode a ? a : null;
    }

    private static Object value(AnnotationNode a, String key) {
        if (a.values == null) return null;
        for (int i = 0; i + 1 < a.values.size(); i += 2) {
            if (key.equals(a.values.get(i))) return a.values.get(i + 1);
        }
        return null;
    }

    private static boolean skipped(String mixin) {
        for (String prefix : SKIPPED_MIXINS) {
            if (mixin.startsWith(prefix)) return true;
        }
        return false;
    }
}
