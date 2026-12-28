package texmenu;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** Меню текстур на правый Shift. Игра на паузу не ставится. */
public class MenuScreen extends Screen {
	private static final int BG = 0xE6071C40, PANEL = 0xFF0C2B5C, CELL = 0xFF123A78, HOVER = 0xFF1B4F9C, ICE = 0xFF9FDCFF, TEXT = 0xFFF2F9FF, DIM = 0xFF8FB2DA, PINK = 0xFFFF8FC7, DARK = 0xFF06142E;
	private static final int[] PALETTE = {0xFFFFFF, 0xBFC9D6, 0x6B7686, 0x15171E, 0x9FDCFF, 0x3F8FE8, 0x1D3FAE, 0x7A56D6, 0xFF8FC7, 0xE23B43, 0xF58A2C, 0xFFD65A, 0x7BE36B, 0x2F7D4C, 0x4FE0C0, 0x8A5A35};

	private record Hit(int x, int y, int w, int h, Runnable run) { boolean has(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; } }
	private record Slider(int x, int y, int w, int min, int max, IntConsumer set) {
		void at(double mx) { set.accept((int) Math.round(min + Math.clamp((mx - x) / w, 0, 1) * (max - min))); }
	}
	private record Tex(Identifier id, String name, String search, boolean server) { }
	private static final class Thumb { Identifier id; int w, h, tw, th; boolean ok; }

	private static final String[][] FILTERS = {{"all", "All"}, {"server", "Server"}, {"item", "Items"}, {"block", "Blocks"}, {"gui", "Interface"}, {"entity", "Mobs, armor"}, {"other", "Other"}, {"edited", "Edited"}};

	// Помним, где были, чтобы меню открывалось на том же месте
	private static String filter = "item", query = "";
	private static boolean dirty;

	private final Screen parent;
	private final List<Hit> hits = new ArrayList<>();
	private final List<Slider> sliders = new ArrayList<>();
	private Slider drag;
	private EditBox search;
	private int scroll, maxScroll;

	private List<Tex> all, shown = List.of();
	private final Map<Identifier, Thumb> thumbs = new HashMap<>();
	private static int counter;
	private int budget;

	// выбранная текстура
	private Tex sel;
	private Textures.Img base;
	private String baseMeta;
	private Thumb preview;
	private boolean paint, erase, pick, stroke, custom;
	private int color = 0xFF9FDCFF;
	private final Deque<Textures.Img> undo = new ArrayDeque<>();
	private int cx, cy, cs; // холст рисования: угол и размер пикселя
	private String note = "";
	private long noteTill, armed, armedAll;

	public MenuScreen(Screen parent) {
		super(Component.literal("ThereAreNoMoreServerResources"));
		this.parent = parent;
	}

	@Override public boolean isPauseScreen() { return false; }

	@Override
	protected void init() {
		search = new EditBox(font, 100, 30, 100, 12, Component.literal("Search"));
		search.setMaxLength(60);
		search.setHint(Component.literal("Search: sword, glass..."));
		search.setValue(query);
		search.setResponder(s -> { query = s; scroll = 0; refilter(); });
		addRenderableWidget(search);
		if (all == null) scan();
	}

	// ------------------------------------------------------------ список текстур

	private void scan() {
		all = new ArrayList<>();
		var rm = minecraft.getResourceManager();
		rm.listResources("textures", p -> p.getPath().endsWith(".png")).forEach((id, res) -> {
			if (id.getNamespace().equals("texmenu")) return;
			String pack = res.sourcePackId();
			if (pack.equals(EditPack.ID)) { var o = Textures.original(id); if (o == null) return; pack = o.sourcePackId(); }
			String p = id.getPath(), f = p.substring(p.lastIndexOf('/') + 1, p.length() - 4), name = f.replace('_', ' ');
			for (String kind : new String[]{"item", "block"}) if (p.startsWith("textures/" + kind + "/")) {
				for (String k2 : new String[]{kind, "block", "item"}) {
					String key = k2 + "." + id.getNamespace() + "." + f;
					if (I18n.exists(key)) { name = I18n.get(key); break; }
				}
			}
			all.add(new Tex(id, name, (name + " " + id).toLowerCase(Locale.ROOT), pack.startsWith("server")));
		});
		all.sort((a, b) -> a.id.compareTo(b.id));
		refilter();
	}

