package ru.bytewizard.refinedstoragemonitor;

import java.math.BigInteger;
import java.util.*;

/** One meter per grid or player. Exact volume, real elapsed time. */
final class Emc {
    record Point(BigInteger in, BigInteger out, long elapsed) {
        BigInteger balance() { return in.subtract(out); }
        double rate(BigInteger amount) { return elapsed <= 0 ? 0 : amount.doubleValue() * 1e9 / elapsed; }
    }
    record Source(String name, BigInteger in, BigInteger out) {}
    record Report(List<Point> history, Point session, BigInteger unpriced, List<Source> sources) {
        Point latest() { return history.isEmpty() ? session : history.getLast(); }
    }
    private final Deque<Point> history = new ArrayDeque<>();
    private final Map<String,BigInteger[]> sources = new HashMap<>();
    private BigInteger in = BigInteger.ZERO, out = BigInteger.ZERO, unpriced = BigInteger.ZERO;
    private BigInteger received = BigInteger.ZERO, spent = BigInteger.ZERO, previous;
    private long elapsed;

    void item(String id, long value, long quantity, boolean input) {
        if (quantity <= 0) return;
        if (value <= 0) {
            unpriced = unpriced.add(BigInteger.valueOf(quantity));
            return;
        }
        var amount = BigInteger.valueOf(value).multiply(BigInteger.valueOf(quantity));
        if (input) in = in.add(amount);
        else out = out.add(amount);
        if (sources.size() >= 512 && !sources.containsKey(id)) id = "прочие";
        var totals = sources.computeIfAbsent(id,k -> new BigInteger[]{BigInteger.ZERO,BigInteger.ZERO});
        int i = input ? 0 : 1;
        totals[i] = totals[i].add(amount);
    }

    void observe(BigInteger current) {
        if (previous != null && current != null) {
            var change = current.subtract(previous);
            if (change.signum() > 0) in = in.add(change);
            else out = out.subtract(change);
        }
        previous = current;
    }

    void finish(long nanos) {
        if (history.size() == 120) history.removeFirst();
        history.addLast(new Point(in,out,nanos));
        received = received.add(in);
        spent = spent.add(out);
        elapsed += nanos;
        in = out = BigInteger.ZERO;
    }

    Report report() {
        var ranked = sources.entrySet().stream()
                .map(e -> new Source(e.getKey(),e.getValue()[0],e.getValue()[1]))
                .sorted(Comparator.comparing(Source::in).reversed().thenComparing(Source::name))
                .limit(10).toList();
        return new Report(List.copyOf(history),new Point(received,spent,elapsed),unpriced,ranked);
    }
}
