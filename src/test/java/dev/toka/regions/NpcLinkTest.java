package dev.toka.regions;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.plugin.Plugin;
import dev.toka.regions.form.RegionWindow;
import org.junit.Test;

import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

public class NpcLinkTest {
    private static BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>> run;

    public static final class Api {
        public static void registerAction(Plugin owner, String id, String name, String description, String[] required, String[] optional,
                BiPredicate<Player, Map<String, String>> available, BiFunction<Player, Map<String, String>, CompletionStage<Map<String, String>>> action) {
            run = action;
        }
    }

    private static String result(Player player) {
        return run.apply(player, Map.of()).toCompletableFuture().join().get("result");
    }

    @Test public void theDeskOpensOnlyWhenItWouldShowAWindow() throws Exception {
        Main plugin = mock(Main.class);
        RegionWindow windows = mock(RegionWindow.class);
        when(plugin.getServer()).thenReturn(mock(Server.class));
        when(plugin.windows()).thenReturn(windows);
        new NpcLink(plugin).register(Api.class);
        Player player = mock(Player.class);
        when(windows.deskOpens(player)).thenReturn(true);
        assertEquals("closed", result(player));
        when(player.hasPermission("tokaregions.use")).thenReturn(true);
        assertEquals("done", result(player));
        verify(windows).desk(player);
        when(windows.deskOpens(player)).thenReturn(false);
        assertEquals("closed", result(player));
        verify(windows, times(1)).desk(player);
    }
}
