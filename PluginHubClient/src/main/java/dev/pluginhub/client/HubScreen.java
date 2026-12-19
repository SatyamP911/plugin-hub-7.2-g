package dev.pluginhub.client;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PluginHub v2 — Redesigned dashboard layout:
 * - Centered top navigation bar (no left sidebar!)
 * - 2-column responsive plugin card grid with live search & hover elevation
 * - Built-in Theme drawer/tab with 5 distinct palettes, layout toggle (Grid / List),
 *   card density, accent trim, and badge toggles.
 * - Uses real vanilla Buttons for focus/sounds/hit-testing while drawing sleek custom cards.
 */
final class HubScreen extends Screen {
    private static final int HEADER_H = 44;
    private static final int TOOLBAR_H = 34;
    private static final int FOOTER_H = 24;
    private static final int PAD = 16;
    private static final int GAP = 8;
    private static final int BTN_W = 68;
    private static final int POPUP_W = 340, POPUP_H = 168;

    private static final String[] SORT_IDS = {"relevance", "downloads", "follows", "newest", "updated"};
    private static final String[] SORT_NAMES = {"Relevance", "Downloads", "Follows", "Newest", "Updated"};

    // ---- Customizable Theme Presets ----
    private enum ThemePreset {
        OBSIDIAN("Obsidian",
                0xEC0C0E14, 0xFF131620, 0xFF1A1E2B, 0xFF23293A,
                0xFF2F374D, 0xFF8B5CF6, 0xFFF4F6FA, 0xFF94A0B8,
                0xFF34D399, 0xFFF87171, 0xFFFBBF24, 0xFFE6B35A),
        CYAN_SLATE("Cyber",
                0xEC091118, 0xFF0E1A26, 0xFF132434, 0xFF1A3147,
                0xFF254563, 0xFF22D3EE, 0xFFF0FAFF, 0xFF8FB0C9,
                0xFF2DD4BF, 0xFFFB7185, 0xFFFACC15, 0xFFE6B35A),
        EMERALD("Emerald",
                0xEC0A130F, 0xFF101F18, 0xFF162B22, 0xFF1F3B2F,
                0xFF2B5241, 0xFF10B981, 0xFFF2FBF7, 0xFF8FB3A2,
                0xFF4ADE80, 0xFFF87171, 0xFFFBBF24, 0xFFD9B26B),
        CRIMSON("Crimson",
                0xEC160B0E, 0xFF211015, 0xFF2C161D, 0xFF3B1E27,
                0xFF522A36, 0xFFFF4D6D, 0xFFFFF2F4, 0xFFBFA0A6,
                0xFF4ADE80, 0xFFFF5C5C, 0xFFFFC857, 0xFFE6B566),
        AMETHYST("Amethyst",
                0xF0120D18, 0xFF191220, 0xFF22182D, 0xFF2E213C,
                0xFF423057, 0xFFB27CFF, 0xFFFFFFFF, 0xFF9C90AA,
                0xFF55E08A, 0xFFFF6B6B, 0xFFFFD166, 0xFFD9B26B);

        final String name;
        final int bg, surface, card, cardHover, border, accent, text, sub, green, red, yellow, untagged;

        ThemePreset(String name, int bg, int surface, int card, int cardHover,
                    int border, int accent, int text, int sub,
                    int green, int red, int yellow, int untagged) {
            this.name = name;
            this.bg = bg;
            this.surface = surface;
            this.card = card;
            this.cardHover = cardHover;
            this.border = border;
            this.accent = accent;
            this.text = text;
            this.sub = sub;
            this.green = green;
            this.red = red;
            this.yellow = yellow;
            this.untagged = untagged;
        }
    }

    private enum Tab { SEARCH, INSTALLED, THEME }
    private static Tab tab = Tab.SEARCH;
    private static int sortIdx = 0;
    private static boolean gridView = true;

