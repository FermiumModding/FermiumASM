package mirror.normalasm.common.capability.aoa3.mixins;

import mirror.normalasm.NormalReflector;
import mirror.normalasm.api.IItemStackCapabilityDelayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.tslat.aoa3.utils.ItemUtil", remap = false)
public abstract class AmmoLookupMixin {

    @Unique private static final Class<?> THROWN_ITEM = NormalReflector.getNullableClass("net.tslat.aoa3.item.weapon.thrown.BaseThrownWeapon");

    @Inject(method = "areStacksFunctionallyEqual", at = @At("HEAD"))
    private static void initializeAmmoTags(ItemStack first, ItemStack second, CallbackInfoReturnable<Boolean> cir) {
        Item item = first.getItem();
        if (item == second.getItem() && THROWN_ITEM != null && THROWN_ITEM.isInstance(item)) {
            ((IItemStackCapabilityDelayer) (Object) first).initializeCapabilities();
            ((IItemStackCapabilityDelayer) (Object) second).initializeCapabilities();
        }
    }
}
