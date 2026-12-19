package ru.bytewizard.refinedstoragemonitor;

import com.refinedmods.refinedstorage.api.network.energy.EnergyNetworkComponent;
import com.refinedmods.refinedstorage.api.network.energy.EnergyProvider;
import com.refinedmods.refinedstorage.api.network.impl.node.AbstractNetworkNode;
import com.refinedmods.refinedstorage.api.network.impl.node.controller.ControllerNetworkNode;
import com.refinedmods.refinedstorage.api.network.node.NetworkNode;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import java.util.*;

final class Power {
    record Group(String id, int count, int active, long demand) {}
    record Report(boolean required, int controllers, long stored, long capacity, long demand,
                  double used, Double incoming, String status, List<Group> groups, List<String> events) {}
    private final EnergyNetworkComponent energy;
    private final Deque<String> events = new ArrayDeque<>();
    private long lastStored, lastCapacity, count, previousCount, previousControllers;
    private double extracted, used;
    private Double incoming;
    private int controllers, indirect, interval;
    private boolean changed = true, shortfall;
    private String status = "Замер…";

    Power(EnergyNetworkComponent energy) { this.energy = energy; }

    void change(NetworkNode node, int sign) {
        count += sign;
        if (node instanceof ControllerNetworkNode) controllers += sign;
        else if (node instanceof EnergyProvider) indirect += sign;
        changed = true;
    }

    void record(long requested, long amount) {
        extracted += amount;
        if (amount < requested) shortfall = true;
    }

    private void log(String message) {
        if (events.size() == 32) events.removeLast();
        events.addFirst("#"+interval+"   "+message);
    }

    void finish(int ticks) {
        interval++;
        long now = energy.getStored(), cap = energy.getCapacity();
        used = extracted / Math.max(1,ticks);
        // Buffer conservation is only valid for a stable, local, finite supply.
        incoming = null;
        if (!changed && indirect == 0 && cap == lastCapacity && cap > 0 && cap < Long.MAX_VALUE && ticks > 0) {
            double estimate = (extracted + (now-lastStored))/ticks;
            if (estimate >= 0) incoming = estimate;
        }
        String next = !RefinedStorageApi.INSTANCE.isEnergyRequired() ? "Питание отключено в настройках"
                : controllers == 0 && indirect == 0 ? "Нет контроллера"
                : cap == 0 ? "Нет активного питания"
                : shortfall ? "Неполная выдача FE"
                : now == 0 ? "Буфер пуст" : "Питание есть";
        if (changed) {
            log("Узлы "+previousCount+" → "+count+"   Контроллеры "+previousControllers+" → "+controllers);
            previousCount = count;
            previousControllers = controllers;
        }
        if (!next.equals(status)) log(next);
        status = next;
        lastStored = now;
        lastCapacity = cap;
        changed = shortfall = false;
        extracted = 0;
    }

    void pause() { changed = true; incoming = null; }

    static final class Census {
        private final Map<String,long[]> totals = new HashMap<>();
        private long demand;
        void add(String id, NetworkNode node, boolean active) {
            long cost = node instanceof AbstractNetworkNode a ? Math.max(0,a.getEnergyUsage()) : 0;
            long[] t = totals.computeIfAbsent(id,k -> new long[3]);
            t[0]++;
            if (active) t[1]++;
            t[2] = addCost(t[2],cost);
            demand = addCost(demand,cost);
        }
        private static long addCost(long a,long b) { return Long.MAX_VALUE-a < b ? Long.MAX_VALUE : a+b; }
        List<Group> groups() {
            return totals.entrySet().stream().map(e -> {
                long[] v=e.getValue();
                return new Group(e.getKey(),(int)v[0],(int)v[1],v[2]);
            }).sorted(Comparator.comparingLong(Group::demand).reversed()
                    .thenComparing(Comparator.comparingInt(Group::count).reversed()).thenComparing(Group::id)).toList();
        }
    }

    Report report(Census census) {
        return new Report(RefinedStorageApi.INSTANCE.isEnergyRequired(),controllers,energy.getStored(),
                energy.getCapacity(),census.demand,used,incoming,status,census.groups(),List.copyOf(events));
    }
}
