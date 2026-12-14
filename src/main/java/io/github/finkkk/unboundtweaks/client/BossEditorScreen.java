package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.boss.BossEditor;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.BossRow;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Change;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Refresh;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Save;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Snapshot;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Stat;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Status;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Values;
import io.github.finkkk.unboundtweaks.boss.BossSettings;
import io.github.finkkk.unboundtweaks.boss.BossSettings.Multipliers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * OP 专用的游戏内 Boss 倍率编辑界面。
 * <p>
 * 在客户端本地实时计算预览与合法性，按“保存”后由服务端统一做权限、会话和版本号（revision）校验并持久化。
 */
final class BossEditorScreen extends Screen {
    private static final int TEXT = 0xffedf5ff;
    private static final int MUTED = 0xffa8bacd;
    private static final int ACCENT = 0xff79d8ff;
    private static final int ERROR = 0xffff9c96;
    private static final int ROW_HEIGHT = 18;

    private Snapshot snapshot;
    private final Map<ResourceLocation, TextValues> draftRows = new HashMap<>();
    private TextValues global;
    private BossRow selected;
    private String search = "";
    private int page;
    private boolean pending;
    private boolean stale;
    private boolean locked;
    private boolean bindingSelection;
    private Status status = Status.OPEN;
    private Validation validation = new Validation(null, List.of(), null);
    private List<BossRow> filtered = List.of();
    private final List<Button> rowButtons = new ArrayList<>();
    private Screen confirmScreen;
    private EditBox globalHealth;
    private EditBox globalDamage;
    private EditBox localHealth;
    private EditBox localDamage;
    private Button previous;
    private Button next;
    private Button save;
    private Button refresh;
    private int left;
    private int right;
    private int top;
    private int bottom;
    private int divider;
    private int detail;
    private int body;
    private int footer;
    private int rowsY;
    private int navY;
    private int rowsPerPage;

    BossEditorScreen(Snapshot snapshot) {
        super(text("title"));
        this.snapshot = snapshot;
        global = TextValues.of(snapshot.global());
        selected = snapshot.bosses().isEmpty() ? null : snapshot.bosses().getFirst();
    }

    boolean matches(UUID token) {
        return snapshot.token().equals(token);
    }

    boolean isShowingConfirmation(Screen screen) {
        return confirmScreen != null && confirmScreen == screen;
    }

    void accept(Snapshot packet) {
        ResourceLocation selectedId = selected == null ? null : selected.id();
        snapshot = packet;
        global = TextValues.of(packet.global());
        draftRows.clear();
        pending = false;
        stale = false;
        locked = false;
        status = packet.status();
        selected = packet.bosses().stream()
                .filter(row -> row.id().equals(selectedId))
                .findFirst()
                .orElse(packet.bosses().isEmpty() ? null : packet.bosses().getFirst());
        if (minecraft != null && minecraft.screen == this) {
            rebuildWidgets();
        }
    }

    void accept(Status result) {
        pending = false;
        stale |= result == Status.STALE;
        locked |= result == Status.EXPIRED || result == Status.FORBIDDEN;
        status = result;
        if (globalHealth != null) {
            updateButtons();
        }
    }

