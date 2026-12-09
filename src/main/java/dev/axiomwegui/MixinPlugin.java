package dev.axiomwegui;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * Mixin config plugin and hook health tracker. Mixins into Axiom's and WorldEdit's private internals
 * apply with {@code require = 0} and a non-required config, so a changed internal is skipped with a
 * warning instead of crashing Minecraft at startup. Every mixin handler calls {@link #mark} as soon
 * as it runs, proving its hook is alive; {@link #degrade} turns a subsystem off permanently.
 * The WorldEdit menu shows the degraded subsystems ({@link #degraded()}).
 */
public final class MixinPlugin implements IMixinConfigPlugin {
    /** Hooks known to be running, as "subsystem" or "subsystem.hook" keys. */
    private static final Map<String, Boolean> MARKED = new ConcurrentHashMap<>();
    /** Subsystems that are off, with the reason they failed. */
    private static final Map<String, String> DEGRADED = new ConcurrentHashMap<>();

    /** Which subsystem(s) each mixin of the main config belongs to, by simple class name. */
    private static final Map<String, List<String>> SUBSYSTEMS = Map.ofEntries(
        Map.entry("BuilderToolManagerMixin", List.of("commands")),
        Map.entry("BuilderToolSelectionStateMixin", List.of("commands")),
        Map.entry("BulkSectionAccessMixin", List.of("journal")),
        Map.entry("ClientLevelMixin", List.of("journal")),
        Map.entry("ClientPacketListenerMixin", List.of("commands")),
        Map.entry("ClientTickMixin", List.of("commands")),
        Map.entry("CoreMcPlayerMixin", List.of("output")),
        Map.entry("DispatcherAccessor", List.of("journal")),
        Map.entry("DispatcherMixin", List.of("journal")),
        Map.entry("EditorUIMixin", List.of("ui")),
        Map.entry("EraseBuilderToolMixin", List.of("commands")),
        Map.entry("LevelChunkSectionMixin", List.of("journal")),
        // Only the tree-feature setBlockAndUpdate capture depends on this mixin. WorldEdit 7.2.15
        // (MC 1.20.1) has no stand-in level at all: that is normal there (see EXPECTS_JOURNAL_PROXY),
        // not a degraded subsystem.
        Map.entry("LevelDelegateProxyMixin", List.of("journal.proxy")),
        Map.entry("LevelSetBlockMixin", List.of("journal")),
        Map.entry("LocalSessionMixin", List.of("journal", "tools", "brush", "clicktools")),
        Map.entry("MainMenuBarMixin", List.of("ui")),
        Map.entry("MaskManagerAccessor", List.of("mask")),
        Map.entry("PlatformCommandManagerMixin", List.of("commands")),
        Map.entry("SinglePickaxeMixin", List.of("journal", "clicktools")),
        Map.entry("ToolManagerMixin", List.of("tools", "clicktools")),
        Map.entry("WorldEditMixin", List.of("wand"))
    );

    /**
     * Target members of the accessor mixins, as "kind:name" entries. Accessor and invoker mixins
     * ignore injector require levels: if the member was renamed, Mixin throws
     * {@code InvalidAccessorException} while the target class loads, which would crash the game.
     */
    private static final Map<String, List<String>> ACCESSOR_MEMBERS = Map.of(
        "MaskManagerAccessor", List.of("field:configuredMask"),
        // No getHistoryPath: Axiom 6.2.0 removed that Dispatcher method; AxiomHistory reads the
        // history path reflectively (6.2.0 field activeHistoryPath / 6.1.5 method getHistoryPath).
        "DispatcherAccessor", List.of("field:history", "method:applyPendingHistory"),
        // @Shadow of CoreMcServerLevelDelegateProxy's private setBlock: renamed shadow = crash at target load.
        "LevelDelegateProxyMixin", List.of("method:setBlock")
    );

    /**
     * Whether this WorldEdit line has the server-level delegate proxy the tree/feature capture hooks.
     * It appeared in WorldEdit 7.3 (MC 1.21.1); on 1.20.1 (7.2.15) its absence is expected and must not
     * be reported as a degraded subsystem in the menu.
     */
    private static final String MISSING_PROXY_OK_MIXIN = "LevelDelegateProxyMixin";
    //? if >=1.21.1 {
    private static final boolean EXPECTS_JOURNAL_PROXY = true;
    //?} else {
    //private static final boolean EXPECTS_JOURNAL_PROXY = false;
    //?}

    // Public no-arg constructor: Sponge Mixin instantiates the config plugin reflectively, and a
    // private constructor makes it fail with IllegalAccessException at startup.
    public MixinPlugin() {
    }

    /** A hook ran: its subsystem works, unless it was already turned off. */
    public static void mark(String hook) {
        if (!DEGRADED.containsKey(hook)) {
            MARKED.put(hook, Boolean.TRUE);
        }
    }

    /** True if the hook has proven itself alive at least once. */
    public static boolean isMarked(String hook) {
        return MARKED.containsKey(hook);
    }

    /** True if the subsystem is off. */
    public static boolean isDegraded(String subsystem) {
        return DEGRADED.containsKey(subsystem);
    }

    /** The subsystems that are off, e.g. for a status display. */
    public static Set<String> degraded() {
        return Set.copyOf(DEGRADED.keySet());
    }

    /** Turns a subsystem off permanently and logs why, once. */
    public static void degrade(String subsystem, String reason) {
        String first = DEGRADED.putIfAbsent(subsystem, reason == null ? "?" : reason);
        if (first == null) {
            AxiomWorldEditGui.LOGGER.warn("The '{}' feature of Axiom WorldEdit GUI is degraded and turned off: {}",
                subsystem, reason);
        }
    }

    /** Turns a subsystem off permanently and logs the throwable, once. */
    public static void degrade(String subsystem, Throwable t) {
        String first = DEGRADED.putIfAbsent(subsystem, t == null ? "?" : t.toString());
        if (first == null) {
            AxiomWorldEditGui.LOGGER.warn("The '{}' feature of Axiom WorldEdit GUI is degraded and turned off",
                subsystem, t);
        }
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String name = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        List<String> subsystems = SUBSYSTEMS.get(name);
        if (subsystems == null) {
            return true;
        }
        if (!classPresent(targetClassName)) {
            if (name.equals(MISSING_PROXY_OK_MIXIN) && !EXPECTS_JOURNAL_PROXY) {
                // WorldEdit 7.2.15 has no delegate proxy by design: skip silently, journal stays healthy.
                return false;
            }
            for (String subsystem : subsystems) {
                degrade(subsystem, targetClassName + " was not found");
            }
            return false;
        }
        List<String> members = ACCESSOR_MEMBERS.get(name);
        if (members != null && !membersPresent(targetClassName, members)) {
            for (String subsystem : subsystems) {
                degrade(subsystem, "the private members of " + targetClassName + " that " + name + " needs were changed");
            }
            return false;
        }
        return true;
    }

    /**
     * Reads the target class's bytecode (without loading it) and checks that every accessor target
     * member is still there. The ASM tree API is not on the addon's compile classpath, so the
     * {@code ClassNode} is walked with reflection. Failing to read the class also counts as missing:
     * applying the accessor anyway could crash the game, while degrading only turns a feature off.
     */
    private static boolean membersPresent(String targetClassName, List<String> members) {
        try {
            Object node = readClassNode(targetClassName);
            if (node == null) {
                return false;
            }
            for (String member : members) {
                int colon = member.indexOf(':');
                String kind = member.substring(0, colon);
                String memberName = member.substring(colon + 1);
                if (!hasMember(node, "field".equals(kind) ? "fields" : "methods", memberName)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            AxiomWorldEditGui.LOGGER.warn("Could not read {} to verify the accessor targets", targetClassName, t);
            return false;
        }
    }

    /**
     * {@code MixinService.getService().getBytecodeProvider().getClassNode(name)} via reflection:
     * the method's {@code org.objectweb.asm.tree.ClassNode} return type is not on the addon's
     * compile classpath, so it cannot be referenced directly. Never loads the target class.
     */
    private static Object readClassNode(String targetClassName) throws ReflectiveOperationException {
        Object provider = MixinService.getService().getBytecodeProvider();
        Method getClassNode = provider.getClass().getMethod("getClassNode", String.class);
        return getClassNode.invoke(provider, targetClassName);
    }

    private static boolean hasMember(Object node, String listName, String memberName) {
        try {
            List<?> list = (List<?>) node.getClass().getField(listName).get(node);
            for (Object member : list) {
                if (memberName.equals(member.getClass().getField("name").get(member))) {
                    return true;
                }
            }
        } catch (ReflectiveOperationException | ClassCastException e) {
            AxiomWorldEditGui.LOGGER.warn("Could not inspect the {} of the mixin target node", listName, e);
        }
        return false;
    }

    /** Looks the class up by resource name, without loading it (loading it here would bypass mixins). */
    private static boolean classPresent(String className) {
        String path = className.replace('.', '/') + ".class";
        ClassLoader loader = MixinPlugin.class.getClassLoader();
        if (loader == null) {
            loader = ClassLoader.getSystemClassLoader();
        }
        if (loader != null && loader.getResource(path) != null) {
            return true;
        }
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null && context.getResource(path) != null;
    }
}
