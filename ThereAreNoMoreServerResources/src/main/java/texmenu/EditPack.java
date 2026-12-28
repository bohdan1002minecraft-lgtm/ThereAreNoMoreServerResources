package texmenu;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Пак «на лету»: берёт текстуру из нижних паков (игра, ресурспаки, сервер), применяет правку и отдаёт игре.
 * Файлы сервера не меняются и никуда не копируются.
 */
public final class EditPack implements PackResources {
	public static final String ID = "texmenu_edits";
	private final PackLocationInfo info = new PackLocationInfo(ID, Component.literal("ThereAreNoMoreServerResources"), PackSource.BUILT_IN, Optional.empty());
	private final List<PackResources> lower;
	private final Map<String, Textures.Edit> edits = new java.util.HashMap<>();
	private final Map<Identifier, byte[]> cache = new ConcurrentHashMap<>();

	public EditPack(List<PackResources> lower) {
		this.lower = lower;
		Textures.EDITS.forEach((k, v) -> edits.put(k, v.copy()));
	}

	private PackResources owner(Identifier id) {
		for (int i = lower.size() - 1; i >= 0; i--) if (lower.get(i).getResource(PackType.CLIENT_RESOURCES, id) != null) return lower.get(i);
		return null;
	}

	private byte[] build(Identifier id, PackResources p) throws IOException {
		byte[] b = cache.get(id);
		if (b != null) return b;
		byte[] src;
		try (InputStream in = p.getResource(PackType.CLIENT_RESOURCES, id).get()) { src = in.readAllBytes(); }
		try {
			Textures.Edit e = edits.get(id.toString());
			String meta = null;
			var ms = p.getResource(PackType.CLIENT_RESOURCES, id.withPath(id.getPath() + ".mcmeta"));
			if (ms != null) try (InputStream in = ms.get()) { meta = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
			Textures.Img img = e.custom ? Textures.customImage(id) : Textures.read(src);
			b = Textures.png(Textures.apply(img, e, meta));
		} catch (Exception ex) {
			TexMenu.LOG.warn("Texture {} was not edited: {}", id, ex.toString());
			b = src; // не получилось — показываем оригинал
		}
		cache.put(id, b);
		return b;
	}

	@Override
	public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
		if (type != PackType.CLIENT_RESOURCES) return null;
		String s = id.toString();
		boolean meta = s.endsWith(".mcmeta");
		if (!edits.containsKey(meta ? s.substring(0, s.length() - 7) : s)) return null;
		PackResources p = owner(meta ? id.withPath(id.getPath().substring(0, id.getPath().length() - 7)) : id);
		if (p == null) return null;
		if (meta) return p.getResource(type, id);
		return () -> new ByteArrayInputStream(build(id, p));
	}

	@Override
	public void listResources(PackType type, String ns, String path, ResourceOutput out) {
		if (type != PackType.CLIENT_RESOURCES) return;
		for (String k : edits.keySet()) {
			Identifier id = Identifier.tryParse(k);
			if (id == null || !id.getNamespace().equals(ns) || !id.getPath().startsWith(path + "/")) continue;
			var s = getResource(type, id);
			if (s == null) continue;
			out.accept(id, s);
			Identifier m = id.withPath(id.getPath() + ".mcmeta");
			var ms = getResource(type, m);
			if (ms != null) out.accept(m, ms);
		}
	}

	@Override
	public Set<String> getNamespaces(PackType type) {
		Set<String> s = new HashSet<>();
		if (type == PackType.CLIENT_RESOURCES) for (String k : edits.keySet()) s.add(k.substring(0, k.indexOf(':')));
		return s;
	}

	@Override public IoSupplier<InputStream> getRootResource(String... p) { return null; }
	@Override public <T> T getMetadataSection(MetadataSectionType<T> t) { return null; }
	@Override public PackLocationInfo location() { return info; }
	@Override public void close() { cache.clear(); }
}