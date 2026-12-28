package texmenu;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Где лежат правки: config/texmenu. */
final class Config {
	static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("texmenu");

	private Config() { }

	static void write(Path p, String s) throws java.io.IOException {
		Files.createDirectories(p.getParent());
		Path t = p.resolveSibling(p.getFileName() + ".tmp");
		Files.writeString(t, s);
		Files.move(t, p, StandardCopyOption.REPLACE_EXISTING);
	}
}
