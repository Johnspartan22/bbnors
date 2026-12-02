package org.bbnors.api.game;

import org.bbnors.api.model.Item;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Item totals at one moment, by item id (noted and unnoted items have different ids, so they
 * stay apart). Take one before a transaction and one after; {@link #diff} says what changed.
 */
public final class InventorySnapshot {

    /** Per-id summary. */
    public record Entry(int id, String name, boolean noted, int quantity) { }

    private final Map<Integer, Entry> byId;
    private final int usedSlots;
    private final int capacity;

    private InventorySnapshot(Map<Integer, Entry> byId, int usedSlots, int capacity) {
        this.byId = byId;
        this.usedSlots = usedSlots;
        this.capacity = capacity;
    }

    public static InventorySnapshot of(List<Item> items, int capacity) {
        Map<Integer, Entry> m = new LinkedHashMap<>();
        for (Item i : items) {
            Entry e = m.get(i.id());
            m.put(i.id(), new Entry(i.id(), i.name(), i.noted(), (e == null ? 0 : e.quantity()) + i.quantity()));
        }
        return new InventorySnapshot(m, items.size(), capacity);
    }

    public int quantity(int id) {
        Entry e = byId.get(id);
        return e == null ? 0 : e.quantity();
    }

    /** Total of {@code name}, noted and unnoted. */
    public int quantity(String name) {
        return byId.values().stream().filter(e -> e.name().equalsIgnoreCase(name)).mapToInt(Entry::quantity).sum();
    }

    public int quantity(String name, boolean noted) {
        return byId.values().stream().filter(e -> e.noted() == noted && e.name().equalsIgnoreCase(name)).mapToInt(Entry::quantity).sum();
    }

    public int usedSlots() { return usedSlots; }

    public int freeSlots() { return capacity - usedSlots; }

    public List<Entry> entries() { return List.copyOf(byId.values()); }

    /** What changed from {@code before} to this snapshot. */
    public InventoryDelta diff(InventorySnapshot before) {
        return InventoryDelta.between(before, this);
    }

    Map<Integer, Entry> map() {
        return byId;
    }

    @Override
    public String toString() {
        return "Inventory" + byId.values();
    }

    /** Change in item totals between two snapshots. */
    public static final class InventoryDelta {

        /** One item id whose total changed. {@code change > 0} gained, {@code < 0} lost. */
        public record Change(int id, String name, boolean noted, int before, int after) {
            public int change() {
                return after - before;
            }

            @Override
            public String toString() {
                return (change() > 0 ? "+" : "") + change() + " " + (noted ? "noted " : "") + name;
            }
        }

        private final List<Change> changes;
        private final int freeSlotsBefore;
        private final int freeSlotsAfter;

        private InventoryDelta(List<Change> changes, int freeSlotsBefore, int freeSlotsAfter) {
            this.changes = List.copyOf(changes);
            this.freeSlotsBefore = freeSlotsBefore;
            this.freeSlotsAfter = freeSlotsAfter;
        }

        static InventoryDelta between(InventorySnapshot a, InventorySnapshot b) {
            Set<Integer> ids = new TreeSet<>(a.map().keySet());
            ids.addAll(b.map().keySet());
            List<Change> out = new ArrayList<>();
            for (int id : ids) {
                Entry ea = a.map().get(id), eb = b.map().get(id);
                int qa = ea == null ? 0 : ea.quantity(), qb = eb == null ? 0 : eb.quantity();
                if (qa == qb) continue;
                Entry any = eb != null ? eb : ea;
                out.add(new Change(id, any.name(), any.noted(), qa, qb));
            }
            return new InventoryDelta(out, a.freeSlots(), b.freeSlots());
        }

        public List<Change> changes() { return changes; }

        public boolean isEmpty() { return changes.isEmpty(); }

        /** Net change of {@code name}, noted and unnoted together. */
        public int change(String name) {
            return changes.stream().filter(c -> c.name().equalsIgnoreCase(name)).mapToInt(Change::change).sum();
        }

        public int change(String name, boolean noted) {
            return changes.stream().filter(c -> c.noted() == noted && c.name().equalsIgnoreCase(name)).mapToInt(Change::change).sum();
        }

        public int change(int id) {
            return changes.stream().filter(c -> c.id() == id).mapToInt(Change::change).sum();
        }

        public int gained(String name) { return Math.max(0, change(name)); }

        public int lost(String name) { return Math.max(0, -change(name)); }

        public int freeSlotsBefore() { return freeSlotsBefore; }

        public int freeSlotsAfter() { return freeSlotsAfter; }

        @Override
        public String toString() {
            return changes.isEmpty() ? "no change" : changes.toString();
        }
    }
}
