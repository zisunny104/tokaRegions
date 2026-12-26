package dev.toka.regions;

import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import dev.toka.regions.link.ProfilesLink;
import dev.toka.regions.model.Region;
import dev.toka.regions.storage.RegionRepository;
import dev.toka.regions.storage.RegionRepository.Request;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Household changes by players. A player asks at a household desk; the request waits for household.wait-hours. In that time the player
 * can take it back and an administrator can turn it down or let it through at once; when nobody does, it takes effect by itself.
 * Every change that goes through is written to the player's note by {@link ProfilesLink#auditLine}.
 */
public final class HouseholdDesk {
    /** Why a request was not made. */
    public enum Refusal { LOCKED, PENDING, SAME, USED, NOT_REGISTRABLE, NO_PROFILE, NO_MONEY, NO_ACCOUNT }

    private final Main plugin;
    private final RegionRepository repository;
    private final List<Request> requests = new ArrayList<>();

    HouseholdDesk(Main plugin, RegionRepository repository) {
        this.plugin = plugin;
        this.repository = repository;
        try { requests.addAll(repository.loadRequests()); } catch (IOException unreadable) { plugin.getLogger().error("household-requests: " + unreadable.getMessage()); }
        plugin.getServer().getScheduler().scheduleRepeatingTask(plugin, this::tick, 20 * 60);
    }

    public synchronized List<Request> pending() { return List.copyOf(requests); }

    public synchronized Optional<Request> of(UUID player) { return requests.stream().filter(r -> r.player().equals(player)).findFirst(); }

    private long waitMillis() { return Math.max(0L, (long) (plugin.getConfig().getDouble("household.wait-hours", 48) * 3600_000L)); }

    /** Null when the player may ask for this region now, otherwise the reason. */
    public synchronized Refusal check(UUID player, Region target) {
        if (!plugin.getConfig().getBoolean("household.player-change", false)) return Refusal.LOCKED;
        if (plugin.householdRegions().stream().noneMatch(v -> v.id().equals(target.id()))) return Refusal.NOT_REGISTRABLE;
        if (of(player).isPresent()) return Refusal.PENDING;
        var current = plugin.profiles().affiliation(player);
        if (current.isPresent() && current.get().equals(target.id())) return Refusal.SAME;
        int limit = plugin.getConfig().getInt("household.self-limit", 1);
        if (limit > 0 && plugin.profiles().selfChanges(player) >= limit) return Refusal.USED;
        return null;
    }

    /** Files the request; null when it was made, otherwise why not. */
    public long fee() { return Math.max(0L, plugin.getConfig().getLong("household.fee", 0)); }

    /** The share of the fee that is kept when a player takes a request back, in percent (0 to 100). */
    public int cancelPercent() { return Math.max(0, Math.min(100, plugin.getConfig().getInt("household.cancel-fee-percent", 20))); }

    public synchronized Refusal submit(Player player, Region target) {
        Refusal refusal = check(player.getUniqueId(), target);
        if (refusal != null) return refusal;
        long fee = fee();
        if (fee > 0) {
            if (!target.hasAccount()) return Refusal.NO_ACCOUNT;
            if (plugin.economy().balance(player.getUniqueId()).orElse(0L) < fee) return Refusal.NO_MONEY;
        }
        long now = System.currentTimeMillis();
        Request request = new Request(player.getUniqueId(), plugin.profiles().affiliation(player.getUniqueId()).orElse(null), target.id(), now, now + waitMillis(), fee);
        requests.add(request);
        save();
        if (fee > 0) plugin.economy().transfer(player.getUniqueId(), target.id(), fee, "household-pay-" + player.getUniqueId() + "-" + now)
                .whenComplete((status, error) -> {
                    if (error == null && "OK".equals(status)) return;
                    synchronized (this) { if (requests.remove(request)) save(); }
                    plugin.getServer().getScheduler().scheduleTask(plugin, () -> player.sendMessage(plugin.text(player, "household.payFailed")));
                });
        String from = plugin.profiles().affiliation(player.getUniqueId()).flatMap(plugin.regions()::get).map(Region::name).orElse("-");
        plugin.getLogger().info(plugin.text(plugin.getServer().getConsoleSender(), "household.logAsked", player.getName(), from, target.name()));
        plugin.getServer().getOnlinePlayers().values().stream().filter(this::reviewer)
                .forEach(admin -> admin.sendMessage(plugin.text(admin, "household.adminAsked", player.getName(), target.name())));
        return null;
    }

