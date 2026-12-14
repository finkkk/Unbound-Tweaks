package io.github.finkkk.unboundtweaks.client;

import me.moltea.unbound.api.space.Space;
import me.moltea.unbound.rocket.World;
import me.moltea.unbound.rocket.Worlds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * 星舰与太空站管理终端共用的客户端科幻终端视觉组件库。
 * <p>
 * 提供深空渐变底框、角标装饰、自绘科幻玻璃按钮、状态胶囊、信息卡片、
 * 文本裁切与维度本地化工具，统一两套管理终端的视觉语言。
 */
final class TerminalUi {
    static final long REQUEST_TIMEOUT_MS = 8_000L;
    // 基础深空配色
    static final int BG_PANEL_TOP = 0xf00a121d;
    static final int BG_PANEL_BOTTOM = 0xf2070d16;
    static final int BG_HEADER_TOP = 0xf4112033;
    static final int BG_HEADER_BOTTOM = 0xe80c1726;
    static final int BG_FOOTER = 0xec080f19;
    static final int BG_INSET = 0xc809121e;
    static final int BG_CARD_TOP = 0xd4122032;
    static final int BG_CARD_BOTTOM = 0xd40e1a29;
    static final int BG_CARD_HOVER_TOP = 0xe6192c44;
    static final int BG_CARD_HOVER_BOTTOM = 0xe6132338;
    static final int BG_CARD_SELECTED_TOP = 0xf01c3552;
    static final int BG_CARD_SELECTED_BOTTOM = 0xf014273e;
    static final int BG_ROW_ALT = 0x221b2d45;

    static final int BORDER = 0xff26405e;
    static final int BORDER_SUBTLE = 0xff1b3048;
    static final int HIGHLIGHT_TOP = 0x24ffffff;
    static final int SHADOW_OUTER = 0x8802050a;

    // 文本与语义高亮色
    static final int TEXT = 0xfff0f6ff;
    static final int MUTED = 0xff93a9c2;
    static final int DIM = 0xff60758d;
    static final int ACCENT = 0xff6ce0ff;
    static final int GOLD = 0xfff6ce6c;
    static final int GOOD = 0xff8ce89a;
    static final int WARN = 0xffffd166;
    static final int DANGER = 0xffff8f88;
    static final int PRIVATE_HINT = 0xffc8a76a;

    // 舰级专属色（S / A / B / C）
    static final int TIER_S = 0xffffd466;
    static final int TIER_A = 0xffc59cff;
    static final int TIER_B = 0xff6ce0ff;
    static final int TIER_C = 0xff9cb4cc;

    private TerminalUi() {}

    /**
     * 绘制带深空渐变、顶栏底纹、底栏阴影与主题角标的主面板（需在 {@code super.renderBackground} 之后调用）。
     */
    static void drawPanelFrame(GuiGraphics graphics, int left, int top, int right, int bottom,
                               int bodyTop, int bodyBottom, int divider, int themeAccent) {
        // 柔和外投影
        graphics.fill(left - 3, top - 3, right + 3, bottom + 3, SHADOW_OUTER);
        graphics.fill(left - 1, top - 1, right + 1, bottom + 1, 0xcc04080f);

        // 主体深空纵向渐变
        graphics.fillGradient(left, top, right, bottom, BG_PANEL_TOP, BG_PANEL_BOTTOM);

        // 顶栏与底栏分区底色
        graphics.fillGradient(left + 1, top + 1, right - 1, bodyTop, BG_HEADER_TOP, BG_HEADER_BOTTOM);
        graphics.fill(left + 1, bodyBottom + 1, right - 1, bottom - 1, BG_FOOTER);

        // 右侧详情区轻微内凹底色，强化左右主次层次
        graphics.fill(divider + 1, bodyTop + 1, right - 1, bodyBottom, 0x33050a12);

        // 顶部 2px 主题光带与细高光
        graphics.fill(left + 1, top + 1, right - 1, top + 3, withAlpha(themeAccent, 0xb8));
        graphics.fill(left + 1, top + 3, right - 1, top + 4, HIGHLIGHT_TOP);

        // 主边框与内部分隔线
        graphics.renderOutline(left, top, right - left, bottom - top, BORDER);
        graphics.fill(left + 1, bodyTop, right - 1, bodyTop + 1, BORDER);
        graphics.fill(left + 1, bodyTop + 1, right - 1, bodyTop + 2, 0x16ffffff);
        graphics.fill(left + 1, bodyBottom, right - 1, bodyBottom + 1, BORDER);
        graphics.fill(divider, bodyTop + 1, divider + 1, bodyBottom, BORDER_SUBTLE);

        // 四角科幻 L 形主题角标
        drawCornerBrackets(graphics, left, top, right, bottom, themeAccent);
    }

