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

@GameTestHolder(RefinedStorageMonitor.MODID)
@PrefixGameTestTemplate(false)
public class MonitorTest {
    @GameTest(template="empty")
    public static void roundTrip(GameTestHelper helper) {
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
        Monitor.reset();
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
            String json = RefinedStorageMonitor.JSON.toJson(view);
            helper.assertTrue(view.equals(RefinedStorageMonitor.JSON.fromJson(json,Snapshot.class)),"snapshot codec");
            storage.insert(item,8,Action.EXECUTE,actor);
            helper.assertTrue(Monitor.snapshot(0).latest().equals(m),"paused");
            helper.assertTrue(Reports.slint(view).contains("NETWORK "+view.id()),"Slint");
            var ring = new Metrics.History();
            for(int i=0;i<200;i++) ring.push(m);
            helper.assertTrue(ring.copy().size()==120,"history cap");
            Monitor.reset();
            helper.assertTrue(Monitor.snapshot(0).history().isEmpty(),"reset");
            network.remove();
            helper.assertTrue(Monitor.snapshot(0).id()==0,"cleanup");
            Monitor.enable(true);
            helper.succeed();
        });
    }
}
