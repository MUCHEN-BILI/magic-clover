package com.muchen.magicclover.client;

import com.muchen.magicclover.net.ClearItemFilterPayload;
import com.muchen.magicclover.net.SetItemFilterPayload;
import com.muchen.magicclover.util.ModItemFilterRules;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 模组物品剔除界面：逐件决定哪些模组物品能进模组幸运草奖池。 */
public class ModItemFilterScreen extends Screen {
	private enum Tab { ALL, ALLOWED, BLOCKED, SUSPICIOUS }

	private record Candidate(Item item, Identifier id, String idString, boolean suspicious) {}

	private static final int COLS = 9;
	private static final int ROWS = 6;
	private static final int PER_PAGE = COLS * ROWS;

	private static final Map<String, Boolean> CLIENT_OVERRIDES = new LinkedHashMap<>();

	public static void applyOverrides(Map<String, Boolean> overrides) {
		CLIENT_OVERRIDES.clear();
		CLIENT_OVERRIDES.putAll(overrides);
	}

	private final Screen parent;
	private final List<Candidate> all = new ArrayList<>();
	private final List<Candidate> visible = new ArrayList<>();

	private EditBox searchBox;
	private Tab tab = Tab.ALL;
	private String filter = "";
	private int page;
	private int maxPage = 1;

	private int guiLeft;
	private int guiTop;
	private int guiWidth;
	private int guiHeight;
	private int cellW;
	private int cellH = 44;
	private int gridTop;
	private int footerY;

	public ModItemFilterScreen(Screen parent) {
		super(Component.translatable("gui.magicclover.item_filter.title"));
		this.parent = parent;
		collectCandidates();
	}

	@Override
	protected void init() {
		super.init();
		guiWidth = Math.min(600, width - 20);
		guiHeight = Math.min(420, height - 20);
		guiLeft = (width - guiWidth) / 2;
		guiTop = (height - guiHeight) / 2;
		cellW = Math.max(42, (guiWidth - 24) / COLS);
		gridTop = guiTop + 74;
		footerY = guiTop + guiHeight - 24;
		int available = Math.max(ROWS * 22, footerY - gridTop - 6);
		cellH = Math.max(22, Math.min(44, available / ROWS));

		searchBox = new EditBox(font, guiLeft + 10, guiTop + 26, guiWidth - 20, 18,
				Component.translatable("gui.magicclover.item_filter.search"));
		searchBox.setMaxLength(96);
		searchBox.setResponder(s -> {
			filter = s.trim().toLowerCase(Locale.ROOT);
			page = 0;
			rebuildVisible();
		});
		addRenderableWidget(searchBox);

		int tabY = guiTop + 50;
		int tabW = (guiWidth - 34) / 4;
		addTab(Tab.ALL, "gui.magicclover.item_filter.tab.all", guiLeft + 10, tabY, tabW);
		addTab(Tab.ALLOWED, "gui.magicclover.item_filter.tab.allowed", guiLeft + 12 + tabW, tabY, tabW);
		addTab(Tab.BLOCKED, "gui.magicclover.item_filter.tab.blocked", guiLeft + 14 + tabW * 2, tabY, tabW);
		addTab(Tab.SUSPICIOUS, "gui.magicclover.item_filter.tab.suspicious", guiLeft + 16 + tabW * 3, tabY, tabW);

		addRenderableWidget(Button.builder(Component.translatable("gui.magicclover.item_filter.prev"),
				b -> changePage(-1)).bounds(guiLeft + 10, footerY, 46, 18).build());
		addRenderableWidget(Button.builder(Component.translatable("gui.magicclover.item_filter.next"),
				b -> changePage(1)).bounds(guiLeft + 62, footerY, 46, 18).build());
		addRenderableWidget(Button.builder(Component.translatable("gui.magicclover.item_filter.reset"),
				b -> resetRecommended()).bounds(guiLeft + 118, footerY, 80, 18).build());
		addRenderableWidget(Button.builder(Component.translatable("gui.magicclover.item_filter.close"),
				b -> onClose()).bounds(guiLeft + guiWidth - 70, footerY, 60, 18).build());

		rebuildVisible();
	}

	private void addTab(Tab value, String key, int x, int y, int w) {
		addRenderableWidget(Button.builder(Component.translatable(key), b -> {
			tab = value;
			page = 0;
			rebuildVisible();
		}).bounds(x, y, w, 20).build());
	}

	private void collectCandidates() {
		all.clear();
		for (Item item : BuiltInRegistries.ITEM) {
			Identifier id = BuiltInRegistries.ITEM.getKey(item);
			if (!ModItemFilterRules.isCandidate(item, id)) continue;
			all.add(new Candidate(item, id, id.toString(), ModItemFilterRules.isSuspicious(item, id)));
		}
		all.sort((a, b) -> a.idString.compareTo(b.idString));
	}

	private boolean allowed(Candidate c) {
		Boolean o = CLIENT_OVERRIDES.get(c.idString);
		if (o != null) return o;
		return !c.suspicious;
	}

