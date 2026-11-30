package org.bbnors.runelite;

import net.runelite.client.ui.FontManager;

import java.awt.Font;

/** Maps the overlay text-size setting to RuneLite's fonts. */
final class OverlayFonts {
    private OverlayFonts() { }

    static Font font(BbnorsConfig.OverlayFont f) {
        return switch (f) {
            case SMALL -> FontManager.getRunescapeSmallFont();
            case BOLD -> FontManager.getRunescapeBoldFont();
            default -> FontManager.getRunescapeFont();
        };
    }
}