    private final String initialQuery;
    private String query;
    private EditBox field;
    private Button searchTab, installedTab, themeTab, addFromPc, sortBtn, viewBtn, restartBanner;
    private Button popupRestart, popupLater;
    private Button presetBtn, layoutBtn, densityBtn, borderBtn, badgeBtn;
    private final List<Button> pool = new ArrayList<>();
    private double scroll = 0;
    private long lastEdit = 0;
    private boolean dirty = false;
    private String lastQuery = null;
    private String confirmSlug = null;
    private long confirmUntil = 0;

    HubScreen(String query) {
        super(Component.literal("PluginHub"));
        this.initialQuery = query == null ? "" : query;
        this.query = this.initialQuery;
    }

    private ThemePreset theme() {
        int idx = Math.max(0, Math.min(HubState.themeIdx, ThemePreset.values().length - 1));
        return ThemePreset.values()[idx];
    }

    private int cols() {
        if (!gridView) return 1;
        return this.width >= 520 ? 2 : 1;
    }

    private int cardH() {
        if (gridView) return HubState.compactMode ? 48 : 56;
        return HubState.compactMode ? 30 : 38;
    }

    private int contentLeft() { return PAD; }
    private int contentRight() { return this.width - PAD; }
    private int contentWidth() { return contentRight() - contentLeft(); }
    private int listTop() { return tab == Tab.SEARCH ? HEADER_H + TOOLBAR_H + 6 : HEADER_H + 10; }
    private int listBottom() { return this.height - FOOTER_H - 6; }

    private int cardW() {
        int c = cols();
        return (contentWidth() - GAP * (c - 1)) / c;
    }

    private int rowCount() {
        if (tab == Tab.SEARCH) return HubState.hits.size();
        if (tab == Tab.INSTALLED) return HubState.plugins.size();
        return 0;
    }

    private int totalRows() {
        int c = cols();
        return (rowCount() + c - 1) / c;
    }

    private double maxScroll() {
        int totalH = totalRows() * (cardH() + GAP);
        return Math.max(0, totalH - (listBottom() - listTop()));
    }

    private int cardX(int idx) {
        return contentLeft() + (idx % cols()) * (cardW() + GAP);
    }

    private int cardY(int idx) {
        return listTop() + (idx / cols()) * (cardH() + GAP) - (int) scroll;
    }

