package dev.toka.regions;

import cn.nukkit.Player;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.Listener;
import cn.nukkit.event.plugin.PluginEnableEvent;
import cn.nukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/** Offers the household desk to the roles of tokaNPC, reached by reflection; without tokaNPC nothing happens. */
final class NpcLink implements Listener {
    private static final String NPC = "tokaNPC";
    private final Main plugin;

    NpcLink(Main plugin) { this.plugin = plugin; }

    /** tokaNPC may start after this plugin; it drops the actions itself when this one stops. */
    @EventHandler public void onPluginEnable(PluginEnableEvent event) {
        if (event.getPlugin().getName().equals(NPC)) plugin.getServer().getScheduler().scheduleTask(plugin, this::register);
    }

    void register() {
        Plugin npc = plugin.getServer().getPluginManager().getPlugin(NPC);
        if (npc == null || !npc.isEnabled()) return;
        try {
            register(Class.forName("dev.toka.npc.Main", true, npc.getClass().getClassLoader()));
        } catch (ReflectiveOperationException | LinkageError error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            plugin.getLogger().warning(NPC + ": " + cause);
        }
    }

    void register(Class<?> api) throws ReflectiveOperationException {
        BiPredicate<Player, Map<String, String>> available = (player, args) -> player.hasPermission("tokaregions.use");
        BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>> run = (player, args) -> {
            if (!player.hasPermission("tokaregions.use") || !plugin.windows().deskOpens(player)) return result("closed");
            plugin.windows().desk(player);
            return result("done");
        };
        var console = plugin.getServer().getConsoleSender();
        api.getMethod("registerAction", Plugin.class, String.class, String.class, String.class, String[].class, String[].class, BiPredicate.class, BiFunction.class)
                .invoke(null, plugin, "regions.household", plugin.text(console, "npc.household.name"), plugin.text(console, "npc.household.text"),
                        new String[0], new String[0], available, run);
    }

    private static CompletionStage<Map<String, String>> result(String code) {
        return CompletableFuture.completedFuture(Map.of("result", code));
    }
}
