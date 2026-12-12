package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Shared constants and drawing helpers for the vanilla-style CivMod GUIs.
 */
public final class CivGui {

    /** Default label colour of vanilla container screens (dark grey). */
    public static final int LABEL_COLOR = 0xFF404040;

    /** Colour of a line drawn outside the panel, on the dimmed world (the "Managed by ..." line of a read-only window). */
    public static final int HEADER_COLOR = 0xFFFFFFFF;

    /** Colour for hint texts on disabled / unavailable content. */
    public static final int HINT_COLOR = 0xFF707070;

    private static final Identifier CHECKBOX = Identifier.withDefaultNamespace("widget/checkbox");
    private static final Identifier CHECKBOX_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/checkbox_highlighted");
    private static final Identifier CHECKBOX_SELECTED = Identifier.withDefaultNamespace("widget/checkbox_selected");
    private static final Identifier CHECKBOX_SELECTED_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/checkbox_selected_highlighted");

    /** Nine-slice panel sprite in the vanilla container style; scales to any size. */
    public static final Identifier PANEL = CivMod.id("container/background");

    /** Vanilla 18×18 slot sprite. */
    public static final Identifier SLOT = Identifier.withDefaultNamespace("container/slot");

    /** Lock icon of a locked slot. */
    private static final Identifier LOCK = CivMod.id("container/slot_lock");
    /** Edge length of the lock icon drawn on a locked slot. */
    private static final int LOCK_SIZE = 9;

    /** Vanilla HUD food sprites. */
    private static final Identifier FOOD_EMPTY = Identifier.withDefaultNamespace("hud/food_empty");
    private static final Identifier FOOD_HALF = Identifier.withDefaultNamespace("hud/food_half");
    private static final Identifier FOOD_FULL = Identifier.withDefaultNamespace("hud/food_full");
    /** Saturation outline sprites (AppleSkin style). */
    private static final Identifier SATURATION_HALF = CivMod.id("hud/saturation_half");
    private static final Identifier SATURATION_FULL = CivMod.id("hud/saturation_full");
    private static final int FOOD_ICON_STEP = 8;
    /** Vanilla HUD heart sprites. */
    private static final Identifier HEART_CONTAINER = Identifier.withDefaultNamespace("hud/heart/container");
    private static final Identifier HEART_HALF = Identifier.withDefaultNamespace("hud/heart/half");
    private static final Identifier HEART_FULL = Identifier.withDefaultNamespace("hud/heart/full");
    private static final int HEART_ICON_STEP = 8;
    private static final int HEART_SIZE = 9;
    /** Health points one heart stands for. */
    private static final int POINTS_PER_HEART = 2;

    /** Inner padding between the panel edge and its content. */
    public static final int PADDING = 8;

    /** Padding of content inside an {@link #inset}. */
    public static final int INSET_PADDING = 4;

    /** Vanilla slot colors used by {@link #inset}. */
    static final int INSET_DARK = 0xFF373737;
    private static final int INSET_LIGHT = 0xFFFFFFFF;
    private static final int INSET_FILL = 0xFF8B8B8B;

    /** Colour for error texts (vanilla dark red). */
    public static final int ERROR_COLOR = 0xFFAA0000;

    /** Colour for a met need (dark green). */
    public static final int NEED_MET_COLOR = 0xFF2E7D32;

    /** Translucent slot fill over a slot that cannot be used. */
    private static final int INACTIVE_TINT = 0xA0000000 | (INSET_FILL & 0xFFFFFF);
    /** Vanilla slot highlight under the mouse. */
    private static final int HOVER_TINT = 0x80FFFFFF;
    /** Tint of an inventory slot whose item the open tab takes. */
    private static final int FITS_TINT = 0x8055FF55;
    /** Tint over a slot whose slip cannot be worked (a container is gone). */
    static final int MISSING_TINT = 0x80FF0000;
    /** Colour of a bonus star (vanilla gold). */
    static final int STAR_COLOR = 0xFFFFAA00;
    /** The bonus star glyph. */
    static final Component STAR = Component.literal("★");
    /** Frame of a selected slot. */
    static final int SELECTED_COLOR = INSET_LIGHT;
    /** Size of the help icon ({@link #help}). */
    private static final int HELP_SIZE = 11;
    /** Distance of the help icon from the panel's top and right edge. */
    private static final int HELP_MARGIN = 4;
    /** Width the help lines are wrapped to. */
    private static final int HELP_WIDTH = 200;
    /** Width tooltips wrap to (vanilla's {@code Tooltip} value). */
    private static final int TOOLTIP_WIDTH = 170;
    /** Room the help icon takes from the right end of the title row (icon, margin and a gap). */
    static final int HELP_ROOM = HELP_MARGIN + HELP_SIZE + 2;

