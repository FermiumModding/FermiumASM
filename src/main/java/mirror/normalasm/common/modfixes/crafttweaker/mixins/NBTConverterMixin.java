package mirror.normalasm.common.modfixes.crafttweaker.mixins;

import crafttweaker.api.data.IData;
import crafttweaker.mc1120.data.NBTConverter;
import mirror.normalasm.api.datastructures.NormalTagMap;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;

import java.util.Map;

@Mixin(value = NBTConverter.class, remap = false)
public class NBTConverterMixin {
	@ModifyVariable(method = "from(Lnet/minecraft/nbt/NBTBase;Z)Lcrafttweaker/api/data/IData;",
			slice = @Slice(from = @At(value = "NEW", target = "()Ljava/util/HashMap;")),
			at = @At(value = "STORE", opcode = Opcodes.ASTORE), ordinal = 0)
	private static Map<String,IData> replaceDefaultHashMap(Map<String, IData> original) {
		return new NormalTagMap<>();
	}
}