    @Override
    protected void init() {
        pool.clear();

        // Top Navigation Bar (Centered Tabs + Right Upload Action)
        int tabW = 74;
        int navTotalW = tabW * 3 + 8;
        int navX = Math.max(125, (this.width - navTotalW) / 2);
        searchTab = addRenderableWidget(Button.builder(Component.literal("Discover"), b -> {
            tab = Tab.SEARCH;
            scroll = 0;
            confirmSlug = null;
        }).bounds(navX, 12, tabW, 20).build());

        installedTab = addRenderableWidget(Button.builder(Component.literal("Installed"), b -> {
            tab = Tab.INSTALLED;
            scroll = 0;
            confirmSlug = null;
            Net.send(Net.msg("list"));
        }).bounds(navX + tabW + 4, 12, tabW, 20).build());

        themeTab = addRenderableWidget(Button.builder(Component.literal("Theme"), b -> {
            tab = Tab.THEME;
            scroll = 0;
            confirmSlug = null;
        }).bounds(navX + (tabW + 4) * 2, 12, tabW, 20).build());

        addFromPc = addRenderableWidget(Button.builder(Component.literal("+ Upload"), b -> pickFile())
                .bounds(this.width - PAD - 72, 12, 72, 20).build());

        restartBanner = addRenderableWidget(Button.builder(Component.literal("Restart"), b ->
                HubState.popup = true)
                .bounds(this.width - PAD - 148, 12, 72, 20).build());

        // Search Toolbar (Full-width search + Sort + Grid/List toggle)
        int tbY = HEADER_H + 8;
        int viewW = 46;
        int sortW = 92;
        int fieldW = Math.max(100, contentWidth() - sortW - viewW - 12);

        field = new EditBox(this.font, contentLeft(), tbY, fieldW, 20, Component.literal("Search"));
        field.setHint(Component.literal("Search Modrinth plugins..."));
        field.setMaxLength(64);
        field.setValue(query);
        field.setResponder(s -> {
            query = s;
            dirty = true;
            lastEdit = System.currentTimeMillis();
            scroll = 0;
        });
        addRenderableWidget(field);

        sortBtn = addRenderableWidget(Button.builder(Component.literal("Sort: " + SORT_NAMES[sortIdx]), b -> {
            sortIdx = (sortIdx + 1) % SORT_IDS.length;
            b.setMessage(Component.literal("Sort: " + SORT_NAMES[sortIdx]));
            scroll = 0;
            runSearch();
        }).bounds(contentLeft() + fieldW + 6, tbY, sortW, 20).build());

        viewBtn = addRenderableWidget(Button.builder(Component.literal(gridView ? "Grid" : "List"), b -> {
            gridView = !gridView;
            b.setMessage(Component.literal(gridView ? "Grid" : "List"));
            scroll = 0;
        }).bounds(contentRight() - viewW, tbY, viewW, 20).build());

        // Theme Customizer Controls
        int tx = contentLeft() + 18;
        int ty = listTop() + 42;
        int tw = Math.min(200, Math.max(140, contentWidth() / 2 - 24));
        presetBtn = addRenderableWidget(Button.builder(Component.literal("Palette: " + theme().name), b -> {
            HubState.themeIdx = (HubState.themeIdx + 1) % ThemePreset.values().length;
            b.setMessage(Component.literal("Palette: " + theme().name));
        }).bounds(tx, ty, tw, 20).build());

        layoutBtn = addRenderableWidget(Button.builder(Component.literal("View: " + (gridView ? "2-Col Grid" : "1-Col List")), b -> {
            gridView = !gridView;
            b.setMessage(Component.literal("View: " + (gridView ? "2-Col Grid" : "1-Col List")));
            viewBtn.setMessage(Component.literal(gridView ? "Grid" : "List"));
            scroll = 0;
        }).bounds(tx, ty + 28, tw, 20).build());

        densityBtn = addRenderableWidget(Button.builder(Component.literal("Density: " + (HubState.compactMode ? "Compact" : "Cozy")), b -> {
            HubState.compactMode = !HubState.compactMode;
            b.setMessage(Component.literal("Density: " + (HubState.compactMode ? "Compact" : "Cozy")));
            scroll = 0;
        }).bounds(tx, ty + 56, tw, 20).build());

        borderBtn = addRenderableWidget(Button.builder(Component.literal("Accent Trim: " + (HubState.accentBorders ? "ON" : "OFF")), b -> {
            HubState.accentBorders = !HubState.accentBorders;
            b.setMessage(Component.literal("Accent Trim: " + (HubState.accentBorders ? "ON" : "OFF")));
        }).bounds(tx, ty + 84, tw, 20).build());

        badgeBtn = addRenderableWidget(Button.builder(Component.literal("Status Pills: " + (HubState.showBadges ? "ON" : "OFF")), b -> {
            HubState.showBadges = !HubState.showBadges;
            b.setMessage(Component.literal("Status Pills: " + (HubState.showBadges ? "ON" : "OFF")));
        }).bounds(tx, ty + 112, tw, 20).build());

        // Restart Popup Buttons
        int bx = (this.width - POPUP_W) / 2, by = (this.height - POPUP_H) / 2;
        popupRestart = addRenderableWidget(Button.builder(Component.literal("Restart server"), b -> {
            Net.send(Net.msg("restart"));
            HubState.popup = false;
            HubState.setStatus("info", "Asking the server to restart...");
        }).bounds(bx + 16, by + POPUP_H - 32, 140, 20).build());

        popupLater = addRenderableWidget(Button.builder(Component.literal("Later"), b ->
                HubState.popup = false)
                .bounds(bx + POPUP_W - 16 - 140, by + POPUP_H - 32, 140, 20).build());

        // Button pool sized for worst-case visible cards (compact 2-col grid)
        int maxVisible = ((listBottom() - listTop()) / 30 + 3) * 2;
        for (int i = 0; i < maxVisible; i++) {
            final int slot = i;
            Button b = Button.builder(Component.literal(""), x -> onSlot(slot)).bounds(0, 0, BTN_W, 20).build();
            b.visible = false;
            pool.add(addRenderableWidget(b));
        }

        dirty = false;
        if (HubState.hits.isEmpty() || !initialQuery.isEmpty()) runSearch();
        Net.send(Net.msg("hello"));
    }

