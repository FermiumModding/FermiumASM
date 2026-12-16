package mirror.normalasm.common.forgefixes.mixins;

import net.minecraft.item.ItemStack;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ForgeEventFactory.class, remap = false)
public class ForgeEventFactoryMixin {

    @SuppressWarnings("ConstantConditions")
    @Redirect(method = "onBucketUse", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/event/entity/player/FillBucketEvent;getResult()Lnet/minecraftforge/fml/common/eventhandler/Event$Result;"))
    private static Event.Result checkContract(FillBucketEvent event) {
        Event.Result result = event.getResult();
        if (result == Event.Result.ALLOW && event.getFilledBucket() == null) {
            if (!event.getEntityPlayer().capabilities.isCreativeMode) {
                return Event.Result.DEFAULT;
            }
            event.setFilledBucket(ItemStack.EMPTY);
        }
        return result;
    }

}
