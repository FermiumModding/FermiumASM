package mirror.normalasm.core;

import betterwithmods.module.gameplay.Gameplay;
import com.google.common.collect.Multimap;
import com.google.common.collect.MultimapBuilder;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.Launch;
import org.apache.commons.lang3.ArrayUtils;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.LocalVariablesSorter;
import org.objectweb.asm.tree.*;
import mirror.normalasm.NormalReflector;
import mirror.normalasm.api.NormalStringPool;
import mirror.normalasm.config.NormalConfig;
import mirror.normalasm.NormalLogger;
import mirror.normalasm.patches.*;

import java.util.*;
import java.util.function.Function;

import static org.objectweb.asm.Opcodes.*;

public class NormalTransformer implements IClassTransformer {

    public static boolean isOptifineInstalled, isSodiumPortInstalled, isCeleritasInstalled;
    public static boolean squashBakedQuads = NormalConfig.instance.squashBakedQuads;

    Multimap<String, Function<byte[], byte[]>> transformations;

    public NormalTransformer() {
        NormalLogger.instance.info("FermiumASM is now preparing to bytecode manipulate your game.");
        isOptifineInstalled = NormalReflector.doesClassExist("optifine.OptiFineForgeTweaker");
        isSodiumPortInstalled = NormalReflector.doesClassExist("me.jellysquid.mods.sodium.client.SodiumMixinTweaker");
        isCeleritasInstalled = NormalReflector.doesClassExist("org.taumc.celeritas.core.CeleritasLoadingPlugin");
        if (squashBakedQuads) {
            if (isOptifineInstalled) {
                squashBakedQuads = false;
                NormalLogger.instance.info("Optifine is installed. BakedQuads won't be squashed as it is incompatible with Optifine.");
            }
            else if (isCeleritasInstalled) {
                squashBakedQuads = false;
                NormalLogger.instance.info("Celeritas is installed. BakedQuads won't be squashed as it is incompatible with Celeritas.");
            }
            else if (isSodiumPortInstalled) {
                squashBakedQuads = false;
                NormalLogger.instance.info("A sodium port is installed. BakedQuads won't be squashed as it is incompatible with Sodium.");
            }
        }
        transformations = MultimapBuilder.hashKeys(30).arrayListValues(1).build();
        if (NormalLoadingPlugin.isClient) {
            // addTransformation("codechicken.lib.model.loader.blockstate.CCBlockStateLoader", bytes -> stripSubscribeEventAnnotation(bytes, "onModelBake", "onTextureStitchPre"));
            if (squashBakedQuads) {
                addTransformation("net.minecraft.client.renderer.block.model.BakedQuad", BakedQuadPatch::rewriteBakedQuad);
                addTransformation("net.minecraft.client.renderer.block.model.BakedQuadRetextured", BakedQuadRetexturedPatch::patchBakedQuadRetextured);
                addTransformation("net.minecraftforge.client.model.pipeline.UnpackedBakedQuad", UnpackedBakedQuadPatch::rewriteUnpackedBakedQuad);
                addTransformation("net.minecraftforge.client.model.pipeline.UnpackedBakedQuad$Builder", UnpackedBakedQuadPatch::rewriteUnpackedBakedQuad$Builder);
                addTransformation("mirror.normalasm.bakedquad.BakedQuadFactory", BakedQuadFactoryPatch::patchCreateMethod);
                for (String classThatExtendBakedQuad : NormalConfig.instance.classesThatExtendBakedQuad) {
                    if (!classThatExtendBakedQuad.trim().isEmpty()) {
                        addTransformation(classThatExtendBakedQuad, this::extendSupportingBakedQuadInstead);
                    }
                }
            } else if (NormalConfig.instance.vertexDataCanonicalization) {
                addTransformation("net.minecraft.client.renderer.block.model.BakedQuad", this::canonicalizeVertexData);
            }
            if (NormalConfig.instance.modelConditionCanonicalization) {
                addTransformation("net.minecraft.client.renderer.block.model.multipart.ICondition", this::canonicalBoolConditions);
                addTransformation("net.minecraft.client.renderer.block.model.multipart.ConditionOr", bytes -> canonicalPredicatedConditions(bytes, true));
                addTransformation("net.minecraft.client.renderer.block.model.multipart.ConditionAnd", bytes -> canonicalPredicatedConditions(bytes, false));
                addTransformation("net.minecraft.client.renderer.block.model.multipart.ConditionPropertyValue", this::canonicalPropertyValueConditions);
                // addTransformation("net.minecraft.client.renderer.block.model.MultipartBakedModel$Builder", this::cacheMultipartBakedModels); TODO
            }
            if (NormalConfig.instance.stripInstancedRandomFromSoundEventAccessor) {
                addTransformation("net.minecraft.client.audio.SoundEventAccessor", this::removeInstancedRandom);
            }
            if (NormalConfig.instance.optimizeRegistries) {
                addTransformation("net.minecraft.client.audio.SoundRegistry", this::removeDupeMapFromSoundRegistry);
                addTransformation("net.minecraftforge.client.model.ModelLoader", this::optimizeDataStructures);
                addTransformation("net.minecraft.client.renderer.block.statemap.StateMapperBase", this::optimizeDataStructures);
                addTransformation("net.minecraft.client.renderer.BlockModelShapes", this::optimizeDataStructures);
                addTransformation("net.minecraft.client.renderer.block.statemap.BlockStateMapper", this::optimizeDataStructures);
            }
            if (NormalConfig.instance.optimizeSomeRendering) {
                addTransformation("net.minecraft.client.renderer.RenderGlobal", bytes -> fixEnumFacingValuesClone(bytes, NormalLoadingPlugin.isDeobf ? "setupTerrain" : "func_174970_a"));
            }
            if (NormalConfig.instance.stripUnnecessaryLocalsInRenderHelper) {
                addTransformation("net.minecraft.client.renderer.RenderHelper", this::stripLocalsInEnableStandardItemLighting);
            }
            if (NormalConfig.instance.spriteNameCanonicalization) {
                addTransformation("net.minecraft.client.renderer.texture.TextureMap", this::reuseSpriteRegistrationKey);
            }
            if (NormalConfig.instance.removeExcessiveGCCalls) {
                addTransformation("net.minecraft.client.Minecraft", this::removeExcessiveGCCalls);
            }
            if (NormalConfig.instance.smoothDimensionChange) {
                addTransformation("net.minecraft.client.network.NetHandlerPlayClient", this::smoothDimensionChange);
                addTransformation("net.minecraft.client.Minecraft", this::smoothDimensionChange);
            }
            if (NormalConfig.instance.fixMC88176) {
                addTransformation("net.minecraft.client.renderer.RenderGlobal", this::disappearingEntitiesRenderGlobalFix);
                addTransformation("net.minecraft.client.renderer.chunk.RenderChunk", this::disappearingEntitiesRenderChunkFix);
            }
        }
        if (NormalConfig.instance.resourceLocationCanonicalization) {
            addTransformation("net.minecraft.util.ResourceLocation", this::canonicalizeResourceNamespace);
        }
        if (NormalConfig.instance.optimizeRegistries) {
            addTransformation("net.minecraft.util.registry.RegistrySimple", this::removeValuesArrayFromRegistrySimple);
        }
        if (NormalConfig.instance.nbtTagStringBackingStringCanonicalization) {
            addTransformation("net.minecraft.nbt.NBTTagString", this::nbtTagStringRevamp);
        }
        if (NormalConfig.instance.packageStringCanonicalization) {
            addTransformation("net.minecraftforge.fml.common.discovery.ModCandidate", this::removePackageField);
        }
        if (NormalConfig.instance.asmDataStringCanonicalization) {
            addTransformation("net.minecraftforge.fml.common.discovery.ASMDataTable$ASMData", this::deduplicateASMDataStrings);
        }
        if (NormalConfig.instance.stripNearUselessItemStackFields) {
            addTransformation("net.minecraft.item.ItemStack", this::stripItemStackFields);
        }
        if (NormalConfig.instance.optimizeFurnaceRecipeStore) {
            addTransformation("net.minecraft.item.crafting.FurnaceRecipes", this::improveFurnaceRecipes);
        }
        if (NormalConfig.instance.fixAmuletHolderCapability) {
            addTransformation("hellfirepvp.astralsorcery.common.enchantment.amulet.PlayerAmuletHandler", bytes -> stripSubscribeEventAnnotation(bytes, "attachAmuletItemCapability"));
        }
        if (NormalConfig.instance.labelCanonicalization) {
            addTransformation("mezz.jei.suffixtree.GeneralizedSuffixTree", this::deduplicateEdgeLabels);
        }
        if (NormalConfig.instance.bwmBlastingOilOptimization) {
            addTransformation("betterwithmods.event.BlastingOilEvent", bytes -> stripSubscribeEventAnnotation(bytes, "onPlayerTakeDamage", "onHitGround"));
            addTransformation("betterwithmods.common.items.ItemMaterial", this::injectBlastingOilEntityItemUpdate);
        }
        if (NormalConfig.instance.optimizeQMDBeamRenderer) {
            addTransformation("lach_01298.qmd.render.entity.BeamRenderer", bytes -> stripSubscribeEventAnnotation(bytes, "renderBeamEffects"));
        }
        if (NormalConfig.instance.fixTFCFallingBlockFalseStartingTEPos) {
            addTransformation("net.dries007.tfc.objects.entity.EntityFallingBlockTFC", this::fixTFCFallingBlock);
        }
        if (NormalConfig.instance.delayItemStackCapabilityInit) {
            addTransformation("net.minecraft.item.ItemStack", this::delayItemStackCapabilityInit);
        }
        if (NormalConfig.instance.fixMC30845) {
            addTransformation("net.minecraft.client.renderer.EntityRenderer", this::fixMC30845);
        }
        if (NormalConfig.instance.fixMC31681) {
            addTransformation("net.minecraft.client.renderer.EntityRenderer", this::fixMC31681);
        }
        addTransformation("net.minecraft.nbt.NBTTagCompound", bytes -> nbtTagCompound$replaceDefaultHashMap(bytes, NormalConfig.instance.optimizeNBTTagCompoundBackingMap, NormalConfig.instance.optimizeNBTTagCompoundMapThreshold, NormalConfig.instance.nbtBackingMapStringCanonicalization));
    }

