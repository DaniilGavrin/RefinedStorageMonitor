package ru.bytewizard.refinedstoragemonitor;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.impl.node.AbstractNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.externalstorage.ExternalStorageNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.importer.ImporterNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.exporter.ExporterNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.storage.StorageNetworkNode;
import com.refinedmods.refinedstorage.api.network.node.NetworkNode;
import com.refinedmods.refinedstorage.api.network.node.NetworkNodeActor;
import com.refinedmods.refinedstorage.api.network.node.container.NetworkNodeContainer;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.api.configurationcard.ConfigurationCardTarget;
import com.refinedmods.refinedstorage.common.api.support.network.InWorldNetworkNodeContainer;
import com.refinedmods.refinedstorage.common.support.resource.FluidResource;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import java.util.*;

public final class Monitor {
    private static volatile MinecraftServer server;
    private static final Map<Object,Grid> roots = new IdentityHashMap<>();
    private static final Map<Object,Device> external = new IdentityHashMap<>();
    private static final Map<NetworkNode,Device> devices = new IdentityHashMap<>();
    private static final TreeMap<Integer,Grid> grids = new TreeMap<>();
    private static long since;
    private static int ticks, serial;
    private static boolean running;

    private static class Device {
        final NetworkNodeContainer container;
        Metrics meter = new Metrics();
        Device(NetworkNodeContainer container) { this.container = container; }
    }

    private static class Grid {
        final int id = ++serial;
        final Map<NetworkNodeContainer,Device> members = new IdentityHashMap<>();
        final Map<String,Metrics> resources = new LinkedHashMap<>();
        Metrics total = new Metrics();
        Metrics.History history = new Metrics.History();

        void reset() {
            resources.clear();
            history = new Metrics.History();
            total = new Metrics();
            members.values().forEach(d -> d.meter = new Metrics());
        }
    }

    static void boot(MinecraftServer s) {
        shutdown();
        running = true;
        since = System.nanoTime();
        server = s;
    }

    static void shutdown() {
        server = null;
        roots.clear();
        devices.clear();
        external.clear();
        grids.clear();
        ticks = serial = 0;
    }

    static void reset() {
        grids.values().forEach(Grid::reset);
        since = System.nanoTime();
        ticks = 0;
    }

    static void enable(boolean on) {
        if (running == on) return;
        if (!on && ticks > 0) finish(System.nanoTime());
        running = on;
        since = System.nanoTime();
        ticks = 0;
    }

    private static boolean serverThread() {
        MinecraftServer s = server;
        return s != null && s.isSameThread();
    }

    public static void attach(Network n, NetworkNodeContainer container) {
        if (!serverThread()) return;
        Grid grid = roots.computeIfAbsent(n.getComponent(StorageNetworkComponent.class), k -> {
            Grid g = new Grid();
            grids.put(g.id,g);
            return g;
        });
        Device d = grid.members.computeIfAbsent(container, Device::new);
        devices.put(container.getNode(), d);
        if (container.getNode() instanceof ExternalStorageNetworkNode e) external.put(e.getStorage(),d);
    }

    private static void unindex(Device d) {
        NetworkNode node = d.container.getNode();
        devices.remove(node,d);
        if (node instanceof ExternalStorageNetworkNode e) external.remove(e.getStorage(),d);
    }

    public static void detach(Network n, NetworkNodeContainer container) {
        if (!serverThread()) return;
        Grid g = roots.get(n.getComponent(StorageNetworkComponent.class));
        if (g == null) return;
        Device d = g.members.remove(container);
        if (d != null) unindex(d);
        if (g.members.isEmpty()) forget(n);
    }

    public static void forget(Network n) {
        if (!serverThread()) return;
        Grid g = roots.remove(n.getComponent(StorageNetworkComponent.class));
        if (g == null) return;
        g.members.values().forEach(Monitor::unindex);
        grids.remove(g.id);
    }

    public static long start(Action action) {
        return action == Action.EXECUTE && serverThread() && running ? System.nanoTime() : 0;
    }

