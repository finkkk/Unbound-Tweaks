package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.client.TerminalUi.TerminalButton;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.StationLeaseManager;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteFeedback;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeletePhase;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Refresh;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.RenewRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Snapshot;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.StationRow;
import java.util.ArrayList;
import java.util.List;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.station.Station;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * 太空站管理终端客户端界面（轨道鎏金主题）。
 * <p>
 * 展示全服所有玩家太空站的公开轨道信息（天体、槽位占用、太空坐标、站主、等级、模块/成员/停船数与状态）；
 * 地面发射器坐标仅在服务端授权（站主、团队成员或 OP）时展示并允许复制；
 * OP 管理员额外拥有带二次确认与校验报告展示的“远程删除空间站”控制区。
 */
final class StationTerminalScreen extends Screen {
    private static final int THEME = TerminalUi.GOLD;
    private static final int CARD_HEIGHT = 25;
    private static final int CARD_GAP = 3;

    private final ItemStack headerIcon = new ItemStack(TweaksItems.STATION_TERMINAL.get());
    private Snapshot snapshot;
    private List<StationRow> visible = List.of();
    private String selectedId;
    private boolean onlyMine;
    private int page;
    private long refreshDeadline;
    private long deleteAckDeadline;
    private String confirmingDeleteId;
    private String deletingStationId;
    private DeleteFeedback lastFeedback;
    private DeleteFeedback warningModal;
    private int warningModalScroll;
    private int warningModalMaxScroll;
    private Component footerMessage = Component.empty();
    private int footerMessageColor = TerminalUi.MUTED;

    private Button filterButton;
    private Button previousButton;
    private Button nextButton;
    private Button renewButton;
    private Button refreshButton;
    private Button copySpaceButton;
    private Button copyEmitterButton;
    private Button deleteButton;
    private Button confirmDeleteButton;
    private Button cancelDeleteButton;
    private Button modalConfirmButton;
    private Button modalCancelButton;

    private int modalLeft;
    private int modalTop;
    private int modalWidth;
    private int modalHeight;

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
    private int copyButtonsY;

    // 记录诊断信息框与底栏提示的绘制区域，用于悬停展示完整未截断内容与全部阻碍原因。
    private int feedbackBoxX;
    private int feedbackBoxY;
    private int feedbackBoxW;
    private int feedbackBoxH;
    private boolean feedbackBoxVisible;
    private int footerMsgX;
    private int footerMsgY;
    private int footerMsgW;
    private int footerMsgH;
    private boolean footerMsgTruncated;
    private boolean footerShowsFeedback;

    StationTerminalScreen(Snapshot snapshot) {
        super(text("title"));
        this.snapshot = snapshot;
        rebuildVisible();
        this.selectedId = visible.isEmpty() ? null : visible.getFirst().stationId();
    }

    void acceptRefresh(Snapshot updated) {
        boolean wasOp = this.snapshot.viewerIsOp();
        boolean manualRefresh = this.refreshDeadline != 0;
        this.snapshot = updated;
        this.refreshDeadline = 0;
        rebuildVisible();
        if (visible.isEmpty()) {
            this.selectedId = null;
            this.confirmingDeleteId = null;
        } else if (findSelected() == null) {
            this.selectedId = visible.getFirst().stationId();
            this.confirmingDeleteId = null;
        }
        if (this.warningModal != null
                && (!updated.viewerIsOp() || findRowById(this.warningModal.stationId()) == null)) {
            this.warningModal = null;
            this.warningModalScroll = 0;
        }
        if (manualRefresh) {
            this.footerMessage = text("refreshed");
            this.footerMessageColor = THEME;
            this.footerShowsFeedback = false;
        }
        if (wasOp != updated.viewerIsOp()) {
            rebuildWidgets();
            return;
        }
        updateControls();
    }