    public void addTransformation(String key, Function<byte[], byte[]> value) {
        NormalLogger.instance.info("Adding class {} to the transformation queue", key);
        transformations.put(key, value);
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        Collection<Function<byte[], byte[]>> getBytes = transformations.get(transformedName);
        if (getBytes != null) {
            byte[] transformedByteArray = bytes;
            for (Function<byte[], byte[]> func : getBytes) {
                transformedByteArray = func.apply(transformedByteArray);
            }
            return transformedByteArray;
        }
        // transformations.removeAll(transformedName);
        return bytes;
    }

    private byte[] extendSupportingBakedQuadInstead(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        if (node.superName.equals("net/minecraft/client/renderer/block/model/BakedQuad")) {
            node.superName = "mirror/normalasm/bakedquad/SupportingBakedQuad";
        }

        Set<String> fieldsToLookOutFor = new ObjectOpenHashSet<>(new String[] { "face", "applyDiffuseLighting", "tintIndex" });

        for (MethodNode method : node.methods) {
            ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
            while (iter.hasNext()) {
                AbstractInsnNode instruction = iter.next();
                if (method.name.equals("<init>") && instruction instanceof MethodInsnNode) {
                    MethodInsnNode methodNode = (MethodInsnNode) instruction;
                    if (methodNode.getOpcode() == INVOKESPECIAL && methodNode.owner.equals("net/minecraft/client/renderer/block/model/BakedQuad")) {
                        methodNode.owner = "mirror/normalasm/bakedquad/SupportingBakedQuad";
                    }
                } else if (instruction instanceof FieldInsnNode) {
                    FieldInsnNode fieldNode = (FieldInsnNode) instruction;
                    if (fieldNode.owner.equals("net/minecraft/client/renderer/block/model/BakedQuad")) {
                        if (fieldsToLookOutFor.contains(fieldNode.name)) {
                            fieldNode.owner = "mirror/normalasm/bakedquad/SupportingBakedQuad";
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] canonicalizeResourceNamespace(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        String namespace = NormalLoadingPlugin.isDeobf ? "namespace" : "field_110626_a";

        for (MethodNode method : node.methods) {
            if (!method.name.equals("<init>") || !method.desc.equals("(I[Ljava/lang/String;)V")) {
                continue;
            }
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != PUTFIELD || !namespace.equals(((FieldInsnNode) insn).name)) {
                    continue;
                }
                AbstractInsnNode call = insn.getPrevious();
                while (call.getOpcode() < 0) {
                    call = call.getPrevious();
                }
                if (call.getOpcode() != INVOKEVIRTUAL || call.getPrevious().getOpcode() != GETSTATIC) {
                    return bytes;
                }
                MethodInsnNode lower = (MethodInsnNode) call;
                FieldInsnNode locale = (FieldInsnNode) call.getPrevious();
                if (!lower.owner.equals("java/lang/String") || !lower.name.equals("toLowerCase")
                        || !lower.desc.equals("(Ljava/util/Locale;)Ljava/lang/String;")
                        || !locale.owner.equals("java/util/Locale") || !locale.name.equals("ROOT")) {
                    return bytes;
                }
                method.instructions.remove(locale);
                method.instructions.set(call, new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/api/NormalStringPool", "lowerCaseAndCanonicalize", "(Ljava/lang/String;)Ljava/lang/String;", false));
                ClassWriter writer = new ClassWriter(0);
                node.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }

    private byte[] canonicalBoolConditions(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals("<clinit>")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction instanceof TypeInsnNode && instruction.getOpcode() == NEW) {
                        boolean bool = ((TypeInsnNode) instruction).desc.endsWith("$1");
                        NormalLogger.instance.info("Canonizing {} IConditions", bool ? "TRUE" : "FALSE");
                        iter.remove(); // Remove NEW
                        iter.next();
                        iter.remove(); // Remove DUP
                        iter.next();
                        iter.remove(); // Remove INVOKESPECIAL
                        iter.add(new FieldInsnNode(GETSTATIC, "mirror/normalasm/client/models/conditions/CanonicalConditions", bool ? "TRUE" : "FALSE", "Lnet/minecraft/client/renderer/block/model/multipart/ICondition;"));
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);

        return writer.toByteArray();
    }

    private byte[] canonicalPredicatedConditions(byte[] bytes, boolean or) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        final String getPredicate = NormalLoadingPlugin.isDeobf ? "getPredicate" : "func_188118_a";

        for (MethodNode method : node.methods) {
            if (method.name.equals(getPredicate)) {
                final String conditions = NormalLoadingPlugin.isDeobf ? "conditions" : or ? "field_188127_c" : "field_188121_c";
                NormalLogger.instance.info("Transforming {}::getPredicate to canonicalize different IConditions", node.name);
                method.instructions.clear();
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, node.name, conditions, "Ljava/lang/Iterable;"));
                method.instructions.add(new VarInsnNode(ALOAD, 1));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/client/models/conditions/CanonicalConditions", or ? "orCache" : "andCache", "(Ljava/lang/Iterable;Lnet/minecraft/block/state/BlockStateContainer;)Lcom/google/common/base/Predicate;", false));
                method.instructions.add(new InsnNode(ARETURN));
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);

        return writer.toByteArray();
    }

    private byte[] canonicalPropertyValueConditions(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        final String getPredicate = NormalLoadingPlugin.isDeobf ? "getPredicate" : "func_188118_a";

        for (MethodNode method : node.methods) {
            if (method.name.equals(getPredicate)) {
                NormalLogger.instance.info("Transforming {}::getPredicate to canonicalize different PropertyValueConditions", node.name);
                method.instructions.clear();
                method.instructions.add(new VarInsnNode(ALOAD, 1));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, node.name, NormalLoadingPlugin.isDeobf ? "key" : "field_188125_d", "Ljava/lang/String;"));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, node.name, NormalLoadingPlugin.isDeobf ? "value" : "field_188126_e", "Ljava/lang/String;"));
                method.instructions.add(new FieldInsnNode(GETSTATIC, node.name, NormalLoadingPlugin.isDeobf ? "SPLITTER" : "field_188124_c", "Lcom/google/common/base/Splitter;"));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/client/models/conditions/CanonicalConditions", "propertyValueCache", "(Lnet/minecraft/block/state/BlockStateContainer;Ljava/lang/String;Ljava/lang/String;Lcom/google/common/base/Splitter;)Lcom/google/common/base/Predicate;", false));
                method.instructions.add(new InsnNode(ARETURN));
                // method.localVariables.remove(0);
                method.localVariables.clear();
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);

        return writer.toByteArray();
    }

