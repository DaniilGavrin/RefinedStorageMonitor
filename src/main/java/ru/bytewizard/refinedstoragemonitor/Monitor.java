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
import com.refinedmods.refinedstorage.api.network.energy.EnergyNetworkComponent;
import net.neoforged.fml.ModList;
import org.slf4j.LoggerFactory;

public final class Monitor {
    private static volatile MinecraftServer server;
    private static final Map<Object,Grid> roots = new IdentityHashMap<>();
    private static final Map<Object,Device> external = new IdentityHashMap<>();
    private static final Map<NetworkNode,Device> devices = new IdentityHashMap<>();
    private static final TreeMap<Integer,Grid> grids = new TreeMap<>();
    private static final Map<Object,Grid> energy = new IdentityHashMap<>();
    private static final Map<UUID,Emc> accounts = new HashMap<>();
    private static boolean projecte, broken;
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

        final EnergyNetworkComponent supply;
        Power power;
        Emc emc = new Emc();

        Grid(Network n) {
            supply = n.getComponent(EnergyNetworkComponent.class);
            power = new Power(supply);
            energy.put(supply,this);
        }

        void reset() {
            power = new Power(supply);
            members.keySet().forEach(c -> power.change(c.getNode(),1));
            emc = new Emc();
            resources.clear();
            history = new Metrics.History();
            total = new Metrics();
            members.values().forEach(d -> d.meter = new Metrics());
        }
    }

    static void init() {
        projecte = ModList.get().isLoaded("projecte");
        if (projecte) ProjectEBridge.register();
    }

    private static void disableProjectE(Throwable error) {
        broken = true;
        accounts.clear();
        LoggerFactory.getLogger(Monitor.class).warn("ProjectE metrics unavailable until restart", error);
    }

    static Emc.Report account(UUID id) {
        Emc meter = accounts.get(id);
        return meter == null ? null : meter.report();
    }

    static void boot(MinecraftServer s) {
        shutdown();
        running = true;
        since = System.nanoTime();
        server = s;
    }

    static void shutdown() {
        server = null;
        if (projecte) ProjectEBridge.clear();
        accounts.clear();
        broken = false;
        energy.clear();
        roots.clear();
        devices.clear();
        external.clear();
        grids.clear();
        ticks = serial = 0;
    }

    static void reset() {
        accounts.clear();
        if (projecte) ProjectEBridge.clear();
        grids.values().forEach(Grid::reset);
        since = System.nanoTime();
        ticks = 0;
    }

    static void enable(boolean on) {
        if (running == on) return;
        if (!on && ticks > 0) finish(System.nanoTime());
        running = on;
        accounts.values().forEach(a -> a.observe(null));
        grids.values().forEach(g -> g.power.pause());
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
            Grid g = new Grid(n);
            grids.put(g.id,g);
            return g;
        });
        Device d = grid.members.computeIfAbsent(container,c -> {
            grid.power.change(c.getNode(),1);
            return new Device(c);
        });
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
        if (d != null) { unindex(d); g.power.change(container.getNode(),-1); }
        if (g.members.isEmpty()) forget(n);
    }

    public static void forget(Network n) {
        if (!serverThread()) return;
        Grid g = roots.remove(n.getComponent(StorageNetworkComponent.class));
        if (g == null) return;
        g.members.values().forEach(Monitor::unindex);
        energy.remove(g.supply);
        grids.remove(g.id);
    }

    public static void power(Object supply, long requested, long extracted) {
        if (!serverThread() || !running) return;
        Grid grid = energy.get(supply);
        if (grid != null) grid.power.record(requested,extracted);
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
        if (projecte && !broken && moved > 0 && key instanceof ItemResource item) {
            try {
                g.emc.item(id,ProjectEBridge.value(item),moved,input);
            } catch (RuntimeException | LinkageError | ServiceConfigurationError e) {
                disableProjectE(e);
            }
        }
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
        if (projecte && !broken) {
            try {
                var players = server.getPlayerList();
                accounts.keySet().removeIf(id -> players.getPlayer(id) == null);
                for (var player : players.getPlayers()) {
                    var balance = ProjectEBridge.balance(player);
                    if (balance == null) accounts.remove(player.getUUID());
                    else accounts.computeIfAbsent(player.getUUID(),id -> new Emc()).observe(balance);
                }
            } catch (RuntimeException | LinkageError | ServiceConfigurationError e) {
                disableProjectE(e);
            }
        }
        ticks++;
        long now = System.nanoTime();
        if (now - since >= 1_000_000_000L) finish(now);
    }

    private static void finish(long now) {
        long elapsed = now - since;
        double mspt = server.getAverageTickTimeNanos() / 1e6;
        accounts.values().forEach(a -> a.finish(elapsed));
        for (Grid g : grids.values()) {
            g.power.finish(ticks);
            if (projecte && !broken) g.emc.finish(elapsed);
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
        String problem = !projecte ? "ProjectE не установлен" : broken ? "Ошибка API ProjectE · см. лог сервера" : "";
        if (g == null) return new Snapshot(0,ids,running,0,0,0,List.of(),List.of(),List.of(),
                List.of("Нет загруженных сетей RS. Подойди к контроллеру."),List.of(),null,null,problem);
        List<Snapshot.Row> rows = new ArrayList<>(), resources = new ArrayList<>();
        List<String> alerts = new ArrayList<>();
        Map<Snapshot.Row,InWorldNetworkNodeContainer> worlds = new IdentityHashMap<>();
        var census = new Power.Census();
        long used = 0, capacity = 0;
        for (Device d : g.members.values()) {
            if (d.container.getNode() instanceof StorageNetworkNode store) {
                used += store.getStored();
                capacity += store.getCapacity();
            }
            Snapshot.Row row = describe(d);
            String type = d.container instanceof InWorldNetworkNodeContainer w && !w.isRemoved()
                    ? BuiltInRegistries.BLOCK.getKey(w.getBlockState().getBlock()).toString() : row.name();
            census.add(type,d.container.getNode(),row.active());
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
        var power = g.power.report(census);
        if (power.required() && !power.status().equals("Питание есть") && !power.status().equals("Замер…"))
            alerts.addFirst(power.status());
        if (power.required() && power.capacity()>0 && power.demand()>power.capacity())
            alerts.addFirst("Запрос всех узлов за тик выше ёмкости буфера");
        return new Snapshot(g.id,ids,running,rows.size(),used,capacity,g.history.copy(),
                List.copyOf(rows.subList(0,Math.min(rows.size(),1024))),resources,
                List.copyOf(alerts.subList(0,Math.min(128,alerts.size()))),
                Topology.links(rows.subList(0,Math.min(rows.size(),1024)),worlds),
                power, problem.isEmpty() ? g.emc.report() : null, problem);
    }
}