    private void runSearch() {
        String q = query.trim();
        lastQuery = q;
        HubState.searching = true;
        JsonObject o = Net.msg("search");
        o.addProperty("q", q);
        o.addProperty("sort", SORT_IDS[sortIdx]);
        Net.send(o);
        dirty = false;
    }

    private void pickFile() {
        if (Uploader.active()) {
            HubState.setStatus("info", "An upload is already running.");
            return;
        }
        FilePicker.Result r = FilePicker.pickJar();
        if (r.unavailable()) {
            HubState.setStatus("info", "No file dialog available. Drag a .jar file into this window instead.");
        } else if (r.path() != null) {
            startUpload(r.path());
        }
    }

    private void startUpload(Path file) {
        try {
            Uploader.begin(file);
        } catch (IOException e) {
            HubState.setStatus("error", e.getMessage());
        }
    }

    public void onFilesDrop(List<Path> paths) {
        for (Path p : paths) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                startUpload(p);
                return;
            }
        }
        HubState.setStatus("error", "Only .jar plugin files can be added.");
    }

    @Override
    public void tick() {
        super.tick();
        long now = System.currentTimeMillis();
        if (dirty && tab == Tab.SEARCH && now - lastEdit > 450) runSearch();
        if (confirmSlug != null && now > confirmUntil) confirmSlug = null;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) { }

    private int firstVisibleIndex() {
        int row = Math.max(0, (int) (scroll / (cardH() + GAP)));
        return row * cols();
    }

    private void onSlot(int slot) {
        int idx = firstVisibleIndex() + slot;
        if (idx < 0 || idx >= rowCount()) return;

        if (tab == Tab.SEARCH) {
            HubState.Hit h = HubState.hits.get(idx);
            if (isInstalled(h)) return;
            if (h.slug().equals(confirmSlug)) {
                JsonObject o = Net.msg("install");
                o.addProperty("slug", h.slug());
                Net.send(o);
                HubState.setStatus("info", "Installing " + h.title() + "...");
                confirmSlug = null;
            } else {
                confirmSlug = h.slug();
                confirmUntil = System.currentTimeMillis() + 6000;
                HubState.setStatus("info", "Click Confirm? to install " + h.title() + ". Plugins have full server access.");
            }
        } else if (tab == Tab.INSTALLED) {
            HubState.Plug p = HubState.plugins.get(idx);
            if (p.self()) return;
            JsonObject o = Net.msg("toggle");
            o.addProperty("name", p.name());
            o.addProperty("enable", !p.enabled());
            Net.send(o);
        }
    }

    private void syncCards() {
        int first = firstVisibleIndex();
        int cw = cardW();
        int ch = cardH();
        for (int slot = 0; slot < pool.size(); slot++) {
            Button b = pool.get(slot);
            int idx = first + slot;
            int y = cardY(idx);
            boolean inside = tab != Tab.THEME && idx < rowCount()
                    && y + 8 >= listTop() && y + ch - 8 <= listBottom();
            b.visible = inside;
            if (!inside) {
                b.active = false;
                continue;
            }
            int x = cardX(idx);
            b.setX(x + cw - BTN_W - 8);
            b.setY(gridView ? (y + ch - 26) : (y + (ch - 20) / 2));

            if (tab == Tab.SEARCH) {
                HubState.Hit h = HubState.hits.get(idx);
                if (isInstalled(h)) {
                    b.setMessage(Component.literal("Added"));
                    b.active = false;
                } else if (h.slug().equals(confirmSlug)) {
                    b.setMessage(Component.literal("Confirm?"));
                    b.active = true;
                } else {
                    b.setMessage(Component.literal("Install"));
                    b.active = !Uploader.active();
                }
            } else if (tab == Tab.INSTALLED) {
                HubState.Plug p = HubState.plugins.get(idx);
                if (p.self()) {
                    b.visible = false;
                } else {
                    b.setMessage(Component.literal(p.enabled() ? "Disable" : "Enable"));
                    b.active = true;
                }
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == Tab.THEME) return false;
        scroll = Math.max(0, Math.min(maxScroll(), scroll - scrollY * 22));
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        ThemePreset th = theme();
        scroll = Math.max(0, Math.min(scroll, maxScroll()));

        // Backdrop
        g.fill(0, 0, this.width, this.height, th.bg);

        // Top Header Bar
        g.fill(0, 0, this.width, HEADER_H, th.surface);
        g.fill(0, 0, this.width, 2, th.accent);
        g.fill(0, HEADER_H, this.width, HEADER_H + 1, th.border);

        // Logo Brand Mark (Top Left)
        g.fill(PAD, 12, PAD + 4, 32, th.accent);
        g.text(this.font, "PluginHub", PAD + 10, 12, th.text, true);
        g.text(this.font, "MC " + (HubState.mc.isEmpty() ? "?" : HubState.mc), PAD + 10, 23, th.sub, false);

        // Active tab underline pill in top header
        Button activeTab = tab == Tab.SEARCH ? searchTab : (tab == Tab.INSTALLED ? installedTab : themeTab);
        g.fill(activeTab.getX(), 34, activeTab.getX() + activeTab.getWidth(), 36, th.accent);

        boolean modal = HubState.popup && !HubState.pending.isEmpty();
        searchTab.active = tab != Tab.SEARCH;
        installedTab.active = tab != Tab.INSTALLED;
        themeTab.active = tab != Tab.THEME;
        addFromPc.active = !Uploader.active();

        searchTab.visible = installedTab.visible = themeTab.visible = addFromPc.visible = !modal;
        restartBanner.visible = !HubState.pending.isEmpty() && !modal;
        restartBanner.setMessage(Component.literal("Restart(" + HubState.pending.size() + ")"));

        boolean showSearch = tab == Tab.SEARCH && !modal;
        field.visible = showSearch;
        sortBtn.visible = showSearch;
        viewBtn.visible = showSearch;

        boolean showTheme = tab == Tab.THEME && !modal;
        presetBtn.visible = layoutBtn.visible = densityBtn.visible = borderBtn.visible = badgeBtn.visible = showTheme;

        popupRestart.visible = popupLater.visible = modal;

        syncCards();
        if (modal) for (Button b : pool) b.visible = false;

        // Scrolled Card Area
        g.enableScissor(contentLeft(), listTop(), contentRight(), listBottom());
        if (tab == Tab.SEARCH) drawHits(g, mx, my, th);
        else if (tab == Tab.INSTALLED) drawInstalled(g, mx, my, th);
        else drawThemePanel(g, th);
        g.disableScissor();

        if (modal) drawPopup(g, th);
        super.extractRenderState(g, mx, my, delta);
        drawFooter(g, th);
    }

    private void drawHits(GuiGraphicsExtractor g, int mx, int my, ThemePreset th) {
        List<HubState.Hit> hits = HubState.hits;
        if (hits.isEmpty()) {
            String msg = HubState.searching ? "Searching Modrinth..."
                    : (!HubState.error.isEmpty() ? HubState.error : "No plugins matched. Try another keyword.");
            g.text(this.font, trim(msg, contentWidth() - 12), contentLeft() + 4, listTop() + 12,
                    HubState.error.isEmpty() ? th.sub : th.red, false);
            return;
        }

        int cw = cardW();
        int ch = cardH();
        for (int i = 0; i < hits.size(); i++) {
            int x = cardX(i);
            int y = cardY(i);
            if (y + ch < listTop() || y > listBottom()) continue;

            HubState.Hit h = hits.get(i);
            boolean hovered = mx >= x && mx <= x + cw && my >= y && my <= y + ch;
            int stateCol = h.tagged() ? th.accent : th.untagged;
            drawCardShell(g, x, y, cw, ch, h.title(), hovered, stateCol, th);

            int iconSize = gridView ? 24 : 20;
            int tx = x + 10 + iconSize + 8;
            int maxTextW = gridView ? (cw - (tx - x) - 8) : (cw - (tx - x) - BTN_W - 14);

            g.text(this.font, trim(h.title(), maxTextW), tx, y + 7, th.text, false);

            if (gridView) {
                g.text(this.font, trim(h.desc(), maxTextW), tx, y + 18, th.sub, false);
                String meta = compact(h.downloads()) + " dl • " + h.author();
                g.text(this.font, trim(meta, cw - BTN_W - 22), x + 10, y + ch - 18,
                        h.tagged() ? th.sub : th.untagged, false);
                if (HubState.showBadges && !h.tagged()) {
                    drawPill(g, x + 10, y + ch - 30, "Untagged", th.untagged, th.bg);
                }
            } else {
                String sub = "by " + h.author() + " • " + compact(h.downloads()) + " downloads • " + h.desc();
                g.text(this.font, trim(sub, maxTextW), tx, y + 19, h.tagged() ? th.sub : th.untagged, false);
            }
        }
    }

    private void drawInstalled(GuiGraphicsExtractor g, int mx, int my, ThemePreset th) {
        List<HubState.Plug> ps = HubState.plugins;
        if (ps.isEmpty()) {
            g.text(this.font, "Loading server plugins...", contentLeft() + 4, listTop() + 12, th.sub, false);
            return;
        }

        int cw = cardW();
        int ch = cardH();
        for (int i = 0; i < ps.size(); i++) {
            int x = cardX(i);
            int y = cardY(i);
            if (y + ch < listTop() || y > listBottom()) continue;

            HubState.Plug p = ps.get(i);
            boolean hovered = mx >= x && mx <= x + cw && my >= y && my <= y + ch;
            int stateCol = p.self() ? th.accent : (p.enabled() ? th.green : th.red);
            drawCardShell(g, x, y, cw, ch, p.name(), hovered, stateCol, th);

            int iconSize = gridView ? 24 : 20;
            int tx = x + 10 + iconSize + 8;
            int maxTextW = gridView ? (cw - (tx - x) - 8) : (cw - (tx - x) - BTN_W - 14);

            g.text(this.font, trim(p.name() + " v" + p.version(), maxTextW), tx, y + 7,
                    p.enabled() ? th.text : th.sub, false);

            String label = p.self() ? "LOCKED" : (p.enabled() ? "ACTIVE" : "OFF");
            if (HubState.showBadges) {
                drawPill(g, gridView ? (x + 10) : tx, gridView ? (y + ch - 20) : (y + 19), label, stateCol, th.bg);
            } else {
                g.text(this.font, label, gridView ? (x + 10) : tx, gridView ? (y + ch - 18) : (y + 19), stateCol, false);
            }
        }
    }

    private void drawCardShell(GuiGraphicsExtractor g, int x, int y, int w, int h, String title,
                               boolean hovered, int accentCol, ThemePreset th) {
        g.fill(x, y, x + w, y + h, hovered ? th.cardHover : th.card);
        g.fill(x, y, x + w, y + 1, hovered ? th.accent : th.border);
        g.fill(x, y + h - 1, x + w, y + h, th.border);
        g.fill(x, y, x + 1, y + h, th.border);
        g.fill(x + w - 1, y, x + w, y + h, th.border);

        if (HubState.accentBorders) {
            g.fill(x, y, x + (hovered ? 3 : 2), y + h, hovered ? th.accent : accentCol);
        }

        int iconSize = gridView ? 24 : 20;
        int ix = x + 8;
        int iy = gridView ? (y + 7) : (y + (h - iconSize) / 2);
        int hue = 0xFF000000 | (0x383C4C + (Math.abs(title.hashCode()) & 0x6F6F7F));
        g.fill(ix, iy, ix + iconSize, iy + iconSize, hue);
        g.fill(ix, iy, ix + iconSize, iy + 1, 0x38FFFFFF);
        String letter = title.isEmpty() ? "?" : title.substring(0, 1).toUpperCase(Locale.ROOT);
        g.text(this.font, letter, ix + (iconSize - this.font.width(letter)) / 2, iy + (iconSize - 8) / 2, th.text, true);
    }

    private void drawThemePanel(GuiGraphicsExtractor g, ThemePreset th) {
        int x = contentLeft();
        int y = listTop();
        int w = contentWidth();

        g.fill(x, y, x + w, y + 188, th.card);
        g.fill(x, y, x + w, y + 1, th.border);
        g.fill(x, y + 187, x + w, y + 188, th.border);
        g.fill(x, y, x + 3, y + 188, th.accent);

        g.text(this.font, "Appearance & Layout Customizer", x + 18, y + 14, th.text, true);
        g.text(this.font, "All changes apply immediately.", x + 18, y + 26, th.sub, false);

        // Live color swatch preview on right half
        int sx = x + Math.max(240, w / 2 + 12);
        if (sx + 130 < x + w) {
            g.text(this.font, "Active Palette: " + th.name, sx, y + 42, th.text, true);
            int[] swatches = {th.accent, th.green, th.yellow, th.red, th.cardHover, th.border};
            for (int i = 0; i < swatches.length; i++) {
                int bx = sx + i * 22;
                g.fill(bx - 1, y + 58, bx + 17, y + 76, th.border);
                g.fill(bx, y + 59, bx + 16, y + 75, swatches[i]);
            }
            // Mini card preview
            int px = sx, py = y + 92, pw = Math.min(180, x + w - sx - 18), ph = 52;
            g.fill(px, py, px + pw, py + ph, th.surface);
            if (HubState.accentBorders) g.fill(px, py, px + 3, py + ph, th.accent);
            g.text(this.font, "Preview Card", px + 10, py + 10, th.text, true);
            g.text(this.font, gridView ? "2-Col Grid" : "1-Col List", px + 10, py + 22, th.sub, false);
            if (HubState.showBadges) drawPill(g, px + 10, py + 34, "ACTIVE", th.green, th.bg);
        }
    }

    private void drawPill(GuiGraphicsExtractor g, int x, int y, String label, int bgCol, int fgCol) {
        int w = this.font.width(label) + 6;
        g.fill(x, y, x + w, y + 10, bgCol);
        g.text(this.font, label, x + 3, y + 1, fgCol, false);
    }

    private void drawFooter(GuiGraphicsExtractor g, ThemePreset th) {
        g.fill(0, this.height - FOOTER_H, this.width, this.height, th.surface);
        g.fill(0, this.height - FOOTER_H, this.width, this.height - FOOTER_H + 1, th.border);

        String text;
        int col;
        if (Uploader.active()) {
            int pct = Math.max(0, Math.min(100, Uploader.percent()));
            text = "Uploading " + Uploader.name() + " (" + pct + "%)";
            col = th.yellow;

            int barW = 110;
            int bx = contentRight() - barW;
            int by = this.height - 15;
            g.fill(bx, by, bx + barW, by + 6, th.border);
            g.fill(bx, by, bx + (barW * pct) / 100, by + 6, th.accent);
        } else if (!HubState.statusMsg.isEmpty() && System.currentTimeMillis() - HubState.statusAt < 12_000) {
            text = HubState.statusMsg;
            col = HubState.statusLevel.equals("error") ? th.red : HubState.statusLevel.equals("ok") ? th.green : th.yellow;
        } else if (!HubState.error.isEmpty()) {
            text = HubState.error;
            col = th.red;
        } else if (tab == Tab.SEARCH) {
            text = HubState.hits.size() + " plugins" + (lastQuery == null || lastQuery.isEmpty() ? "" : " for "" + lastQuery + """);
            col = th.sub;
        } else if (tab == Tab.INSTALLED) {
            text = HubState.plugins.size() + " plugins loaded";
            col = th.sub;
        } else {
            text = th.name + " • " + (gridView ? "Grid" : "List") + " • " + (HubState.compactMode ? "Compact" : "Cozy");
            col = th.sub;
        }

        int maxW = Uploader.active() ? (contentWidth() - 120) : contentWidth();
        g.text(this.font, trim(text, maxW), contentLeft(), this.height - 15, col, false);
    }

    private void drawPopup(GuiGraphicsExtractor g, ThemePreset th) {
        g.fill(0, 0, this.width, this.height, 0xBA000000);
        int bx = (this.width - POPUP_W) / 2, by = (this.height - POPUP_H) / 2;
        g.fill(bx - 1, by - 1, bx + POPUP_W + 1, by + POPUP_H + 1, th.border);
        g.fill(bx, by, bx + POPUP_W, by + POPUP_H, th.surface);
        g.fill(bx, by, bx + POPUP_W, by + 3, th.yellow);

        g.text(this.font, "Server restart required", bx + 16, by + 14, th.yellow, true);
        int y = by + 34;
        int shown = 0;
        for (HubState.Pending p : HubState.pending) {
            if (shown++ >= 2) {
                g.text(this.font, "+" + (HubState.pending.size() - 2) + " more pending changes", bx + 16, y, th.sub, false);
                y += 11;
                break;
            }
            for (String line : wrap(p.name() + ": " + p.reason(), POPUP_W - 32)) {
                if (y > by + POPUP_H - 62) break;
                g.text(this.font, line, bx + 16, y, th.text, false);
                y += 11;
            }
            y += 3;
        }
        g.text(this.font, "No auto-restart on your host? Start it again manually.", bx + 16, by + POPUP_H - 50, th.sub, false);
    }

    private List<String> wrap(String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            String test = cur.length() == 0 ? word : cur + " " + word;
            if (this.font.width(test) > maxWidth && cur.length() > 0) {
                lines.add(cur.toString());
                cur = new StringBuilder(word);
            } else {
                cur = new StringBuilder(test);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private String trim(String s, int maxWidth) {
        if (this.font.width(s) <= maxWidth) return s;
        while (s.length() > 1 && this.font.width(s + "...") > maxWidth) s = s.substring(0, s.length() - 1);
        return s + "...";
    }

    private boolean isInstalled(HubState.Hit h) {
        String slug = h.slug().replace("-", "").toLowerCase(Locale.ROOT);
        String title = h.title().replace(" ", "").toLowerCase(Locale.ROOT);
        for (HubState.Plug p : HubState.plugins) {
            String n = p.name().replace(" ", "").toLowerCase(Locale.ROOT);
            if (n.equals(title) || n.equals(slug)) return true;
        }
        return false;
    }

    private static String compact(long n) {
        if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000) return String.format(Locale.ROOT, "%.1fK", n / 1_000.0);
        return Long.toString(n);
    }
}