	private static String kind(Identifier id) {
		String p = id.getPath();
		for (String k : new String[]{"item", "block", "gui", "entity"}) if (p.startsWith("textures/" + k + "/")) return k;
		return "other";
	}

	private void refilter() {
		if (all == null) return;
		String q = query.trim().toLowerCase(Locale.ROOT);
		List<Tex> l = new ArrayList<>();
		for (Tex t : all) {
			boolean ok = switch (filter) {
				case "all" -> true;
				case "server" -> t.server;
				case "edited" -> Textures.EDITS.containsKey(t.id.toString());
				default -> kind(t.id).equals(filter);
			};
			if (ok && (q.isEmpty() || t.search.contains(q))) l.add(t);
		}
		shown = l;
	}

	private void upload(Thumb t, Textures.Img img, int w, int h) {
		NativeImage n = new NativeImage(img.w(), img.h(), false);
		for (int y = 0; y < img.h(); y++) for (int x = 0; x < img.w(); x++) n.setPixel(x, y, img.px()[y * img.w() + x]);
		if (t.id == null) t.id = Identifier.fromNamespaceAndPath("texmenu", "dyn/" + counter++);
		DynamicTexture d = new DynamicTexture(() -> "texmenu", n);
		minecraft.getTextureManager().register(t.id, d); // старая с этим именем закрывается сама
		d.upload();
		t.w = w; t.h = h; t.tw = img.w(); t.th = img.h(); t.ok = true;
	}

	private Thumb thumb(Tex t) {
		Thumb th = thumbs.get(t.id);
		if (th != null || budget <= 0) return th;
		budget--;
		th = new Thumb();
		thumbs.put(t.id, th);
		try (InputStream in = minecraft.getResourceManager().getResourceOrThrow(t.id).open()) {
			Textures.Img i = Textures.read(in.readAllBytes());
			int fw = i.w(), fh = i.h();
			String k = kind(t.id);
			if ((k.equals("item") || k.equals("block")) && fh > fw && fh % fw == 0) fh = fw; // первый кадр анимации
			int m = Math.max(1, (Math.max(fw, fh) + 31) / 32); // большие картинки уменьшаем
			int w = Math.max(1, fw / m), h = Math.max(1, fh / m);
			int[] px = new int[w * h];
			for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = i.px()[y * m * i.w() + x * m];
			upload(th, new Textures.Img(w, h, px), w, h);
		} catch (Exception e) { th.ok = false; }
		return th;
	}

	private void dropThumbs() {
		for (Thumb t : thumbs.values()) if (t.id != null) minecraft.getTextureManager().release(t.id);
		thumbs.clear();
	}

	private Textures.Edit edit() { return sel == null ? new Textures.Edit() : Textures.EDITS.getOrDefault(sel.id.toString(), new Textures.Edit()); }

	private void change(java.util.function.Consumer<Textures.Edit> f) {
		if (sel == null) return;
		Textures.Edit e = edit().copy();
		f.accept(e);
		if (e.plain() && !e.custom) Textures.EDITS.remove(sel.id.toString()); else Textures.EDITS.put(sel.id.toString(), e);
		dirty = true;
		refresh();
	}

	private void select(Tex t) {
		flushPaint();
		sel = t; paint = false; undo.clear(); base = null;
		try {
			var r = Textures.original(t.id);
			if (r == null) return;
			baseMeta = Textures.meta(r, t.id);
			custom = edit().custom;
			if (custom) base = Textures.customImage(t.id);
			else try (InputStream in = r.open()) { base = Textures.read(in.readAllBytes()); }
			refresh();
		} catch (Exception e) { base = null; say("Could not open this image"); }
	}

	private void refresh() {
		if (base == null) return;
		if (preview == null) preview = new Thumb();
		Textures.Img i = paint ? base : Textures.apply(base, edit(), baseMeta);
		int[] f = Textures.frame(i.w(), i.h(), baseMeta);
		upload(preview, i, f[0], f[1]);
	}

