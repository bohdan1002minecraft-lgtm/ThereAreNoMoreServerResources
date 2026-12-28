package texmenu;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Правки текстур: что изменено и как из оригинала получить новую картинку. */
public final class Textures {
	/** Правка одной текстуры. */
	public static class Edit {
		public int scale = 100, rot = 0, offX = 0, offY = 0, hue = 0, sat = 100, bright = 100, alpha = 100;
		public int tint = 0xFFFFFF;
		public boolean flipX, flipY;
		/** Есть своя картинка (нарисованная или загруженная). */
		public boolean custom;

		public boolean plain() {
			return scale == 100 && rot == 0 && offX == 0 && offY == 0 && hue == 0 && sat == 100 && bright == 100 && alpha == 100 && tint == 0xFFFFFF && !flipX && !flipY;
		}
		public Edit copy() {
			Edit e = new Edit();
			e.scale = scale; e.rot = rot; e.offX = offX; e.offY = offY; e.hue = hue; e.sat = sat; e.bright = bright;
			e.alpha = alpha; e.tint = tint; e.flipX = flipX; e.flipY = flipY; e.custom = custom;
			return e;
		}
	}

	/** Картинка: пиксели ARGB. */
	public record Img(int w, int h, int[] px) {
		public Img copy() { return new Img(w, h, px.clone()); }
	}

	public static final Map<String, Edit> EDITS = new ConcurrentHashMap<>();
	private static final Path FILE = Config.DIR.resolve("textures.json");
	private static final Path CUSTOM = Config.DIR.resolve("custom");

	private Textures() { }

	public static void load() {
		try {
			if (!Files.exists(FILE)) return;
			Map<String, Edit> m = Config.GSON.fromJson(Files.readString(FILE), new TypeToken<Map<String, Edit>>() { }.getType());
			if (m != null) m.forEach((k, v) -> { if (v != null && Identifier.tryParse(k) != null) EDITS.put(k, v); });
		} catch (Exception e) { TexMenu.LOG.warn("textures.json: {}", e.toString()); }
	}

	public static void save() {
		try { Config.write(FILE, Config.GSON.toJson(new java.util.TreeMap<>(EDITS))); }
		catch (IOException e) { TexMenu.LOG.warn("textures.json: {}", e.toString()); }
	}

	private static Path customFile(Identifier id) {
		Path p = CUSTOM.resolve(id.getNamespace()).resolve(id.getPath()).normalize();
		return p.startsWith(CUSTOM) ? p : CUSTOM.resolve("bad.png");
	}
	public static void saveCustom(Identifier id, Img img) throws IOException {
		Path p = customFile(id);
		Files.createDirectories(p.getParent());
		Files.write(p, png(img));
	}
	public static void deleteCustom(Identifier id) { try { Files.deleteIfExists(customFile(id)); } catch (IOException ignored) { } }
	public static Img customImage(Identifier id) throws IOException { return read(Files.readAllBytes(customFile(id))); }

	/** Оригинал (без наших правок): верхний из всех паков, включая серверный. */
	public static Resource original(Identifier id) {
		List<Resource> st = Minecraft.getInstance().getResourceManager().getResourceStack(id);
		for (int i = st.size() - 1; i >= 0; i--) if (!st.get(i).sourcePackId().equals(EditPack.ID)) return st.get(i);
		return null;
	}