    @Override
    protected void init() {
        rowButtons.clear();
        int panelWidth = Math.max(220, Math.min(520, width - 12));
        int panelHeight = Math.max(160, Math.min(340, height - 12));
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        top = (height - panelHeight) / 2;
        bottom = top + panelHeight;
        body = top + 47;
        footer = bottom - 32;
        divider = left + panelWidth * 2 / 5;
        detail = divider + 9;
        int span = Math.max(40, (panelWidth - 26) / 2);
        int localSpan = Math.max(40, (right - detail - 15) / 2);

        globalHealth = field(left + 8, top + 28, span, "global_health", global.health());
        globalDamage = field(left + 16 + span, top + 28, span, "global_damage", global.damage());
        globalHealth.setResponder(value -> editGlobal());
        globalDamage.setResponder(value -> editGlobal());

        EditBox searchBox = field(left + 8, body + 5, Math.max(40, divider - left - 15), "search", search);
        searchBox.setHint(text("search"));
        searchBox.setMaxLength(64);
        searchBox.setResponder(value -> {
            search = value;
            page = 0;
            updateRows();
        });

        TextValues local = selected == null ? TextValues.of(Values.of(Multipliers.IDENTITY)) : values(selected);
        localHealth = field(detail, body + 35, localSpan, "health", local.health());
        localDamage = field(detail + localSpan + 5, body + 35, localSpan, "damage", local.damage());
        localHealth.setResponder(value -> editIndividual());
        localDamage.setResponder(value -> editIndividual());

        rowsY = body + 26;
        navY = footer - 18;
        rowsPerPage = Math.max(1, (navY - rowsY - 2) / ROW_HEIGHT);
        previous = addRenderableWidget(Button.builder(Component.literal("<"), button -> turn(-1))
                .bounds(left + 8, navY, 18, 15).tooltip(Tooltip.create(text("previous"))).build());
        next = addRenderableWidget(Button.builder(Component.literal(">"), button -> turn(1))
                .bounds(divider - 25, navY, 18, 15).tooltip(Tooltip.create(text("next"))).build());

        int buttonWidth = Math.max(50, Math.min(90, (panelWidth - 30) / 3));
        save = addRenderableWidget(Button.builder(text("save"), button -> save())
                .bounds(right - 8 - buttonWidth, footer, buttonWidth, 19).build());
        refresh = addRenderableWidget(Button.builder(text("refresh"), button -> refresh())
                .bounds(right - 13 - 2 * buttonWidth, footer, buttonWidth, 19).build());
        addRenderableWidget(Button.builder(text("close"), button -> onClose())
                .bounds(left + 8, footer, buttonWidth, 19).build());
        validate();
        updateRows();
        setInitialFocus(searchBox);
    }

    private EditBox field(int x, int y, int width, String name, String value) {
        EditBox box = new EditBox(font, x, y, width, 16, text(name));
        box.setMaxLength(32);
        box.setValue(value);
        return addRenderableWidget(box);
    }

    private void editGlobal() {
        global = new TextValues(globalHealth.getValue(), globalDamage.getValue());
        clearPreviousStatus();
        validate();
    }

    private void editIndividual() {
        if (selected != null && !bindingSelection) {
            draftRows.put(selected.id(), new TextValues(localHealth.getValue(), localDamage.getValue()));
            clearPreviousStatus();
            validate();
        }
    }

    private void clearPreviousStatus() {
        if (!stale && !locked) {
            status = Status.OPEN;
        }
    }

    private void select(BossRow row) {
        selected = row;
        TextValues values = values(row);
        // 切换选中行回填文本框时跳过 responder，避免把未改动项写入 draftRows。
        bindingSelection = true;
        try {
            localHealth.setValue(values.health());
            localDamage.setValue(values.damage());
        } finally {
            bindingSelection = false;
        }
        updateRows();
    }

    private TextValues values(BossRow row) {
        return draftRows.getOrDefault(row.id(), TextValues.of(row.individual()));
    }

