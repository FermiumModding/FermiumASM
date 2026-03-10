package mirror.normalasm.common.mcfixes.mixins.mc129057;

import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(InventoryPlayer.class)
public interface InventoryPlayerMixin {
    
    @Invoker(value = "canMergeStacks")
    boolean fermiumasm$canMergeStacks(ItemStack stack1, ItemStack stack2);
}