    private static void drawCornerBrackets(GuiGraphics graphics, int left, int top, int right, int bottom, int color) {
        int len = 9;
        int bright = withAlpha(color, 0xe8);
        // 左上
        graphics.fill(left, top, left + len, top + 1, bright);
        graphics.fill(left, top, left + 1, top + len, bright);
        // 右上
        graphics.fill(right - len, top, right, top + 1, bright);
        graphics.fill(right - 1, top, right, top + len, bright);
        // 左下
        graphics.fill(left, bottom - 1, left + len, bottom, bright);
        graphics.fill(left, bottom - len, left + 1, bottom, bright);
        // 右下
        graphics.fill(right - len, bottom - 1, right, bottom, bright);
        graphics.fill(right - 1, bottom - len, right, bottom, bright);
    }

    /** 绘制列表项卡片底框（带左侧状态色条、渐变背景与选中光效）。 */
    static void drawCardFrame(GuiGraphics graphics, int x, int y, int width, int height,
                              boolean selected, boolean hovered, int selectedBorder, int stripeColor) {
        int topColor = selected ? BG_CARD_SELECTED_TOP : (hovered ? BG_CARD_HOVER_TOP : BG_CARD_TOP);
        int bottomColor = selected ? BG_CARD_SELECTED_BOTTOM : (hovered ? BG_CARD_HOVER_BOTTOM : BG_CARD_BOTTOM);
        int borderColor = selected ? selectedBorder : (hovered ? withAlpha(selectedBorder, 0x88) : BORDER_SUBTLE);

        graphics.fillGradient(x, y, x + width, y + height, topColor, bottomColor);
        if (selected) {
            // 选中态顶部柔光
            graphics.fill(x + 1, y + 1, x + width - 1, y + 2, withAlpha(selectedBorder, 0x55));
        }
        graphics.renderOutline(x, y, width, height, borderColor);

        // 左侧 2px 状态色指示条
        int barColor = selected ? selectedBorder : withAlpha(stripeColor, 0xd8);
        graphics.fill(x + 1, y + 2, x + 3, y + height - 2, barColor);
    }

    /** 绘制右侧详情栏的内嵌信息容器（用于坐标卡片、发射器机密区块等）。 */
    static void drawInsetBox(GuiGraphics graphics, int x, int y, int width, int height, int accentColor) {
        graphics.fill(x, y, x + width, y + height, BG_INSET);
        graphics.fill(x + 1, y + 1, x + 3, y + height - 1, withAlpha(accentColor, 0xc8));
        graphics.renderOutline(x, y, width, height, withAlpha(accentColor, 0x66));
    }

    /** 绘制搜索输入框的暗色玻璃外框（聚焦时自动亮起主题色边框）。 */
    static void drawInputBox(GuiGraphics graphics, int x, int y, int width, int height,
                             boolean focused, int accentColor) {
        graphics.fill(x, y, x + width, y + height, 0xee08101a);
        graphics.fill(x + 1, y + 1, x + width - 1, y + 2, 0x18ffffff);
        graphics.renderOutline(x, y, width, height, focused ? accentColor : BORDER);
    }

    /** 绘制小型胶囊徽章，并返回徽章占用的总宽度（像素）。 */
    static int drawPill(GuiGraphics graphics, Font font, int x, int y, Component text, int color) {
        int padX = 4;
        int w = font.width(text) + padX * 2;
        int h = 10;
        graphics.fill(x, y, x + w, y + h, withAlpha(color, 0x26));
        graphics.renderOutline(x, y, w, h, withAlpha(color, 0x8a));
        graphics.drawString(font, text, x + padX, y + 1, color, false);
        return w;
    }

    /** 计算小型胶囊徽章的绘制宽度。 */
    static int pillWidth(Font font, Component text) {
        return font.width(text) + 8;
    }

