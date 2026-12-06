package net.vulkanmod.config.gui.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

import java.util.List;

public abstract class GuiRenderer {

    public static Minecraft minecraft;
    public static GuiGraphics guiGraphics;
    public static PoseStack pose;
    public static BufferBuilder bufferBuilder;

    public static void enableScissor(int i, int j, int k, int l) {
        guiGraphics.enableScissor(i, j, k, l);
    }

    public static void disableScissor() {
        guiGraphics.disableScissor();
    }

    public static void fillBox(int x0, int y0, int width, int height, int color) {
        fill(x0, y0, x0 + width, y0 + height, 0, color);
    }

    public static void fill(int x0, int y0, int x1, int y1, int color) {
        fill(x0, y0, x1, y1, 0, color);
    }

    public static void fill(int x0, int y0, int x1, int y1, @SuppressWarnings("unused") int z, int color) {
        guiGraphics.fill(x0, y0, x1, y1, color);
    }

    @SuppressWarnings("unused")
    public static void fillGradient(int x0, int y0, int x1, int y1, int color1, int color2) {
        fillGradient(x0, y0, x1, y1, 0, color1, color2);
    }

    public static void fillGradient(int x0, int y0, int x1, int y1, @SuppressWarnings("unused") int z, int color1, int color2) {
        guiGraphics.fillGradient(x0, y0, x1, y1, color1, color2);
    }

    public static void renderBoxBorder(int x0, int y0, int width, int height, int borderWidth, int color) {
        renderBorder(x0, y0, x0 + width, y0 + height, borderWidth, color);
    }

    public static void renderBorder(int x0, int y0, int x1, int y1, int width, int color) {
        GuiRenderer.fill(x0, y0, x1, y0 + width, color);
        GuiRenderer.fill(x0, y1 - width, x1, y1, color);

        GuiRenderer.fill(x0, y0 + width, x0 + width, y1 - width, color);
        GuiRenderer.fill(x1 - width, y0 + width, x1, y1 - width, color);
    }

    /**
     * 2026-12-06: a window in Minecraft's way (a black outline, a faint highlight along its top and left inside it) over fill: the
     * shader settings modal and the colour picker.
     */
    public static void frame(int x0, int y0, int x1, int y1, int fill) {
        fill(x0, y0, x1, y1, fill);
        renderBorder(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 1, net.vulkanmod.config.gui.util.VTheme.FRAME_OUTER);
        int hl = net.vulkanmod.config.gui.util.VTheme.FRAME_HIGHLIGHT;
        fill(x0, y0, x1, y0 + 1, hl);
        fill(x0, y0 + 1, x0 + 1, y1, hl);
    }

    /** 2026-12-06: a small pixel chevron 5 wide with its corner at (x, y): pointing right (closed) or down (open). */
    public static void chevron(int x, int y, boolean open, int colour) {
        if (open) {
            //down: rows of 5, 3, 1
            for (int r = 0; r < 3; r++) fill(x + r, y + 1 + r, x + 5 - r, y + 2 + r, colour);
        } else {
            //right: columns of 5, 3, 1
            for (int c = 0; c < 3; c++) fill(x + 1 + c, y + c, x + 2 + c, y + 5 - c, colour);
        }
    }

    /** 2026-12-06: a small pixel cross (the modal's close button), size x size at (x, y). */
    public static void cross(int x, int y, int size, int colour) {
        for (int i = 0; i < size; i++) {
            fill(x + i, y + i, x + i + 1, y + i + 1, colour);
            fill(x + size - 1 - i, y + i, x + size - i, y + i + 1, colour);
        }
    }

    public static void drawString(Font font, Component component, int x, int y, int color) {
        drawString(font, component.getVisualOrderText(), x, y, color);
    }

    public static void drawString(Font font, FormattedCharSequence formattedCharSequence, int x, int y, int color) {
        guiGraphics.drawString(font, formattedCharSequence, x, y, color);
    }

    public static void drawString(Font font, Component component, int x, int y, int color, boolean shadow) {
        drawString(font, component.getVisualOrderText(), x, y, color, shadow);
    }

    public static void drawString(Font font, FormattedCharSequence formattedCharSequence, int x, int y, int color, boolean shadow) {
        guiGraphics.drawString(font, formattedCharSequence, x, y, color, shadow);
    }

    public static void drawCenteredString(Font font, Component component, int x, int y, int color) {
        FormattedCharSequence formattedCharSequence = component.getVisualOrderText();
        guiGraphics.drawString(font, formattedCharSequence, x - font.width(formattedCharSequence) / 2, y, color);
    }

    public static void drawScrollingString(Font font, Component component, int x, int y, int maxWidth, int color) {
        int textWidth = font.width(component);
        if (textWidth <= maxWidth) {
            drawCenteredString(font, component, x, y, color);
        } else {
            int x0 = x - maxWidth / 2, x1 = x + maxWidth / 2;
            int scrollAmount = textWidth - maxWidth;
            double currentTimeInSeconds = (double) Util.getMillis() / 1000.0;
            double scrollSpeed = Math.max(scrollAmount * 0.5, 3.0);
            double scrollingOffset = Math.sin((Math.PI / 2) * Math.cos((Math.PI * 2) * currentTimeInSeconds / scrollSpeed)) / 2.0 + 0.5;
            double horizontalScroll = Mth.lerp(scrollingOffset, 0.0, scrollAmount);

            enableScissor(x0 - 1, 0, x1, Minecraft.getInstance().getWindow().getScreenHeight());
            drawString(font, component, (int) (x0 - horizontalScroll), y, color);
            disableScissor();
        }
    }

    public static int getMaxTextWidth(Font font, List<FormattedCharSequence> list) {
        int maxWidth = 0;
        for (var text : list) {
            int width = font.width(text);
            if (width > maxWidth) {
                maxWidth = width;
            }
        }
        return maxWidth;
    }

    public static void drawTriangles(float[][] vertices, int color) {
        Matrix4f matrix4f = guiGraphics.pose().last().pose();

        float a = (color >>> 24 & 0xFF) / 255.0F;
        float r = (color >>> 16 & 0xFF) / 255.0F;
        float g = (color >>> 8 & 0xFF) / 255.0F;
        float b = (color & 0xFF) / 255.0F;

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        for (float[] vertex : vertices) {
            bufferBuilder.vertex(matrix4f, vertex[0], vertex[1], 0.0f).color(r, g, b, a).endVertex();
        }
        Tesselator.getInstance().end();
    }
}