    private void validate() {
        Map<ResourceLocation, Multipliers> overrides = new HashMap<>();
        List<Change> changes = new ArrayList<>();
        BossRow target = null;
        try {
            Multipliers globalValues = global.parse();
            for (BossRow row : snapshot.bosses()) {
                target = row;
                Multipliers local = values(row).parse();
                globalValues.combine(local);
                if (!local.equals(Multipliers.IDENTITY)) {
                    overrides.put(row.id(), local);
                }
                if (!local.equals(row.individual().checked())) {
                    changes.add(new Change(row.id(), Values.of(local)));
                }
            }
            validation = new Validation(new BossSettings(globalValues, overrides), List.copyOf(changes), null);
        } catch (IllegalArgumentException exception) {
            validation = new Validation(null, List.of(), target == null
                    ? text("invalid_global")
                    : text("invalid_boss", name(target)));
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean editable = !pending && !locked;
        globalHealth.setEditable(editable);
        globalDamage.setEditable(editable);
        localHealth.setEditable(editable && selected != null);
        localDamage.setEditable(editable && selected != null);
        save.active = editable && !stale && validation.error() == null && dirty();
        refresh.active = editable;
    }

    private boolean dirty() {
        return validation != null && (validation.settings() == null
                || !validation.changes().isEmpty()
                || !validation.settings().global().equals(snapshot.global().checked()));
    }

    private void updateRows() {
        for (Button button : rowButtons) {
            removeWidget(button);
        }
        rowButtons.clear();
        String query = search.strip().toLowerCase(Locale.ROOT);
        filtered = snapshot.bosses().stream()
                .filter(row -> row.id().toString().contains(query)
                        || name(row).getString().toLowerCase(Locale.ROOT).contains(query))
                .toList();
        page = Math.clamp(page, 0, pages() - 1);
        int limit = Math.min(filtered.size(), (page + 1) * rowsPerPage);
        int buttonWidth = Math.max(20, divider - left - 15);
        int textBudget = Math.max(10, buttonWidth - 10);
        int y = rowsY;
        for (int i = page * rowsPerPage; i < limit; i++) {
            BossRow row = filtered.get(i);
            String title = (row.equals(selected) ? "› " : "") + name(row).getString();
            Button button = addRenderableWidget(Button.builder(
                            Component.literal(font.plainSubstrByWidth(title, textBudget)),
                            item -> select(row))
                    .bounds(left + 8, y, buttonWidth, ROW_HEIGHT - 1)
                    .tooltip(Tooltip.create(Component.literal(row.id().toString())))
                    .build());
            rowButtons.add(button);
            y += ROW_HEIGHT;
        }
        previous.active = page > 0;
        next.active = page + 1 < pages();
    }

    private int pages() {
        return Math.max(1, (filtered.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private void turn(int amount) {
        page += amount;
        updateRows();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x >= left && x < divider && y >= rowsY && y < navY && vertical != 0.0 && pages() > 1) {
            turn(vertical < 0.0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    private void save() {
        if (!save.active || validation.settings() == null || !hasConnection()) {
            return;
        }
        pending = true;
        updateButtons();
        PacketDistributor.sendToServer(new Save(
                snapshot.token(),
                snapshot.revision(),
                Values.of(validation.settings().global()),
                validation.changes()
        ));
    }

    private void refresh() {
        confirmIfDirty(() -> {
            if (!hasConnection()) {
                return;
            }
            pending = true;
            updateButtons();
            PacketDistributor.sendToServer(new Refresh(snapshot.token()));
        });
    }

    private boolean hasConnection() {
        return minecraft != null && minecraft.getConnection() != null;
    }

    @Override
    public void onClose() {
        if (pending) {
            super.onClose();
        } else {
            confirmIfDirty(super::onClose);
        }
    }

    private void confirmIfDirty(Runnable action) {
        if (!dirty() || minecraft == null) {
            action.run();
            return;
        }
        ConfirmScreen prompt = new ConfirmScreen(confirmed -> {
            confirmScreen = null;
            minecraft.setScreen(this);
            if (confirmed) {
                action.run();
            }
        }, text("discard_title"), text("discard_body"));
        confirmScreen = prompt;
        minecraft.setScreen(prompt);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBlurredBackground(float tick) {
        // 本界面采用半透明遮罩与不透明面板，不使用原版模糊背景。
    }

    @Override
    protected void renderMenuBackground(GuiGraphics graphics) {
        graphics.fill(0, 0, width, height, 0xb0070c16);
        graphics.fill(left, top, right, bottom, 0xff142034);
        graphics.fill(left, top, right, top + 1, ACCENT);
        graphics.fill(left, body, right, body + 1, 0xff384a60);
        graphics.fill(divider, body + 4, divider + 1, footer - 3, 0xff384a60);
        graphics.fill(left, footer - 2, right, footer - 1, 0xff384a60);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float tick) {
        super.render(graphics, mouseX, mouseY, tick);
        graphics.drawString(font, title, left + 8, top + 7, ACCENT);
        graphics.drawString(font, text("global_health"), globalHealth.getX(), top + 18, MUTED);
        graphics.drawString(font, text("global_damage"), globalDamage.getX(), top + 18, MUTED);
        graphics.drawCenteredString(font, (page + 1) + " / " + pages(), (left + divider) / 2, navY + 4, MUTED);
        if (filtered.isEmpty()) {
            drawFitted(graphics, text("empty"), left + 8, rowsY + 2, divider - left - 15, MUTED);
        }
        if (selected != null) {
            renderDetails(graphics);
        }
        drawFitted(graphics, statusMessage(), left + 8, footer + 21, right - left - 16, statusColor());
    }

    private Component statusMessage() {
        if (pending) {
            return text("pending");
        }
        if (validation.error() != null && !stale && !locked) {
            return validation.error();
        }
        if (status == Status.OPEN) {
            return text(dirty() ? "dirty" : "ready");
        }
        return BossEditor.message(status);
    }

    private int statusColor() {
        if (pending) {
            return MUTED;
        }
        if (stale || locked) {
            return ERROR;
        }
        if (validation.error() != null) {
            return ERROR;
        }
        return (status == Status.OPEN || status == Status.SAVED || status == Status.REFRESHED) ? MUTED : ERROR;
    }

    private void renderDetails(GuiGraphics graphics) {
        int textWidth = right - detail - 7;
        drawFitted(graphics, name(selected), detail, body + 6, textWidth, TEXT);
        drawFitted(graphics, Component.literal(selected.id().toString()), detail, body + 16, textWidth, MUTED);
        int fieldLabelY = localHealth.getY() - font.lineHeight;
        graphics.drawString(font, text("health"), localHealth.getX(), fieldLabelY, MUTED);
        graphics.drawString(font, text("damage"), localDamage.getX(), fieldLabelY, MUTED);
        int previewY = localHealth.getY() + localHealth.getHeight() + 3;
        if (validation.settings() != null) {
            Multipliers effective = validation.settings().effective(selected.id());
            drawFitted(graphics, statLine("health_preview", selected.health(), effective.health()),
                    detail, previewY, textWidth, ACCENT);
            drawFitted(graphics, statLine("damage_preview", selected.damage(), effective.damage()),
                    detail, previewY + 11, textWidth, ACCENT);
        }
        if (previewY + 34 < footer && selected.loaded() != null) {
            drawFitted(graphics, text("loaded", number(selected.loaded().health()), number(selected.loaded().damage())),
                    detail, previewY + 23, textWidth, MUTED);
        }
        if (previewY + 45 < footer) {
            drawFitted(graphics, text("attack_note"), detail, previewY + 34, textWidth, MUTED);
        }
    }

    private static Component statLine(String label, Stat stat, double multiplier) {
        String suffix = stat.available() && stat.apply(multiplier) != stat.base() * multiplier
                ? text("capped").getString()
                : "";
        return text(label, number(stat.base()), number(multiplier), number(stat.apply(multiplier)), suffix);
    }

    private void drawFitted(GuiGraphics graphics, Component label, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 0) {
            return;
        }
        String value = label.getString();
        String display;
        if (font.width(value) <= maxWidth) {
            display = value;
        } else {
            int ellipsisWidth = font.width("…");
            display = maxWidth <= ellipsisWidth
                    ? ""
                    : font.plainSubstrByWidth(value, maxWidth - ellipsisWidth) + "…";
        }
        graphics.drawString(font, display, x, y, color, false);
    }

    private static String number(double value) {
        if (!Double.isFinite(value)) {
            return "—";
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    private static Component name(BossRow row) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(row.id())
                .map(type -> type.getDescription())
                .orElseGet(() -> Component.literal(row.id().getPath()));
    }

    private static Component text(String key, Object... arguments) {
        return Component.translatable("unboundtweaks.boss_editor." + key, arguments);
    }

    private record Validation(BossSettings settings, List<Change> changes, Component error) {}

    private record TextValues(String health, String damage) {
        static TextValues of(Values values) {
            return new TextValues(plainNumber(values.health()), plainNumber(values.damage()));
        }

        Multipliers parse() {
            return new Multipliers(parseDouble(health), parseDouble(damage));
        }

        private static double parseDouble(String raw) {
            return Double.parseDouble(raw.strip());
        }

        private static String plainNumber(double value) {
            if (!Double.isFinite(value)) {
                return "";
            }
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }
    }
}