    void acceptDeleteFeedback(DeleteFeedback feedback) {
        if (deletingStationId != null && !deletingStationId.equals(feedback.stationId())) {
            return;
        }
        deleteAckDeadline = 0;
        this.lastFeedback = feedback;
        this.confirmingDeleteId = null;
        if (feedback.phase() == DeletePhase.STARTED) {
            this.warningModal = null;
            this.warningModalScroll = 0;
            this.deletingStationId = feedback.stationId();
            this.footerMessage = feedback.summary();
            this.footerMessageColor = TerminalUi.WARN;
            this.footerShowsFeedback = true;
        } else if (feedback.phase() == DeletePhase.WARNINGS) {
            this.deletingStationId = null;
            this.warningModal = feedback;
            this.warningModalScroll = 0;
            this.footerMessage = feedback.summary();
            this.footerMessageColor = TerminalUi.WARN;
            this.footerShowsFeedback = true;
            layoutWarningModal();
        } else {
            this.warningModal = null;
            this.warningModalScroll = 0;
            this.deletingStationId = null;
            this.footerMessage = feedback.summary();
            this.footerMessageColor = feedback.phase() == DeletePhase.SUCCEEDED
                    ? TerminalUi.GOOD
                    : TerminalUi.DANGER;
            this.footerShowsFeedback = true;
        }
        updateControls();
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(width - 16, 496);
        int panelHeight = Math.min(height - 12, 310);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        top = (height - panelHeight) / 2;
        bottom = top + panelHeight;

        bodyTop = top + 41;
        bodyBottom = bottom - 28;
        divider = left + (int) (panelWidth * 0.54f);

        listLeft = left + 10;
        listWidth = divider - listLeft - 8;
        listTop = bodyTop + 5;
        int navY = bodyBottom - 20;
        int listAreaHeight = Math.max(CARD_HEIGHT, (navY - 4) - listTop);
        rowsPerPage = Math.max(1, (listAreaHeight + CARD_GAP) / (CARD_HEIGHT + CARD_GAP));

        detailLeft = divider + 10;
        detailWidth = right - detailLeft - 10;

        int filterWidth = 98;
        filterButton = addRenderableWidget(TerminalButton.secondary(
                right - 10 - filterWidth, top + 22, filterWidth, 15,
                filterLabel(), button -> toggleFilter(), THEME));

        int navWidth = Math.min(54, (listWidth - 46) / 2);
        previousButton = addRenderableWidget(TerminalButton.secondary(
                listLeft, navY, navWidth, 16, text("previous"), button -> changePage(-1), THEME));
        nextButton = addRenderableWidget(TerminalButton.secondary(
                listLeft + listWidth - navWidth, navY, navWidth, 16, text("next"), button -> changePage(1), THEME));

        boolean opMode = snapshot.viewerIsOp();
        copyButtonsY = opMode ? navY - 20 : navY;
        int halfWidth = (detailWidth - 4) / 2;
        copySpaceButton = addRenderableWidget(TerminalButton.primary(
                detailLeft, copyButtonsY, halfWidth, 16, text("copy_space"), button -> copySpaceCoords(), TerminalUi.ACCENT));
        copyEmitterButton = addRenderableWidget(TerminalButton.primary(
                detailLeft + halfWidth + 4, copyButtonsY, detailWidth - halfWidth - 4, 16,
                text("copy_emitter"), button -> copyEmitterCoords(), THEME));

        deleteButton = null;
        confirmDeleteButton = null;
        cancelDeleteButton = null;
        if (opMode) {
            deleteButton = addRenderableWidget(TerminalButton.primary(
                    detailLeft, navY, detailWidth, 16,
                    text("delete"), button -> beginDeleteConfirm(), TerminalUi.DANGER));
            confirmDeleteButton = addRenderableWidget(TerminalButton.primary(
                    detailLeft, navY, halfWidth, 16,
                    text("delete.confirm"), button -> submitDeleteRequest(), TerminalUi.DANGER));
            cancelDeleteButton = addRenderableWidget(TerminalButton.secondary(
                    detailLeft + halfWidth + 4, navY, detailWidth - halfWidth - 4, 16,
                    text("delete.cancel"), button -> cancelDeleteConfirm(), THEME));
        }

        int footerY = bottom - 22;
        int closeWidth = 54;
        int refreshWidth = 56;
        int renewWidth = 76;
        addRenderableWidget(TerminalButton.secondary(
                right - 10 - closeWidth, footerY, closeWidth, 16, text("close"), button -> onClose(), THEME));
        refreshButton = addRenderableWidget(TerminalButton.secondary(
                right - 10 - closeWidth - 5 - refreshWidth, footerY, refreshWidth, 16,
                text("refresh"), button -> requestRefresh(), THEME));
        renewButton = addRenderableWidget(TerminalButton.primary(
                right - 10 - closeWidth - 5 - refreshWidth - 5 - renewWidth, footerY, renewWidth, 16,
                text("renew"), button -> requestRenewSelected(), TerminalUi.GOOD));

        rebuildVisible();
        layoutWarningModal();
        updateControls();
    }

    private void layoutWarningModal() {
        modalWidth = Math.max(220, Math.min(width - 24, 344));
        modalHeight = Math.max(140, Math.min(height - 20, 214));
        modalLeft = (width - modalWidth) / 2;
        modalTop = (height - modalHeight) / 2;
        int btnY = modalTop + modalHeight - 25;
        int btnGap = 8;
        int btnW = (modalWidth - 24 - btnGap) / 2;
        modalConfirmButton = TerminalButton.primary(
                modalLeft + 12, btnY, btnW, 17,
                text("delete.warning_confirm"), button -> confirmForceDelete(), TerminalUi.DANGER);
        modalCancelButton = TerminalButton.secondary(
                modalLeft + 12 + btnW + btnGap, btnY, modalWidth - 24 - btnGap - btnW, 17,
                text("delete.cancel"), button -> closeWarningModal(), THEME);
    }

    private void toggleFilter() {
        onlyMine = !onlyMine;
        page = 0;
        confirmingDeleteId = null;
        rebuildVisible();
        if (visible.isEmpty()) {
            selectedId = null;
        } else if (findSelected() == null) {
            selectedId = visible.getFirst().stationId();
        }
        updateControls();
    }

    private void rebuildVisible() {
        if (!onlyMine) {
            visible = snapshot.stations();
        } else {
            visible = snapshot.stations().stream().filter(StationRow::isMember).toList();
        }
    }

    private Component filterLabel() {
        return text(onlyMine ? "filter.mine" : "filter.all");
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
        footerShowsFeedback = false;
        updateControls();
        PacketDistributor.sendToServer(new Refresh());
    }

    @Override
    public void tick() {
        super.tick();
        long now = Util.getMillis();
        boolean timedOut = false;
        if (refreshDeadline != 0 && now >= refreshDeadline) {
            refreshDeadline = 0;
            timedOut = true;
        }
        // Wait for the final result once the server has acknowledged the deletion request.
        if (deleteAckDeadline != 0 && now >= deleteAckDeadline) {
            deleteAckDeadline = 0;
            deletingStationId = null;
            lastFeedback = null;
            timedOut = true;
        }
        if (timedOut) {
            footerMessage = Component.translatable("unboundtweaks.terminal.request_timeout");
            footerMessageColor = TerminalUi.WARN;
            footerShowsFeedback = false;
            updateControls();
        }
    }