	private boolean painted;
	/** Сохранить нарисованное в файл. */
	private void flushPaint() {
		if (!painted || sel == null || base == null) return;
		painted = false;
		try { Textures.saveCustom(sel.id, base); custom = true; change(e -> e.custom = true); }
		catch (Exception e) { say("Drawing was not saved: " + e.getMessage()); }
	}

	private void reset() {
		if (sel == null) return;
		Textures.EDITS.remove(sel.id.toString());
		Textures.deleteCustom(sel.id);
		painted = false; dirty = true;
		select(sel);
	}

	private void apply() {
		flushPaint();
		Textures.save();
		dirty = false;
		say("Reloading textures...");
		minecraft.reloadResourcePacks().thenRunAsync(() -> { dropThumbs(); scan(); if (sel != null) select(sel); say("Done!"); }, minecraft);
	}

	/** Вернуть все текстуры как были. */
	private void resetAll() {
		if (System.currentTimeMillis() > armedAll) { armedAll = System.currentTimeMillis() + 4000; return; }
		armedAll = 0;
		for (String k : List.copyOf(Textures.EDITS.keySet())) Textures.deleteCustom(Identifier.parse(k));
		Textures.EDITS.clear(); painted = false; dirty = true;
		if (sel != null) select(sel);
		say("Click Apply to restore everything");
	}

	private void toAll() {
		if (sel == null) return;
		if (System.currentTimeMillis() > armed) { armed = System.currentTimeMillis() + 4000; say("Click again to change all " + shown.size() + " in the list"); return; }
		armed = 0;
		Textures.Edit e = edit();
		for (Tex t : shown) {
			if (t.id.equals(sel.id)) continue;
			Textures.Edit c = e.copy();
			Textures.Edit old = Textures.EDITS.get(t.id.toString());
			c.custom = old != null && old.custom; // свои рисунки не теряем
			if (c.plain() && !c.custom) Textures.EDITS.remove(t.id.toString()); else Textures.EDITS.put(t.id.toString(), c);
		}
		dirty = true;
		say("Edit copied. Click Apply");
	}

	private void importPng() {
		if (sel == null || base == null) return;
		String f;
		try (MemoryStack st = MemoryStack.stackPush()) {
			var pat = st.mallocPointer(1);
			pat.put(st.UTF8("*.png")).flip();
			f = TinyFileDialogs.tinyfd_openFileDialog("Choose PNG", null, pat, "PNG", false);
		}
		if (f == null) return;
		try {
			Path p = Path.of(f);
			if (Files.size(p) > 16_000_000) { say("File is too big"); return; }
			Textures.Img i = Textures.read(Files.readAllBytes(p));
			if (i.w() > 2048 || i.h() > 2048) { say("Image is larger than 2048x2048"); return; }
			int[] fr = Textures.frame(base.w(), base.h(), baseMeta);
			if (fr[0] != base.w() || fr[1] != base.h()) { // анимация: ставим картинку в каждый кадр
				int[] px = new int[base.px().length];
				for (int y = 0; y < base.h(); y++) for (int x = 0; x < base.w(); x++)
					px[y * base.w() + x] = i.px()[(y % fr[1]) * i.h() / fr[1] * i.w() + (x % fr[0]) * i.w() / fr[0]];
				i = new Textures.Img(base.w(), base.h(), px);
			}
			base = i; painted = true; undo.clear();
			flushPaint();
			refresh();
		} catch (Exception e) { say("This is not a valid PNG"); }
	}

	private void say(String s) { note = s; noteTill = System.currentTimeMillis() + 4000; }

	// ------------------------------------------------------------ рисование меню

	@Override
	public void renderBackground(GuiGraphics g, int mx, int my, float d) {
		g.fill(0, 0, width, height, minecraft.level == null ? 0xFF0A2450 : 0x66041026);
	}