    private byte[] cacheMultipartBakedModels(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        final String makeMultipartModel = NormalLoadingPlugin.isDeobf ? "makeMultipartModel" : "func_188647_a";

        for (MethodNode method : node.methods) {
            if (method.name.equals(makeMultipartModel)) {
                NormalLogger.instance.info("Transforming {}::makeMultipartModel", node.name);
                final String builderSelectors = NormalLoadingPlugin.isDeobf ? "builderSelectors" : "field_188649_a";
                method.instructions.clear();
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, node.name, builderSelectors, "Ljava/util/Map;"));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/client/models/MultipartBakedModelCache", "makeMultipartModel", "(Ljava/util/Map;)Lnet/minecraft/client/renderer/block/model/MultipartBakedModel;", false));
                method.instructions.add(new InsnNode(ARETURN));
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] removeValuesArrayFromRegistrySimple(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        final String values = NormalLoadingPlugin.isDeobf ? "values" : "field_186802_b";

        node.fields.removeIf(f -> f.name.equals(values));

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] removeDupeMapFromSoundRegistry(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        final String soundRegistry = NormalLoadingPlugin.isDeobf ? "soundRegistry" : "field_148764_a";

        node.fields.removeIf(f -> f.name.equals(soundRegistry));

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] improveFurnaceRecipes(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        outer: for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                boolean isExperienceList = false;
                NormalLogger.instance.info("Improving FurnaceRecipes. Lookups are now a lot faster.");
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction instanceof MethodInsnNode) {
                        MethodInsnNode methodInstruction = (MethodInsnNode) instruction;
                        if (methodInstruction.owner.equals("com/google/common/collect/Maps")) {
                            iter.remove();
                            if (!isExperienceList) {
                                iter.add(new TypeInsnNode(NEW, "it/unimi/dsi/fastutil/objects/Object2ObjectOpenCustomHashMap"));
                                iter.add(new InsnNode(DUP));
                                iter.add(new FieldInsnNode(GETSTATIC, "mirror/normalasm/api/HashingStrategies", "FURNACE_INPUT_HASH", "Lit/unimi/dsi/fastutil/Hash$Strategy;"));
                                iter.add(new MethodInsnNode(INVOKESPECIAL, "it/unimi/dsi/fastutil/objects/Object2ObjectOpenCustomHashMap", "<init>", "(Lit/unimi/dsi/fastutil/Hash$Strategy;)V", false));
                                if (NormalConfig.instance.furnaceExperienceVanilla) {
                                    break outer;
                                }
                                isExperienceList = true;
                            } else {
                                iter.add(new TypeInsnNode(NEW, "it/unimi/dsi/fastutil/objects/Object2FloatOpenCustomHashMap"));
                                iter.add(new InsnNode(DUP));
                                iter.add(new FieldInsnNode(GETSTATIC, "mirror/normalasm/api/HashingStrategies", "FURNACE_INPUT_HASH", "Lit/unimi/dsi/fastutil/Hash$Strategy;"));
                                iter.add(new MethodInsnNode(INVOKESPECIAL, "it/unimi/dsi/fastutil/objects/Object2FloatOpenCustomHashMap", "<init>", "(Lit/unimi/dsi/fastutil/Hash$Strategy;)V", false));
                                iter.next();
                                iter.add(new VarInsnNode(ALOAD, 0));
                                iter.add(new FieldInsnNode(GETFIELD, "net/minecraft/item/crafting/FurnaceRecipes", NormalLoadingPlugin.isDeobf ? "experienceList" : "field_77605_c", "Ljava/util/Map;"));
                                iter.add(new TypeInsnNode(CHECKCAST, "it/unimi/dsi/fastutil/objects/Object2FloatFunction"));
                                iter.add(new LdcInsnNode(0F));
                                iter.add(new MethodInsnNode(INVOKEINTERFACE, "it/unimi/dsi/fastutil/objects/Object2FloatFunction", "defaultReturnValue", "(F)V", true));
                            }
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] removeInstancedRandom(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        node.fields.removeIf(f -> f.desc.equals("Ljava/util/Random;"));

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction instanceof TypeInsnNode) {
                        TypeInsnNode newNode = (TypeInsnNode) instruction;
                        if (newNode.desc.equals("java/util/Random")) {
                            iter.previous();
                            iter.remove(); // Remove ALOAD
                            iter.next();
                            iter.remove(); // Remove NEW
                            iter.next();
                            iter.remove(); // Remove DUP
                            iter.next();
                            iter.remove(); // Remove INVOKESPECIAL
                            iter.next();
                            iter.remove(); // Remove PUTFIELD
                        }
                    }
                }
            } else if (method.name.equals(NormalLoadingPlugin.isDeobf ? "cloneEntry" : "func_148720_g")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == GETFIELD) {
                        if (((FieldInsnNode) instruction).desc.equals("Ljava/util/Random;")) {
                            iter.previous();
                            iter.remove(); // Remove ALOAD
                            iter.next();
                            iter.remove(); // Remove GETFIELD
                            iter.next();
                            iter.remove(); // Remove ILOAD
                            iter.add(new MethodInsnNode(INVOKESTATIC, "java/util/concurrent/ThreadLocalRandom", "current", "()Ljava/util/concurrent/ThreadLocalRandom;", false));
                            iter.add(new IntInsnNode(ILOAD, 1));
                            iter.add(new MethodInsnNode(INVOKEVIRTUAL, "java/util/concurrent/ThreadLocalRandom", "nextInt", "(I)I", false));
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] nbtTagCompound$replaceDefaultHashMap(byte[] bytes, boolean optimizeMap, int mapThreshold, boolean canonicalizeString) {
        if ((!optimizeMap || mapThreshold == 0) && !canonicalizeString) {
            return bytes;
        }
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        String copyName = NormalLoadingPlugin.isDeobf ? "copy" : "func_74737_b";
        String tagMap = NormalLoadingPlugin.isDeobf ? "tagMap" : "field_74784_a";
        MethodNode constructor = null;
        MethodNode copy = null;
        boolean sizeCopies = optimizeMap && mapThreshold > 0;
        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                if (method.desc.equals("()V")) constructor = method;
                if (method.desc.equals("(I)V")) sizeCopies = false;
            } else if (method.name.equals(copyName) && method.desc.equals("()L" + node.name + ";")) {
                copy = method;
            }
        }
        if (constructor == null) return bytes;

        String map = "mirror/normalasm/api/datastructures/NormalTagMap";
        for (AbstractInsnNode insn = constructor.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() != INVOKESTATIC) continue;
            MethodInsnNode factory = (MethodInsnNode) insn;
            if (!factory.owner.equals("com/google/common/collect/Maps") || !factory.name.equals("newHashMap") || !factory.desc.equals("()Ljava/util/HashMap;")) continue;
            if (factory.getNext().getOpcode() != PUTFIELD) continue;
            FieldInsnNode field = (FieldInsnNode) factory.getNext();
            if (!field.owner.equals(node.name) || !field.name.equals(tagMap) || !field.desc.equals("Ljava/util/Map;")) continue;

            constructor.instructions.insertBefore(factory, new TypeInsnNode(NEW, map));
            constructor.instructions.insertBefore(factory, new InsnNode(DUP));
            MethodInsnNode init = new MethodInsnNode(INVOKESPECIAL, map, "<init>", "()V", false);
            constructor.instructions.set(factory, init);
            if (sizeCopies && copy != null && constructor.maxLocals == 1) {
                sizeCompoundCopies(node, constructor, init, field, copy);
            }
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        }
        return bytes;
    }

    private void sizeCompoundCopies(ClassNode node, MethodNode constructor, MethodInsnNode init, FieldInsnNode field, MethodNode copy) {
        for (AbstractInsnNode insn = copy.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() != INVOKESPECIAL) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!call.owner.equals(node.name) || !call.name.equals("<init>") || !call.desc.equals("()V")) continue;

            MethodNode sized = new MethodNode(ACC_PRIVATE | ACC_SYNTHETIC, "<init>", "(I)V", null, null);
            constructor.accept(sized);
            MethodInsnNode sizedInit = (MethodInsnNode) sized.instructions.get(constructor.instructions.indexOf(init));
            sized.instructions.insertBefore(sizedInit, new VarInsnNode(ILOAD, 1));
            sizedInit.desc = "(I)V";
            node.methods.add(sized);

            copy.instructions.insertBefore(call, new VarInsnNode(ALOAD, 0));
            copy.instructions.insertBefore(call, new FieldInsnNode(GETFIELD, field.owner, field.name, field.desc));
            copy.instructions.insertBefore(call, new MethodInsnNode(INVOKEINTERFACE, "java/util/Map", "size", "()I", true));
            call.desc = "(I)V";
            return;
        }
    }

    private byte[] fixEnumFacingValuesClone(byte[] bytes, String methodMatch) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals(methodMatch)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == INVOKESTATIC) {
                        MethodInsnNode methodInsnNode = (MethodInsnNode) instruction;
                        if (methodInsnNode.name.equals("values") && methodInsnNode.desc.equals("()[Lnet/minecraft/util/EnumFacing;")) {
                            NormalLogger.instance.info("Transforming EnumFacing::values() to EnumFacing::VALUES in {}", node.name);
                            iter.set(new FieldInsnNode(GETSTATIC, "net/minecraft/util/EnumFacing", NormalLoadingPlugin.isDeobf ? "VALUES" : "field_82609_l", "[Lnet/minecraft/util/EnumFacing;"));
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] removePackageField(byte[] bytes) {

        // Canonicalize default ClassLoader packages strings first so any more of the same package strings uses those instances instead.

        try {
            Map<String, Package> packages = (Map<String, Package>)  NormalReflector.getField(ClassLoader.class, "packages").get(Launch.classLoader);
            Set<String> packageStrings = packages.keySet();
            packageStrings.forEach(NormalStringPool::canonicalize);
        } catch (IllegalAccessException e) {
            e.printStackTrace();
        }

        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        node.fields.stream().filter(f -> f.name.equals("packages")).findFirst().ifPresent(f -> {
            f.desc = "Ljava/util/Set;";
            f.signature = "Ljava/util/Set<Ljava/lang/String;>;";
        });

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>") && method.desc.equals("(Ljava/io/File;Ljava/io/File;Lnet/minecraftforge/fml/common/discovery/ContainerType;ZZ)V")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == PUTFIELD) {
                        FieldInsnNode fieldNode = (FieldInsnNode) instruction;
                        if (fieldNode.name.equals("packages")) {
                            fieldNode.desc = "Ljava/util/Set;";
                            iter.previous();
                            iter.previous();
                            iter.set(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "createHashSet", "()Lit/unimi/dsi/fastutil/objects/ObjectOpenHashSet;", false));
                            break;
                        }
                    }
                }
            } else if (method.name.equals("addClassEntry")) { // see: NormalHooks::modCandidate$override$addClassEntry
                method.instructions.clear();
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new VarInsnNode(ALOAD, 1));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, "net/minecraftforge/fml/common/discovery/ModCandidate", "foundClasses", "Ljava/util/Set;"));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, "net/minecraftforge/fml/common/discovery/ModCandidate", "packages", "Ljava/util/Set;"));
                method.instructions.add(new VarInsnNode(ALOAD, 0));
                method.instructions.add(new FieldInsnNode(GETFIELD, "net/minecraftforge/fml/common/discovery/ModCandidate", "table", "Lnet/minecraftforge/fml/common/discovery/ASMDataTable;"));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "modCandidate$override$addClassEntry", "(Lnet/minecraftforge/fml/common/discovery/ModCandidate;Ljava/lang/String;Ljava/util/Set;Ljava/util/Set;Lnet/minecraftforge/fml/common/discovery/ASMDataTable;)V", false));
                method.instructions.add(new InsnNode(RETURN));
            } else if (method.name.equals("getContainedPackages")) { // Return ArrayList with Set elements
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == GETFIELD) {
                        FieldInsnNode fieldNode = (FieldInsnNode) instruction;
                        fieldNode.desc = "Ljava/util/Set;";
                        iter.add(new MethodInsnNode(INVOKESTATIC, "com/google/common/collect/Lists", "newArrayList", "(Ljava/lang/Iterable;)Ljava/util/ArrayList;", false));
                        break;
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] nbtTagStringRevamp(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        // node.fields.removeIf(f -> f.name.equals(NormalLoadingPlugin.isDeobf ? "data" : "field_74751_a"));

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>") && method.desc.equals("(Ljava/lang/String;)V")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == PUTFIELD) {
                        method.instructions.insertBefore(instruction, new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "nbtTagString$override$ctor", "(Ljava/lang/String;)Ljava/lang/String;", false));
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] stripSubscribeEventAnnotation(byte[] bytes, String... methodNames) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            for (String methodName : methodNames) {
                if (method.name.equals(methodName)) {
                    List<AnnotationNode> annotations = method.visibleAnnotations;
                    if (annotations != null) {
                        annotations.removeIf(a -> a.desc.equals("Lnet/minecraftforge/fml/common/eventhandler/SubscribeEvent;"));
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] stripItemStackFields(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String[] fields = new String[5];
        fields[0] = !NormalLoadingPlugin.isDeobf ? "field_82843_f" : "itemFrame";
        fields[1] = !NormalLoadingPlugin.isDeobf ? "field_179552_h" : "canDestroyCacheBlock";
        fields[2] = !NormalLoadingPlugin.isDeobf ? "field_179553_i" : "canDestroyCacheResult";
        fields[3] = !NormalLoadingPlugin.isDeobf ? "field_179550_j" : "canPlaceOnCacheBlock";
        fields[4] = !NormalLoadingPlugin.isDeobf ? "field_179551_k" : "canPlaceOnCacheResult";

        node.fields.removeIf(f -> ArrayUtils.contains(fields, f.name));

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] stripLocalsInEnableStandardItemLighting(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals(NormalLoadingPlugin.isDeobf ? "enableStandardItemLighting" : "func_74519_b")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == FSTORE) {
                        iter.remove(); // FSTORE
                        iter.previous();
                        iter.remove(); // LDC
                        method.localVariables = null;
                        break;
                    }
                }

            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] deduplicateEdgeLabels(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        String edge = "mezz/jei/suffixtree/Edge";
        Type set = Type.getType(ObjectOpenHashSet.class);

        for (ListIterator<MethodNode> methods = node.methods.listIterator(); methods.hasNext();) {
            MethodNode original = methods.next();
            if (!original.name.equals("trimToSize") || !original.desc.equals("()V")) continue;
            MethodNode method = new MethodNode(original.access, original.name, original.desc, original.signature, original.exceptions.toArray(new String[0]));
            LocalVariablesSorter locals = new LocalVariablesSorter(original.access, original.desc, method);
            int labels = locals.newLocal(set);
            original.accept(locals);
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != INVOKEVIRTUAL) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!call.owner.equals(edge) || !call.name.equals("getDest") || !call.desc.equals("()Lmezz/jei/suffixtree/Node;")) continue;

                InsnList init = new InsnList();
                init.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "createHashSet", "()" + set.getDescriptor(), false));
                init.add(new VarInsnNode(ASTORE, labels));
                method.instructions.insert(init);

                InsnList share = new InsnList();
                share.add(new InsnNode(DUP));
                share.add(new InsnNode(DUP));
                share.add(new MethodInsnNode(INVOKEVIRTUAL, edge, "getLabel", "()Ljava/lang/String;", false));
                share.add(new VarInsnNode(ALOAD, labels));
                share.add(new InsnNode(SWAP));
                share.add(new MethodInsnNode(INVOKEVIRTUAL, set.getInternalName(), "addOrGet", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
                share.add(new TypeInsnNode(CHECKCAST, "java/lang/String"));
                share.add(new MethodInsnNode(INVOKEVIRTUAL, edge, "setLabel", "(Ljava/lang/String;)V", false));
                method.instructions.insertBefore(call, share);
                methods.set(method);

                ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                node.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }

    private byte[] deduplicateASMDataStrings(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == PUTFIELD) {
                        FieldInsnNode fieldNode = (FieldInsnNode) instruction;
                        if (fieldNode.name.equals("annotationName") || fieldNode.name.equals("className")) {
                            iter.previous();
                            iter.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "asmData$redirect$CtorStringsToIntern", "(Ljava/lang/String;)Ljava/lang/String;", false));
                            iter.next();
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] reuseSpriteRegistrationKey(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        String register = NormalLoadingPlugin.isDeobf ? "registerSprite" : "func_174942_a";
        String sprite = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;";

        for (MethodNode method : node.methods) {
            if (!method.name.equals(register) || !method.desc.equals("(Lnet/minecraft/util/ResourceLocation;)" + sprite)) continue;
            MethodInsnNode lookup = null;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FrameNode) lookup = null;
                if (insn.getOpcode() != INVOKEVIRTUAL) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!call.owner.equals("net/minecraft/util/ResourceLocation") || !call.name.equals("toString") || !call.desc.equals("()Ljava/lang/String;")) continue;
                AbstractInsnNode location = call.getPrevious();
                if (location.getOpcode() != ALOAD || ((VarInsnNode) location).var != 1) continue;
                AbstractInsnNode next = call.getNext();
                if (next.getOpcode() == INVOKEINTERFACE && ((MethodInsnNode) next).owner.equals("java/util/Map") && ((MethodInsnNode) next).name.equals("get")) {
                    lookup = call;
                    continue;
                }
                if (lookup == null || next.getOpcode() != ALOAD || next.getNext().getOpcode() != INVOKEINTERFACE) continue;
                MethodInsnNode put = (MethodInsnNode) next.getNext();
                if (!put.owner.equals("java/util/Map") || !put.name.equals("put")) continue;

                int key = method.maxLocals++;
                InsnList save = new InsnList();
                save.add(new InsnNode(DUP));
                save.add(new VarInsnNode(ASTORE, key));
                method.instructions.insert(lookup, save);
                method.instructions.set(location, new VarInsnNode(ALOAD, key));
                method.instructions.insertBefore(call, new VarInsnNode(ALOAD, ((VarInsnNode) next).var));
                method.instructions.set(call, new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/core/NormalHooks", "spriteRegistrationKey", "(Ljava/lang/String;" + sprite + ")Ljava/lang/String;", false));

                ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                node.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }

    private byte[] injectBlastingOilEntityItemUpdate(byte[] bytes) {
        if (!Gameplay.disableBlastingOilEvents) {
            ClassReader reader = new ClassReader(bytes);
            ClassNode node = new ClassNode();
            reader.accept(node, 0);

            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
            node.accept(writer);
            MethodVisitor methodVisitor = writer.visitMethod(ACC_PUBLIC, "onEntityItemUpdate", "(Lnet/minecraft/entity/item/EntityItem;)Z", null, null);
            methodVisitor.visitCode();
            methodVisitor.visitVarInsn(ALOAD, 1);
            methodVisitor.visitMethodInsn(INVOKESTATIC, "mirror/normalasm/common/modfixes/betterwithmods/BWMBlastingOilOptimization", "inject$ItemMaterial$onEntityItemUpdate", "(Lnet/minecraft/entity/item/EntityItem;)Z", false);
            methodVisitor.visitInsn(IRETURN);
            methodVisitor.visitMaxs(2, 2);
            methodVisitor.visitEnd();
            writer.visitEnd();

            return writer.toByteArray();
        }
        return bytes;
    }

    private byte[] canonicalizeVertexData(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>") && method.desc.equals("([IILnet/minecraft/util/EnumFacing;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;ZLnet/minecraft/client/renderer/vertex/VertexFormat;)V")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == PUTFIELD) {
                        FieldInsnNode fieldNode = (FieldInsnNode) instruction;
                        if (fieldNode.desc.equals("[I")) {
                            iter.previous();
                            iter.add(new VarInsnNode(ALOAD, 0));
                            iter.add(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/bakedquad/NormalVertexDataPool", "canonicalize", "([ILnet/minecraft/client/renderer/block/model/BakedQuad;)[I", false));
                            method.maxStack = 3;
                            break;
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] optimizeDataStructures(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        for (MethodNode method : node.methods) {
            if (method.name.equals("<init>")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == INVOKESTATIC) {
                        MethodInsnNode methodNode = (MethodInsnNode) instruction;
                        switch (methodNode.name) {
                            case "newIdentityHashMap":
                                methodNode.owner = "mirror/normalasm/core/NormalHooks";
                                methodNode.name = "createReferenceMap";
                                methodNode.desc = "()Lit/unimi/dsi/fastutil/objects/Reference2ObjectOpenHashMap;";
                                break;
                            case "newLinkedHashMap":
                                methodNode.owner = "mirror/normalasm/core/NormalHooks";
                                methodNode.name = "createLinkedMap";
                                methodNode.desc = "()Lit/unimi/dsi/fastutil/objects/Object2ObjectLinkedOpenHashMap;";
                                break;
                            case "newHashMap":
                                methodNode.owner = "mirror/normalasm/core/NormalHooks";
                                methodNode.name = "createHashMap";
                                methodNode.desc = "()Lit/unimi/dsi/fastutil/objects/Object2ObjectOpenHashMap;";
                                break;
                            case "newHashSet":
                                methodNode.owner = "mirror/normalasm/core/NormalHooks";
                                methodNode.name = "createHashSet";
                                methodNode.desc = "()Lit/unimi/dsi/fastutil/objects/ObjectOpenHashSet;";
                                break;
                            case "newIdentityHashSet":
                                methodNode.owner = "mirror/normalasm/core/NormalHooks";
                                methodNode.name = "createReferenceSet";
                                methodNode.desc = "()Lit/unimi/dsi/fastutil/objects/ReferenceOpenHashSet;";
                                break;
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] fixTFCFallingBlock(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        all: for (MethodNode method : node.methods) {
            if (method.name.equals("<init>") && method.desc.equals("(Lnet/minecraft/world/World;DDDLnet/minecraft/block/state/IBlockState;)V")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == NEW && ((TypeInsnNode) instruction).desc.equals("net/minecraft/util/math/BlockPos")) {
                        iter.next(); // DUP
                        iter.next();
                        iter.set(new VarInsnNode(DLOAD, 2));
                        iter.add(new VarInsnNode(DLOAD, 4));
                        iter.add(new VarInsnNode(DLOAD, 6));
                        MethodInsnNode currentInstruction = (MethodInsnNode) iter.next();
                        currentInstruction.desc = "(DDD)V";
                        break all;
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] delayItemStackCapabilityInit(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String writeToNBT = !NormalLoadingPlugin.isDeobf ? "func_77955_b" : "writeToNBT";
        String isEmpty = !NormalLoadingPlugin.isDeobf ? "func_82582_d" : "isEmpty";
        String setTag = !NormalLoadingPlugin.isDeobf ? "func_74782_a" : "setTag";

        LabelNode branchLabel = new LabelNode(new Label());
        LabelNode returnLabel = null;

        all: for (MethodNode method : node.methods) {
            if (method.name.equals(writeToNBT)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                boolean found = false;
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (!found && instruction.getOpcode() == GETFIELD) {
                        FieldInsnNode fieldInsnNode = (FieldInsnNode) instruction;
                        if (fieldInsnNode.name.equals("capabilities")) {
                            JumpInsnNode jumpInsnNode = (JumpInsnNode) iter.next(); // IFNULL L9
                            returnLabel = jumpInsnNode.label;
                            jumpInsnNode.label = branchLabel;
                            found = true;
                        }
                    } else if (found && instruction == returnLabel) {
                        InsnList instructions = new InsnList();
                        instructions.add(new JumpInsnNode(GOTO, returnLabel));
                        instructions.add(branchLabel);
                        instructions.add(new FrameNode(F_SAME, -1, null, -1, null));
                        instructions.add(new VarInsnNode(ALOAD, 0));
                        instructions.add(new FieldInsnNode(GETFIELD, "net/minecraft/item/ItemStack", "capNBT", "Lnet/minecraft/nbt/NBTTagCompound;"));
                        instructions.add(new JumpInsnNode(IFNULL, returnLabel));
                        instructions.add(new VarInsnNode(ALOAD, 0));
                        instructions.add(new FieldInsnNode(GETFIELD, "net/minecraft/item/ItemStack", "capNBT", "Lnet/minecraft/nbt/NBTTagCompound;"));
                        instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraft/nbt/NBTTagCompound", isEmpty, "()Z", false));
                        instructions.add(new JumpInsnNode(IFNE, returnLabel));
                        LabelNode branchNode = new LabelNode(new Label());
                        instructions.add(branchNode);
                        instructions.add(new VarInsnNode(ALOAD, 1));
                        instructions.add(new LdcInsnNode("ForgeCaps"));
                        instructions.add(new VarInsnNode(ALOAD, 0));
                        instructions.add(new FieldInsnNode(GETFIELD, "net/minecraft/item/ItemStack", "capNBT", "Lnet/minecraft/nbt/NBTTagCompound;"));
                        instructions.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraft/nbt/NBTTagCompound", setTag, "(Ljava/lang/String;Lnet/minecraft/nbt/NBTBase;)V", false));
                        method.instructions.insertBefore(instruction, instructions);
                        break all;
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] removeExcessiveGCCalls(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String loadWorld = !NormalLoadingPlugin.isDeobf ? "func_71353_a" : "loadWorld";

        for (MethodNode method : node.methods) {
            if (method.name.equals(loadWorld)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == INVOKESTATIC) {
                        MethodInsnNode invokeStatic = (MethodInsnNode) instruction;
                        if (invokeStatic.owner.equals("java/lang/System") && invokeStatic.name.equals("gc")) {
                            LabelNode l56 = (LabelNode) iter.next(); // Capture for earlier GOTO
                            iter.previous();
                            iter.previous();
                            iter.remove(); // INVOKESTATIC
                            iter.previous();
                            iter.remove(); // FRAME SAME
                            iter.previous();
                            iter.remove(); // LINENUMBER
                            LabelNode l54 = (LabelNode) iter.previous();
                            iter.remove(); // LABEL L54
                            while (iter.hasPrevious()) {
                                AbstractInsnNode previousInstruction = iter.previous();
                                if (previousInstruction.getOpcode() == GOTO) {
                                    JumpInsnNode gotoNode = (JumpInsnNode) previousInstruction;
                                    if (gotoNode.label == l54) {
                                        gotoNode.label = l56;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] smoothDimensionChange(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String handleJoinGame = NormalLoadingPlugin.isDeobf ? "handleJoinGame" : "func_147282_a";
        String handleRespawn = NormalLoadingPlugin.isDeobf ? "handleRespawn" : "func_147280_a";
        String display = NormalLoadingPlugin.isDeobf ? "displayGuiScreen" : "func_147108_a";
        String screen = "Lnet/minecraft/client/gui/GuiScreen;";
        String hooks = "mirror/normalasm/core/NormalHooks$DimensionChange";

        for (MethodNode method : node.methods) {
            boolean opening = method.name.equals(display) && method.desc.equals("(" + screen + ")V");
            if (!opening && !method.name.equals(handleJoinGame) && !method.name.equals(handleRespawn)) continue;

            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != INVOKEVIRTUAL) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (opening) {
                    if (!call.owner.equals("net/minecraftforge/client/event/GuiOpenEvent") || !call.name.equals("getGui") || !call.desc.equals("()" + screen)) continue;
                    method.instructions.insert(call, new MethodInsnNode(INVOKESTATIC, hooks, "filter", "(" + screen + ")" + screen, false));
                } else {
                    if (!call.owner.equals("net/minecraft/client/Minecraft") || !call.name.equals(display) || !call.desc.equals("(" + screen + ")V")) continue;
                    AbstractInsnNode previous = call.getPrevious();
                    if (previous.getOpcode() != INVOKESPECIAL || !((MethodInsnNode) previous).owner.equals("net/minecraft/client/gui/GuiDownloadTerrain")) continue;
                    method.instructions.set(call, new MethodInsnNode(INVOKESTATIC, hooks, "display", "(Lnet/minecraft/client/Minecraft;" + screen + ")V", false));
                }
                break;
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] fixMC30845(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String orientCamera = !NormalLoadingPlugin.isDeobf ? "func_78467_g" : "orientCamera";
        String rayTraceBlocksOld = !NormalLoadingPlugin.isDeobf ? "func_72933_a" : "rayTraceBlocks";
        String rayTraceBlocksNew = !NormalLoadingPlugin.isDeobf ? "func_147447_a" : "rayTraceBlocks";

        for (MethodNode method : node.methods) {
            if (method.name.equals(orientCamera)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == INVOKEVIRTUAL) {
                        MethodInsnNode invokeVirtual = (MethodInsnNode) instruction;
                        if (invokeVirtual.name.equals(rayTraceBlocksOld)) {
                            iter.set(new InsnNode(ICONST_0));
                            iter.add(new InsnNode(ICONST_1));
                            iter.add(new InsnNode(ICONST_1));
                            iter.add(new MethodInsnNode(
                                    invokeVirtual.getOpcode(),
                                    invokeVirtual.owner,
                                    rayTraceBlocksNew,
                                    "(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;ZZZ)Lnet/minecraft/util/math/RayTraceResult;",
                                    false));
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] fixMC31681(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String updateRenderer = !NormalLoadingPlugin.isDeobf ? "func_78464_a" : "updateRenderer";
        String renderDistanceChunks = !NormalLoadingPlugin.isDeobf ? "field_151451_c" : "renderDistanceChunks";

        for (MethodNode method : node.methods) {
            if (method.name.equals(updateRenderer)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == GETFIELD) {
                        FieldInsnNode getField = (FieldInsnNode) instruction;
                        if (getField.name.equals(renderDistanceChunks)) {
                            iter.remove(); // GETFIELD
                            iter.previous();
                            iter.remove(); // GETFIELD
                            iter.previous();
                            iter.remove(); // GETFIELD
                            iter.previous();
                            iter.remove(); // ALOAD 0
                            iter.next();
                            iter.remove(); // I2F
                            iter.next();
                            iter.remove(); // LDC 32.0
                            iter.next();
                            iter.set(new InsnNode(FCONST_1)); // Replaces FDIV
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] disappearingEntitiesRenderGlobalFix(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String setupTerrain = !NormalLoadingPlugin.isDeobf ? "func_174970_a" : "setupTerrain";
        String renderChunkBoundingBox = !NormalLoadingPlugin.isDeobf ? "field_178591_c" : "boundingBox";

        for (MethodNode method : node.methods) {
            if (method.name.equals(setupTerrain)) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == GETFIELD) {
                        FieldInsnNode getField = (FieldInsnNode) instruction;
                        if (getField.name.equals(renderChunkBoundingBox)) {
                            iter.set(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/patches/RenderGlobalPatch", "getCorrectBoundingBox", "(Lnet/minecraft/client/renderer/chunk/RenderChunk;)Lnet/minecraft/util/math/AxisAlignedBB;", false));
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private byte[] disappearingEntitiesRenderChunkFix(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);

        String renderChunkBoundingBox = !NormalLoadingPlugin.isDeobf ? "field_178591_c" : "boundingBox";

        for (MethodNode method : node.methods) {
            /* OptiFine adds this */
            if (method.name.equals("isBoundingBoxInFrustum")) {
                ListIterator<AbstractInsnNode> iter = method.instructions.iterator();
                while (iter.hasNext()) {
                    AbstractInsnNode instruction = iter.next();
                    if (instruction.getOpcode() == GETFIELD) {
                        FieldInsnNode getField = (FieldInsnNode) instruction;
                        if (getField.name.equals(renderChunkBoundingBox)) {
                            iter.set(new MethodInsnNode(INVOKESTATIC, "mirror/normalasm/patches/RenderGlobalPatch", "getCorrectBoundingBox", "(Lnet/minecraft/client/renderer/chunk/RenderChunk;)Lnet/minecraft/util/math/AxisAlignedBB;", false));
                        }
                    }
                }
            }
        }

        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

}
