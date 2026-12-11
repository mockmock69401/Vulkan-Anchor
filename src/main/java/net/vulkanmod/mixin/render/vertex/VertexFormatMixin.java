package net.vulkanmod.mixin.render.vertex;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.vulkanmod.interfaces.VertexFormatMixed;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@SuppressWarnings("target")
@Mixin(VertexFormat.class)
public class VertexFormatMixin implements VertexFormatMixed {

    @Shadow @Final private ImmutableList<VertexFormatElement> elements;

    @Shadow @Final private IntList offsets;

    private int[] vulkanmod$offsets;

    private ObjectArrayList<VertexFormatElement> fastList;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void injectList(ImmutableMap<String, VertexFormatElement> elements, CallbackInfo ci) {
        ObjectArrayList<VertexFormatElement> fList = new ObjectArrayList<>();
        fList.addAll(this.elements);

        this.fastList = fList;

        this.vulkanmod$offsets = this.offsets.toIntArray();
    }

    public int getOffset(int i) {
        return this.vulkanmod$offsets[i];
    }

    public VertexFormatElement getElement(int i) {
        return this.fastList.get(i);
    }

    public List<VertexFormatElement> getFastList() {
        return this.fastList;
    }

}