	private boolean over(int x, int y, int w, int h, double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

	private void button(GuiGraphics g, int x, int y, int w, int h, String s, boolean on, int mx, int my, Runnable r) {
		g.fill(x, y, x + w, y + h, on ? ICE : over(x, y, w, h, mx, my) ? HOVER : CELL);
		String t = font.plainSubstrByWidth(s, w - 4);
		g.drawString(font, t, x + (w - font.width(t)) / 2, y + (h - 8) / 2, on ? DARK : TEXT, false);
		hits.add(new Hit(x, y, w, h, r));
	}

	private void slider(GuiGraphics g, int x, int y, int w, String label, int min, int max, IntSupplier get, IntConsumer set, String unit) {
		int v = get.getAsInt(), lw = 62, vw = 28, bx = x + lw, bw = w - lw - vw;
		g.drawString(font, label, x, y + 1, DIM, false);
		g.fill(bx, y + 4, bx + bw, y + 6, DARK);
		int k = bx + (int) ((v - min) / (double) (max - min) * bw);
		g.fill(bx, y + 4, k, y + 6, ICE);
		g.fill(k - 1, y + 1, k + 2, y + 9, 0xFFFFFFFF);
		String s = v + unit;
		g.drawString(font, s, x + w - font.width(s), y + 1, TEXT, false);
		sliders.add(new Slider(bx, y, bw, min, max, set));
	}

	private void image(GuiGraphics g, Thumb t, int x, int y, int size) {
		if (t == null || !t.ok) return;
		int w = t.w >= t.h ? size : Math.max(1, size * t.w / t.h), h = t.h >= t.w ? size : Math.max(1, size * t.h / t.w);
		g.blit(RenderPipelines.GUI_TEXTURED, t.id, x + (size - w) / 2, y + (size - h) / 2, 0f, 0f, w, h, t.w, t.h, t.tw, t.th);
	}

	private void checker(GuiGraphics g, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, 0xFF2A4A78);
		for (int j = 0; j < h; j += 6) for (int i = (j / 6 % 2) * 6; i < w; i += 12) g.fill(x + i, y + j, Math.min(x + w, x + i + 6), Math.min(y + h, y + j + 6), 0xFF223E68);
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float d) {
		hits.clear(); sliders.clear();
		budget = 10;
		int x0 = 6, y0 = 6, x1 = width - 6, y1 = height - 6;
		g.fill(x0, y0, x1, y1, BG);
		g.fill(x0, y0, x1, y0 + 20, PANEL);
		g.drawString(font, "ThereAreNoMoreServerResources", x0 + 8, y0 + 6, TEXT, false);
		int n = Textures.EDITS.size();
		if (n > 0) button(g, x0 + 16 + font.width("ThereAreNoMoreServerResources"), y0 + 3, 90, 14, System.currentTimeMillis() < armedAll ? "Are you sure?" : "Reset all (" + n + ")", false, mx, my, this::resetAll);
		int bx = x1 - 72;
		if (dirty || painted) {
			g.fill(bx, y0 + 3, bx + 68, y0 + 17, PINK);
			g.drawString(font, "Apply", bx + (68 - font.width("Apply")) / 2, y0 + 6, DARK, false);
			hits.add(new Hit(bx, y0 + 3, 68, 14, this::apply));
		}
		search.visible = !paint;
		search.active = search.visible;
		int top = y0 + 24, bot = y1 - 14;
		textures(g, x0 + 4, top, x1 - 4, bot, mx, my);
		String foot = System.currentTimeMillis() < noteTill ? note : dirty ? "Unsaved edits: click Apply to see them in game" : "Right Shift or Esc to close";
		g.drawString(font, foot, x0 + 8, y1 - 10, System.currentTimeMillis() < noteTill || dirty ? PINK : DIM, false);
		super.render(g, mx, my, d);
	}

