package ru.bytewizard.refinedstoragemonitor;

import java.util.List;

public record Snapshot(int id, List<Integer> networks, boolean running, int nodes, long used, long capacity,
                       List<Metrics.Sample> history, List<Row> devices, List<Row> resources,
                       List<String> alerts, List<Link> links, Power.Report power, Emc.Report emc, String emcIssue) {
    public record Link(int from,int to) {}
    public record Row(String name, String dimension, int x, int y, int z, boolean active,
                      String upgrades, Metrics.Sample data) {}
    public Metrics.Sample latest() {
        return history.isEmpty() ? new Metrics().last() : history.getLast();
    }
}