	private void rebuildVisible() {
		visible.clear();
		for (Candidate c : all) {
			if (!filter.isEmpty()) {
				String name = c.item.getName(new ItemStack(c.item)).getString().toLowerCase(Locale.ROOT);
				if (!c.idString.toLowerCase(Locale.ROOT).contains(filter)
						&& !c.id.getNamespace().toLowerCase(Locale.ROOT).contains(filter)
						&& !name.contains(filter)) continue;
			}
			boolean isAllowed = allowed(c);
			switch (tab) {
				case ALL -> {}
				case ALLOWED -> { if (!isAllowed) continue; }
				case BLOCKED -> { if (isAllowed) continue; }
				case SUSPICIOUS -> { if (!c.suspicious) continue; }
			}
			visible.add(c);
		}
		maxPage = Math.max(1, (visible.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.max(0, Math.min(page, maxPage - 1));
	}

	private void changePage(int delta) {
		page = Math.max(0, Math.min(maxPage - 1, page + delta));
	}

	private void resetRecommended() {
		CLIENT_OVERRIDES.clear();
		ClientPlayNetworking.send(new ClearItemFilterPayload());
		rebuildVisible();
	}

	private void toggle(Candidate c) {
		boolean next = !allowed(c);
		CLIENT_OVERRIDES.put(c.idString, next);
		ClientPlayNetworking.send(new SetItemFilterPayload(c.idString, next));
		rebuildVisible();
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
		super.renderBackground(g, mouseX, mouseY, delta);
		g.fill(guiLeft, guiTop, guiLeft + guiWidth, guiTop + guiHeight, 0xC0101010);
		g.drawString(font, title, guiLeft + 10, guiTop + 6, 0xFFF3C64F, true);
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
		super.render(g, mouseX, mouseY, delta);

		Candidate hovered = null;
		int start = page * PER_PAGE;
		for (int i = 0; i < PER_PAGE; i++) {
			int index = start + i;
			if (index >= visible.size()) break;
			Candidate c = visible.get(index);
			int col = i % COLS;
			int row = i / COLS;
			int x = guiLeft + 12 + col * cellW;
			int y = gridTop + row * cellH;
			g.fill(x, y, x + cellW - 3, y + cellH - 3, 0x55333333);
			g.renderItem(new ItemStack(c.item), x + 18, y + 1);
			g.drawString(font, allowed(c) ? "§a✔" : "§c✘", x + 4, y + 2, 0xFFFFFF, true);
			if (c.suspicious) {
				g.drawString(font, "§c?", x + cellW - 14, y + 2, 0xFFFFFF, true);
			}
			if (cellH >= 34) {
				String name = c.item.getName(new ItemStack(c.item)).getString();
				int maxChars = Math.max(4, (cellW - 8) / Math.max(1, font.width("A")));
				if (name.length() > maxChars) {
					name = name.substring(0, maxChars - 1) + "…";
				}
				g.drawString(font, name, x + 4, y + 21, 0xFFFFFFFF, false);
			}

			if (mouseX >= x && mouseX < x + cellW - 3 && mouseY >= y && mouseY < y + cellH - 3) {
				hovered = c;
			}
		}

		g.drawString(font, Component.translatable("gui.magicclover.item_filter.page", page + 1, maxPage),
				guiLeft + 178, footerY + 2, 0xFFFFFF, true);
		if (guiWidth > 520) {
			g.drawString(font, Component.translatable("gui.magicclover.item_filter.autosave"),
					guiLeft + guiWidth - 150, footerY + 2, 0xAAAAAA, false);
		}

		if (hovered != null) drawTooltip(g, hovered, mouseX, mouseY);
	}

	private void drawTooltip(GuiGraphics g, Candidate c, int mouseX, int mouseY) {
		List<Component> lines = List.of(
				Component.literal(c.idString),
				Component.translatable("gui.magicclover.item_filter.namespace", c.id.getNamespace()),
				Component.translatable(allowed(c)
						? "gui.magicclover.item_filter.allowed"
						: "gui.magicclover.item_filter.blocked"),
				Component.translatable(c.suspicious
						? "gui.magicclover.item_filter.suspicious"
						: "gui.magicclover.item_filter.normal")
		);
		int w = 0;
		for (Component line : lines) w = Math.max(w, font.width(line));
		int x = Math.min(mouseX + 10, width - w - 18);
		int y = Math.min(mouseY + 10, height - lines.size() * 12 - 12);
		g.fill(x - 4, y - 4, x + w + 8, y + lines.size() * 12 + 4, 0xF0100010);
		for (int i = 0; i < lines.size(); i++) {
			g.drawString(font, lines.get(i), x, y + i * 12, 0xFFFFFFFF, true);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (super.mouseClicked(event, doubled)) return true;
		if (event.button() != 0) return false;
		int mx = (int) event.x();
		int my = (int) event.y();
		int start = page * PER_PAGE;
		for (int i = 0; i < PER_PAGE; i++) {
			int index = start + i;
			if (index >= visible.size()) break;
			int x = guiLeft + 12 + (i % COLS) * cellW;
			int y = gridTop + (i / COLS) * cellH;
			if (mx >= x && mx < x + cellW - 3 && my >= y && my < y + cellH - 3) {
				toggle(visible.get(index));
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		if (verticalAmount != 0) {
			changePage(verticalAmount > 0 ? 1 : -1);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
	}

	@Override
	public void onClose() {
		if (parent != null) minecraft.setScreen(parent);
		else super.onClose();
	}
}