	private void textures(GuiGraphics g, int x0, int y0, int x1, int y1, int mx, int my) {
		int rw = Math.min(170, (x1 - x0) * 2 / 5), rx = x1 - rw, lw = 70;
		if (paint && base != null) { canvas(g, x0, y0, rx - 4, y1, mx, my); painter(g, rx, y0, rw, y1, mx, my); return; }
		int y = y0;
		for (String[] f : FILTERS) {
			button(g, x0, y, lw, 13, f[1], filter.equals(f[0]), mx, my, () -> { filter = f[0]; scroll = 0; refilter(); });
			y += 15;
		}
		int gx = x0 + lw + 5, gw = rx - 5 - gx, gy = y0 + 16;
		search.setX(gx); search.setY(y0); search.setWidth(gw);
		int cell = 24, cols = Math.max(1, gw / cell), rows = (shown.size() + cols - 1) / cols, vis = Math.max(1, (y1 - gy) / cell);
		maxScroll = Math.max(0, rows - vis);
		scroll = Math.clamp(scroll, 0, maxScroll);
		Tex tip = null;
		for (int r = 0; r < vis; r++) for (int c = 0; c < cols; c++) {
			int i = (r + scroll) * cols + c;
			if (i >= shown.size()) break;
			Tex t = shown.get(i);
			int x = gx + c * cell, cy2 = gy + r * cell;
			boolean ov = over(x, cy2, cell - 2, cell - 2, mx, my), on = sel != null && sel.id.equals(t.id);
			g.fill(x, cy2, x + cell - 2, cy2 + cell - 2, on ? ICE : ov ? HOVER : CELL);
			image(g, thumb(t), x + 2, cy2 + 2, 18);
			if (Textures.EDITS.containsKey(t.id.toString())) g.fill(x + cell - 6, cy2 + 1, x + cell - 3, cy2 + 4, PINK);
			if (ov) tip = t;
			hits.add(new Hit(x, cy2, cell - 2, cell - 2, () -> select(t)));
		}
		if (shown.isEmpty()) {
			String s = filter.equals("server") && query.isEmpty() ? "No server resource pack yet" : "Nothing found";
			g.drawString(font, font.plainSubstrByWidth(s, gw), gx, gy + 6, DIM, false);
		}
		if (maxScroll > 0) {
			int h = y1 - gy, bh = Math.max(8, h * vis / rows);
			int by = gy + (h - bh) * scroll / maxScroll;
			g.fill(rx - 4, gy, rx - 2, y1, DARK); g.fill(rx - 4, by, rx - 2, by + bh, ICE);
		}
		editor(g, rx, y0, rw, y1, mx, my);
		if (tip != null) {
			String s = tip.name; int w = font.width(s) + 6, tx = Math.min(mx + 8, width - w - 2);
			g.fill(tx, my - 12, tx + w, my, DARK); g.drawString(font, s, tx + 3, my - 10, TEXT, false);
		}
	}

	private void editor(GuiGraphics g, int x, int y, int w, int y1, int mx, int my) {
		g.fill(x, y, x + w, y1, PANEL);
		if (sel == null || base == null) {
			String[] s = {"Pick a texture on the left.", "You can resize it,", "recolor it, rotate it,", "redraw it or replace it", "with your own image.", "Works with server", "textures too."};
			for (int i = 0; i < s.length; i++) g.drawString(font, s[i], x + 6, y + 8 + i * 11, i == 0 ? TEXT : DIM, false);
			return;
		}
		Textures.Edit e = edit();
		int fixed = 14 + 8 * 11 + 16 + 3 * 15 + 4;
		int ps = Math.clamp(Math.min(y1 - y - fixed, w - 12), 24, 110);
		int px = x + (w - ps) / 2, yy = y + 3;
		checker(g, px, yy, ps, ps);
		image(g, preview, px, yy, ps);
		yy += ps + 3;
		String nm = font.plainSubstrByWidth(sel.name, w - 8);
		g.drawString(font, nm, x + (w - font.width(nm)) / 2, yy, TEXT, false);
		yy += 11;
		int sx = x + 5, sw = w - 10;
		slider(g, sx, yy, sw, "Size", 10, 200, () -> e.scale, v -> change(c -> c.scale = v), "%"); yy += 11;
		slider(g, sx, yy, sw, "Rotation", -180, 180, () -> e.rot, v -> change(c -> c.rot = v / 5 * 5), "°"); yy += 11;
		slider(g, sx, yy, sw, "Move X", -100, 100, () -> e.offX, v -> change(c -> c.offX = v), ""); yy += 11;
		slider(g, sx, yy, sw, "Move Y", -100, 100, () -> e.offY, v -> change(c -> c.offY = v), ""); yy += 11;
		slider(g, sx, yy, sw, "Hue", -180, 180, () -> e.hue, v -> change(c -> c.hue = v), "°"); yy += 11;
		slider(g, sx, yy, sw, "Saturation", 0, 300, () -> e.sat, v -> change(c -> c.sat = v), "%"); yy += 11;
		slider(g, sx, yy, sw, "Brightness", 0, 300, () -> e.bright, v -> change(c -> c.bright = v), "%"); yy += 11;
		slider(g, sx, yy, sw, "Opacity", 0, 100, () -> e.alpha, v -> change(c -> c.alpha = v), "%"); yy += 12;
		int cw = sw / PALETTE.length;
		for (int i = 0; i < PALETTE.length; i++) {
			int c = PALETTE[i], qx = sx + i * cw;
			if (e.tint == c) g.fill(qx, yy, qx + cw, yy + 11, 0xFFFFFFFF);
			g.fill(qx + 1, yy + 1, qx + cw - 1, yy + 10, 0xFF000000 | c);
			hits.add(new Hit(qx, yy, cw, 11, () -> change(k -> k.tint = c)));
		}
		yy += 14;
		int h2 = (sw - 3) / 2, q = (sw - 6) / 3;
		button(g, sx, yy, q, 13, "Small", e.scale == 50, mx, my, () -> change(c -> c.scale = c.scale == 50 ? 100 : 50));
		button(g, sx + q + 3, yy, q, 13, "Mirror", e.flipX, mx, my, () -> change(c -> c.flipX = !c.flipX));
		button(g, sx + 2 * q + 6, yy, q, 13, "Hide", e.alpha == 0, mx, my, () -> change(c -> c.alpha = c.alpha == 0 ? 100 : 0)); yy += 15;
		button(g, sx, yy, h2, 13, "Draw", false, mx, my, () -> { paint = true; refresh(); });
		button(g, sx + h2 + 3, yy, h2, 13, "Load PNG", false, mx, my, this::importPng); yy += 15;
		button(g, sx, yy, h2, 13, "Reset", false, mx, my, this::reset);
		button(g, sx + h2 + 3, yy, h2, 13, "To all", System.currentTimeMillis() < armed, mx, my, this::toAll);
	}