    public static void transfer(Object root, ResourceKey key, long requested, long moved,
                                Actor actor, boolean input, long start) {
        long duration = System.nanoTime() - start;
        Grid g = roots.get(root);
        if (g == null) return;
        String id;
        boolean fluid = key instanceof FluidResource;
        if (key instanceof ItemResource item) id = BuiltInRegistries.ITEM.getKey(item.item()).toString();
        else if (key instanceof FluidResource f) id = "mB " + BuiltInRegistries.FLUID.getKey(f.fluid());
        else return;
        g.total.record(input,fluid,requested,moved,duration);
        if (actor instanceof NetworkNodeActor a) {
            Device d = devices.get(a.networkNode());
            if (d != null) d.meter.record(input,fluid,requested,moved,duration);
        }
        Metrics m = g.resources.get(id);
        if (m == null) {
            if (g.resources.size() >= 512) id = fluid ? "mB прочие" : "прочие";
            m = g.resources.computeIfAbsent(id,k -> new Metrics());
        }
        m.record(input,fluid,requested,moved,duration);
    }

    public static void external(Object storage, ResourceKey key, long requested, long moved,
                                boolean input, long start) {
        Device d = external.get(storage);
        if (d != null && (key instanceof ItemResource || key instanceof FluidResource))
            d.meter.record(input,key instanceof FluidResource,requested,moved,System.nanoTime()-start);
    }

    public static void rejected(Actor actor) {
        if (serverThread() && running && actor instanceof NetworkNodeActor a
                && a.networkNode() instanceof ImporterNetworkNode) {
            Device d = devices.get(a.networkNode());
            if (d != null) d.meter.blocked++;
        }
    }

    public static void cycle(Actor actor, boolean success, boolean blocked, boolean missing) {
        if (!serverThread() || !running || !(actor instanceof NetworkNodeActor a)) return;
        Device d = devices.get(a.networkNode());
        if (d == null) return;
        d.meter.cycles++;
        if (!success) d.meter.idle++;
        if (blocked) d.meter.blocked++;
        if (missing) d.meter.missing++;
    }

    static void tick() {
        if (!running || server == null) return;
        ticks++;
        long now = System.nanoTime();
        if (now - since >= 1_000_000_000L) finish(now);
    }

    private static void finish(long now) {
        long elapsed = now - since;
        double mspt = server.getAverageTickTimeNanos() / 1e6;
        for (Grid g : grids.values()) {
            g.history.push(g.total.finish(elapsed,ticks,mspt));
            for (Metrics m : g.resources.values()) m.finish(elapsed,ticks,mspt);
            for (Device d : g.members.values()) d.meter.finish(elapsed,ticks,mspt);
        }
        since = now;
        ticks = 0;
    }

    private static String upgrades(InWorldNetworkNodeContainer world) {
        var p = world.getPosition();
        var level = server.getLevel(p.dimension());
        if (level == null || !level.hasChunkAt(p.pos())
                || !(level.getBlockEntity(p.pos()) instanceof ConfigurationCardTarget target)) return "";
        Map<String,Integer> counts = new TreeMap<>();
        for (var stack : target.getUpgrades()) {
            String name = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().replace("_upgrade","");
            counts.merge(name, stack.getCount(), Integer::sum);
        }
        StringJoiner result = new StringJoiner("  ");
        counts.forEach((name,n) -> result.add(name+" ×"+n));
        return result.toString();
    }

    private static Snapshot.Row describe(Device d) {
        NetworkNode node = d.container.getNode();
        boolean active = !(node instanceof AbstractNetworkNode a) || a.isActive();
        String name = node.getClass().getSimpleName().replace("NetworkNode","");
        if (d.container instanceof InWorldNetworkNodeContainer w && !w.isRemoved()) {
            var p = w.getPosition();
            String block = BuiltInRegistries.BLOCK.getKey(w.getBlockState().getBlock()).getPath();
            String upgrades = node instanceof ImporterNetworkNode || node instanceof ExporterNetworkNode
                    ? upgrades(w) : "";
            return new Snapshot.Row(block,p.dimension().location().toString(),p.pos().getX(),p.pos().getY(),
                    p.pos().getZ(),active,upgrades,d.meter.last());
        }
        return new Snapshot.Row(name,"",0,0,0,active,"",d.meter.last());
    }

