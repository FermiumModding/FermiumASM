package mirror.normalasm.common.java;

import com.google.common.base.Stopwatch;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import mirror.normalasm.NormalLogger;
import mirror.normalasm.NormalReflector;

import java.lang.invoke.MethodHandle;
import java.security.*;
import java.util.ConcurrentModificationException;
import java.util.Enumeration;
import java.util.Map;

@SuppressWarnings("all")
public class JavaFixes {

    private static final MethodHandle SECURECLASSLOADER$PDCACHE$GETTER = NormalReflector.resolveFieldGetter(SecureClassLoader.class, "pdcache");
    private static final MethodHandle PERMISSION$NAME$SETTER = SECURECLASSLOADER$PDCACHE$GETTER == null
            ? null : NormalReflector.resolveFieldSetter(Permission.class, "name");

    public static final JavaFixes INSTANCE = new JavaFixes();

    private JavaFixes() {
        run();
    }

    private void run() {
        if (PERMISSION$NAME$SETTER == null) {
            return;
        }
        Stopwatch stopwatch = Stopwatch.createStarted();
        try {
            Map<CodeSource, ProtectionDomain> pdcache = (Map<CodeSource, ProtectionDomain>) SECURECLASSLOADER$PDCACHE$GETTER.invoke(Launch.classLoader);
            ObjectOpenHashSet<String> names = null;
            for (ProtectionDomain pd : pdcache.values()) {
                PermissionCollection pc = pd.getPermissions();
                if (pc != null) {
                    Enumeration<Permission> perms = pc.elements();
                    while (perms.hasMoreElements()) {
                        Permission perm = perms.nextElement();
                        if (names == null) {
                            names = new ObjectOpenHashSet<>(pdcache.size());
                        }
                        String name = perm.getName();
                        String canonical = names.addOrGet(name);
                        if (canonical != name) {
                            PERMISSION$NAME$SETTER.invokeExact(perm, canonical);
                        }
                    }
                }
            }
        }
        catch (ConcurrentModificationException ignored) { } // Swallow it, we don't care enough about the CME here
        catch (Throwable t) {
            t.printStackTrace();
        }
        NormalLogger.instance.info("Took {} to canonicalize Java's FilePermission caches.", stopwatch.stop());
    }

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        run();
    }

}
