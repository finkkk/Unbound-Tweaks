package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.client.TerminalUi.TerminalButton;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Refresh;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipRow;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipStatus;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Snapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import me.moltea.unbound.space.ShipCatalog;
import me.moltea.unbound.space.ShipForm;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 星舰管理终端客户端界面（星际青蓝主题）。
 * <p>
 * 普通玩家仅查看自己名下的星舰额度与详情；OP 视角可查看全服所有玩家的星舰，
 * 并支持按关键词（舰主/舰名/维度/编号）、归属范围（全服/仅自己）与运行状态实时筛选。
 */
final class ShipTerminalScreen extends Screen {
    private static final int THEME = TerminalUi.ACCENT;
    private static final int CARD_HEIGHT = 25;
    private static final int CARD_GAP = 3;

    private enum StatusFilter {
        ALL("all"),
        LOADED("loaded"),
        UNLOADED("unloaded"),
        ACTIVE("active"),
        WRECKED("wrecked");

        private final String keySuffix;

        StatusFilter(String keySuffix) {
            this.keySuffix = keySuffix;
        }

        StatusFilter next() {
            StatusFilter[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        boolean matches(ShipStatus status) {
            return switch (this) {
                case ALL -> true;
                case LOADED -> status.isLoaded();
                case UNLOADED -> !status.isLoaded();
                case ACTIVE -> status == ShipStatus.PILOTED || status == ShipStatus.AUTOPILOT;
                case WRECKED -> status == ShipStatus.WRECKED;
            };
        }

        Component label() {
            return Component.translatable("unboundtweaks.ship_terminal.filter.status." + keySuffix);
        }
    }

    private final ItemStack headerIcon = new ItemStack(TweaksItems.SHIP_TERMINAL.get());
    private Snapshot snapshot;
    private List<ShipRow> visible = List.of();
    private UUID selectedId;
    private int page;
    private long refreshDeadline;
    private boolean onlyMine;
    private StatusFilter statusFilter = StatusFilter.ALL;
    private String searchQuery = "";
    private Component footerMessage = Component.empty();
    private int footerMessageColor = TerminalUi.MUTED;

    private EditBox searchBox;
    private Button clearFilterButton;
    private Button scopeFilterButton;
    private Button statusFilterButton;
    private Button previousButton;
    private Button nextButton;
    private Button refreshButton;
    private Button copyCoordsButton;
    private Button filterOwnerButton;

    private int left;
    private int right;
    private int top;
    private int bottom;
    private int bodyTop;
    private int bodyBottom;
    private int divider;
    private int listLeft;
    private int listWidth;
    private int listTop;
    private int rowsPerPage;
    private int detailLeft;
    private int detailWidth;
    private int searchBoxX;
    private int searchBoxY;
    private int searchBoxWidth;
    private int searchBoxHeight;

    ShipTerminalScreen(Snapshot snapshot) {
        super(text("title"));
        this.snapshot = snapshot;
        rebuildVisible();
        this.selectedId = visible.isEmpty() ? null : visible.getFirst().shipId();
    }

    void acceptRefresh(Snapshot updated) {
        boolean opChanged = this.snapshot.viewerIsOp() != updated.viewerIsOp();
        this.snapshot = updated;
        this.refreshDeadline = 0;
        if (!updated.viewerIsOp()) {
            this.onlyMine = false;
            this.statusFilter = StatusFilter.ALL;
            this.searchQuery = "";
        }
        rebuildVisible();
        if (visible.isEmpty()) {
            this.selectedId = null;
        } else if (findSelected() == null) {
            this.selectedId = visible.getFirst().shipId();
        }
        this.footerMessage = text("refreshed");
        this.footerMessageColor = THEME;
        if (opChanged) {
            rebuildWidgets();
        } else {
            updateControls();
        }
    }

    @Override
    protected void init() {
        boolean isOp = snapshot.viewerIsOp();
        int panelWidth = Math.min(width - 16, isOp ? 492 : 468);
        int panelHeight = Math.min(height - 12, 310);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        top = (height - panelHeight) / 2;
        bottom = top + panelHeight;

        bodyTop = top + (isOp ? 43 : 38);
        bodyBottom = bottom - 28;
        divider = left + (int) (panelWidth * (isOp ? 0.55f : 0.56f));

        listLeft = left + 10;
        listWidth = divider - listLeft - 8;
        listTop = bodyTop + 5;
        int navY = bodyBottom - 20;
        int listAreaHeight = Math.max(CARD_HEIGHT, (navY - 4) - listTop);
        rowsPerPage = Math.max(1, (listAreaHeight + CARD_GAP) / (CARD_HEIGHT + CARD_GAP));

        detailLeft = divider + 10;
        detailWidth = right - detailLeft - 10;

        searchBox = null;
        clearFilterButton = null;
        scopeFilterButton = null;
        statusFilterButton = null;
        filterOwnerButton = null;
        searchBoxWidth = 0;

        if (isOp) {
            int filterY = top + 23;
            int statusWidth = 78;
            int scopeWidth = 74;
            int clearWidth = 18;
            int gap = 4;

            int statusX = right - 10 - statusWidth;
            int scopeX = statusX - gap - scopeWidth;
            int clearX = scopeX - gap - clearWidth;
            searchBoxX = left + 10;
            searchBoxY = filterY;
            searchBoxWidth = Math.max(74, clearX - gap - searchBoxX);
            searchBoxHeight = 15;

            searchBox = addRenderableWidget(new EditBox(
                    font, searchBoxX + 5, searchBoxY + 3, searchBoxWidth - 10, 10, text("search_hint")));
            searchBox.setBordered(false);
            searchBox.setMaxLength(64);
            searchBox.setTextColor(TerminalUi.TEXT);
            searchBox.setTextColorUneditable(TerminalUi.MUTED);
            searchBox.setHint(text("search_hint"));
            searchBox.setValue(searchQuery);
            searchBox.setResponder(this::onSearchChanged);

            clearFilterButton = addRenderableWidget(TerminalButton.secondary(
                    clearX, filterY, clearWidth, 15, Component.literal("×"), button -> clearFilters(), THEME));
            scopeFilterButton = addRenderableWidget(TerminalButton.secondary(
                    scopeX, filterY, scopeWidth, 15, scopeFilterLabel(), button -> toggleScopeFilter(), THEME));
            statusFilterButton = addRenderableWidget(TerminalButton.secondary(
                    statusX, filterY, statusWidth, 15, statusFilter.label(), button -> cycleStatusFilter(), THEME));
        }

        int navWidth = Math.min(54, (listWidth - 46) / 2);
        previousButton = addRenderableWidget(TerminalButton.secondary(
                listLeft, navY, navWidth, 16, text("previous"), button -> changePage(-1), THEME));
        nextButton = addRenderableWidget(TerminalButton.secondary(
                listLeft + listWidth - navWidth, navY, navWidth, 16, text("next"), button -> changePage(1), THEME));

        if (isOp) {
            int halfWidth = (detailWidth - 4) / 2;
            copyCoordsButton = addRenderableWidget(TerminalButton.primary(
                    detailLeft, navY, halfWidth, 16, text("copy_coords"), button -> copySelectedCoords(), THEME));
            filterOwnerButton = addRenderableWidget(TerminalButton.secondary(
                    detailLeft + halfWidth + 4, navY, detailWidth - halfWidth - 4, 16,
                    text("filter_owner"), button -> filterBySelectedOwner(), TerminalUi.GOLD));
        } else {
            copyCoordsButton = addRenderableWidget(TerminalButton.primary(
                    detailLeft, navY, detailWidth, 16, text("copy_coords"), button -> copySelectedCoords(), THEME));
        }

        int footerY = bottom - 22;
        int closeWidth = 60;
        int refreshWidth = 64;
        addRenderableWidget(TerminalButton.secondary(
                right - 10 - closeWidth, footerY, closeWidth, 16, text("close"), button -> onClose(), THEME));
        refreshButton = addRenderableWidget(TerminalButton.secondary(
                right - 10 - closeWidth - 6 - refreshWidth, footerY, refreshWidth, 16,
                text("refresh"), button -> requestRefresh(), THEME));

        rebuildVisible();
        updateControls();
    }

    private void onSearchChanged(String value) {
        String normalized = value == null ? "" : value;
        if (normalized.equals(searchQuery)) {
            return;
        }
        searchQuery = normalized;
        onFilterChanged();
    }

    private void toggleScopeFilter() {
        onlyMine = !onlyMine;
        onFilterChanged();
    }

    private void cycleStatusFilter() {
        statusFilter = statusFilter.next();
        onFilterChanged();
    }

    private void clearFilters() {
        onlyMine = false;
        statusFilter = StatusFilter.ALL;
        searchQuery = "";
        if (searchBox != null) {
            searchBox.setValue("");
        }
        footerMessage = Component.empty();
        onFilterChanged();
    }

    private void filterBySelectedOwner() {
        ShipRow row = findSelected();
        if (row == null || row.ownerName().isBlank()) {
            return;
        }
        onlyMine = false;
        searchQuery = row.ownerName();
        if (searchBox != null) {
            searchBox.setValue(searchQuery);
        }
        footerMessage = Component.translatable("unboundtweaks.ship_terminal.filtered_owner", row.ownerName());
        footerMessageColor = TerminalUi.GOLD;
        onFilterChanged();
    }

    private void onFilterChanged() {
        page = 0;
        rebuildVisible();
        if (visible.isEmpty()) {
            selectedId = null;
        } else if (findSelected() == null) {
            selectedId = visible.getFirst().shipId();
        }
        updateControls();
    }

    private boolean hasActiveFilter() {
        return snapshot.viewerIsOp()
                && (onlyMine || statusFilter != StatusFilter.ALL || !searchQuery.isBlank());
    }

    private void rebuildVisible() {
        List<ShipRow> all = snapshot.ships();
        if (!snapshot.viewerIsOp() || !hasActiveFilter()) {
            visible = all;
            return;
        }
        String query = searchQuery.trim().toLowerCase(Locale.ROOT);
        List<ShipRow> filtered = new ArrayList<>(all.size());
        for (ShipRow row : all) {
            if (onlyMine && !row.isMine()) {
                continue;
            }
            if (!statusFilter.matches(row.status())) {
                continue;
            }
            if (!query.isEmpty() && !matchesQuery(row, query)) {
                continue;
            }
            filtered.add(row);
        }
        visible = filtered;
    }

    private static boolean matchesQuery(ShipRow row, String lowerQuery) {
        if (containsIgnoreCase(row.ownerName(), lowerQuery)
                || containsIgnoreCase(row.customName(), lowerQuery)
                || containsIgnoreCase(row.formId(), lowerQuery)
                || containsIgnoreCase(row.classLetter(), lowerQuery)
                || containsIgnoreCase(row.dimensionId().toString(), lowerQuery)
                || containsIgnoreCase(row.shipId().toString(), lowerQuery)) {
            return true;
        }
        if (containsIgnoreCase(shipDisplayName(row).getString(), lowerQuery)) {
            return true;
        }
        if (containsIgnoreCase(TerminalUi.dimensionDisplayName(row.dimensionId()).getString(), lowerQuery)) {
            return true;
        }
        return row.ownerName().isBlank() && containsIgnoreCase(text("owner_unowned").getString(), lowerQuery);
    }

    private static boolean containsIgnoreCase(String text, String lowerNeedle) {
        return text != null && !text.isEmpty() && text.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    private Component scopeFilterLabel() {
        return text(onlyMine ? "filter.scope.mine" : "filter.scope.all");
    }

    private void changePage(int delta) {
        int maxPage = totalPages() - 1;
        page = Math.clamp(page + delta, 0, maxPage);
        updateControls();
    }

    private void requestRefresh() {
        if (refreshDeadline != 0) {
            return;
        }
        refreshDeadline = Util.getMillis() + TerminalUi.REQUEST_TIMEOUT_MS;
        footerMessage = text("refreshing");
        footerMessageColor = TerminalUi.MUTED;
        updateControls();
        PacketDistributor.sendToServer(new Refresh());
    }

    @Override
    public void tick() {
        super.tick();
        if (refreshDeadline != 0 && Util.getMillis() >= refreshDeadline) {
            refreshDeadline = 0;
            footerMessage = Component.translatable("unboundtweaks.terminal.request_timeout");
            footerMessageColor = TerminalUi.WARN;
            updateControls();
        }
    }

    private void copySelectedCoords() {
        ShipRow row = findSelected();
        if (row == null || minecraft == null) {
            return;
        }
        String coords = row.x() + " " + row.y() + " " + row.z();
        minecraft.keyboardHandler.setClipboard(coords);
        footerMessage = Component.translatable("unboundtweaks.ship_terminal.copied", coords);
        footerMessageColor = TerminalUi.GOOD;
    }

    private void updateControls() {
        int pages = totalPages();
        if (page >= pages) {
            page = Math.max(0, pages - 1);
        }
        if (clearFilterButton != null) {
            clearFilterButton.active = hasActiveFilter();
        }
        if (scopeFilterButton != null) {
            scopeFilterButton.setMessage(scopeFilterLabel());
        }
        if (statusFilterButton != null) {
            statusFilterButton.setMessage(statusFilter.label());
        }
        if (previousButton != null) {
            previousButton.active = page > 0;
        }
        if (nextButton != null) {
            nextButton.active = page + 1 < pages;
        }
        if (refreshButton != null) {
            refreshButton.active = refreshDeadline == 0;
        }
        ShipRow selected = findSelected();
        if (copyCoordsButton != null) {
            copyCoordsButton.active = selected != null;
        }
        if (filterOwnerButton != null) {
            filterOwnerButton.active = selected != null && !selected.ownerName().isBlank();
        }
    }

    private int totalPages() {
        return Math.max(1, (visible.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private ShipRow findSelected() {
        if (selectedId == null) {
            return null;
        }
        for (ShipRow row : visible) {
            if (row.shipId().equals(selectedId)) {
                return row;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            if (searchBox != null && searchBoxWidth > 0
                    && mouseX >= searchBoxX && mouseX <= searchBoxX + searchBoxWidth
                    && mouseY >= searchBoxY && mouseY <= searchBoxY + searchBoxHeight) {
                setFocused(searchBox);
                searchBox.setFocused(true);
                searchBox.mouseClicked(mouseX, mouseY, button);
                return true;
            }
            int start = page * rowsPerPage;
            int end = Math.min(visible.size(), start + rowsPerPage);
            for (int i = start; i < end; i++) {
                int cardY = listTop + (i - start) * (CARD_HEIGHT + CARD_GAP);
                if (mouseX >= listLeft && mouseX <= listLeft + listWidth
                        && mouseY >= cardY && mouseY <= cardY + CARD_HEIGHT) {
                    setFocused(null);
                    selectedId = visible.get(i).shipId();
                    updateControls();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= listLeft && mouseX <= listLeft + listWidth
                && mouseY >= listTop && mouseY <= bodyBottom - 24
                && totalPages() > 1) {
            changePage(scrollY > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        TerminalUi.drawPanelFrame(graphics, left, top, right, bottom, bodyTop, bodyBottom, divider, THEME);
        if (searchBox != null && searchBoxWidth > 0) {
            TerminalUi.drawInputBox(graphics, searchBoxX, searchBoxY, searchBoxWidth, searchBoxHeight,
                    searchBox.isFocused(), THEME);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 先执行 super.render（触发一次 renderBackground 并绘制自绘按钮/输入框），再在其上方清晰绘制标题、卡片与文字。
        super.render(graphics, mouseX, mouseY, partialTick);

        renderHeader(graphics);
        renderShipList(graphics, mouseX, mouseY);
        renderDetailPanel(graphics);
        renderFooter(graphics);
    }

    private void renderHeader(GuiGraphics graphics) {
        graphics.renderItem(headerIcon, left + 10, top + 5);
        int titleX = left + 30;
        int titleY = top + 8;
        graphics.drawString(font, title, titleX, titleY, TerminalUi.TEXT, false);

        if (snapshot.viewerIsOp()) {
            TerminalUi.drawPill(graphics, font, titleX + font.width(title) + 6, top + 7,
                    text("op_badge"), TerminalUi.GOLD);

            Component summary = opSummaryComponent();
            int summaryX = Math.max(titleX, right - 12 - font.width(summary));
            graphics.drawString(font, summary, summaryX, titleY, THEME, false);
            return;
        }

        Component quota = quotaSummaryComponent();
        int quotaColor = quotaColor();
        int quotaWidth = font.width(quota);
        int quotaX = Math.max(titleX, right - 12 - quotaWidth);
        graphics.drawString(font, quota, quotaX, titleY, quotaColor, false);

        Component subtitle = snapshot.truncated()
                ? Component.translatable("unboundtweaks.ship_terminal.truncated",
                        snapshot.ships().size(), snapshot.totalVisible())
                : text("subtitle");
        int subColor = snapshot.truncated() ? TerminalUi.WARN : TerminalUi.MUTED;
        graphics.drawString(font, TerminalUi.trim(font, subtitle, right - titleX - 12),
                titleX, top + 22, subColor, false);
    }

    private void renderShipList(GuiGraphics graphics, int mouseX, int mouseY) {
        if (visible.isEmpty()) {
            Component empty;
            if (hasActiveFilter()) {
                empty = text("empty_filtered");
            } else if (snapshot.viewerIsOp()) {
                empty = text("empty_op");
            } else {
                empty = text("empty");
            }
            int textX = listLeft + Math.max(0, (listWidth - font.width(empty)) / 2);
            int textY = listTop + 34;
            graphics.drawString(font, TerminalUi.trim(font, empty, listWidth - 8), textX, textY, TerminalUi.MUTED, false);
            return;
        }

        boolean isOp = snapshot.viewerIsOp();
        int start = page * rowsPerPage;
        int end = Math.min(visible.size(), start + rowsPerPage);
        for (int i = start; i < end; i++) {
            ShipRow row = visible.get(i);
            int cardY = listTop + (i - start) * (CARD_HEIGHT + CARD_GAP);
            boolean selected = row.shipId().equals(selectedId);
            boolean hovered = mouseX >= listLeft && mouseX <= listLeft + listWidth
                    && mouseY >= cardY && mouseY <= cardY + CARD_HEIGHT;

            int stripeColor = isOp && row.isMine() ? TerminalUi.GOLD : row.status().color();
            TerminalUi.drawCardFrame(graphics, listLeft, cardY, listWidth, CARD_HEIGHT,
                    selected, hovered, THEME, stripeColor);

            Component statusComp = Component.translatable(row.status().translationKey());
            int pillW = TerminalUi.pillWidth(font, statusComp);
            int pillX = listLeft + listWidth - 5 - pillW;
            TerminalUi.drawPill(graphics, font, pillX, cardY + 2, statusComp, row.status().color());

            int cursorX = listLeft + 7;
            if (isOp && row.isMine()) {
                graphics.drawString(font, "★ ", cursorX, cardY + 3, TerminalUi.GOLD, false);
                cursorX += font.width("★ ");
            }
            String tierTag = "[" + row.classLetter() + "] ";
            graphics.drawString(font, tierTag, cursorX, cardY + 3, TerminalUi.shipTierColor(row.classLetter()), false);
            cursorX += font.width(tierTag);

            int maxNameWidth = Math.max(24, pillX - cursorX - 5);
            int nameColor = isOp && row.isMine() ? TerminalUi.GOLD : TerminalUi.TEXT;
            graphics.drawString(font, TerminalUi.trim(font, shipDisplayName(row), maxNameWidth),
                    cursorX, cardY + 3, nameColor, false);

            Component line2;
            if (isOp) {
                line2 = ownerDisplayComponent(row).copy()
                        .append(Component.literal(" · "))
                        .append(TerminalUi.dimensionDisplayName(row.dimensionId()))
                        .append(Component.literal(" " + row.x() + ", " + row.y() + ", " + row.z()));
            } else {
                line2 = TerminalUi.dimensionDisplayName(row.dimensionId())
                        .copy()
                        .append(Component.literal("  " + row.x() + ", " + row.y() + ", " + row.z()));
            }
            graphics.drawString(font, TerminalUi.trim(font, line2, listWidth - 14),
                    listLeft + 7, cardY + 14, TerminalUi.MUTED, false);
        }

        String pageLabel = (page + 1) + " / " + totalPages();
        int navY = bodyBottom - 16;
        graphics.drawString(font, pageLabel, listLeft + (listWidth - font.width(pageLabel)) / 2, navY, TerminalUi.MUTED, false);
    }

    private void renderDetailPanel(GuiGraphics graphics) {
        ShipRow row = findSelected();
        boolean isOp = snapshot.viewerIsOp();
        int y = bodyTop + 7;
        if (row == null) {
            graphics.drawString(font, text("select_hint"), detailLeft, y + 6, TerminalUi.MUTED, false);
            return;
        }

        // 顶部名称 + 舰级胶囊
        Component tierComp = Component.translatable("unboundtweaks.ship_terminal.tier_badge", row.classLetter());
        int tierColor = TerminalUi.shipTierColor(row.classLetter());
        int tierPillW = TerminalUi.pillWidth(font, tierComp);
        int tierPillX = detailLeft + detailWidth - tierPillW;
        TerminalUi.drawPill(graphics, font, tierPillX, y - 1, tierComp, tierColor);

        int headerColor = isOp && row.isMine() ? TerminalUi.GOLD : TerminalUi.TEXT;
        graphics.drawString(font, TerminalUi.trim(font, shipDisplayName(row), Math.max(30, tierPillX - detailLeft - 6)),
                detailLeft, y, headerColor, false);
        y += 12;
        graphics.fill(detailLeft, y, detailLeft + detailWidth, y + 1, TerminalUi.withAlpha(THEME, 0x55));
        y += 5;

        int rowIndex = 0;
        int step = 12;
        if (isOp) {
            Component ownerValue = ownerDisplayComponent(row);
            int ownerColor = row.isMine() ? TerminalUi.GOLD
                    : (row.ownerName().isBlank() ? TerminalUi.MUTED : TerminalUi.TEXT);
            if (row.isMine()) {
                ownerValue = ownerValue.copy().append(text("owner_self_tag"));
            }
            TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                    text("detail.owner"), ownerValue, ownerColor, (rowIndex++ & 1) == 1);
            y += step;
        }

        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.status"), Component.translatable(row.status().translationKey()),
                row.status().color(), (rowIndex++ & 1) == 1);
        y += step;

        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.dimension"), TerminalUi.dimensionDisplayName(row.dimensionId()),
                TerminalUi.TEXT, (rowIndex++ & 1) == 1);
        y += step;

        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.modules"), Component.literal(String.valueOf(row.moduleCount())),
                TerminalUi.TEXT, (rowIndex++ & 1) == 1);
        y += step;

        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.cargo"), Component.translatable("unboundtweaks.ship_terminal.cargo_slots", row.cargoUsed()),
                TerminalUi.TEXT, (rowIndex++ & 1) == 1);
        y += step;

        String shortId = row.shipId().toString().substring(0, 8);
        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.id"), Component.literal(shortId), TerminalUi.MUTED, (rowIndex & 1) == 1);
        y += step + 4;

        // 独立高亮坐标卡片
        int coordBoxH = 24;
        TerminalUi.drawInsetBox(graphics, detailLeft, y, detailWidth, coordBoxH, THEME);
        graphics.drawString(font, text("detail.coords"), detailLeft + 7, y + 3, TerminalUi.MUTED, false);
        String coordsLine = "X " + row.x() + "   Y " + row.y() + "   Z " + row.z();
        graphics.drawString(font, TerminalUi.trim(font, Component.literal(coordsLine), detailWidth - 14),
                detailLeft + 7, y + 13, THEME, false);
    }

    private void renderFooter(GuiGraphics graphics) {
        Component message = footerMessage;
        int color = footerMessageColor;
        if (message.getString().isEmpty() && snapshot.viewerIsOp()) {
            if (snapshot.truncated()) {
                message = Component.translatable("unboundtweaks.ship_terminal.truncated",
                        snapshot.ships().size(), snapshot.totalVisible());
                color = TerminalUi.WARN;
            } else if (hasActiveFilter()) {
                message = Component.translatable("unboundtweaks.ship_terminal.filter_count",
                        visible.size(), snapshot.ships().size());
                color = THEME;
            } else {
                message = quotaSummaryComponent();
                color = TerminalUi.MUTED;
            }
        }
        if (!message.getString().isEmpty()) {
            int maxWidth = Math.max(40, (right - 148) - (left + 12));
            graphics.drawString(font, TerminalUi.trim(font, message, maxWidth),
                    left + 12, bottom - 18, color, false);
        }
    }

    private Component opSummaryComponent() {
        return Component.translatable("unboundtweaks.ship_terminal.op_summary",
                snapshot.totalVisible(), snapshot.totalOwned());
    }

    private Component quotaSummaryComponent() {
        if (snapshot.exempt()) {
            return Component.translatable("unboundtweaks.ship_terminal.quota_exempt", snapshot.totalOwned());
        }
        if (snapshot.unlimited()) {
            return Component.translatable("unboundtweaks.ship_terminal.quota_unlimited", snapshot.totalOwned());
        }
        return Component.translatable("unboundtweaks.ship_terminal.quota_limited",
                snapshot.totalOwned(), snapshot.allowed(), snapshot.remaining());
    }

    private int quotaColor() {
        if (snapshot.exempt() || snapshot.unlimited()) {
            return THEME;
        }
        int remaining = snapshot.remaining();
        if (remaining <= 0) {
            return TerminalUi.DANGER;
        }
        return remaining == 1 ? TerminalUi.WARN : TerminalUi.GOOD;
    }

    private static Component ownerDisplayComponent(ShipRow row) {
        return row.ownerName().isBlank() ? text("owner_unowned") : Component.literal(row.ownerName());
    }

    private static Component shipDisplayName(ShipRow row) {
        if (!row.customName().isBlank()) {
            return Component.literal(row.customName());
        }
        ShipForm form = ShipCatalog.form(row.formId());
        if (form != null) {
            return form.title();
        }
        return Component.literal(row.formId().isBlank() ? "?" : row.formId());
    }

    private static Component text(String suffix) {
        return Component.translatable("unboundtweaks.ship_terminal." + suffix);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
