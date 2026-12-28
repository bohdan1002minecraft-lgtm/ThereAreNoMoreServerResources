package texmenu.mixin;

import texmenu.EditPack;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/** Наши правки кладём самым верхним паком — выше ресурспака сервера. */
@Mixin(ReloadableResourceManager.class)
public class ResourceManagerMixin {
	@Shadow @Final private PackType type;

	@ModifyVariable(method = "createReload", at = @At("HEAD"), argsOnly = true)
	private List<PackResources> texmenu$top(List<PackResources> packs) {
		if (type != PackType.CLIENT_RESOURCES) return packs;
		List<PackResources> out = new ArrayList<>(packs);
		out.add(new EditPack(List.copyOf(packs)));
		return out;
	}
}