    static Snapshot snapshot(int selected) {
        Grid g = grids.get(selected);
        if (g == null) g = grids.values().stream().max(Comparator.comparingInt(v -> v.members.size())).orElse(null);
        List<Integer> ids = List.copyOf(grids.keySet());
        if (g == null) return new Snapshot(0,ids,running,0,0,0,List.of(),List.of(),List.of(),
                List.of("Нет загруженных сетей RS. Подойди к контроллеру."),List.of());
        List<Snapshot.Row> rows = new ArrayList<>(), resources = new ArrayList<>();
        List<String> alerts = new ArrayList<>();
        Map<Snapshot.Row,InWorldNetworkNodeContainer> worlds = new IdentityHashMap<>();
        long used = 0, capacity = 0;
        for (Device d : g.members.values()) {
            if (d.container.getNode() instanceof StorageNetworkNode store) {
                used += store.getStored();
                capacity += store.getCapacity();
            }
            Snapshot.Row row = describe(d);
            rows.add(row);
            if (d.container instanceof InWorldNetworkNodeContainer w && !w.isRemoved()) worlds.put(row,w);
            var s = row.data();
            if (s.operations()==0 && s.cycles()==0 && s.blocked()==0) continue;
            String tag = row.name()+" ["+row.x()+" "+row.y()+" "+row.z()+"] ";
            if (d.container.getNode() instanceof ImporterNetworkNode && s.cycles()>=2
                    && s.idle()==0 && s.in()>0 && s.blocked()==0) {
                long batch = s.in()/s.cycles();
                long quota = row.upgrades().contains("stack") ? 4096 : 1;
                if (batch >= quota) alerts.add(tag+"лимит импорта · "+batch+" шт./цикл");
            }
            if (s.blocked()>0) alerts.add(tag+"приём отклонён ×"+s.blocked());
            if (s.missing()>0) alerts.add(tag+"нет ресурса ×"+s.missing());
            if (s.failed()>0 || s.partial()>0) alerts.add(tag+"отказы "+s.failed()+" · частично "+s.partial());
            if (s.cycles()>0 && s.cycles()==s.idle() && s.blocked()+s.missing()==0)
                alerts.add(tag+"нет переноса · проверь источник и фильтр");
        }
        g.resources.forEach((id,m) -> resources.add(new Snapshot.Row(id,"",0,0,0,true,"",m.last())));
        Comparator<Snapshot.Row> order = Comparator.comparingLong((Snapshot.Row r) ->
                r.data().operations()+r.data().cycles()).reversed().thenComparing(Snapshot.Row::name)
                .thenComparing(Snapshot.Row::dimension).thenComparingInt(Snapshot.Row::x)
                .thenComparingInt(Snapshot.Row::y).thenComparingInt(Snapshot.Row::z);
        rows.sort(order);
        resources.sort(order);
        if (g.total.last().mspt()>50) alerts.addFirst("MSPT выше 50 мс · сервер не выдерживает 20 TPS");
        if (capacity>0 && used >= capacity*0.95) alerts.addFirst("Внутренние накопители заполнены на 95% и более");
        if (rows.size()>1024) alerts.addFirst("Показаны первые 1024 узла по активности");
        return new Snapshot(g.id,ids,running,rows.size(),used,capacity,g.history.copy(),
                List.copyOf(rows.subList(0,Math.min(rows.size(),1024))),resources,
                List.copyOf(alerts.subList(0,Math.min(128,alerts.size()))),
                Topology.links(rows.subList(0,Math.min(rows.size(),1024)),worlds));
    }
}
