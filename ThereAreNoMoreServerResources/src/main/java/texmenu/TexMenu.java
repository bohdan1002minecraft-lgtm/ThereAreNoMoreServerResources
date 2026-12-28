package texmenu;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Мод делает одно: правый Shift открывает меню текстур. На экран игры ничего не выводит. */
public class TexMenu implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("texmenu");
	private static boolean held;

	@Override
	public void onInitializeClient() {
		Textures.load();
		KeyMapping key = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.texmenu.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (key.consumeClick()) if (mc.screen == null) mc.setScreen(new MenuScreen(null));
			// в главном меню и на паузе правый Shift тоже работает
			boolean down = InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT);
			if (down && !held && mc.getOverlay() == null && (mc.screen instanceof TitleScreen || mc.screen instanceof PauseScreen)) mc.setScreen(new MenuScreen(mc.screen));
			held = down;
		});
	}
}
