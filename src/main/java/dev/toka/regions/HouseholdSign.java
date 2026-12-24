package dev.toka.regions;

import cn.nukkit.Player;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** The household desk sign (tokaSigns type household): a click opens the desk window. Registered by reflection, so neither plugin links the other. */
final class HouseholdSign {
    static final String TYPE = "household";
    private final Main plugin;
    private Class<?> api;

    HouseholdSign(Main plugin) { this.plugin = plugin; }

    boolean register() {
        try {
            var signs = plugin.getServer().getPluginManager().getPlugin("tokaSigns");
            if (signs == null || !signs.isEnabled()) return false;
            ClassLoader loader = signs.getClass().getClassLoader();
            Class<?> main = Class.forName("dev.toka.signs.Main", true, loader);
            Class<?> action = Class.forName("dev.toka.signs.Main$Action", true, loader);
            Class<?> definition = Class.forName("dev.toka.signs.Main$Definition", true, loader);
            Object execute = Proxy.newProxyInstance(loader, new Class[]{action}, (p, m, a) ->
                    m.getDeclaringClass() == Object.class ? plain(p, m, a) : open((Player) a[0]));
            Object prepare = Proxy.newProxyInstance(loader, new Class[]{definition}, (p, m, a) ->
                    m.getDeclaringClass() == Object.class ? plain(p, m, a) : face((Player) a[0]));
            var console = plugin.getServer().getConsoleSender();
            main.getMethod("registerType", cn.nukkit.plugin.Plugin.class, String.class, String.class, String.class, String[].class)
                    .invoke(null, plugin, TYPE, plugin.text(console, "signType.name"), plugin.text(console, "signType.guide"), new String[0]);
            main.getMethod("registerAction", String.class, action).invoke(null, TYPE, execute);
            main.getMethod("registerDefinition", String.class, definition).invoke(null, TYPE, prepare);
            api = main;
            return true;
        } catch (ReflectiveOperationException | LinkageError | IllegalStateException error) {
            plugin.getLogger().warning("tokaSigns: " + error);
            return false;
        }
    }

    void unregister() {
        if (api == null) return;
        try {
            api.getMethod("unregisterType", cn.nukkit.plugin.Plugin.class, String.class).invoke(null, plugin, TYPE);
            api.getMethod("unregisterAction", String.class).invoke(null, TYPE);
            api.getMethod("unregisterDefinition", String.class).invoke(null, TYPE);
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
        api = null;
    }

    private static Object plain(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "toString" -> "tokaRegions household sign";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> null;
        };
    }

    /** The four lines of the sign. */
    private String[] face(Player player) {
        return new String[]{plugin.text(player, "sign.title"), plugin.text(player, "sign.line2"), plugin.text(player, "sign.line3"), ""};
    }

    private boolean open(Player player) {
        plugin.windows().desk(player);
        return true;
    }
}