	/** mcmeta оригинала (анимация, рамки интерфейса) или null. */
	public static String meta(Resource r, Identifier id) {
		try {
			var s = r.source().getResource(PackType.CLIENT_RESOURCES, id.withPath(id.getPath() + ".mcmeta"));
			if (s == null) return null;
			try (var in = s.get()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
		} catch (Exception e) { return null; }
	}

	public static Img read(byte[] b) throws IOException {
		try (NativeImage n = NativeImage.read(new ByteArrayInputStream(b))) { return new Img(n.getWidth(), n.getHeight(), n.getPixels()); }
	}

	public static byte[] png(Img i) throws IOException {
		BufferedImage bi = new BufferedImage(i.w, i.h, BufferedImage.TYPE_INT_ARGB);
		bi.setRGB(0, 0, i.w, i.h, i.px, 0, i.w);
		ByteArrayOutputStream o = new ByteArrayOutputStream();
		ImageIO.write(bi, "png", o);
		return o.toByteArray();
	}

	/** Размер одного кадра {ширина, высота}: у анимации кадры идут полосой. */
	public static int[] frame(int w, int h, String meta) {
		try {
			if (meta != null) {
				JsonObject o = JsonParser.parseString(meta).getAsJsonObject();
				if (o.has("animation")) {
					JsonObject a = o.getAsJsonObject("animation");
					boolean hw = a.has("width"), hh = a.has("height");
					int m = Math.min(w, h);
					int fw = hw ? a.get("width").getAsInt() : hh ? w : m, fh = hh ? a.get("height").getAsInt() : hw ? h : m;
					if (fw > 0 && fh > 0 && w % fw == 0 && h % fh == 0) return new int[]{fw, fh};
				}
			}
		} catch (Exception ignored) { }
		return new int[]{w, h};
	}

	/** Применить правку: каждый кадр отдельно, без размытия. */
	public static Img apply(Img in, Edit e, String meta) {
		if (e == null || e.plain()) return in;
		int[] f = frame(in.w, in.h, meta);
		int fw = f[0], fh = f[1];
		int[] out = new int[in.px.length];
		double k = 100.0 / Math.max(1, e.scale), a = Math.toRadians(-e.rot), cos = Math.cos(a), sin = Math.sin(a);
		double ox = e.offX / 100.0 * fw, oy = e.offY / 100.0 * fh;
		for (int fy = 0; fy < in.h; fy += fh) for (int fx = 0; fx < in.w; fx += fw)
			for (int y = 0; y < fh; y++) for (int x = 0; x < fw; x++) {
				double dx = x + .5 - fw / 2.0 - ox, dy = y + .5 - fh / 2.0 - oy;
				double sx = (dx * cos - dy * sin) * k, sy = (dx * sin + dy * cos) * k;
				if (e.flipX) sx = -sx;
				if (e.flipY) sy = -sy;
				int ix = (int) Math.floor(sx + fw / 2.0 + 1e-7), iy = (int) Math.floor(sy + fh / 2.0 + 1e-7);
				if (ix < 0 || iy < 0 || ix >= fw || iy >= fh) continue;
				out[(fy + y) * in.w + fx + x] = color(in.px[(fy + iy) * in.w + fx + ix], e);
			}
		return new Img(in.w, in.h, out);
	}

	private static int color(int c, Edit e) {
		int al = c >>> 24;
		if (al == 0) return 0;
		float r = (c >> 16 & 255) / 255f, g = (c >> 8 & 255) / 255f, b = (c & 255) / 255f;
		if (e.hue != 0) {
			float[] h = java.awt.Color.RGBtoHSB(c >> 16 & 255, c >> 8 & 255, c & 255, null);
			int n = java.awt.Color.HSBtoRGB(h[0] + e.hue / 360f, h[1], h[2]);
			r = (n >> 16 & 255) / 255f; g = (n >> 8 & 255) / 255f; b = (n & 255) / 255f;
		}
		float l = r * .299f + g * .587f + b * .114f, s = e.sat / 100f, br = e.bright / 100f;
		r = (l + (r - l) * s) * br * (e.tint >> 16 & 255) / 255f;
		g = (l + (g - l) * s) * br * (e.tint >> 8 & 255) / 255f;
		b = (l + (b - l) * s) * br * (e.tint & 255) / 255f;
		return Math.clamp(Math.round(al * e.alpha / 100f), 0, 255) << 24 | ch(r) << 16 | ch(g) << 8 | ch(b);
	}
	private static int ch(float v) { return Math.clamp(Math.round(v * 255), 0, 255); }
}