    private CivGui() {
    }

    /**
     * Greys out a slot that cannot be used (e.g. above the JobBlock level).
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slotInactive(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        greyOut(graphics, itemX, itemY, 16, 16);
    }

    /**
     * Greys out an area that cannot be used: a slot, or a button of a read-only window.
     *
     * @param graphics the graphics extractor
     * @param x        the left edge
     * @param y        the top edge
     * @param width    the width
     * @param height   the height
     */
    public static void greyOut(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, INACTIVE_TINT);
    }

    /**
     * Draws a lock icon on a slot that is locked (e.g. a Clerk's stock row above its active slots); drawn small in the
     * slot's bottom-left corner so a rule kept in the slot stays visible.
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slotLocked(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, LOCK, itemX, itemY + 16 - LOCK_SIZE, LOCK_SIZE, LOCK_SIZE);
    }

    /**
     * Highlights a slot under the mouse like vanilla.
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slotHover(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        graphics.fill(itemX, itemY, itemX + 16, itemY + 16, HOVER_TINT);
    }

    /**
     * Lights up a slot whose item the open tab takes (while Shift is held).
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slotFits(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        graphics.fill(itemX, itemY, itemX + 16, itemY + 16, FITS_TINT);
    }

    /**
     * Marks a slot with bonus stars in its top right corner (vault {@code Systems/JobBlock.md}, decisions on biome
     * bonuses): one star for one acting effect, two slightly offset stars for two.
     *
     * @param graphics the graphics extractor
     * @param font     the font
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     * @param stars    how many effects act (0–2)
     */
    static void bonusStars(GuiGraphicsExtractor graphics, Font font, int itemX, int itemY, int stars) {
        int x = itemX + 16 - font.width(STAR);
        if (stars >= 2) {
            graphics.text(font, STAR, x - 3, itemY - 2, STAR_COLOR, true);
            graphics.text(font, STAR, x, itemY + 1, STAR_COLOR, true);
        } else if (stars == 1) {
            graphics.text(font, STAR, x, itemY - 1, STAR_COLOR, true);
        }
    }

    /**
     * Frames a selected slot.
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slotSelected(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        graphics.outline(itemX - 1, itemY - 1, 18, 18, SELECTED_COLOR);
    }

    /**
     * Draws a vanilla-style panel.
     *
     * @param graphics the graphics extractor
     * @param x        the left edge
     * @param y        the top edge
     * @param width    the width
     * @param height   the height
     */
    public static void panel(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL, x, y, width, height);
    }

    /**
     * Draws a vanilla checkbox (no label).
     *
     * @param graphics the graphics extractor
     * @param selected whether it is checked
     * @param hovered  whether the mouse is over it
     * @param x        the left edge
     * @param y        the top edge
     * @param size     the width and height
     */
    public static void checkbox(GuiGraphicsExtractor graphics, boolean selected, boolean hovered, int x, int y, int size) {
        Identifier sprite = selected
                ? (hovered ? CHECKBOX_SELECTED_HIGHLIGHTED : CHECKBOX_SELECTED)
                : (hovered ? CHECKBOX_HIGHLIGHTED : CHECKBOX);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size);
    }

    /** Width of a list scrollbar (vanilla's). */
    public static final int SCROLLBAR_WIDTH = 6;
    private static final Identifier SCROLLER = Identifier.withDefaultNamespace("widget/scroller");
    private static final Identifier SCROLLER_BACKGROUND = Identifier.withDefaultNamespace("widget/scroller_background");
    private static final int MIN_SCROLLER_HEIGHT = 8;

    /**
     * Draws a vanilla list scrollbar ({@value #SCROLLBAR_WIDTH} wide): the track and the scroller at the offset.
     *
     * @param graphics  the graphics extractor
     * @param x         the left edge
     * @param y         the top edge
     * @param height    the height of the track
     * @param offset    the current offset (rows)
     * @param maxOffset the largest offset
     */
    public static void scrollbar(GuiGraphicsExtractor graphics, int x, int y, int height, int offset, int maxOffset) {
        int scroller = scrollerHeight(height);
        int scrollerY = maxOffset <= 0 ? y : y + offset * (height - scroller) / maxOffset;
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLLER_BACKGROUND, x, y, SCROLLBAR_WIDTH, height);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLLER, x, scrollerY, SCROLLBAR_WIDTH, scroller);
    }

    /**
     * @param height the height of a scrollbar track
     * @return the height of its scroller
     */
    public static int scrollerHeight(int height) {
        return Math.max(MIN_SCROLLER_HEIGHT, height / 3);
    }

    /**
     * Draws a vanilla slot background for an item at the given position.
     *
     * @param graphics the graphics extractor
     * @param itemX    the x position of the item (slot position)
     * @param itemY    the y position of the item (slot position)
     */
    public static void slot(GuiGraphicsExtractor graphics, int itemX, int itemY) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SLOT, itemX - 1, itemY - 1, 18, 18);
    }

    /**
     * Draws a sunken area in the colors of a vanilla slot (dark top-left edge, light bottom-right edge), e.g. for
     * lists.
     *
     * @param graphics the graphics extractor
     * @param x        the left edge
     * @param y        the top edge
     * @param width    the width
     * @param height   the height
     */
    public static void inset(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, INSET_LIGHT);
        graphics.fill(x, y, x + width - 1, y + height - 1, INSET_DARK);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, INSET_FILL);
    }

    /**
     * Draws a food bar like the player HUD (10 drumsticks, halves included) plus an AppleSkin-style golden outline for
     * the saturation buffer.
     *
     * @param graphics   the graphics extractor
     * @param x          the left edge
     * @param y          the top edge
     * @param level      the food level (0–20)
     * @param saturation the saturation buffer (0–20)
     */
    public static void foodBar(GuiGraphicsExtractor graphics, int x, int y, int level, float saturation) {
        int saturationPoints = (int) Math.ceil(saturation);
        for (int i = 0; i < 10; i++) {
            // Like the player HUD: the first drumstick is the rightmost one, the bar empties from the left.
            int iconX = x + (9 - i) * FOOD_ICON_STEP;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_EMPTY, iconX, y, 9, 9);
            int food = level - i * 2;
            if (food >= 2) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_FULL, iconX, y, 9, 9);
            } else if (food == 1) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FOOD_HALF, iconX, y, 9, 9);
            }
            int buffer = saturationPoints - i * 2;
            if (buffer >= 2) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SATURATION_FULL, iconX, y, 9, 9);
            } else if (buffer == 1) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SATURATION_HALF, iconX, y, 9, 9);
            }
        }
    }

    /**
     * Draws a health bar like the player HUD: one heart per 2 health points, halves included, filled from the left.
     *
     * @param graphics  the graphics extractor
     * @param x         the left edge
     * @param y         the top edge
     * @param health    the current health
     * @param maxHealth the maximum health
     */
    public static void healthBar(GuiGraphicsExtractor graphics, int x, int y, float health, float maxHealth) {
        int hearts = heartCount(maxHealth);
        int points = (int) Math.ceil(health);
        for (int i = 0; i < hearts; i++) {
            int iconX = x + i * HEART_ICON_STEP;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_CONTAINER, iconX, y, HEART_SIZE, HEART_SIZE);
            int left = points - i * POINTS_PER_HEART;
            if (left >= POINTS_PER_HEART) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_FULL, iconX, y, HEART_SIZE, HEART_SIZE);
            } else if (left == 1) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_HALF, iconX, y, HEART_SIZE, HEART_SIZE);
            }
        }
    }

    /**
     * @param maxHealth the maximum health
     * @return the width of a {@link #healthBar} in pixels
     */
    public static int healthBarWidth(float maxHealth) {
        return (heartCount(maxHealth) - 1) * HEART_ICON_STEP + HEART_SIZE;
    }

    private static int heartCount(float maxHealth) {
        return (int) Math.ceil(maxHealth / POINTS_PER_HEART);
    }

    /**
     * Draws the help icon ("?") in the top right corner of a panel and, while the mouse is over it, a tooltip with all
     * tips and usage info of the window. Every hint of a CivMod GUI lives here, never as inline text; state lines (e.g.
     * "No recipe", errors) stay in the panel. Nothing is drawn without lines.
     *
     * @param graphics   the graphics extractor
     * @param font       the font
     * @param panelX     the panel's left edge (absolute)
     * @param panelY     the panel's top edge (absolute)
     * @param panelWidth the panel width
     * @param mouseX     the mouse x position
     * @param mouseY     the mouse y position
     * @param lines      the help lines (wrapped to the tooltip width)
     */
    public static void help(GuiGraphicsExtractor graphics, Font font, int panelX, int panelY, int panelWidth, int mouseX, int mouseY,
            List<Component> lines) {
        if (lines.isEmpty()) {
            return;
        }
        int x = panelX + panelWidth - HELP_MARGIN - HELP_SIZE;
        int y = panelY + HELP_MARGIN;
        inset(graphics, x, y, HELP_SIZE, HELP_SIZE);
        Component mark = Component.literal("?");
        graphics.text(font, mark, x + (HELP_SIZE - font.width(mark)) / 2 + 1, y + 2, INSET_LIGHT, false);
        if (mouseX >= x && mouseX < x + HELP_SIZE && mouseY >= y && mouseY < y + HELP_SIZE) {
            graphics.fill(x + 1, y + 1, x + HELP_SIZE - 1, y + HELP_SIZE - 1, HOVER_TINT);
            List<FormattedCharSequence> wrapped = new ArrayList<>();
            for (Component line : lines) {
                wrapped.addAll(font.split(line, HELP_WIDTH));
            }
            graphics.setTooltipForNextFrame(font, wrapped, mouseX, mouseY);
        }
    }

    /**
     * Shows a tooltip in the vanilla look for a text that may hold line feeds and long lines: each line feed starts a new
     * line, and each line wraps to the tooltip width, so the tooltip stays on the screen. The styles (colours, gray detail
     * lines) of the text are kept.
     *
     * @param graphics the graphics extractor
     * @param font     the font
     * @param text     the text
     * @param mouseX   the mouse x position
     * @param mouseY   the mouse y position
     */
    public static void tooltip(GuiGraphicsExtractor graphics, Font font, Component text, int mouseX, int mouseY) {
        List<FormattedCharSequence> wrapped = new ArrayList<>();
        for (Component line : splitLines(text)) {
            wrapped.addAll(font.split(line, TOOLTIP_WIDTH));
        }
        graphics.setTooltipForNextFrame(font, wrapped, mouseX, mouseY);
    }

    /**
     * @param text a text that may hold line feeds
     * @return one component per line, each piece keeping the style it had in the text
     */
    static List<Component> splitLines(Component text) {
        List<Component> lines = new ArrayList<>();
        MutableComponent[] current = {Component.empty()};
        text.visit((style, content) -> {
            String[] pieces = content.split("\n", -1);
            for (int i = 0; i < pieces.length; i++) {
                if (i > 0) {
                    lines.add(current[0]);
                    current[0] = Component.empty();
                }
                if (!pieces[i].isEmpty()) {
                    current[0].append(Component.literal(pieces[i]).withStyle(style));
                }
            }
            return Optional.empty();
        }, Style.EMPTY);
        lines.add(current[0]);
        return lines;
    }

    /**
     * Shortens a text with an ellipsis so it fits into a width.
     *
     * @param font  the font
     * @param text  the text
     * @param width the available width
     * @return the text, or its shortened plain version
     */
    public static Component fit(Font font, Component text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        return Component.literal(font.plainSubstrByWidth(text.getString(), width - font.width("…")) + "…");
    }

    /**
     * Hands a key press to a text field in use. The field takes every key but Escape, so typing triggers neither the
     * inventory key nor a hotbar swap.
     *
     * @param box   the field, null while the screen has none
     * @param event the key press
     * @return whether the field took the key
     */
    static boolean typeInto(@Nullable EditBox box, KeyEvent event) {
        if (box == null || !box.isFocused() || !box.visible || event.isEscape()) {
            return false;
        }
        box.keyPressed(event);
        return true;
    }
}
