package net.bbsmc.cninit.mixin.client;

import net.bbsmc.cninit.BbsmcCnInit;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.List;

/**
 * 在资源加载之前就把汉化包排到最高优先级，免得进了标题界面再整套重载一遍。
 * 有些模组的包是强制启用、固定插在最上面的，只改 options 里的顺序压不过它们。
 * 不注入 rebuildSelected：有的模组会在那里提前返回，后面的注入就不执行了。
 */
@Mixin(value = PackRepository.class, priority = 2000)
public class PackRepositoryMixin {

    @Shadow
    private List<Pack> selected;

    @Inject(method = "reload", at = @At("TAIL"))
    private void bbsmcPromoteOnReload(CallbackInfo ci) {
        this.selected = BbsmcCnInit.promoteLanguagePacks(this.selected);
    }

    @Inject(method = "setSelected", at = @At("TAIL"))
    private void bbsmcPromoteOnSetSelected(Collection<String> ids, CallbackInfo ci) {
        this.selected = BbsmcCnInit.promoteLanguagePacks(this.selected);
    }
}
