package dev.toka.regions.plan;
import com.djrapitops.plan.capability.CapabilityService;
import com.djrapitops.plan.extension.*;
import com.djrapitops.plan.extension.annotation.*;
import com.djrapitops.plan.extension.builder.ExtensionDataBuilder;
import com.djrapitops.plan.extension.icon.Color;
import com.djrapitops.plan.extension.icon.Family;
import com.djrapitops.plan.extension.icon.Icon;
import com.djrapitops.plan.extension.table.Table;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

@PluginInfo(name = "tokaRegions", iconName = "city", color = Color.BLUE)
public final class PlanExtension implements DataExtension, AutoCloseable {
    private final Set<String> fields;
    private final Supplier<PlanSnapshot> snapshots;
    private final Function<String, String> text;
    private volatile boolean active = true;
    private ExtensionService registered;
    public PlanExtension(Set<String> fields, Supplier<PlanSnapshot> snapshots, Function<String, String> text) {
        this.fields = Set.copyOf(fields); this.snapshots = snapshots; this.text = text;
    }
    public boolean register() {
        if (!CapabilityService.getInstance().hasCapability("DATA_EXTENSION_BUILDER_API")) return false;
        ExtensionService service = ExtensionService.getInstance();
        if (service.register(this).isEmpty()) return false;
        registered = service;
        return true;
    }
    public PlanSnapshot snapshot() {
        PlanSnapshot value = snapshots.get();
        if (!active || value == null) throw new NotReadyException();
        return value;
    }
    @Override public CallEvents[] callExtensionMethodsOn() {
        return new CallEvents[]{CallEvents.SERVER_EXTENSION_REGISTER, CallEvents.SERVER_PERIODICAL};
    }
    @Override public void close() {
        active = false;
        if (registered != null) { registered.unregister(this); registered = null; }
    }
    private void count(ExtensionDataBuilder builder, String key, String icon, Color color, int priority, long value) {
        builder.addValue(Long.class, builder.valueBuilder(text.apply(key)).icon(icon, Family.SOLID, color).priority(priority).buildNumber(value));
    }
    @DataBuilderProvider public ExtensionDataBuilder server() {
        PlanSnapshot value = snapshot();
        ExtensionDataBuilder builder = newExtensionDataBuilder();
        boolean households = fields.contains("households");
        boolean claims = fields.contains("claims") && value.regions().stream().allMatch(row -> row.claims() >= 0);
        count(builder, "plan.regions", "city", Color.BLUE, 100, value.regions().size());
        if (households) count(builder, "plan.households", "people-roof", Color.TEAL, 90, value.regions().stream().mapToLong(PlanSnapshot.Row::households).sum());
        if ((households || claims) && !value.regions().isEmpty()) {
            Table.Factory table = Table.builder().columnOne(text.apply("plan.column.region"), Icon.called("city").build());
            if (households) table.columnTwo(text.apply("plan.households"), Icon.called("people-roof").build());
            if (households && claims) table.columnThree(text.apply("plan.claims"), Icon.called("map").build());
            else if (claims) table.columnTwo(text.apply("plan.claims"), Icon.called("map").build());
            for (PlanSnapshot.Row row : value.regions()) {
                if (households && claims) table.addRow(row.name(), row.households(), row.claims());
                else table.addRow(row.name(), households ? row.households() : row.claims());
            }
            builder.addTable("regions", table.build(), Color.BLUE);
        }
        return builder;
    }
}
