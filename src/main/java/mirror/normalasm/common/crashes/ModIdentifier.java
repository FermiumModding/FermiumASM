package mirror.normalasm.common.crashes;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraftforge.fml.common.FMLContainer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.MinecraftDummyContainer;
import net.minecraftforge.fml.common.ModContainer;
import mirror.normalasm.NormalLogger;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

// TODO: grab packages from ASMDataTable?
public class ModIdentifier {

    public static Set<ModContainer> identifyFromStacktrace(Throwable e) {
        Map<Path, Set<ModContainer>> modMap = makeModMap();
        HashSet<String> classes = new LinkedHashSet<>();
        while (e != null) {
            for (StackTraceElement element : e.getStackTrace()) {
                classes.add(element.getClassName());
            }
            e = e.getCause();
        }
        Set<ModContainer> mods = new LinkedHashSet<>();
        for (String className : classes) {
            mods.addAll(identifyFromClass(className, modMap));
        }
        return mods;
    }

    public static Set<ModContainer> identifyFromClass(String className) {
        return identifyFromClass(className, makeModMap());
    }

    private static Set<ModContainer> identifyFromClass(String className, Map<Path, Set<ModContainer>> modMap) {
        // Skip identification for Mixin, one's mod copy of the library is shared with all other mods
        if (className.startsWith("org.spongepowered.asm.mixin.") || className.startsWith("sun.") || className.startsWith("java.")) {
            return Collections.emptySet();
        }
        String untransformedName = untransformName(Launch.classLoader, className);
        try {
            URL url = Launch.classLoader.getResource(untransformedName.replace('.', '/') + ".class");
            NormalLogger.instance.debug("{} = {} = {}", className, untransformedName, url);
            if (url == null) {
                NormalLogger.instance.warn("Failed to identify {} (untransformed name: {})", className, untransformedName);
                return Collections.emptySet();
            }
            if ("jar".equals(url.getProtocol())) {
                String path = url.getPath();
                int separator = path.lastIndexOf("!/");
                if (separator < 0) {
                    return Collections.emptySet();
                }
                url = new URL(path.substring(0, separator));
            }
            if (!"file".equals(url.getProtocol())) {
                return Collections.emptySet();
            }
            Path source = sourcePath(Paths.get(url.toURI()));
            return modMap.getOrDefault(source, Collections.emptySet());
        } catch (URISyntaxException | IOException | IllegalArgumentException | SecurityException e) {
            NormalLogger.instance.debug("Could not resolve the source of {}", className, e);
            return Collections.emptySet();
        }
    }

    private static Path sourcePath(Path path) throws IOException {
        try {
            return path.toRealPath();
        } catch (NoSuchFileException e) {
            if (Files.isSymbolicLink(path)) {
                throw e;
            }
            return path.toFile().getCanonicalFile().toPath();
        }
    }

    private static Map<Path, Set<ModContainer>> makeModMap() {
        Map<Path, Set<ModContainer>> modMap = new Object2ObjectOpenHashMap<>();
        for (ModContainer mod : Loader.instance().getModList()) {
            if (mod instanceof MinecraftDummyContainer || mod instanceof FMLContainer) {
                continue;
            }
            try {
                File source = mod.getSource();
                if (source != null) {
                    modMap.computeIfAbsent(sourcePath(source.toPath()), k -> new ObjectArraySet<>()).add(mod);
                }
            } catch (IOException | InvalidPathException | SecurityException e) {
                NormalLogger.instance.debug("Could not resolve mod source", e);
            }
        }
        return modMap;
    }

    private static String untransformName(LaunchClassLoader launchClassLoader, String className) {
        try {
            Method untransformNameMethod = LaunchClassLoader.class.getDeclaredMethod("untransformName", String.class);
            untransformNameMethod.setAccessible(true);
            return (String) untransformNameMethod.invoke(launchClassLoader, className);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

}