	private void canvas(GuiGraphics g, int x0, int y0, int x1, int y1, int mx, int my) {
		int fw = preview.w, fh = preview.h, aw = x1 - x0, ah = y1 - y0;
		cs = Math.max(1, Math.min(aw / fw, ah / fh));
		int w = Math.min(aw, fw * cs), h = Math.min(ah, fh * cs);
		cx = x0 + (aw - w) / 2; cy = y0 + (ah - h) / 2;
		checker(g, cx, cy, w, h);
		g.enableScissor(cx, cy, cx + w, cy + h);
		g.blit(RenderPipelines.GUI_TEXTURED, preview.id, cx, cy, 0f, 0f, fw * cs, fh * cs, fw, fh, preview.tw, preview.th);
		int ix = Math.floorDiv(mx - cx, cs), iy = Math.floorDiv(my - cy, cs);
		if (ix >= 0 && iy >= 0 && ix < fw && iy < fh && cs > 1) g.renderOutline(cx + ix * cs, cy + iy * cs, cs, cs, 0xFFFFFFFF);
		g.disableScissor();
	}

	private void painter(GuiGraphics g, int x, int y, int w, int y1, int mx, int my) {
		g.fill(x, y, x + w, y1, PANEL);
		int sx = x + 5, sw = w - 10, yy = y + 5;
		g.drawString(font, font.plainSubstrByWidth(sel.name, sw), sx, yy, TEXT, false); yy += 13;
		int cw = sw / 8;
		for (int i = 0; i < 16; i++) {
			int c = 0xFF000000 | PALETTE[i], qx = sx + i % 8 * cw, qy = yy + i / 8 * 13;
			if (color == c) g.fill(qx, qy, qx + cw, qy + 13, 0xFFFFFFFF);
			g.fill(qx + 1, qy + 1, qx + cw - 1, qy + 12, c);
			hits.add(new Hit(qx, qy, cw, 13, () -> { color = c; erase = pick = false; }));
		}
		yy += 31;
		g.fill(sx, yy, sx + sw, yy + 10, color); yy += 14;
		slider(g, sx, yy, sw, "Red", 0, 255, () -> color >> 16 & 255, v -> color = color & 0xFF00FFFF | v << 16, ""); yy += 11;
		slider(g, sx, yy, sw, "Green", 0, 255, () -> color >> 8 & 255, v -> color = color & 0xFFFF00FF | v << 8, ""); yy += 11;
		slider(g, sx, yy, sw, "Blue", 0, 255, () -> color & 255, v -> color = color & 0xFFFFFF00 | v, ""); yy += 15;
		int h2 = (sw - 3) / 2;
		button(g, sx, yy, h2, 13, "Eraser", erase, mx, my, () -> { erase = !erase; pick = false; });
		button(g, sx + h2 + 3, yy, h2, 13, "Picker", pick, mx, my, () -> { pick = !pick; erase = false; }); yy += 15;
		button(g, sx, yy, h2, 13, "Undo", false, mx, my, () -> { if (!undo.isEmpty()) { base = undo.pop(); painted = true; refresh(); } });
		button(g, sx + h2 + 3, yy, h2, 13, "Done", false, mx, my, () -> { flushPaint(); paint = false; refresh(); }); yy += 18;
		if (yy + 20 < y1) { g.drawString(font, "Left click: draw", sx, yy, DIM, false); g.drawString(font, "Right click: erase", sx, yy + 10, DIM, false); }
	}

