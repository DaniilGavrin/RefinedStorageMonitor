package ru.bytewizard.refinedstoragemonitor;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.impl.NetworkFactory;
import com.refinedmods.refinedstorage.api.network.impl.node.importer.*;
import com.refinedmods.refinedstorage.api.network.impl.node.exporter.*;
import com.refinedmods.refinedstorage.api.network.node.NetworkNodeActor;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.filter.Filter;
import com.refinedmods.refinedstorage.api.storage.StorageImpl;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.support.resource.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.*;
import java.util.List;
import com.refinedmods.refinedstorage.api.network.impl.node.externalstorage.ExternalStorageNetworkNode;
import com.refinedmods.refinedstorage.api.storage.external.ExternalStorageProvider;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import java.util.Iterator;
import java.math.BigInteger;
import com.refinedmods.refinedstorage.api.network.energy.EnergyNetworkComponent;
import com.refinedmods.refinedstorage.api.network.impl.energy.EnergyStorageImpl;
import com.refinedmods.refinedstorage.api.network.impl.node.SimpleNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.controller.ControllerNetworkNode;
import net.neoforged.fml.ModList;

@GameTestHolder(RefinedStorageMonitor.MODID)
@PrefixGameTestTemplate(false)
public class MonitorTest {
    @GameTest(template="empty")
    public static void roundTrip(GameTestHelper helper) {
        // A headless GameTest server has no login to trigger normal ProjectE mapping.
        if (ModList.get().isLoaded("projecte")) {
            var players = helper.getLevel().getServer().getPlayerList();
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                    new net.neoforged.neoforge.event.OnDatapackSyncEvent(players,null));
        }
        var network = new NetworkFactory(RefinedStorageApi.INSTANCE.getNetworkComponentMapFactory()).create();
        var storage = network.getComponent(StorageNetworkComponent.class);
        class Inventory extends StorageImpl implements ExternalStorageProvider {
            public Iterator<ResourceAmount> iterator() { return getAll().iterator(); }
        }
        var inventory = new Inventory();
        var external = new ExternalStorageNetworkNode(0,System::currentTimeMillis);
        external.setNetwork(network);
        external.initialize(inventory);
        external.setActive(true);
        network.addContainer(() -> external);
        var importer = new ImporterNetworkNode(0);
        importer.setNetwork(network);
        network.addContainer(() -> importer);
        var actor = new NetworkNodeActor(importer);
        var item = new ItemResource(Items.STRING);
        var fluid = new FluidResource(Fluids.WATER);
        var control = new ControllerNetworkNode();
        var battery = new EnergyStorageImpl(1000);
        battery.receive(750,Action.EXECUTE);
        control.setEnergyStorage(battery);
        control.setNetwork(network);
        control.setActive(true);
        network.addContainer(() -> control);
        Monitor.reset();
        network.getComponent(EnergyNetworkComponent.class).extract(100);
        storage.insert(item,1024,Action.SIMULATE,actor);
        storage.insert(item,64,Action.EXECUTE,actor);
        storage.extract(item,128,Action.EXECUTE,actor);
        storage.extract(item,1,Action.EXECUTE,actor);
        storage.insert(fluid,1000,Action.EXECUTE,actor);
        new CompositeImporterTransferStrategy(List.of()).transfer(new Filter(),actor,network);
        var exporter = new ExporterTransferStrategyImpl(new StorageImpl(),k->64L,(root,k)->List.of(k));
        exporter.transfer(item,actor,network);
        helper.runAfterDelay(2,() -> {
            Monitor.enable(false);
            var view = Monitor.snapshot(0);
            var m = view.latest();
            helper.assertTrue(m.in()==64 && m.out()==64 && m.fluidIn()==1000,"volume "+m);
            helper.assertTrue(m.operations()==4 && m.partial()==1 && m.failed()==1,"operations "+m);
            var ext = view.devices().stream().filter(row -> row.name().contains("External")).findFirst().orElseThrow().data();
            helper.assertTrue(ext.in()==64 && ext.out()==64 && ext.fluidIn()==1000,"external "+ext);
            var d = view.devices().stream().filter(row -> row.name().contains("Importer")).findFirst().orElseThrow().data();
            helper.assertTrue(d.cycles()==2 && d.idle()==2 && d.missing()==1,"cycles "+d);
            var power = view.power();
            helper.assertTrue(power.controllers()==1 && power.stored()==650 && power.capacity()==1000,"buffer "+power);
            helper.assertTrue(power.used()*m.ticks()==100,"actual draw "+power);
            var flow = new Power(network.getComponent(EnergyNetworkComponent.class));
            flow.change(control,1);
            flow.finish(20);
            battery.receive(150,Action.EXECUTE);
            flow.finish(20);
            var census = new Power.Census();
            helper.assertTrue(Double.valueOf(7.5).equals(flow.report(census).incoming()),"inferred supply");
            flow.record(1000,800);
            battery.extract(800,Action.EXECUTE);
            flow.finish(20);
            battery.receive(200,Action.EXECUTE);
            flow.finish(20);
            var events = flow.report(census).events();
            helper.assertTrue(!power.required() || (events.getFirst().contains("Питание есть")
                    && events.get(1).contains("Неполная выдача")),"power recovery "+events);
            if (ModList.get().isLoaded("projecte")) {
                long price = ProjectEBridge.value(item);
                var cost = BigInteger.valueOf(price).multiply(BigInteger.valueOf(64));
                helper.assertTrue(price>0 && view.emc()!=null,"ProjectE value for string");
                var total = view.emc().session();
                helper.assertTrue(total.in().equals(cost) && total.out().equals(cost),"EMC "+total);
                helper.assertTrue(view.emc().sources().size()==1,"only one source");
            } else helper.assertTrue(view.emc()==null && !view.emcIssue().isEmpty(),"optional ProjectE");
            String json = RefinedStorageMonitor.JSON.toJson(view);
            helper.assertTrue(view.equals(RefinedStorageMonitor.JSON.fromJson(json,Snapshot.class)),"snapshot codec");
            storage.insert(item,8,Action.EXECUTE,actor);
            helper.assertTrue(Monitor.snapshot(0).latest().equals(m),"paused");
            helper.assertTrue(Reports.slint(view).contains("NETWORK "+view.id()),"Slint");
            var ring = new Metrics.History();
            for(int i=0;i<200;i++) ring.push(m);
            helper.assertTrue(ring.copy().size()==120,"history cap");
            var emc = new Emc();
            emc.item("test", Long.MAX_VALUE,2,false);
            emc.item("unpriced",0,16,true);
            emc.finish(2_000_000_000L);
            var expected = BigInteger.valueOf(Long.MAX_VALUE).shiftLeft(1).negate();
            helper.assertTrue(emc.report().session().balance().equals(expected),"signed exact balance");
            helper.assertTrue(emc.report().unpriced().intValueExact()==16,"unpriced");
            emc = new Emc();
            emc.observe(BigInteger.TEN);
            emc.observe(BigInteger.valueOf(13));
            emc.observe(BigInteger.ONE);
            emc.observe(null);
            emc.observe(BigInteger.valueOf(200));
            for(int i=0;i<130;i++) emc.finish(1_000_000_000L);
            var report = emc.report();
            helper.assertTrue(report.history().size()==120 && report.session().in().intValueExact()==3
                    && report.session().out().intValueExact()==12,"account baseline and ring");
            for(int i=0;i<3293;i++) {
                var node = new SimpleNetworkNode(2);
                node.setNetwork(network);
                node.setActive(i%2==0);
                network.addContainer(() -> node);
            }
            var large = Monitor.snapshot(view.id());
            helper.assertTrue(large.nodes()==3296 && large.devices().size()==1024,"device cap");
            var groups=large.power().groups();
            helper.assertTrue(groups.stream().mapToInt(Power.Group::count).sum()==3296,"full census");
            helper.assertTrue(groups.getFirst().count()==3293 && groups.getFirst().active()==1647
                    && large.power().demand()==6586,"active and nominal FE/t");
            Monitor.reset();
            helper.assertTrue(Monitor.snapshot(0).history().isEmpty(),"reset");
            network.remove();
            helper.assertTrue(Monitor.snapshot(0).id()==0,"cleanup");
            Monitor.enable(true);
            helper.succeed();
        });
    }
}