    /** 在右侧详情栏绘制“标签 + 右对齐/自动裁切值”单行，可选斑马纹微弱底色。 */
    static void drawDetailRow(GuiGraphics graphics, Font font, int x, int width, int y,
                              Component label, Component value, int valueColor, boolean shaded) {
        if (shaded) {
            graphics.fill(x - 2, y - 1, x + width + 2, y + 10, BG_ROW_ALT);
        }
        graphics.drawString(font, label, x, y, MUTED, false);
        int labelEnd = x + font.width(label) + 4;
        int maxValueWidth = Math.max(20, x + width - labelEnd);
        String trimmed = trim(font, value, maxValueWidth);
        int valueX = Math.max(labelEnd, x + width - font.width(trimmed));
        graphics.drawString(font, trimmed, valueX, y, valueColor, false);
    }

    /** 根据星舰等级字母返回对应的视觉强调色。 */
    static int shipTierColor(String classLetter) {
        if (classLetter == null) {
            return TIER_C;
        }
        return switch (classLetter.toUpperCase(java.util.Locale.ROOT)) {
            case "S" -> TIER_S;
            case "A" -> TIER_A;
            case "B" -> TIER_B;
            default -> TIER_C;
        };
    }

    static int withAlpha(int rgbOrArgb, int alpha) {
        return ((alpha & 0xff) << 24) | (rgbOrArgb & 0x00ffffff);
    }

    static String trim(Font font, Component component, int maxWidth) {
        String plain = component.getString();
        if (font.width(plain) <= maxWidth) {
            return plain;
        }
        return font.plainSubstrByWidth(plain, Math.max(0, maxWidth - font.width("…"))) + "…";
    }

    static Component dimensionDisplayName(ResourceLocation dimId) {
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, dimId);
        if (Level.OVERWORLD.equals(key)) {
            return Component.translatable("unboundtweaks.ship_terminal.dim.overworld");
        }
        if (Level.NETHER.equals(key)) {
            return Component.translatable("unboundtweaks.ship_terminal.dim.nether");
        }
        if (Level.END.equals(key)) {
            return Component.translatable("unboundtweaks.ship_terminal.dim.end");
        }
        World world = Worlds.of(key);
        if (world != null) {
            return Component.translatable(world.titleKey());
        }
        if (Space.isSpace(key)) {
            return Space.spaceName(key);
        }
        return Component.literal(dimId.toString());
    }

    /**
     * 自绘科幻深空玻璃按钮，替代原版灰石按钮，与终端面板风格高度统一。
     */
    static final class TerminalButton extends Button {
        private final int accentColor;
        private final boolean primary;

        private TerminalButton(int x, int y, int width, int height, Component message,
                               OnPress onPress, int accentColor, boolean primary) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.accentColor = accentColor;
            this.primary = primary;
        }

        static TerminalButton secondary(int x, int y, int width, int height,
                                        Component message, OnPress onPress, int accentColor) {
            return new TerminalButton(x, y, width, height, message, onPress, accentColor, false);
        }

        static TerminalButton primary(int x, int y, int width, int height,
                                      Component message, OnPress onPress, int accentColor) {
            return new TerminalButton(x, y, width, height, message, onPress, accentColor, true);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            boolean hovered = active && isHovered();

            int fillTop;
            int fillBottom;
            int border;
            int textColor;
            if (!active) {
                fillTop = 0xb80b131e;
                fillBottom = 0xb8080e17;
                border = BORDER_SUBTLE;
                textColor = DIM;
            } else if (primary) {
                fillTop = hovered ? withAlpha(accentColor, 0x58) : withAlpha(accentColor, 0x36);
                fillBottom = hovered ? withAlpha(accentColor, 0x34) : withAlpha(accentColor, 0x1d);
                border = hovered ? accentColor : withAlpha(accentColor, 0xaa);
                textColor = hovered ? TEXT : accentColor;
            } else {
                fillTop = hovered ? 0xe81a2f49 : 0xd8122133;
                fillBottom = hovered ? 0xe814253a : 0xd80d1826;
                border = hovered ? accentColor : BORDER;
                textColor = hovered ? TEXT : 0xffd7e6f8;
            }

            graphics.fillGradient(x, y, x + w, y + h, fillTop, fillBottom);
            if (active) {
                graphics.fill(x + 1, y + 1, x + w - 1, y + 2, hovered ? 0x36ffffff : 0x1cffffff);
            }
            graphics.renderOutline(x, y, w, h, border);

            Font font = Minecraft.getInstance().font;
            String label = trim(font, getMessage(), Math.max(8, w - 8));
            int textX = x + (w - font.width(label)) / 2;
            int textY = y + (h - font.lineHeight) / 2 + 1;
            graphics.drawString(font, label, textX, textY, textColor, false);
        }
    }
}
