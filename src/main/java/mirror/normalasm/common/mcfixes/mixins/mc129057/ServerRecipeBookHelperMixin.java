package mirror.normalasm.common.mcfixes.mixins.mc129057;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ServerRecipeBookHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerRecipeBookHelper.class)
public class ServerRecipeBookHelperMixin {
	
	/**
	 * Compare items by item type and meta rather than NBT when looking for items for the
	 * crafting recipe. Note that the item is still checked (in findSlotMatchingUnusedItem)
	 * to make sure it is not enchanted or renamed. If the recipe item has meta 32767, any
	 * item meta is accepted (see Ingredient.apply).
	 * Modified from original patch to fix dupe/nbt manipulation when multiple inexact matches with different nbt are present
	 * Otherwise allows for manipulation such as turning 63 bottles + 1 potion into 64 potions
	 * <p>
	 * Bugs fixed:
	 * - https://bugs.mojang.com/browse/MC-129057
	 */
	@Redirect(
			method = "func_194325_a",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/player/InventoryPlayer;findSlotMatchingUnusedItem(Lnet/minecraft/item/ItemStack;)I")
	)
	private int fermiumasm_vanillaServerRecipeBookHelper_func_194325_a(InventoryPlayer instance, ItemStack recipeStack, @Local(argsOnly = true) Slot slot) {
		ItemStack slotStack = slot.getStack();
		for(int i = 0; i < instance.mainInventory.size(); i++) {
			ItemStack pickStack = instance.mainInventory.get(i);
			if(!pickStack.isEmpty() &&
					!pickStack.isItemDamaged() &&
					!pickStack.isItemEnchanted() &&
					!pickStack.hasDisplayName() &&
					fermiumasm$stackEqualInexact(recipeStack, pickStack)) {
				if(slotStack.isEmpty() || ((InventoryPlayerMixin)instance).fermiumasm$canMergeStacks(slotStack, pickStack)) {
					return i;
				}
			}
		}
		return -1;
	}
	
	@Unique
	private static boolean fermiumasm$stackEqualInexact(ItemStack stack1, ItemStack stack2) {
		return stack1.getItem() == stack2.getItem() && (stack1.getMetadata() == 32767 || stack1.getMetadata() == stack2.getMetadata());
	}
}