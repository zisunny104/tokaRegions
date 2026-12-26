package dev.toka.regions.form;

import cn.nukkit.Player;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.Listener;
import cn.nukkit.event.player.PlayerFormRespondedEvent;
import cn.nukkit.event.player.PlayerQuitEvent;
import cn.nukkit.form.element.ElementButton;
import cn.nukkit.form.element.ElementButtonImageData;
import cn.nukkit.form.element.ElementDropdown;
import cn.nukkit.form.element.ElementInput;
import cn.nukkit.form.element.ElementHeader;
import cn.nukkit.form.element.ElementToggle;
import cn.nukkit.form.response.FormResponseCustom;
import cn.nukkit.form.response.FormResponseModal;
import cn.nukkit.form.response.FormResponseSimple;
import cn.nukkit.form.window.FormWindow;
import cn.nukkit.form.window.FormWindowCustom;
import cn.nukkit.form.window.FormWindowModal;
import cn.nukkit.form.window.FormWindowSimple;
import dev.toka.regions.Main;
import dev.toka.regions.model.Region;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The windows of /region: a searchable list, a page per region, a household page for players and, for administrators, an
 * edit form. Every change goes through the command, so the window and the command can never disagree.
 */
public final class RegionWindow implements Listener {
    private static final int PER_PAGE = 10;
    private static final String[] COLORS = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "a", "b", "c", "d", "e", "f"};
    private static final Region.Protection[] MODES = Region.Protection.values();
    private static final Region.Treasury[] TREASURIES = Region.Treasury.values();

    private record Entry(Player player, Consumer<PlayerFormRespondedEvent> handler) {}

    private final Main plugin;
    private final Map<FormWindow, Entry> entries = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<UUID, String> queries = new ConcurrentHashMap<>();

    public RegionWindow(Main plugin) { this.plugin = plugin; }

    private String t(Player player, String key, Object... args) { return plugin.text(player, key, args); }

    private void show(Player player, FormWindow window, Consumer<PlayerFormRespondedEvent> handler) {
        if (player.showFormWindow(window) < 0) return;
        synchronized (entries) { entries.values().removeIf(e -> e.player() == player); }
        entries.put(window, new Entry(player, handler));
    }

    @EventHandler public void onResponse(PlayerFormRespondedEvent event) {
        Entry entry = entries.remove(event.getWindow());
        if (entry != null && entry.player() == event.getPlayer()) entry.handler().accept(event);
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        queries.remove(player.getUniqueId());
        synchronized (entries) { entries.values().removeIf(e -> e.player() == player); }
    }

    private static ElementButton button(String text, String icon) {
        return icon == null ? new ElementButton(text) : new ElementButton(text, new ElementButtonImageData("path", "textures/ui/" + icon));
    }

    /** A page of buttons; the handler gets the index of the pressed one. A closed window does nothing. */
    private void menu(Player player, String title, String content, List<ElementButton> buttons, Consumer<Integer> pressed) {
        show(player, new FormWindowSimple(title, content, buttons), event -> {
            if (event.wasClosed() || !(event.getResponse() instanceof FormResponseSimple response)) return;
            pressed.accept(response.getClickedButtonId());
        });
    }

    private String language(Player player) { return player.getLocale() == null ? plugin.getConfig().getString("language", "zh-TW") : player.getLocale().toLanguageTag(); }

    /** The list of regions, from the first page and without a search. */
    public void open(Player player) {
        queries.remove(player.getUniqueId());
        list(player, 1);
    }

    private void list(Player player, int page) {
        String query = queries.getOrDefault(player.getUniqueId(), "");
        String language = language(player);
        String needle = query.toLowerCase(Locale.ROOT);
        List<Region> all = plugin.regions().all().stream()
                .filter(r -> needle.isEmpty() || r.name().toLowerCase(Locale.ROOT).contains(needle) || r.displayName(language).toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(Region::name, String.CASE_INSENSITIVE_ORDER)).toList();
        int pages = Math.max(1, (all.size() + PER_PAGE - 1) / PER_PAGE);
        int current = Math.min(Math.max(page, 1), pages);
        List<Region> shown = all.subList((current - 1) * PER_PAGE, Math.min(all.size(), current * PER_PAGE));
        String title = pages > 1 ? t(player, "win.pageTitle", t(player, "win.title"), current, pages) : t(player, "win.title");
        String content = plugin.regions().all().isEmpty() ? t(player, "win.listEmpty")
                : all.isEmpty() ? t(player, "win.noMatch", query) : t(player, "win.listHint", all.size());
        List<ElementButton> buttons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!query.isEmpty()) { buttons.add(button(t(player, "win.back"), "arrow_left")); actions.add(() -> open(player)); }
        buttons.add(button(t(player, "win.search"), "magnifyingGlass"));
        actions.add(() -> search(player));
        buttons.add(button(t(player, "win.household"), "icon_best3"));
        actions.add(() -> household(player));
        if (player.hasPermission("tokaregions.admin")) {
            buttons.add(button(t(player, "win.outside"), "icon_setting"));
            actions.add(() -> outside(player));
        }
        for (Region region : shown) {
            buttons.add(button(t(player, "win.row", region.displayName(language), t(player, "win.treasury." + region.treasury().name().toLowerCase(Locale.ROOT)),
                    t(player, "win.mode." + region.protection().name().toLowerCase(Locale.ROOT))), "icon_map"));
            actions.add(() -> info(player, region.id()));
        }
        if (current > 1) { buttons.add(button(t(player, "win.prev"), null)); actions.add(() -> list(player, current - 1)); }
        if (current < pages) { buttons.add(button(t(player, "win.next"), null)); actions.add(() -> list(player, current + 1)); }
        buttons.add(button(t(player, "win.close"), null));
        actions.add(() -> { });
        menu(player, title, content, buttons, index -> actions.get(index).run());
    }

    /** protection.outside: what applies in every place that is in no region. */
    private void outside(Player player) {
        if (!player.hasPermission("tokaregions.admin")) { list(player, 1); return; }
        String now = plugin.getConfig().getString("protection.outside", "LOCK").strip().toUpperCase(Locale.ROOT);
        int current = 0;
        for (int i = 0; i < MODES.length; i++) if (MODES[i].name().equals(now)) current = i;
        FormWindowCustom window = new FormWindowCustom(t(player, "win.outsideTitle"));
        window.addElement(new ElementDropdown(t(player, "win.outsideLabel"), List.of(MODES).stream().map(m -> t(player, "win.mode." + m.name().toLowerCase(Locale.ROOT))).toList(), current));
        show(player, window, event -> {
            if (!event.wasClosed() && event.getResponse() instanceof FormResponseCustom response && player.hasPermission("tokaregions.admin")) {
                Region.Protection chosen = MODES[response.getDropdownResponse(0).getElementID()];
                if (chosen.name().equals(now)) { list(player, 1); return; }
                try {
                    plugin.setOutside(chosen.name());
                    player.sendMessage(t(player, "win.outsideSaved", t(player, "win.mode." + chosen.name().toLowerCase(Locale.ROOT))));
                } catch (java.io.IOException | RuntimeException failure) {
                    player.sendMessage(t(player, "cmd.failed", String.valueOf(failure.getMessage())));
                }
            }
            list(player, 1);
        });
    }

    private void search(Player player) {
        FormWindowCustom window = new FormWindowCustom(t(player, "win.searchTitle"));
        window.addElement(new ElementInput(t(player, "win.query"), t(player, "win.queryHint"), queries.getOrDefault(player.getUniqueId(), "")));
        show(player, window, event -> {
            if (event.wasClosed() || !(event.getResponse() instanceof FormResponseCustom response)) return;
            String query = response.getInputResponse(0) == null ? "" : response.getInputResponse(0).strip();
            if (query.length() > 64) query = query.substring(0, 64);
            if (query.isEmpty()) queries.remove(player.getUniqueId()); else queries.put(player.getUniqueId(), query);
            list(player, 1);
        });
    }

    private String onOff(Player player, boolean value) { return t(player, value ? "win.on" : "win.off"); }

    private void info(Player player, UUID id) {
        Region region = plugin.regions().get(id).orElse(null);
        if (region == null) { list(player, 1); return; }
        var land = region.land();
        String others = region.localizedNames().isEmpty() ? "-" : region.localizedNames().entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(java.util.stream.Collectors.joining("、"));
        String content = t(player, "win.info", region.coloredName(language(player)), region.name(), region.id(), others, region.tag().isEmpty() ? "-" : region.tag(), region.world(),
                t(player, "win.mode." + region.protection().name().toLowerCase(Locale.ROOT)), t(player, "win.treasury." + region.treasury().name().toLowerCase(Locale.ROOT)),
                plugin.accountText(player, region), onOff(player, land.purchaseAllowed()), onOff(player, land.flatPricing()),
                land.affiliatedOffer(), NumberFormat.getIntegerInstance(Locale.US).format(land.taxTiers().size()));
        List<ElementButton> buttons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        buttons.add(button(t(player, "win.back"), "arrow_left")); actions.add(() -> list(player, 1));
        if (player.hasPermission("tokaregions.admin")) {
            buttons.add(button(t(player, "win.showBounds"), "world_glyph_color")); actions.add(() -> plugin.showBounds(player, region));
            buttons.add(button(t(player, "win.edit"), "pencil_edit_icon")); actions.add(() -> edit(player, id));
            buttons.add(button(t(player, "win.access"), "lock_color")); actions.add(() -> access(player, id));
            if (plugin.getServer().getPluginManager().getPlugin("tokaProtect") != null) {
                buttons.add(button(t(player, "win.flagDetails"), "icon_setting")); actions.add(() -> plugin.getServer().dispatchCommand(player, "protect menu region " + region.name()));
            }
            buttons.add(button(t(player, "win.delete"), "trash_default")); actions.add(() -> confirmDelete(player, id));
        }
        menu(player, region.coloredName(language(player)), content, buttons, index -> actions.get(index).run());
    }

    /**
     * Who may do what in the region: its protection mode, the allow and restrict lists, and a switch to take a listed player off.
     * Everything is done by running the command, so the window and the command cannot disagree. Administrators only.
     */
    private void access(Player player, UUID id) {
        Region region = plugin.regions().get(id).orElse(null);
        if (region == null || !player.hasPermission("tokaregions.admin")) { list(player, 1); return; }
        var lists = plugin.access();
        List<UUID> allowed = lists.allowed(id), restricted = lists.restricted(id);
        List<UUID> listed = new ArrayList<>(allowed);
        listed.addAll(restricted);
        if (listed.size() > 20) listed = listed.subList(0, 20);
        final List<UUID> shown = listed;
        FormWindowCustom window = new FormWindowCustom(t(player, "win.accessTitle", region.name()));
        int current = region.protection().ordinal();
        window.addElement(new ElementDropdown(t(player, "win.accessMode"), List.of(MODES).stream().map(m -> t(player, "win.mode." + m.name().toLowerCase(Locale.ROOT))).toList(), current));
        window.addElement(new cn.nukkit.form.element.ElementLabel(t(player, "win.accessLists", allowed.size(), restricted.size())));
        window.addElement(new ElementInput(t(player, "win.accessAdd"), t(player, "win.accessAddHint")));
        window.addElement(new ElementDropdown(t(player, "win.accessTo"), List.of(t(player, "win.listAllow"), t(player, "win.listRestrict")), 0));
        for (UUID who : shown)
            window.addElement(new cn.nukkit.form.element.ElementToggle(t(player, "win.accessRemove", plugin.command().name(who),
                    t(player, allowed.contains(who) ? "win.listAllow" : "win.listRestrict")), false));
        show(player, window, event -> {
            if (event.wasClosed() || !(event.getResponse() instanceof FormResponseCustom response) || !player.hasPermission("tokaregions.admin")) { info(player, id); return; }
            int mode = response.getDropdownResponse(0).getElementID();
            if (mode != current) run(player, "mode", region.name(), MODES[mode].name().toLowerCase(Locale.ROOT));
            String name = response.getInputResponse(2) == null ? "" : response.getInputResponse(2).strip();
            if (!name.isEmpty()) run(player, response.getDropdownResponse(3).getElementID() == 0 ? "allow" : "restrict", region.name(), name);
            for (int i = 0; i < shown.size(); i++)
                if (response.getToggleResponse(4 + i)) run(player, "unlist", region.name(), shown.get(i).toString());
            info(player, id);
        });
    }

    private void confirmDelete(Player player, UUID id) {
        Region region = plugin.regions().get(id).orElse(null);
        if (region == null || !player.hasPermission("tokaregions.admin")) { list(player, 1); return; }
        show(player, new FormWindowModal(t(player, "win.deleteTitle", region.name()), t(player, "win.deleteBody"), t(player, "win.deleteYes"), t(player, "win.deleteNo")), event -> {
            if (!event.wasClosed() && event.getResponse() instanceof FormResponseModal response && response.getClickedButtonId() == 0) {
                run(player, "del", region.name(), "confirm");
                list(player, 1);
            } else info(player, id);
        });
    }

    /** The household page of the region menu: where the player is registered and the state of a request. Changes are made at a household desk only. */
    private void household(Player player) {
        String language = language(player);
        String current = plugin.profiles().affiliation(player.getUniqueId()).flatMap(plugin.regions()::get).map(r -> r.coloredName(language)).orElse(t(player, "household.none"));
        String body = t(player, "win.householdBody", current) + "\n" + t(player, "win.householdDesk");
        var request = plugin.desk().of(player.getUniqueId());
        if (request.isPresent()) body += "\n" + requestText(player, request.get());
        menu(player, t(player, "win.household"), body, List.of(button(t(player, "win.back"), "arrow_left")), index -> list(player, 1));
    }

    /** What a player is told after taking a request back; {@code back} is what is paid back, or -1 when there was no request. */
    private String cancelText(Player player, long back) {
        if (back < 0) return t(player, "household.noRequest");
        return back > 0 ? t(player, "household.cancelledPaid", back, plugin.profiles() == null ? 0 : plugin.desk().cancelPercent()) : t(player, "household.cancelled");
    }

    private String requestText(Player player, dev.toka.regions.storage.RegionRepository.Request request) {
        String to = plugin.regions().get(request.to()).map(Region::name).orElse("-");
        String when = new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(request.due()));
        return t(player, "win.householdPending", to, when);
    }

    /** Whether {@link #desk} shows a window now, rather than only telling why it cannot. */
    public boolean deskOpens(Player player) {
        return plugin.desk().of(player.getUniqueId()).isPresent()
                || plugin.getConfig().getBoolean("household.player-change", false) && !plugin.householdRegions().isEmpty();
    }

    /** The household desk (the household sign): ask for a region from a list, or see and take back a request that waits. */
    public void desk(Player player) {
        var desk = plugin.desk();
        String language = language(player);
        String current = plugin.profiles().affiliation(player.getUniqueId()).flatMap(plugin.regions()::get).map(r -> r.coloredName(language)).orElse(t(player, "household.none"));
        var waiting = desk.of(player.getUniqueId());
        if (waiting.isPresent()) {
            menu(player, t(player, "win.deskTitle"), t(player, "win.householdBody", current) + "\n" + requestText(player, waiting.get()),
                    List.of(button(t(player, "win.deskCancel"), "cancel"), button(t(player, "win.close"), null)), index -> {
                        if (index == 0) player.sendMessage(cancelText(player, desk.cancel(player.getUniqueId())));
                    });
            return;
        }
        if (!plugin.getConfig().getBoolean("household.player-change", false)) {
            player.sendMessage(t(player, "err.HOUSEHOLD_LOCKED"));
            return;
        }
        List<Region> choices = plugin.householdRegions();
        if (choices.isEmpty()) { player.sendMessage(t(player, "household.noneOpen")); return; }
        List<String> options = new ArrayList<>();
        options.add(t(player, "win.deskPick"));
        for (Region v : choices) options.add(t(player, "win.deskOption", v.displayName(language), plugin.profiles().population(v.id())));
        FormWindowCustom window = new FormWindowCustom(t(player, "win.deskTitle"));
        window.addElement(new cn.nukkit.form.element.ElementLabel(t(player, "win.deskRules", current, plugin.getConfig().getDouble("household.wait-hours", 48),
                plugin.getConfig().getInt("household.self-limit", 1), desk.fee(), desk.cancelPercent())));
        window.addElement(new cn.nukkit.form.element.ElementDropdown(t(player, "win.deskTo"), options, 0));
        window.addElement(new cn.nukkit.form.element.ElementToggle(t(player, "win.deskSure"), false));
        show(player, window, event -> {
            if (event.wasClosed() || !(event.getResponse() instanceof FormResponseCustom response)) return;
            int picked = response.getDropdownResponse(1).getElementID();
            if (picked <= 0 || !Boolean.TRUE.equals(response.getToggleResponse(2))) { player.sendMessage(t(player, "household.notAsked")); return; }
            Region target = choices.get(picked - 1);
            var refusal = desk.submit(player, target);
            player.sendMessage(refusal == null ? t(player, "household.asked", target.displayName(language), plugin.getConfig().getDouble("household.wait-hours", 48))
                    : t(player, "household.refused." + refusal.name().toLowerCase(Locale.ROOT)));
        });
    }

    /** The languages the plugin has texts in; a region can have a shown name in each. */
    private static final List<String> LABEL_LANGUAGES = List.of("zh-TW", "en-US");

    private void edit(Player player, UUID id) {
        Region region = plugin.regions().get(id).orElse(null);
        if (region == null || !player.hasPermission("tokaregions.admin")) { list(player, 1); return; }
        FormWindowCustom window = new FormWindowCustom(t(player, "win.editTitle", region.name()));
        window.addElement(new ElementHeader(t(player, "win.editHint")));
        window.addElement(new ElementDropdown(t(player, "win.editMode"), List.of(MODES).stream().map(m -> t(player, "win.mode." + m.name().toLowerCase(Locale.ROOT))).toList(), region.protection().ordinal()));
        window.addElement(new ElementToggle(t(player, "win.editBuy"), region.land().purchaseAllowed()));
        window.addElement(new ElementToggle(t(player, "win.editFlat"), region.land().flatPricing()));
        window.addElement(new ElementInput(t(player, "win.editOffer"), "0~1", String.valueOf(region.land().affiliatedOffer())));
        window.addElement(new ElementDropdown(t(player, "win.editTax", region.land().taxTiers().size()), List.of(t(player, "win.taxKeep"), t(player, "win.taxAdd"), t(player, "win.taxClear")), 0));
        window.addElement(new ElementInput(t(player, "win.editTaxOver"), "100", ""));
        window.addElement(new ElementInput(t(player, "win.editTaxRate"), "0.1", ""));
        window.addElement(new ElementInput(t(player, "win.editTaxOutsider"), "0.2", ""));
        window.addElement(new ElementDropdown(t(player, "win.editTreasury"), List.of(TREASURIES).stream().map(m -> t(player, "win.treasury." + m.name().toLowerCase(Locale.ROOT))).toList(), region.treasury().ordinal()));
        window.addElement(new ElementInput(t(player, "win.editTag"), "", region.tag().replace('§', '&')));
        List<String> colors = new ArrayList<>(List.of(t(player, "win.colorNone")));
        for (String code : COLORS) colors.add("§" + code + "&" + code);
        int colorIndex = region.color().isEmpty() ? 0 : List.of(COLORS).indexOf(region.color().substring(1)) + 1;
        window.addElement(new ElementDropdown(t(player, "win.editColor"), colors, colorIndex));
        for (String tag : LABEL_LANGUAGES) window.addElement(new ElementInput(t(player, "win.editLabel", tag), "", region.localizedNames().getOrDefault(tag, "")));
        show(player, window, event -> {
            if (!event.wasClosed() && event.getResponse() instanceof FormResponseCustom response) apply(player, region, response);
            info(player, id);
        });
    }

    /** Turns the answers into the same commands an administrator would type, sending only what changed. */
    private void apply(Player player, Region region, FormResponseCustom response) {
        if (!player.hasPermission("tokaregions.admin")) return;
        String name = region.name();
        boolean changed = false;
        Region.Protection mode = MODES[response.getDropdownResponse(1).getElementID()];
        if (mode != region.protection()) { run(player, "mode", name, mode.name().toLowerCase(Locale.ROOT)); changed = true; }
        boolean buy = response.getToggleResponse(2), flat = response.getToggleResponse(3);
        if (buy != region.land().purchaseAllowed()) { run(player, "land", name, "buy", buy ? "on" : "off"); changed = true; }
        if (flat != region.land().flatPricing()) { run(player, "land", name, "flat", flat ? "on" : "off"); changed = true; }
        String offer = response.getInputResponse(4) == null ? "" : response.getInputResponse(4).strip();
        if (!offer.isEmpty() && !offer.equals(String.valueOf(region.land().affiliatedOffer()))) { run(player, "land", name, "offer", offer); changed = true; }
        int tax = response.getDropdownResponse(5).getElementID();
        if (tax == 2) { run(player, "tax", name, "clear"); changed = true; }
        if (tax == 1) {
            String outsider = response.getInputResponse(8) == null ? "" : response.getInputResponse(8).strip();
            List<String> args = new ArrayList<>(List.of("tax", name, "add", response.getInputResponse(6).strip(), response.getInputResponse(7).strip()));
            if (!outsider.isEmpty()) args.add(outsider);
            run(player, args.toArray(new String[0]));
            changed = true;
        }
        Region.Treasury treasury = TREASURIES[response.getDropdownResponse(9).getElementID()];
        if (treasury != region.treasury()) { run(player, "treasury", name, treasury.name().toLowerCase(Locale.ROOT)); changed = true; }
        String tag = response.getInputResponse(10) == null ? "" : response.getInputResponse(10).strip();
        if (!tag.equals(region.tag().replace('§', '&'))) { run(player, "tag", name, tag.isEmpty() ? "clear" : tag); changed = true; }
        int color = response.getDropdownResponse(11).getElementID();
        String code = color == 0 ? "" : "§" + COLORS[color - 1];
        if (!code.equals(region.color())) { run(player, "color", name, color == 0 ? "clear" : "&" + COLORS[color - 1]); changed = true; }
        for (int i = 0; i < LABEL_LANGUAGES.size(); i++) {
            String languageTag = LABEL_LANGUAGES.get(i);
            String label = response.getInputResponse(12 + i) == null ? "" : response.getInputResponse(12 + i).strip();
            if (!label.equals(region.localizedNames().getOrDefault(languageTag, ""))) { run(player, "label", name, languageTag, label); changed = true; }
        }
        if (!changed) player.sendMessage(t(player, "win.noChange"));
    }

    private void run(Player player, String... args) {
        var command = plugin.command();
        if (command != null) command.execute(player, "region", args);
    }
}
