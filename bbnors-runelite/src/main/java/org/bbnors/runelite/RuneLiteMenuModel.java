package org.bbnors.runelite;

import net.runelite.api.Client;

import org.bbnors.api.model.MenuEntry;
import org.bbnors.api.model.MenuModel;
import org.bbnors.core.geom.Rect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Adapts RuneLite's menu to bbnors's {@link MenuModel}. Every read runs on the client thread via
 * {@link ClientThreadBridge} (menu state is per-frame and its getters assert the client thread).
 *
 * <p>RuneLite stores entries bottom-to-top (last = top/default action); we reverse them so the
 * first entry is the default, matching bbnors's convention.
 */
@SuppressWarnings("deprecation") // RuneLite is migrating ComponentID/InventoryID/menu APIs; these still work
final class RuneLiteMenuModel implements MenuModel {

    /** OSRS menu layout: ~19 px header, 15 px per row. */
    private static final int HEADER = 19;
    private static final int ROW = 15;

    private final Client client;
    private final ClientThreadBridge bridge;

    RuneLiteMenuModel(Client client, ClientThreadBridge bridge) {
        this.client = client;
        this.bridge = bridge;
    }

    @Override
    public boolean isOpen() {
        return bridge.call(client::isMenuOpen, false);
    }

    @Override
    public List<MenuEntry> entries() {
        return bridge.call(() -> {
            if (!client.isMenuOpen()) return Collections.<MenuEntry>emptyList();
            net.runelite.api.MenuEntry[] raw = client.getMenuEntries();
            if (raw == null || raw.length == 0) return Collections.<MenuEntry>emptyList();
            int menuX = client.getMenuX();
            int menuY = client.getMenuY();
            int menuWidth = client.getMenuWidth();
            List<MenuEntry> out = new ArrayList<>(raw.length);
            int row = 0;
            for (int i = raw.length - 1; i >= 0; i--) {
                net.runelite.api.MenuEntry me = raw[i];
                String action = me.getOption() != null ? stripTags(me.getOption()) : "";
                String target = me.getTarget() != null ? stripTags(me.getTarget()) : "";
                int rowY = menuY + HEADER + row * ROW;
                out.add(new MenuEntry(action, target, new Rect(menuX + 2, rowY, Math.max(1, menuWidth - 4), ROW)));
                row++;
            }
            return Collections.unmodifiableList(out);
        }, Collections.emptyList());
    }

    @Override
    public Optional<MenuEntry> hovered() {
        return bridge.call(() -> {
            if (client.isMenuOpen()) return Optional.<MenuEntry>empty();
            net.runelite.api.MenuEntry[] raw = client.getMenuEntries();
            if (raw == null || raw.length == 0) return Optional.<MenuEntry>empty();
            net.runelite.api.MenuEntry top = raw[raw.length - 1];
            String action = top.getOption() != null ? stripTags(top.getOption()) : "";
            String target = top.getTarget() != null ? stripTags(top.getTarget()) : "";
            return Optional.of(new MenuEntry(action, target, null));
        }, Optional.empty());
    }

    /** Strips colour tags like {@code <col=ff9040>Tree</col>} and collapses whitespace. */
    static String stripTags(String s) {
        return s.replaceAll("<[^>]+>", "").replace(' ', ' ').trim();
    }
}