    private void requestRenewSelected() {
        StationRow selected = findSelected();
        if (selected == null || !selected.leaseEnabled() || (!selected.isMember() && !snapshot.viewerIsOp())) {
            return;
        }
        footerMessage = Component.translatable("unboundtweaks.station_terminal.renewing", stationDisplayName(selected));
        footerMessageColor = TerminalUi.GOOD;
        footerShowsFeedback = false;
        PacketDistributor.sendToServer(new RenewRequest(selected.stationId()));
    }

    private void beginDeleteConfirm() {
        StationRow selected = findSelected();
        if (selected == null || !snapshot.viewerIsOp() || deletingStationId != null) {
            return;
        }
        confirmingDeleteId = selected.stationId();
        lastFeedback = null;
        footerMessage = text("delete.confirm_hint");
        footerMessageColor = TerminalUi.DANGER;
        footerShowsFeedback = false;
        updateControls();
    }

    private void cancelDeleteConfirm() {
        confirmingDeleteId = null;
        footerMessage = Component.empty();
        footerShowsFeedback = false;
        updateControls();
    }

    private void submitDeleteRequest() {
        StationRow selected = findSelected();
        if (selected == null || !snapshot.viewerIsOp()
                || confirmingDeleteId == null || !confirmingDeleteId.equals(selected.stationId())) {
            confirmingDeleteId = null;
            updateControls();
            return;
        }
        String targetId = selected.stationId();
        confirmingDeleteId = null;
        deletingStationId = targetId;
        deleteAckDeadline = Util.getMillis() + TerminalUi.REQUEST_TIMEOUT_MS;
        lastFeedback = new DeleteFeedback(
                targetId,
                DeletePhase.STARTED,
                Component.translatable("unboundtweaks.station_delete.requesting", stationDisplayName(selected), targetId),
                List.of()
        );
        footerMessage = lastFeedback.summary();
        footerMessageColor = TerminalUi.WARN;
        footerShowsFeedback = true;
        updateControls();
        PacketDistributor.sendToServer(new DeleteRequest(targetId, false));
    }

    private void confirmForceDelete() {
        DeleteFeedback modal = this.warningModal;
        if (modal == null || !snapshot.viewerIsOp() || deletingStationId != null) {
            closeWarningModal();
            return;
        }
        String targetId = modal.stationId();
        StationRow row = findRowById(targetId);
        Component displayName = row != null ? stationDisplayName(row) : Component.literal(targetId);
        this.warningModal = null;
        this.warningModalScroll = 0;
        this.confirmingDeleteId = null;
        this.deletingStationId = targetId;
        this.deleteAckDeadline = Util.getMillis() + TerminalUi.REQUEST_TIMEOUT_MS;
        this.lastFeedback = new DeleteFeedback(
                targetId,
                DeletePhase.STARTED,
                Component.translatable("unboundtweaks.station_delete.requesting", displayName, targetId),
                List.of()
        );
        this.footerMessage = this.lastFeedback.summary();
        this.footerMessageColor = TerminalUi.WARN;
        this.footerShowsFeedback = true;
        updateControls();
        PacketDistributor.sendToServer(new DeleteRequest(targetId, true));
    }

    private void closeWarningModal() {
        this.warningModal = null;
        this.warningModalScroll = 0;
        updateControls();
    }

    private void copySpaceCoords() {
        StationRow row = findSelected();
        if (row == null || minecraft == null) {
            return;
        }
        String coords = row.spaceX() + " " + row.spaceY() + " " + row.spaceZ();
        minecraft.keyboardHandler.setClipboard(coords);
        footerMessage = Component.translatable("unboundtweaks.station_terminal.copied_space", coords);
        footerMessageColor = TerminalUi.GOOD;
        footerShowsFeedback = false;
    }

    private void copyEmitterCoords() {
        StationRow row = findSelected();
        if (row == null || !row.emitterVisible() || !row.hasEmitter() || minecraft == null) {
            return;
        }
        String coords = row.emitterX() + " " + row.emitterY() + " " + row.emitterZ();
        minecraft.keyboardHandler.setClipboard(coords);
        footerMessage = Component.translatable("unboundtweaks.station_terminal.copied_emitter", coords);
        footerMessageColor = TerminalUi.GOOD;
        footerShowsFeedback = false;
    }

