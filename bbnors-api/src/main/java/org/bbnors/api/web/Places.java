package org.bbnors.api.web;

import java.util.List;

/**
 * Common F2P destinations. Use with {@code ctx.walking().walkTo(Places.X)} or
 * {@code ctx.bank().open(Places.X)}.
 *
 * <p><b>Accuracy:</b> these coordinates are a starter set, cross-checked against coordinates
 * used in RuneLite's own clue/teleport data where possible, but not all were verified in-game.
 * If a place is a few tiles off, walking still works (the walker accepts the nearest walkable
 * tile). If it is badly off, stand on the right spot in-game, run the "Web recorder" script and
 * copy the tile it prints.
 *
 * <p>Al Kharid is listed but is <b>not</b> connected to the web: the Lumbridge toll gate costs
 * 10 coins (or Prince Ali Rescue). Add a {@code transport} line to {@code f2p.web} once you've
 * decided how your scripts should handle it.
 */
public final class Places {

    private Places() { }

    // ---- banks
    public static final Place LUMBRIDGE_BANK = Place.bank("Lumbridge castle bank", 3208, 3220, 2);
    public static final Place DRAYNOR_BANK = Place.bank("Draynor bank", 3092, 3244, 0);
    public static final Place VARROCK_WEST_BANK = Place.bank("Varrock west bank", 3185, 3438, 0);
    public static final Place VARROCK_EAST_BANK = Place.bank("Varrock east bank", 3253, 3421, 0);
    public static final Place GRAND_EXCHANGE = Place.bank("Grand Exchange", 3164, 3486, 0);
    public static final Place EDGEVILLE_BANK = Place.bank("Edgeville bank", 3094, 3493, 0);
    public static final Place FALADOR_EAST_BANK = Place.bank("Falador east bank", 3013, 3355, 0);
    public static final Place FALADOR_WEST_BANK = Place.bank("Falador west bank", 2946, 3368, 0);
    public static final Place AL_KHARID_BANK = Place.bank("Al Kharid bank (not on web: toll gate)", 3269, 3167, 0);

    // ---- towns
    public static final Place LUMBRIDGE = Place.spot("Lumbridge castle courtyard", 3222, 3218, 0);
    public static final Place DRAYNOR_VILLAGE = Place.spot("Draynor Village", 3105, 3251, 0);
    public static final Place VARROCK_SQUARE = Place.spot("Varrock square", 3212, 3428, 0);
    public static final Place BARBARIAN_VILLAGE = Place.spot("Barbarian Village", 3082, 3420, 0);
    public static final Place EDGEVILLE = Place.spot("Edgeville", 3087, 3496, 0);
    public static final Place FALADOR_PARK = Place.spot("Falador park", 2995, 3375, 0);
    public static final Place PORT_SARIM = Place.spot("Port Sarim", 3023, 3208, 0);
    public static final Place RIMMINGTON = Place.spot("Rimmington", 2957, 3214, 0);

    // ---- training spots
    public static final Place LUMBRIDGE_CHICKENS = Place.spot("Lumbridge chickens", 3230, 3294, 0);
    public static final Place LUMBRIDGE_GOBLINS = Place.spot("Lumbridge goblins (east of river)", 3250, 3240, 0);
    public static final Place LUMBRIDGE_TREES = Place.spot("Trees west of Lumbridge castle", 3195, 3245, 0);
    public static final Place DRAYNOR_WILLOWS = Place.spot("Draynor willows", 3087, 3235, 0);
    public static final Place VARROCK_WEST_TREES = Place.spot("Oaks/trees south of Varrock west bank", 3166, 3416, 0);

    // ---- mines
    /** Rimmington mine (copper, tin, iron, gold, clay). Approximate centre of the pit; not checked in-game. */
    public static final Place RIMMINGTON_MINE = Place.spot("Rimmington mine", 2977, 3240, 0);

    // ---- deposit boxes (deposit only; use with c.depositBox().open(place))
    /** Port Sarim docks, next to the Monks of Entrana. Approximate; not checked in-game. */
    public static final Place PORT_SARIM_DEPOSIT_BOX = Place.spot("Port Sarim deposit box", 3045, 3235, 0);

    /** Every place above. */
    public static final List<Place> ALL = List.of(
            LUMBRIDGE_BANK, DRAYNOR_BANK, VARROCK_WEST_BANK, VARROCK_EAST_BANK, GRAND_EXCHANGE,
            EDGEVILLE_BANK, FALADOR_EAST_BANK, FALADOR_WEST_BANK, AL_KHARID_BANK,
            LUMBRIDGE, DRAYNOR_VILLAGE, VARROCK_SQUARE, BARBARIAN_VILLAGE, EDGEVILLE, FALADOR_PARK,
            PORT_SARIM, RIMMINGTON,
            LUMBRIDGE_CHICKENS, LUMBRIDGE_GOBLINS, LUMBRIDGE_TREES, DRAYNOR_WILLOWS, VARROCK_WEST_TREES,
            RIMMINGTON_MINE, PORT_SARIM_DEPOSIT_BOX);

    /** Banks reachable on the default web (Al Kharid excluded). */
    public static final List<Place> BANKS = List.of(
            LUMBRIDGE_BANK, DRAYNOR_BANK, VARROCK_WEST_BANK, VARROCK_EAST_BANK, GRAND_EXCHANGE,
            EDGEVILLE_BANK, FALADOR_EAST_BANK, FALADOR_WEST_BANK);
}