	private void dab(double mx, double my, boolean er) {
		int x = (int) Math.floor((mx - cx) / cs), y = (int) Math.floor((my - cy) / cs), fw = preview.w, fh = preview.h;
		if (x < 0 || y < 0 || x >= fw || y >= fh) return;
		int at = y * base.w() + x;
		if (pick && !er) { if (base.px()[at] >>> 24 > 0) color = base.px()[at] | 0xFF000000; pick = false; stroke = false; return; }
		int c = er || erase ? 0 : color;
		if (base.px()[at] == c) return;
		for (int oy = 0; oy + fh <= base.h(); oy += fh) for (int ox = 0; ox + fw <= base.w(); ox += fw) base.px()[(oy + y) * base.w() + ox + x] = c; // во все кадры
		painted = true;
		refresh();
	}

	// ------------------------------------------------------------ мышь и клавиши

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (super.mouseClicked(e, dbl)) return true;
		setFocused(null);
		double mx = e.x(), my = e.y();
		if (paint && base != null && over(cx, cy, preview.w * cs, preview.h * cs, mx, my) && mx < width - 10 - Math.min(170, (width - 20) * 2 / 5)) {
			if (!pick) { undo.push(base.copy()); while (undo.size() > 30) undo.removeLast(); }
			stroke = true;
			dab(mx, my, e.button() == 1);
			return true;
		}
		if (e.button() != 0) return false;
		for (Slider s : sliders) if (over(s.x - 3, s.y - 1, s.w + 6, 11, mx, my)) { drag = s; s.at(mx); return true; }
		for (Hit h : List.copyOf(hits)) if (h.has(mx, my)) { h.run.run(); return true; }
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
		if (drag != null) { drag.at(e.x()); return true; }
		if (stroke) { dab(e.x(), e.y(), e.button() == 1); return true; }
		return super.mouseDragged(e, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent e) {
		drag = null; stroke = false;
		return super.mouseReleased(e);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		scroll = Math.clamp(scroll - (int) Math.signum(sy) * 2, 0, maxScroll);
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (e.key() == GLFW.GLFW_KEY_RIGHT_SHIFT && !search.isFocused()) { onClose(); return true; }
		return super.keyPressed(e);
	}

	@Override
	public void onClose() { minecraft.setScreen(parent); }

	@Override
	public void removed() {
		flushPaint();
		Textures.save();
		dropThumbs();
		if (preview != null && preview.id != null) minecraft.getTextureManager().release(preview.id);
		preview = null;
	}

	/** Для проверки: открыть нужный раздел. */
	public void test(String cat, String q) {
		{ filter = cat; query = q; if (search != null) search.setValue(q); refilter(); if (!shown.isEmpty()) select(shown.get(0)); }
	}
	public void testEdit(java.util.function.Consumer<Textures.Edit> f) { change(f); }
	public void testPaint() { paint = true; refresh(); }
	public void testApply() { apply(); }
}