    private void updateControls() {
        int pages = totalPages();
        if (page >= pages) {
            page = Math.max(0, pages - 1);
        }
        if (filterButton != null) {
            filterButton.setMessage(filterLabel());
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
        StationRow selected = findSelected();
        if (renewButton != null) {
            boolean showRenew = selected != null && selected.leaseEnabled();
            renewButton.visible = showRenew;
            renewButton.active = showRenew
                    && (selected.isMember() || snapshot.viewerIsOp())
                    && deletingStationId == null;
        }
        if (copySpaceButton != null) {
            copySpaceButton.active = selected != null;
        }
        if (copyEmitterButton != null) {
            copyEmitterButton.active = selected != null && selected.emitterVisible() && selected.hasEmitter();
        }
        if (deleteButton != null && confirmDeleteButton != null && cancelDeleteButton != null) {
            boolean confirming = selected != null
                    && confirmingDeleteId != null
                    && confirmingDeleteId.equals(selected.stationId())
                    && deletingStationId == null;
            deleteButton.visible = !confirming;
            deleteButton.active = selected != null && deletingStationId == null;
            deleteButton.setMessage(deletingStationId != null ? text("delete.working") : text("delete"));
            confirmDeleteButton.visible = confirming;
            confirmDeleteButton.active = confirming;
            cancelDeleteButton.visible = confirming;
            cancelDeleteButton.active = confirming;
        }
    }

    private int totalPages() {
        return Math.max(1, (visible.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private StationRow findSelected() {
        if (selectedId == null) {
            return null;
        }
        for (StationRow row : visible) {
            if (row.stationId().equals(selectedId)) {
                return row;
            }
        }
        return null;
    }

    private StationRow findRowById(String stationId) {
        if (stationId == null || stationId.isEmpty()) {
            return null;
        }
        for (StationRow row : snapshot.stations()) {
            if (row.stationId().equals(stationId)) {
                return row;
            }
        }
        return null;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (warningModal != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeWarningModal();
                return true;
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (warningModal != null) {
            if (modalConfirmButton != null && modalConfirmButton.mouseClicked(mouseX, mouseY, button)) {
                return true;
            }
            if (modalCancelButton != null && modalCancelButton.mouseClicked(mouseX, mouseY, button)) {
                return true;
            }
            return true;
        }
        if (button == 0) {
            int start = page * rowsPerPage;
            int end = Math.min(visible.size(), start + rowsPerPage);
            for (int i = start; i < end; i++) {
                int cardY = listTop + (i - start) * (CARD_HEIGHT + CARD_GAP);
                if (mouseX >= listLeft && mouseX <= listLeft + listWidth
                        && mouseY >= cardY && mouseY <= cardY + CARD_HEIGHT) {
                    String nextId = visible.get(i).stationId();
                    if (!nextId.equals(selectedId)) {
                        selectedId = nextId;
                        confirmingDeleteId = null;
                    }
                    updateControls();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (warningModal != null) {
            if (warningModalMaxScroll > 0) {
                warningModalScroll = Math.clamp(
                        warningModalScroll - (int) Math.round(scrollY * 14.0),
                        0,
                        warningModalMaxScroll
                );
            }
            return true;
        }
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
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean modalOpen = warningModal != null;
        int bgMouseX = modalOpen ? -1 : mouseX;
        int bgMouseY = modalOpen ? -1 : mouseY;
        super.render(graphics, bgMouseX, bgMouseY, partialTick);

        renderHeader(graphics);
        renderStationList(graphics, bgMouseX, bgMouseY);
        renderDetailPanel(graphics);
        renderFooter(graphics);
        if (modalOpen) {
            renderWarningModal(graphics, mouseX, mouseY, partialTick);
        } else {
            renderFeedbackTooltip(graphics, mouseX, mouseY);
        }
    }

    private void renderHeader(GuiGraphics graphics) {
        graphics.renderItem(headerIcon, left + 10, top + 5);
        int titleX = left + 30;
        int titleY = top + 8;
        graphics.drawString(font, title, titleX, titleY, TerminalUi.TEXT, false);

        if (snapshot.viewerIsOp()) {
            TerminalUi.drawPill(graphics, font, titleX + font.width(title) + 6, top + 7,
                    text("op_badge"), THEME);
        }

        Component summary = Component.translatable(
                "unboundtweaks.station_terminal.summary",
                snapshot.totalStations(),
                snapshot.myStations()
        );
        int summaryX = Math.max(titleX, right - 12 - font.width(summary));
        graphics.drawString(font, summary, summaryX, titleY, THEME, false);

        Component subtitle = snapshot.truncated()
                ? Component.translatable("unboundtweaks.station_terminal.truncated",
                        snapshot.stations().size(), snapshot.totalStations())
                : text("subtitle");
        int maxSubWidth = Math.max(40, (right - 116) - titleX);
        graphics.drawString(font, TerminalUi.trim(font, subtitle, maxSubWidth), titleX, top + 25,
                snapshot.truncated() ? TerminalUi.WARN : TerminalUi.MUTED, false);
    }

    private void renderStationList(GuiGraphics graphics, int mouseX, int mouseY) {
        if (visible.isEmpty()) {
            Component empty = text(onlyMine ? "empty_mine" : "empty");
            int textX = listLeft + Math.max(0, (listWidth - font.width(empty)) / 2);
            int textY = listTop + 34;
            graphics.drawString(font, TerminalUi.trim(font, empty, listWidth - 8), textX, textY, TerminalUi.MUTED, false);
            return;
        }

        int start = page * rowsPerPage;
        int end = Math.min(visible.size(), start + rowsPerPage);
        for (int i = start; i < end; i++) {
            StationRow row = visible.get(i);
            int cardY = listTop + (i - start) * (CARD_HEIGHT + CARD_GAP);
            boolean selected = row.stationId().equals(selectedId);
            boolean hovered = mouseX >= listLeft && mouseX <= listLeft + listWidth
                    && mouseY >= cardY && mouseY <= cardY + CARD_HEIGHT;

            int stripeColor = row.isMember() ? THEME : row.status().color();
            TerminalUi.drawCardFrame(graphics, listLeft, cardY, listWidth, CARD_HEIGHT,
                    selected, hovered, THEME, stripeColor);

            Component statusComp = Component.translatable(row.status().translationKey());
            int pillW = TerminalUi.pillWidth(font, statusComp);
            int pillX = listLeft + listWidth - 5 - pillW;
            TerminalUi.drawPill(graphics, font, pillX, cardY + 2, statusComp, row.status().color());

            int cursorX = listLeft + 7;
            if (row.isMember()) {
                graphics.drawString(font, "★ ", cursorX, cardY + 3, THEME, false);
                cursorX += font.width("★ ");
            }
            Component slotTag = Component.literal("[")
                    .append(bodyDisplayName(row.bodyId()))
                    .append(Component.literal(" #" + (row.slot() + 1) + "] "));
            graphics.drawString(font, slotTag, cursorX, cardY + 3, TerminalUi.ACCENT, false);
            cursorX += font.width(slotTag);

            int maxNameWidth = Math.max(24, pillX - cursorX - 5);
            graphics.drawString(font, TerminalUi.trim(font, stationDisplayName(row), maxNameWidth),
                    cursorX, cardY + 3, row.isMember() ? THEME : TerminalUi.TEXT, false);

            String ownerDisplay = row.ownerName().isBlank() ? "?" : row.ownerName();
            Component line2 = Component.translatable(
                    "unboundtweaks.station_terminal.card_sub",
                    ownerDisplay, row.spaceX(), row.spaceY(), row.spaceZ()
            );
            if (row.leaseEnabled()) {
                Component leaseTag = StationLeaseManager.formatRemainingComponent(row.leaseRemainingMillis());
                int leaseColor = leaseColor(row.leaseRemainingMillis());
                int tagW = font.width(leaseTag);
                int tagX = listLeft + listWidth - 6 - tagW;
                graphics.drawString(font, leaseTag, tagX, cardY + 14, leaseColor, false);
                graphics.drawString(font, TerminalUi.trim(font, line2, Math.max(20, tagX - (listLeft + 7) - 4)),
                        listLeft + 7, cardY + 14, TerminalUi.MUTED, false);
            } else {
                graphics.drawString(font, TerminalUi.trim(font, line2, listWidth - 14),
                        listLeft + 7, cardY + 14, TerminalUi.MUTED, false);
            }
        }

        String pageLabel = (page + 1) + " / " + totalPages();
        int navY = bodyBottom - 16;
        graphics.drawString(font, pageLabel, listLeft + (listWidth - font.width(pageLabel)) / 2, navY, TerminalUi.MUTED, false);
    }

    private void renderDetailPanel(GuiGraphics graphics) {
        feedbackBoxVisible = false;
        StationRow row = findSelected();
        boolean compact = (bottom - top) < 292;
        int y = bodyTop + (compact ? 5 : 7);
        if (row == null) {
            graphics.drawString(font, text("select_hint"), detailLeft, y + 6, TerminalUi.MUTED, false);
            if (snapshot.viewerIsOp() && lastFeedback != null) {
                renderOpDiagnosticBox(graphics, y + 24, copyButtonsY - 4);
            }
            return;
        }

        // 顶部名称 + 状态胶囊
        Component statusComp = Component.translatable(row.status().translationKey());
        int pillW = TerminalUi.pillWidth(font, statusComp);
        int pillX = detailLeft + detailWidth - pillW;
        TerminalUi.drawPill(graphics, font, pillX, y - 1, statusComp, row.status().color());

        graphics.drawString(font, TerminalUi.trim(font, stationDisplayName(row), Math.max(30, pillX - detailLeft - 6)),
                detailLeft, y, row.isMember() ? THEME : TerminalUi.TEXT, false);
        y += compact ? 11 : 12;
        graphics.fill(detailLeft, y, detailLeft + detailWidth, y + 1, TerminalUi.withAlpha(THEME, 0x55));
        y += compact ? 3 : 4;

        int step = compact ? 10 : 11;
        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.id"), Component.literal(row.stationId()), TerminalUi.MUTED, false);
        y += step;

        Component ownerValue = Component.literal(row.ownerName().isBlank() ? "?" : row.ownerName());
        if (row.isOwner()) {
            ownerValue = ownerValue.copy().append(text("role.owner"));
        } else if (row.isMember()) {
            ownerValue = ownerValue.copy().append(text("role.member"));
        }
        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.owner"), ownerValue, row.isMember() ? THEME : TerminalUi.TEXT, true);
        y += step;

        Component bodyValue = bodyDisplayName(row.bodyId()).copy()
                .append(Component.translatable("unboundtweaks.station_terminal.slot_usage",
                        row.slot() + 1, row.bodySlotsUsed(), row.bodySlotsTotal()));
        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.body"), bodyValue, TerminalUi.TEXT, false);
        y += step;

        Component tierValue = Component.translatable(
                "unboundtweaks.station_terminal.scale_value",
                row.level(), row.moduleCount(), row.maxModules(), row.teamCount(), row.hangarCount()
        );
        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.scale"), tierValue, TerminalUi.TEXT, true);
        y += step;

        TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                text("detail.space_dim"), TerminalUi.dimensionDisplayName(row.spaceDimensionId()),
                TerminalUi.TEXT, false);
        y += step;

        if (row.leaseEnabled()) {
            Component leaseValue = StationLeaseManager.formatRemainingComponent(row.leaseRemainingMillis());
            TerminalUi.drawDetailRow(graphics, font, detailLeft, detailWidth, y,
                    text("detail.lease"), leaseValue, leaseColor(row.leaseRemainingMillis()), true);
            y += step;
        }
        y += compact ? 2 : 3;

        // 太空坐标卡片（青蓝）
        int boxH = compact ? 20 : 22;
        int line2Offset = compact ? 10 : 12;
        TerminalUi.drawInsetBox(graphics, detailLeft, y, detailWidth, boxH, TerminalUi.ACCENT);
        graphics.drawString(font, text("detail.space_coords"), detailLeft + 7, y + 2, TerminalUi.MUTED, false);
        String spaceCoords = "X " + row.spaceX() + "   Y " + row.spaceY() + "   Z " + row.spaceZ();
        graphics.drawString(font, TerminalUi.trim(font, Component.literal(spaceCoords), detailWidth - 14),
                detailLeft + 7, y + line2Offset, TerminalUi.ACCENT, false);
        y += boxH + (compact ? 2 : 3);

        // 地面发射器信息卡片（仅站主、团队成员与 OP 可见）
        if (!row.emitterVisible()) {
            TerminalUi.drawInsetBox(graphics, detailLeft, y, detailWidth, boxH, TerminalUi.PRIVATE_HINT);
            graphics.drawString(font, text("detail.emitter"), detailLeft + 7, y + 2, TerminalUi.MUTED, false);
            graphics.drawString(font, TerminalUi.trim(font, text("emitter.hidden"), detailWidth - 14),
                    detailLeft + 7, y + line2Offset, TerminalUi.PRIVATE_HINT, false);
        } else if (!row.hasEmitter()) {
            TerminalUi.drawInsetBox(graphics, detailLeft, y, detailWidth, boxH, TerminalUi.BORDER);
            graphics.drawString(font, text("detail.emitter"), detailLeft + 7, y + 2, TerminalUi.MUTED, false);
            graphics.drawString(font, TerminalUi.trim(font, text("emitter.none"), detailWidth - 14),
                    detailLeft + 7, y + line2Offset, TerminalUi.MUTED, false);
        } else {
            TerminalUi.drawInsetBox(graphics, detailLeft, y, detailWidth, boxH, THEME);
            Component emitterDim = TerminalUi.dimensionDisplayName(row.emitterDimensionId());
            if (snapshot.viewerIsOp() && !row.isMember()) {
                emitterDim = emitterDim.copy().append(text("emitter.op_tag"));
            }
            graphics.drawString(font, text("detail.emitter"), detailLeft + 7, y + 2, TerminalUi.MUTED, false);
            int dimX = detailLeft + 7 + font.width(text("detail.emitter")) + 2;
            graphics.drawString(font, TerminalUi.trim(font, emitterDim, Math.max(20, detailLeft + detailWidth - 7 - dimX)),
                    dimX, y + 2, THEME, false);

            String emitterCoords = "X " + row.emitterX() + "   Y " + row.emitterY() + "   Z " + row.emitterZ();
            graphics.drawString(font, TerminalUi.trim(font, Component.literal(emitterCoords), detailWidth - 14),
                    detailLeft + 7, y + line2Offset, THEME, false);
        }
        y += boxH + (compact ? 3 : 4);

        // OP 远程删除确认提示框 / 校验结果诊断框
        if (snapshot.viewerIsOp()) {
            int maxY = copyButtonsY - 3;
            if (confirmingDeleteId != null && confirmingDeleteId.equals(row.stationId()) && deletingStationId == null) {
                renderOpConfirmBox(graphics, row, y, maxY);
            } else if (lastFeedback != null) {
                renderOpDiagnosticBox(graphics, y, maxY);
            }
        }
    }

    private void renderOpConfirmBox(GuiGraphics graphics, StationRow row, int topY, int maxY) {
        int availableH = maxY - topY;
        if (availableH < 18) {
            return;
        }
        int boxH = Math.min(availableH, 42);
        TerminalUi.drawInsetBox(graphics, detailLeft, topY, detailWidth, boxH, TerminalUi.DANGER);
        Component line1 = Component.translatable("unboundtweaks.station_terminal.delete.confirm_title",
                stationDisplayName(row));
        graphics.drawString(font, TerminalUi.trim(font, line1, detailWidth - 14),
                detailLeft + 7, topY + 3, TerminalUi.DANGER, false);
        if (boxH >= 25) {
            graphics.drawString(font, TerminalUi.trim(font, text("delete.confirm_desc1"), detailWidth - 14),
                    detailLeft + 7, topY + 14, TerminalUi.TEXT, false);
        }
        if (boxH >= 36) {
            graphics.drawString(font, TerminalUi.trim(font, text("delete.confirm_desc2"), detailWidth - 14),
                    detailLeft + 7, topY + 25, TerminalUi.MUTED, false);
        }
    }

    private void renderOpDiagnosticBox(GuiGraphics graphics, int topY, int maxY) {
        int availableH = maxY - topY;
        if (availableH < 16 || lastFeedback == null) {
            return;
        }
        int accent = switch (lastFeedback.phase()) {
            case STARTED, WARNINGS -> TerminalUi.WARN;
            case SUCCEEDED -> TerminalUi.GOOD;
            case BLOCKED, FAILED -> TerminalUi.DANGER;
        };

        int textWidth = Math.max(40, detailWidth - 14);
        int lineStep = 10;
        int maxTotalLines = Math.max(1, (availableH - 6) / lineStep);

        record StyledLine(FormattedCharSequence text, int color) {}
        List<StyledLine> allLines = new ArrayList<>();
        for (FormattedCharSequence line : font.split(lastFeedback.summary(), textWidth)) {
            allLines.add(new StyledLine(line, accent));
        }
        for (Component reason : lastFeedback.reasons()) {
            Component bullet = Component.translatable("unboundtweaks.station_delete.reason_line", reason);
            for (FormattedCharSequence line : font.split(bullet, textWidth)) {
                allLines.add(new StyledLine(line, TerminalUi.TEXT));
            }
        }

        int shownLines = Math.min(maxTotalLines, allLines.size());
        int boxH = Math.min(availableH, Math.max(16, 6 + shownLines * lineStep));

        feedbackBoxX = detailLeft;
        feedbackBoxY = topY;
        feedbackBoxW = detailWidth;
        feedbackBoxH = boxH;
        feedbackBoxVisible = true;

        TerminalUi.drawInsetBox(graphics, feedbackBoxX, feedbackBoxY, feedbackBoxW, feedbackBoxH, accent);
        int lineY = topY + 3;
        boolean overflowed = allLines.size() > shownLines;
        for (int i = 0; i < shownLines; i++) {
            if (overflowed && i == shownLines - 1 && !lastFeedback.reasons().isEmpty()) {
                Component more = Component.translatable("unboundtweaks.station_terminal.delete.more_reasons",
                        lastFeedback.reasons().size());
                graphics.drawString(font, TerminalUi.trim(font, more, textWidth),
                        detailLeft + 7, lineY, TerminalUi.WARN, false);
            } else {
                StyledLine styled = allLines.get(i);
                graphics.drawString(font, styled.text(), detailLeft + 7, lineY, styled.color(), false);
            }
            lineY += lineStep;
        }
    }

    private void renderWarningModal(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        DeleteFeedback modal = this.warningModal;
        if (modal == null) {
            return;
        }
        if (modalConfirmButton == null || modalCancelButton == null) {
            layoutWarningModal();
        }

        graphics.pose().pushPose();
        // 抬高 Z 层级，确保遮罩、弹窗框与按钮完整覆盖主界面与顶部 3D 物品图标。
        graphics.pose().translate(0.0F, 0.0F, 300.0F);

        // 全屏深空暗化遮罩
        graphics.fill(0, 0, width, height, 0xb403070e);

        int x0 = modalLeft;
        int y0 = modalTop;
        int x1 = modalLeft + modalWidth;
        int y1 = modalTop + modalHeight;

        // 弹窗投影与主面板
        graphics.fill(x0 - 4, y0 - 4, x1 + 4, y1 + 4, TerminalUi.SHADOW_OUTER);
        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 0xdd04080f);
        graphics.fillGradient(x0, y0, x1, y1, TerminalUi.BG_PANEL_TOP, TerminalUi.BG_PANEL_BOTTOM);
        graphics.fillGradient(x0 + 1, y0 + 1, x1 - 1, y0 + 24, TerminalUi.BG_HEADER_TOP, TerminalUi.BG_HEADER_BOTTOM);
        graphics.fill(x0 + 1, y0 + 1, x1 - 1, y0 + 3, TerminalUi.withAlpha(TerminalUi.WARN, 0xd8));
        graphics.fill(x0 + 1, y0 + 24, x1 - 1, y0 + 25, TerminalUi.withAlpha(TerminalUi.WARN, 0x77));
        graphics.renderOutline(x0, y0, modalWidth, modalHeight, TerminalUi.withAlpha(TerminalUi.WARN, 0xc0));

        // 四角琥珀警告角标
        int corner = 8;
        int bright = TerminalUi.withAlpha(TerminalUi.WARN, 0xf0);
        graphics.fill(x0, y0, x0 + corner, y0 + 1, bright);
        graphics.fill(x0, y0, x0 + 1, y0 + corner, bright);
        graphics.fill(x1 - corner, y0, x1, y0 + 1, bright);
        graphics.fill(x1 - 1, y0, x1, y0 + corner, bright);
        graphics.fill(x0, y1 - 1, x0 + corner, y1, bright);
        graphics.fill(x0, y1 - corner, x0 + 1, y1, bright);
        graphics.fill(x1 - corner, y1 - 1, x1, y1, bright);
        graphics.fill(x1 - 1, y1 - corner, x1, y1, bright);

        // 标题栏
        int contentX = x0 + 12;
        int contentW = modalWidth - 24;
        graphics.drawString(font, TerminalUi.trim(font, text("delete.warning_title"), contentW),
                contentX, y0 + 9, TerminalUi.WARN, false);

        int y = y0 + 30;
        List<FormattedCharSequence> summaryLines = font.split(modal.summary(), contentW);
        int maxSummaryLines = Math.min(2, summaryLines.size());
        for (int i = 0; i < maxSummaryLines; i++) {
            graphics.drawString(font, summaryLines.get(i), contentX, y, TerminalUi.TEXT, false);
            y += 10;
        }
        List<FormattedCharSequence> subLines = font.split(text("delete.warning_subtitle"), contentW);
        for (int i = 0; i < Math.min(2, subLines.size()); i++) {
            graphics.drawString(font, subLines.get(i), contentX, y, TerminalUi.MUTED, false);
            y += 10;
        }
        y += 3;

        // 底部警示说明（先计算高度，给中间警告原因列表框腾出最大空间）
        List<FormattedCharSequence> noteLines = font.split(text("delete.warning_note"), contentW);
        int noteCount = Math.min(2, noteLines.size());
        int buttonsY = y1 - 25;
        int noteTopY = buttonsY - 5 - noteCount * 10;

        // 中间可滚动警告原因列表框
        int listX = contentX;
        int listY = y;
        int listW = contentW;
        int listH = Math.max(28, noteTopY - 5 - listY);
        TerminalUi.drawInsetBox(graphics, listX, listY, listW, listH, TerminalUi.WARN);

        List<FormattedCharSequence> reasonLines = new ArrayList<>();
        int reasonWrapW = Math.max(60, listW - 18);
        for (Component reason : modal.reasons()) {
            Component bullet = Component.translatable("unboundtweaks.station_delete.reason_line", reason);
            reasonLines.addAll(font.split(bullet, reasonWrapW));
        }

        int lineStep = 10;
        int contentH = reasonLines.size() * lineStep + 6;
        int innerH = Math.max(10, listH - 4);
        warningModalMaxScroll = Math.max(0, contentH - innerH);
        warningModalScroll = Math.clamp(warningModalScroll, 0, warningModalMaxScroll);

        graphics.enableScissor(listX + 4, listY + 2, listX + listW - 4, listY + listH - 2);
        int lineY = listY + 4 - warningModalScroll;
        for (FormattedCharSequence line : reasonLines) {
            if (lineY + lineStep >= listY && lineY <= listY + listH) {
                graphics.drawString(font, line, listX + 7, lineY, TerminalUi.TEXT, false);
            }
            lineY += lineStep;
        }
        graphics.disableScissor();

        if (warningModalMaxScroll > 0) {
            int trackX = listX + listW - 5;
            int trackTop = listY + 3;
            int trackH = Math.max(8, listH - 6);
            graphics.fill(trackX, trackTop, trackX + 2, trackTop + trackH, 0x44ffffff);
            int thumbH = Math.max(12, trackH * innerH / Math.max(innerH, contentH));
            int thumbY = trackTop + (trackH - thumbH) * warningModalScroll / warningModalMaxScroll;
            graphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, TerminalUi.withAlpha(TerminalUi.WARN, 0xd8));
        }

        // 底部警示说明
        int ny = noteTopY;
        for (int i = 0; i < noteCount; i++) {
            graphics.drawString(font, noteLines.get(i), contentX, ny, TerminalUi.DANGER, false);
            ny += 10;
        }

        // 底部按钮：确认删除 / 取消
        modalConfirmButton.render(graphics, mouseX, mouseY, partialTick);
        modalCancelButton.render(graphics, mouseX, mouseY, partialTick);

        graphics.pose().popPose();
    }

    private void renderFeedbackTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        boolean overBox = feedbackBoxVisible && lastFeedback != null
                && mouseX >= feedbackBoxX && mouseX <= feedbackBoxX + feedbackBoxW
                && mouseY >= feedbackBoxY && mouseY <= feedbackBoxY + feedbackBoxH;
        boolean overFooter = footerMsgW > 0
                && (footerShowsFeedback || footerMsgTruncated)
                && mouseX >= footerMsgX && mouseX <= footerMsgX + footerMsgW
                && mouseY >= footerMsgY && mouseY <= footerMsgY + footerMsgH;
        if (!overBox && !overFooter) {
            return;
        }

        int maxTooltipWidth = Math.max(180, Math.min(340, width - 32));
        List<FormattedCharSequence> wrapped = new ArrayList<>();
        if ((overBox || footerShowsFeedback) && lastFeedback != null) {
            int accent = switch (lastFeedback.phase()) {
                case STARTED, WARNINGS -> TerminalUi.WARN;
                case SUCCEEDED -> TerminalUi.GOOD;
                case BLOCKED, FAILED -> TerminalUi.DANGER;
            };
            wrapped.addAll(font.split(lastFeedback.summary().copy().withColor(accent), maxTooltipWidth));
            for (Component reason : lastFeedback.reasons()) {
                wrapped.addAll(font.split(
                        Component.translatable("unboundtweaks.station_delete.reason_line", reason),
                        maxTooltipWidth));
            }
        } else if (!footerMessage.getString().isEmpty()) {
            wrapped.addAll(font.split(footerMessage, maxTooltipWidth));
        }
        if (!wrapped.isEmpty()) {
            graphics.renderTooltip(font, wrapped, mouseX, mouseY);
        }
    }

    private void renderFooter(GuiGraphics graphics) {
        footerMsgW = 0;
        footerMsgH = 0;
        footerMsgTruncated = false;
        if (footerMessage.getString().isEmpty()) {
            return;
        }
        int x = left + 12;
        int buttonsLeft = (renewButton != null && renewButton.visible)
                ? renewButton.getX() - 8
                : (refreshButton != null ? refreshButton.getX() - 8 : right - 148);
        int maxWidth = Math.max(40, buttonsLeft - x);
        List<FormattedCharSequence> lines = font.split(footerMessage, maxWidth);
        if (lines.size() <= 1) {
            int y = bottom - 18;
            graphics.drawString(font, footerMessage, x, y, footerMessageColor, false);
            footerMsgX = x;
            footerMsgY = y - 2;
            footerMsgW = Math.min(maxWidth, font.width(footerMessage)) + 4;
            footerMsgH = 13;
            return;
        }

        int y1 = bodyBottom + 4;
        int y2 = bodyBottom + 14;
        graphics.drawString(font, lines.get(0), x, y1, footerMessageColor, false);
        if (lines.size() == 2) {
            graphics.drawString(font, lines.get(1), x, y2, footerMessageColor, false);
        } else {
            footerMsgTruncated = true;
            String raw = footerMessage.getString();
            int firstLineLen = font.plainSubstrByWidth(raw, maxWidth).length();
            String rest = raw.substring(Math.min(firstLineLen, raw.length())).trim();
            graphics.drawString(font, TerminalUi.trim(font, Component.literal(rest), maxWidth),
                    x, y2, footerMessageColor, false);
        }
        footerMsgX = x;
        footerMsgY = y1 - 1;
        footerMsgW = maxWidth;
        footerMsgH = 22;
    }

    private static int leaseColor(long remainingMillis) {
        if (remainingMillis <= StationLeaseManager.MILLIS_PER_HOUR) {
            return TerminalUi.DANGER;
        }
        if (remainingMillis <= 24L * StationLeaseManager.MILLIS_PER_HOUR) {
            return TerminalUi.WARN;
        }
        return TerminalUi.GOOD;
    }

    private static Component stationDisplayName(StationRow row) {
        if (!row.title().isBlank()) {
            return Component.literal(row.title());
        }
        if (!row.stationId().isBlank()) {
            return Component.translatable(Station.key(row.stationId()));
        }
        return Component.literal("?");
    }

    private static Component bodyDisplayName(String bodyId) {
        SpaceMap.Body body = SpaceMap.byId(bodyId);
        if (body != null) {
            return SpaceMap.name(body);
        }
        return Component.literal(bodyId.isBlank() ? "?" : bodyId);
    }

    private static Component text(String suffix) {
        return Component.translatable("unboundtweaks.station_terminal." + suffix);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
