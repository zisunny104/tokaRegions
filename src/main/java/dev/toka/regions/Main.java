package dev.toka.regions;

import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.PluginCommand;
import cn.nukkit.event.HandlerList;
import cn.nukkit.item.Item;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.Listener;
import cn.nukkit.event.plugin.PluginEnableEvent;
import cn.nukkit.Player;
import cn.nukkit.plugin.Plugin;
import cn.nukkit.plugin.PluginBase;
import dev.toka.i18n.Messages;
import dev.toka.regions.command.RegionCommand;
import dev.toka.regions.link.EconomyLink;
import dev.toka.regions.link.LandLink;
import dev.toka.regions.link.DisplayLink;
import dev.toka.regions.link.LandProvider;
import dev.toka.regions.form.RegionWindow;
import dev.toka.regions.link.ProfilesLink;
import dev.toka.regions.model.Region;
import dev.toka.regions.model.RegionIndex;
import dev.toka.regions.model.TaxAdjustment;
import dev.toka.regions.model.AccessLists;
import dev.toka.regions.storage.RegionRepository;
import dev.toka.storage.Backend;
import dev.toka.storage.DocumentStore;
import dev.toka.storage.StoreConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Switchboard: opens storage, hands the region rules to tokaLand and registers the command and selection tool. */
public final class Main extends PluginBase implements Listener {
    private static volatile Main instance;
    private DocumentStore store;
    private RegionRepository repository;
    private HouseholdDesk desk;
    private HouseholdSign sign;
    private volatile AccessLists access = AccessLists.none();
    private ProfilesLink profiles;
    private EconomyLink economy;
    private SelectionTool selection;
    private RegionCommand command;
    private RegionGuard guard;
    private cn.nukkit.event.Listener dispenseGuard;
    private RegionWindow windows;
    /** Memberships waiting for the player's profile to exist (player to region). */
    private final Map<UUID, UUID> pendingAffiliations = new java.util.concurrent.ConcurrentHashMap<>();
    private LandLink land;
    private final Map<String, Messages> languages = new HashMap<>();
    private volatile RegionIndex regions = new RegionIndex(List.of());
    private volatile List<TaxAdjustment> adjustments = List.of();

    private StatusFile statusFile;

    private java.util.Map<String, Object> statusFields() {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("online", getServer().getOnlinePlayers().size());
        return m;
    }

