package ru.bytewizard.refinedstoragemonitor;

import com.refinedmods.refinedstorage.common.api.support.network.ConnectionSink;
import com.refinedmods.refinedstorage.common.api.support.network.InWorldNetworkNodeContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.level.block.Block;
import java.util.*;

/** Resolve outgoing connections only against already indexed nodes in this snapshot. */
final class Topology {
    static List<Snapshot.Link> links(List<Snapshot.Row> rows, Map<Snapshot.Row,InWorldNetworkNodeContainer> worlds) {
        Map<GlobalPos,List<Integer>> index = new HashMap<>();
        for (int i=0;i<rows.size();i++) {
            var w = worlds.get(rows.get(i));
            if (w != null) index.computeIfAbsent(w.getPosition(),k -> new ArrayList<>()).add(i);
        }
        Set<Snapshot.Link> links = new LinkedHashSet<>();
        for (int i=0;i<rows.size();i++) {
            var w = worlds.get(rows.get(i));
            if (w == null) continue;
            int source = i;
            w.addOutgoingConnections(new ConnectionSink() {
                public void tryConnect(GlobalPos pos, Class<? extends Block> type) {
                    connect(pos,null,type);
                }
                public void tryConnectInSameDimension(BlockPos pos, Direction dir, Class<? extends Block> type) {
                    connect(GlobalPos.of(w.getPosition().dimension(),pos),dir,type);
                }
                private void connect(GlobalPos pos, Direction dir, Class<? extends Block> type) {
                    for (int j : index.getOrDefault(pos,List.of())) {
                        if (j==source) continue;
                        var other = worlds.get(rows.get(j));
                        if (type!=null && !other.getBlockState().getBlock().getClass().isAssignableFrom(type)) continue;
                        if (dir!=null && !other.canAcceptIncomingConnection(dir,w.getBlockState())) continue;
                        links.add(new Snapshot.Link(Math.min(source,j),Math.max(source,j)));
                    }
                }
            });
        }
        return List.copyOf(links);
    }
}