    public boolean reviewer(CommandSender sender) {
        return sender.hasPermission("tokaregions.household.admin") || sender.hasPermission("tokaregions.admin");
    }

    /** The player takes the request back. Returns what is paid back (0 when it was free), or -1 when there was no request. */
    public synchronized long cancel(UUID player) {
        Optional<Request> found = of(player);
        if (found.isEmpty()) return -1;
        requests.remove(found.get());
        save();
        long back = found.get().paid() - Math.round(found.get().paid() * cancelPercent() / 100.0);
        refund(found.get(), back, "cancel");
        return back;
    }

    /** Pays {@code amount} of what the request paid back from the region's account to the player. */
    private void refund(Request request, long amount, String why) {
        if (request.paid() <= 0 || amount <= 0) return;
        plugin.economy().transfer(request.to(), request.player(), amount, "household-refund-" + why + "-" + request.player() + "-" + request.created())
                .whenComplete((status, error) -> {
                    if (error != null || !"OK".equals(status))
                        plugin.getLogger().warning(plugin.text(plugin.getServer().getConsoleSender(), "household.logRefundFailed", name(request.player()), amount, String.valueOf(error == null ? status : error.getMessage())));
                });
    }

    /** An administrator lets the request through now. */
    public synchronized boolean approve(UUID player, String by) {
        Optional<Request> found = of(player);
        if (found.isEmpty()) return false;
        requests.remove(found.get());
        save();
        apply(found.get(), by);
        return true;
    }

    /** An administrator turns the request down. */
    public synchronized boolean reject(UUID player, String by) {
        Optional<Request> found = of(player);
        if (found.isEmpty()) return false;
        requests.remove(found.get());
        save();
        refund(found.get(), found.get().paid(), "reject");
        Player online = plugin.getServer().getPlayer(player).orElse(null);
        if (online != null) online.sendMessage(plugin.text(online, "household.rejected"));
        plugin.getLogger().info(plugin.text(plugin.getServer().getConsoleSender(), "household.logRejected", name(player), by));
        return true;
    }

    private synchronized void tick() {
        long now = System.currentTimeMillis();
        for (Request r : List.copyOf(requests)) {
            if (r.due() > now) continue;
            requests.remove(r);
            save();
            apply(r, "auto");
        }
    }

    private void apply(Request request, String by) {
        Optional<Region> to = plugin.regions().get(request.to());
        if (to.isEmpty()) return;
        String from = plugin.profiles().affiliation(request.player()).flatMap(plugin.regions()::get).map(Region::name).orElse("-");
        CompletableFuture<Void> done = plugin.profiles().setAffiliation(request.player(), request.to());
        done.whenComplete((ok, error) -> plugin.getServer().getScheduler().scheduleTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning(plugin.text(plugin.getServer().getConsoleSender(), "household.logFailed", name(request.player()), String.valueOf(error.getMessage())));
                return;
            }
            // "ok" says who let it through; by=self keeps counting against the player's own allowance.
            plugin.profiles().audit(request.player(), ProfilesLink.auditLine(from, to.get().name(), "self") + " ok=" + by.replaceAll("\s+", "_"));
            plugin.getLogger().info(plugin.text(plugin.getServer().getConsoleSender(), "household.log", name(request.player()), from, to.get().name(), "self/" + by));
            Player online = plugin.getServer().getPlayer(request.player()).orElse(null);
            if (online != null) online.sendMessage(plugin.text(online, "household.approved", to.get().name()));
        }));
    }

    private String name(UUID player) {
        return plugin.getServer().getPlayer(player).map(Player::getName).orElse(player.toString());
    }

    private void save() {
        try { repository.saveRequests(requests); } catch (IOException failure) { plugin.getLogger().error("household-requests: " + failure.getMessage()); }
    }
}