    @Override public void onEnable() {
        statusFile = StatusFile.start(this, this::statusFields);
        instance = this;
        getServer().getScheduler().scheduleDelayedTask(this, this::applyAllPending, 200);
        saveDefaultConfig();
        try {
            var config = getConfig();
            Path pluginDirectory = getDataFolder().toPath().toAbsolutePath().normalize();
            Path directory = pluginDirectory.resolve(config.getString("storage.directory", "storage")).normalize();
            if (!directory.startsWith(pluginDirectory)) throw new IllegalArgumentException("storage.directory must remain inside the plugin data folder");
            Backend backend = Backend.valueOf(config.getString("storage.backend", "SQLITE").strip().toUpperCase(Locale.ROOT));
            store = DocumentStore.open(new StoreConfig(backend, directory, config.getInt("storage.schema-version", 1)));
            repository = new RegionRepository(store);
            regions = repository.loadRegions();
            adjustments = repository.loadAdjustments();
            access = AccessLists.of(repository.loadAccess());
            repository.loadPending().forEach(p -> pendingAffiliations.put(p.player(), p.region()));
            profiles = new ProfilesLink(getServer());
            getServer().getScheduler().scheduleTask(this, this::listenLegacy);
            land = new LandLink(getServer());
            applyConfig();
            getServer().getPluginManager().registerEvents(this, this);
            desk = new HouseholdDesk(this, repository);
            windows = new RegionWindow(this);
            command = new RegionCommand(this);
            var commands = getServer().getCommandMap();
            var existing = commands.getCommand("region");
            if (existing != null && existing != command) {
                warn("log.commandTaken", ownerOf(existing));
                command = null;
            } else if (!commands.register("tokaRegions", command) || commands.getCommand("region") != command) {
                error("log.commandFailed");
                command = null;
            }
            if (LandProvider.register(this)) info("log.landRegistered");
            ensureAccounts();
            DisplayLink.register(this);
            sign = new HouseholdSign(this);
            if (!sign.register()) getServer().getScheduler().scheduleDelayedTask(this, sign::register, 100);
            getServer().getPluginManager().registerEvents(windows, this);
            var npcs = new NpcLink(this);
            npcs.register();
            getServer().getPluginManager().registerEvents(npcs, this);
            refreshSuggestions();
            info("log.loaded", regions.all().size());
            startPlan();
        } catch (Exception failure) {
            getLogger().error(text(getServer().getConsoleSender(), "log.loadFailed"), failure);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    /** Everything built from config.yml, so that a reload can rebuild it: the money link, the selection tool and the guard. */
    private void applyConfig() {
        var config = getConfig();
        economy = new EconomyLink(getServer(), config.getString("treasury.currency", "money"));
        if (selection != null) HandlerList.unregisterAll(selection);
        selection = new SelectionTool(this, Item.fromString(config.getString("selection.tool", "294:0")));
        getServer().getPluginManager().registerEvents(selection, this);
        if (guard != null) HandlerList.unregisterAll(guard);
        if (dispenseGuard != null) HandlerList.unregisterAll(dispenseGuard);
        guard = null;
        dispenseGuard = null;
        if (config.getBoolean("protection.enforce", true)) {
            guard = new RegionGuard(this, land);
            getServer().getPluginManager().registerEvents(guard, this);
            try {
                Class.forName("cn.nukkit.event.block.BlockDispenseEvent", false, getClass().getClassLoader());
                dispenseGuard = new DispenseGuard(guard);
                getServer().getPluginManager().registerEvents(dispenseGuard, this);
            } catch (ClassNotFoundException ignored) {
                // older cores have no dispense event
            }
        }
    }

    private AutoCloseable plan;
    private dev.toka.regions.plan.PlanControl planControl;
    private volatile dev.toka.regions.plan.PlanSnapshot planSnapshot;
    private static final Set<String> PLAN_FIELDS = Set.of("households", "claims");

    public dev.toka.regions.plan.PlanControl planControl() { return planControl; }

    private String consoleText(String key, Object... args) { return text(getServer().getConsoleSender(), key, args); }

    private void startPlan() {
        planControl = new dev.toka.regions.plan.PlanControl(this, this::refreshPlan, () -> PLAN_FIELDS, this::consoleText, "region");
        getServer().getPluginManager().registerEvents(new cn.nukkit.event.Listener() {
            @cn.nukkit.event.EventHandler public void enabled(cn.nukkit.event.plugin.PluginEnableEvent event) {
                if ("Plan".equals(event.getPlugin().getName())) refreshPlan();
            }
            @cn.nukkit.event.EventHandler public void disabled(cn.nukkit.event.plugin.PluginDisableEvent event) {
                if ("Plan".equals(event.getPlugin().getName())) closePlan();
            }
        }, this);
        getServer().getScheduler().scheduleRepeatingTask(this, this::publishPlan, 20 * 60);
        refreshPlan();
    }

    private void refreshPlan() {
        closePlan();
        try {
            if (!planControl.shouldRegister()) return;
            publishPlan();
            Set<String> fields = new java.util.HashSet<>();
            for (String field : PLAN_FIELDS) if (planControl.options().has(field)) fields.add(field);
            var extension = new dev.toka.regions.plan.PlanExtension(fields, () -> planSnapshot, this::consoleText);
            if (extension.register()) { plan = extension; planControl.registered(true); info("plan.ready"); }
            else warn("plan.unsupported");
        } catch (RuntimeException | LinkageError error) {
            warn("plan.unavailable", error.getClass().getSimpleName());
        }
    }

    private void closePlan() {
        if (planControl != null) planControl.registered(false);
        if (plan == null) return;
        try { plan.close(); }
        catch (Exception | LinkageError error) { warn("plan.unavailable", error.getClass().getSimpleName()); }
        finally { plan = null; }
    }

    /** Counts on the main thread; claims are placed by the middle of their first part. */
    private void publishPlan() {
        var centers = land.claimCenters();
        var claims = new java.util.HashMap<UUID, Long>();
        if (centers != null) for (Object[] at : centers)
            regions.at((String) at[0], (int) at[1], (int) at[2], (int) at[3]).ifPresent(region -> claims.merge(region.id(), 1L, Long::sum));
        String language = getConfig().getString("language", "zh-TW");
        planSnapshot = new dev.toka.regions.plan.PlanSnapshot(regions.all().stream()
                .map(region -> new dev.toka.regions.plan.PlanSnapshot.Row(region.coloredName(language).replaceAll("§.", ""),
                        profiles.population(region.id()), centers == null ? -1 : claims.getOrDefault(region.id(), 0L)))
                .sorted(java.util.Comparator.comparingLong(dev.toka.regions.plan.PlanSnapshot.Row::households).reversed()).toList());
    }

    /** /region reload: config, texts and what was built from them. Regions are read from storage only at start. */
    public void reloadSettings() {
        reloadConfig();
        languages.clear();
        applyConfig();
        ensureAccounts();
        refreshSuggestions();
        if (planControl != null) refreshPlan();
    }

    /** Rebuilds the region names offered in Tab and sends the new list to everyone online. */
    public void refreshSuggestions() {
        if (command == null) return;
        command.refreshNames();
        getServer().getOnlinePlayers().values().forEach(Player::sendCommandData);
    }

    public RegionWindow windows() { return windows; }

    /** protection.outside: one line of config.yml is edited so its comments stay, then the settings are read again. */
    public void setOutside(String mode) throws IOException {
        ConfigEdit.setWord(getDataFolder().toPath().resolve("config.yml"), "protection", "outside", mode.toUpperCase(Locale.ROOT));
        reloadSettings();
    }

    /** The treasury account of a region in words: its id and what it belongs to, or where the money goes when it has none. */
    public String accountText(CommandSender sender, Region region) {
        if (region.hasAccount()) return text(sender, "account.own", region.id(), region.name());
        return regions.mainAccountRegion().map(main -> text(sender, "account.none", main.name())).orElse(text(sender, "account.noneAtAll"));
    }
    public RegionCommand command() { return command; }

    /** The plugin that owns a command, for the log when a name is taken. */
    private static String ownerOf(Command taken) {
        return taken instanceof PluginCommand<?> owned ? owned.getPlugin().getName() : taken.getClass().getName();
    }

    public void info(String key, Object... args) { getLogger().info(text(getServer().getConsoleSender(), key, args)); }
    public void warn(String key, Object... args) { getLogger().warning(text(getServer().getConsoleSender(), key, args)); }
    public void error(String key, Object... args) { getLogger().error(text(getServer().getConsoleSender(), key, args)); }

    private void savePending() {
        try {
            repository.savePending(pendingAffiliations.entrySet().stream().map(e -> new RegionRepository.Pending(e.getKey(), e.getValue())).toList());
        } catch (IOException failure) {
            warn("log.pendingFailed", failure);
        }
    }

    /** Applies a waiting membership once the player's profile exists; a membership of a region that is gone, or one the player already has, is dropped. */
    private void applyPending(Player player) {
        UUID id = player.getUniqueId(), region = pendingAffiliations.get(id);
        if (region == null) return;
        if (profiles.affiliation(id).isPresent() || regions.all().stream().noneMatch(r -> r.id().equals(region))) {
            pendingAffiliations.remove(id);
            savePending();
            return;
        }
        profiles.setAffiliation(id, region).whenComplete((done, failure) -> {
            if (failure == null) getServer().getScheduler().scheduleTask(this, () -> { pendingAffiliations.remove(id); savePending(); });
        });
    }

    /** Gives everybody on the waiting list their region now: a player who already has a profile does not have to log in first. */
    private void applyAllPending() {
        if (pendingAffiliations.isEmpty()) return;
        var queue = new java.util.ArrayDeque<>(new java.util.HashMap<>(pendingAffiliations).entrySet());
        applyBatch(queue, new java.util.concurrent.atomic.AtomicInteger());
    }

    /** Profiles writes through a short queue, so the waiting list is handed over in batches, each one finished before the next starts. */
    private void applyBatch(java.util.ArrayDeque<Map.Entry<UUID, UUID>> queue, java.util.concurrent.atomic.AtomicInteger done) {
        var work = new ArrayList<java.util.concurrent.CompletableFuture<Void>>();
        while (work.size() < 64 && !queue.isEmpty()) {
            var waiting = queue.poll();
            UUID id = waiting.getKey(), region = waiting.getValue();
            if (profiles.affiliation(id).isPresent() || regions.all().stream().noneMatch(r -> r.id().equals(region))) { pendingAffiliations.remove(id); continue; }
            work.add(profiles.setAffiliation(id, region).handle((ok, failure) -> {
                if (failure == null) { pendingAffiliations.remove(id); done.incrementAndGet(); }
                return (Void) null;
            }));
        }
        java.util.concurrent.CompletableFuture.allOf(work.toArray(new java.util.concurrent.CompletableFuture[0])).whenComplete((all, failure) ->
                getServer().getScheduler().scheduleTask(this, () -> {
                    if (!isEnabled()) return;
                    if (!queue.isEmpty()) { applyBatch(queue, done); return; }
                    savePending();
                    if (done.get() > 0) info("log.pendingApplied", done.get());
                }));
    }

    /** The name of the region the player is registered in, in its colour; null when there is none. For the target pass, by reflection. */
    public static String householdNameOf(UUID player) {
        Main main = instance;
        if (main == null) return null;
        String language = main.getConfig().getString("language", "zh-TW");
        return main.profiles.affiliation(player).flatMap(main.regions::get).map(r -> r.coloredName(language)).orElse(null);
    }

    /** The regions a player can be registered in (the household), from {@code household.regions}, in that order. */
    public List<Region> householdRegions() {
        return getConfig().getStringList("household.regions").stream().map(regions::byName).flatMap(Optional::stream).toList();
    }

    /**
     * Registers the player in one of the choices, at random. For whoever receives new players (tokaProfiles), by reflection; the result
     * is the region's name, or a failure when the player already has a household or no target is set.
     */
    public static java.util.concurrent.CompletableFuture<String> assignHousehold(UUID player) {
        Main main = instance;
        if (main == null) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("tokaRegions unavailable"));
        List<Region> choices = main.householdRegions();
        if (choices.isEmpty()) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("NO_HOUSEHOLD_REGIONS"));
        if (main.profiles.affiliation(player).isPresent()) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("ALREADY_REGISTERED"));
        Region target = choices.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(choices.size()));
        return main.profiles.setAffiliation(player, target.id()).thenApply(done -> {
            main.profiles.audit(player, dev.toka.regions.link.ProfilesLink.auditLine("-", target.name(), "auto"));
            main.getServer().getScheduler().scheduleTask(main, () -> {
                Player online = main.getServer().getOnlinePlayers().get(player);
                String language = online == null || online.getLocale() == null ? main.getConfig().getString("language", "zh-TW") : online.getLocale().toLanguageTag();
                if (online != null) online.sendMessage(main.text(online, "affil.assigned", target.coloredName(language)));
                main.info("affil.assignedLog", online == null ? player : online.getName(), target.name());
            });
            return target.name();
        });
    }

    /** Profiles creates the profile as the player joins, so the membership is tried a moment later. */
    @EventHandler public void onJoin(cn.nukkit.event.player.PlayerJoinEvent event) {
        if (pendingAffiliations.isEmpty()) return;
        Player player = event.getPlayer();
        getServer().getScheduler().scheduleDelayedTask(this, () -> { if (player.isOnline()) applyPending(player); }, 40);
    }

    /** tokaLand may start after us or be reloaded; hand it the rules again whenever it comes up. */
    @EventHandler public void onPluginEnabled(PluginEnableEvent event) {
        if (event.getPlugin().getName().equals("tokaLand") && LandProvider.register(this)) info("log.landRegistered");
        if (event.getPlugin().getName().equals("tokaEconomy")) ensureAccounts();
        if (event.getPlugin().getName().equals("tokaDisplay")) DisplayLink.register(this);
        if (event.getPlugin().getName().equals("tokaProfiles")) {
            getServer().getOnlinePlayers().values().forEach(this::applyPending);
            getServer().getScheduler().scheduleDelayedTask(this, this::applyAllPending, 100);
            cn.nukkit.event.HandlerList.unregisterAll(legacyAnnouncements);
            listeningLegacy = false;
            getServer().getScheduler().scheduleTask(this, this::listenLegacy);
        }
    }

    private boolean listeningLegacy;
    /** Apart from this plugin's own listener, so that removing the event handler leaves the other handlers alone. */
    private final cn.nukkit.event.Listener legacyAnnouncements = new cn.nukkit.event.Listener() { };

    /** When tokaProfiles hands an old name to an account, the region the old record named becomes that account's affiliation. */
    private void listenLegacy() {
        Plugin profilesPlugin = getServer().getPluginManager().getPlugin("tokaProfiles");
        if (profilesPlugin == null || !profilesPlugin.isEnabled()) return;
        if (listeningLegacy) return;
        try {
            Class<?> event = profilesPlugin.getClass().getClassLoader().loadClass("dev.toka.profiles.event.LegacyResolvedEvent");
            java.lang.reflect.Method uuidOf = event.getMethod("getUuid");
            getServer().getPluginManager().registerEvent(event.asSubclass(cn.nukkit.event.Event.class), legacyAnnouncements, cn.nukkit.event.EventPriority.NORMAL, (listener, fired) -> {
                if (!event.isInstance(fired)) return;
                try {
                    UUID uuid = (UUID) uuidOf.invoke(fired);
                    getServer().getScheduler().scheduleTask(this, () -> applyLegacyRegion(profilesPlugin, uuid));
                } catch (ReflectiveOperationException | ClassCastException unavailable) {
                    warn("log.legacyUnavailable", unavailable.getClass().getSimpleName());
                }
            }, this);
            listeningLegacy = true;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            warn("log.legacyUnavailable", unavailable.getClass().getSimpleName());
        }
    }

    private void applyLegacyRegion(Plugin profilesPlugin, UUID uuid) {
        try {
            String region = (String) profilesPlugin.getClass().getMethod("takeLegacyRegion", UUID.class).invoke(null, uuid);
            if (region.isBlank() || profiles.affiliation(uuid).isPresent()) return;
            regions.byName(region).ifPresent(found -> profiles.setAffiliation(uuid, found.id()));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            warn("log.legacyRegionUnavailable", unavailable.getClass().getSimpleName());
        }
    }

    @Override public void onDisable() {
        cn.nukkit.event.HandlerList.unregisterAll(legacyAnnouncements);
        listeningLegacy = false;
        getServer().getScheduler().cancelTask(this);
        closePlan();
        LandProvider.unregister(this);
        DisplayLink.unregister(this);
        if (sign != null) sign.unregister();
        if (command != null) {
            var commands = getServer().getCommandMap();
            commands.getCommands().entrySet().removeIf(entry -> entry.getValue() == command);
            command.unregister(commands);
        }
        if (store != null) try { store.close(); } catch (IOException error) { getLogger().error(text(getServer().getConsoleSender(), "log.closeFailed"), error); }
        if (instance == this) instance = null;
    }

    public static Main instance() { return instance; }

    /**
     * For tools such as the one-time treasury import: the account that receives payments for land at a point, as a UUID
     * string, or null when no region or account applies. Safe to call from any thread (the region index is immutable).
     */
    // API: tokaWorlds draws these on its web map
    /** Every region as name, colour code, world and flat boxes [x1, z1, x2, z2]. Safe from any thread. */
    public static String mapLayerJson() {
        Main main = instance;
        var rows = new com.google.gson.JsonArray();
        if (main == null) return rows.toString();
        String language = main.getConfig().getString("language", "zh-TW");
        for (var region : main.regions.all()) {
            var row = new com.google.gson.JsonObject();
            row.addProperty("name", region.displayName(language));
            row.addProperty("color", region.color());
            row.addProperty("world", region.world());
            var boxes = new com.google.gson.JsonArray();
            for (var part : region.selections()) {
                var box = new com.google.gson.JsonArray();
                box.add(part.minX());
                box.add(part.minZ());
                box.add(part.maxX());
                box.add(part.maxZ());
                boxes.add(box);
            }
            row.add("boxes", boxes);
            rows.add(row);
        }
        return rows.toString();
    }

    /** The id (UUID string) of the region at a point, or null. Safe from any thread. */
    public static String regionIdAt(String world, int x, int y, int z) {
        Main main = instance;
        return main == null ? null : main.regions.at(world, x, y, z).map(r -> r.id().toString()).orElse(null);
    }

    /** The name players read for the region at a point (in the server language), or null. Safe from any thread. */
    public static String regionNameAt(String world, int x, int y, int z) {
        Main main = instance;
        return main == null ? null : main.regions.at(world, x, y, z).map(r -> r.coloredName(main.getConfig().getString("language", "zh-TW"))).orElse(null);
    }

    /** The name (the code, not the name players read) of the region at a point, or null. Safe from any thread. */
    public static String regionCodeAt(String world, int x, int y, int z) {
        Main main = instance;
        return main == null ? null : main.regions.at(world, x, y, z).map(r -> r.name()).orElse(null);
    }

    // TODO: reserved for log/Discord text hook-up (name without colour)
    /** The same name without its colour, for text that is not shown in the game (logs, Discord). */
    public static String plainRegionNameAt(String world, int x, int y, int z) {
        Main main = instance;
        return main == null ? null : main.regions.at(world, x, y, z).map(r -> r.displayName(main.getConfig().getString("language", "zh-TW"))).orElse(null);
    }

    /** The id (UUID string) of the region with this name, or null. */
    public static String regionIdByName(String name) {
        Main main = instance;
        return main == null ? null : main.regions.byName(name).map(r -> r.id().toString()).orElse(null);
    }

    /** The account (UUID string) of the main treasury, or null when no region holds it or the regions are not loaded. */
    public static String treasuryAccount() {
        Main main = instance;
        return main == null ? null : main.regions.mainAccountRegion().map(r -> r.id().toString()).orElse(null);
    }

    public RegionIndex regions() { return regions; }

    /** Draws every part of a region for one player (the callers check that the player is an admin). */
    public void showBounds(cn.nukkit.Player player, dev.toka.regions.model.Region region) {
        if (!BoundingBoxLink.available(this)) { player.sendMessage(text(player, "bounds.missing")); return; }
        int part = 0;
        for (var selection : region.selections()) BoundingBoxLink.show(this, player, region.world(), selection, "region-" + region.id() + "-" + part++);
        player.sendMessage(text(player, "bounds.shown", region.name()));
    }

    public void hideBounds(cn.nukkit.Player player, dev.toka.regions.model.Region region) {
        for (int part = 0; part < region.selections().size(); part++) BoundingBoxLink.clear(this, player, "region-" + region.id() + "-" + part);
        player.sendMessage(text(player, "bounds.hidden", region.name()));
    }
    public ProfilesLink profiles() { return profiles; }
    public HouseholdDesk desk() { return desk; }
    public EconomyLink economy() { return economy; }

    /** Makes sure every region that keeps money has its account; safe to repeat. */
    public void ensureAccounts() {
        for (Region region : regions.all())
            if (region.hasAccount() && !economy.ensureAccount(region.id(), region.name()))
                warn("log.accountMissing", region.name());
    }
    public SelectionTool selection() { return selection; }

    /** Saves the whole region set (validated: no overlaps, unique names) and switches to it only after a verified read-back. */
    /** The allow and restrict lists of all regions, as one value that is replaced whole on every change. */
    public AccessLists access() { return access; }

    /** Saves the lists and switches to them only after a verified read-back. */
    public void saveAccess(AccessLists next) throws IOException {
        repository.saveAccess(next.entries());
        access = next;
    }

    /** What a region made from now on starts with (protection.new-region); regions that exist are never touched. */
    public Region.Protection newRegionProtection() {
        try { return Region.Protection.valueOf(getConfig().getString("protection.new-region", "PROTECT").strip().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException unknown) { return Region.Protection.PROTECT; }
    }

    public void saveRegions(Collection<Region> next) throws IOException {
        regions = repository.saveRegions(next);
        refreshSuggestions();
    }

    /** Sum of the player's personal tax adjustments that are still in force. */
    public double adjustmentRate(UUID player, long now) {
        return adjustments.stream().filter(a -> a.player().equals(player) && a.activeAt(now)).mapToDouble(TaxAdjustment::rate).sum();
    }

    public List<TaxAdjustment> adjustments() { return adjustments; }
    public void saveAdjustments(Collection<TaxAdjustment> next) throws IOException { adjustments = repository.saveAdjustments(next); }

    public String text(CommandSender sender, String key, Object... args) {
        String tag = sender instanceof Player player && player.getLocale() != null ? player.getLocale().toLanguageTag() : getConfig().getString("language", "zh-TW");
        String selected = tag.startsWith("en") ? "en-US" : "zh-TW";
        return languages.computeIfAbsent(selected, t -> new Messages(getClass().getClassLoader(), getDataFolder().toPath(), t, line -> getLogger().warning(line))).text(key, args);
    }
}
