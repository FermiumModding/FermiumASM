package mirror.normalasm.client.sprite;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ColorHandlerEvent;
import net.minecraftforge.client.resource.ISelectiveResourceReloadListener;
import net.minecraftforge.client.resource.VanillaResourceType;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import mirror.normalasm.NormalLogger;
import mirror.normalasm.NormalReflector;
import mirror.normalasm.common.internal.mixins.TextureMapAccessor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.stream.Collectors;

public class FramesTextureData extends ArrayList<int[][]> {

    private static final Class<?> FOAMFIX_SPRITE = NormalReflector.getNullableClass("pl.asie.foamfix.client.FastTextureAtlasSprite");
    private static final int INACTIVITY_THRESHOLD = 20;
    private static final int LOADING = -1;
    private static final Object MIPMAP_LOCK = new Object();

    private static volatile boolean canReload = true;

    private static final Set<FramesTextureData> tickingSpritesSet = new ReferenceLinkedOpenHashSet<>();

    @SubscribeEvent
    public static void registerEvictionListener(ColorHandlerEvent.Block event) {
        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager()).registerReloadListener((ISelectiveResourceReloadListener) (manager, predicate) -> {
            if (predicate.test(VanillaResourceType.MODELS)) {
                canReload = false;
                int count = 0;
                Set<Class<?>> skippedSpriteClasses = new ObjectOpenHashSet<>();
                try {
                    synchronized (tickingSpritesSet) {
                        tickingSpritesSet.clear();
                    }
                    for (TextureAtlasSprite sprite : ((TextureMapAccessor) Minecraft.getMinecraft().getTextureMapBlocks()).getMapRegisteredSprites().values()) {
                        if (!sprite.hasAnimationMetadata()) {
                            if (sprite.getClass() == FOAMFIX_SPRITE || sprite.getClass() == TextureAtlasSprite.class) {
                                count++;
                                sprite.setFramesTextureData(new FramesTextureData(sprite));
                            } else {
                                skippedSpriteClasses.add(sprite.getClass());
                            }
                        }
                    }
                } catch (Throwable t) {
                    t.printStackTrace();
                }
                NormalLogger.instance.info("Evicted {} sprites' frame texture data", count);
                NormalLogger.instance.debug("While evicting sprites' frame texture data, the following classes were skipped: [{}]", skippedSpriteClasses.stream().map(Class::getName).collect(Collectors.joining(", ")));
                canReload = true;
            }
        });
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            FramesTextureData[] toTick;
            synchronized (tickingSpritesSet) {
                int size = tickingSpritesSet.size();
                if (size == 0) {
                    return;
                }
                toTick = tickingSpritesSet.toArray(new FramesTextureData[size]);
            }
            for (FramesTextureData data : toTick) {
                data.tick();
            }
        }
    }

    private final TextureAtlasSprite sprite;

    private int ticksInactive;

    public FramesTextureData(TextureAtlasSprite sprite) {
        super();
        this.sprite = sprite;
        this.ticksInactive = INACTIVITY_THRESHOLD + 1;
    }

    public boolean tick() {
        synchronized (this) {
            this.ticksInactive++;
            if (this.ticksInactive == INACTIVITY_THRESHOLD) {
                this.clear();
                synchronized (tickingSpritesSet) {
                    tickingSpritesSet.remove(this);
                }
                return true;
            }
            return false;
        }
    }

    private void markActive() {
        if (this.ticksInactive != LOADING) {
            this.ticksInactive = 0;
        }
        synchronized (tickingSpritesSet) {
            tickingSpritesSet.add(this);
        }
    }

    @Override
    public int[][] get(int index) {
        synchronized (this) {
            if (canReload && this.ticksInactive != LOADING && super.isEmpty()) {
                load(true);
            }
            markActive();
            return super.get(index);
        }
    }

    @Override
    public int size() {
        synchronized (this) {
            if (canReload && this.ticksInactive != LOADING && super.isEmpty()) {
                load(false);
            }
            markActive();
            return super.size();
        }
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public void clear() {
        synchronized (this) {
            super.clear();
            trimToSize();
        }
    }

    private void load(boolean required) {
        this.ticksInactive = LOADING;
        try {
            ResourceLocation location = getLocation();
            IResourceManager resourceManager = Minecraft.getMinecraft().getResourceManager();
            TextureMap textureMap = Minecraft.getMinecraft().getTextureMapBlocks();
            if (sprite.hasCustomLoader(resourceManager, location)) {
                sprite.load(resourceManager, location, rl -> textureMap.getAtlasSprite(rl.toString()));
            } else {
                int mipLevels = Minecraft.getMinecraft().gameSettings.mipmapLevels;
                try (IResource resource = resourceManager.getResource(location)) {
                    sprite.loadSpriteFrames(resource, mipLevels + 1);
                } catch (IOException e) {
                    super.clear();
                    String message = "Failed to reload sprite " + sprite.getIconName() + " from " + location;
                    if (required) {
                        throw new UncheckedIOException(message, e);
                    }
                    NormalLogger.instance.warn(message, e);
                    return;
                }
                /* generate mipmaps, as loadSpriteFrames doesn't actually fill them in */
                if (mipLevels > 0) {
                    int width = sprite.getIconWidth();
                    synchronized (MIPMAP_LOCK) {
                        for (int i = 0; i < super.size(); i++) {
                            int[][] frame = super.get(i);
                            if (frame != null) {
                                super.set(i, TextureUtil.generateMipmapData(mipLevels, width, frame));
                            }
                        }
                    }
                }
            }
        } finally {
            this.ticksInactive = 0;
        }
    }

    private ResourceLocation getLocation() {
        String[] parts = ResourceLocation.splitObjectName(sprite.getIconName());
        return new ResourceLocation(parts[0], String.format("%s/%s%s", Minecraft.getMinecraft().getTextureMapBlocks().getBasePath(), parts[1], ".png"));
    }
}
