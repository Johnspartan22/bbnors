package org.bbnors.api.model;

/**
 * Interfaces the managers recognise by meaning rather than by number. Each backend maps these to
 * its own group ids ({@link GameClient#knownGroup}); the RuneLite adapter uses
 * {@code net.runelite.api.gameval.InterfaceID} constants, so no numeric ids live in the API.
 *
 * <p>Anything not listed here is still fully usable through
 * {@link org.bbnors.api.game.Interfaces} by group id and {@link org.bbnors.api.game.WidgetQuery}.
 */
public enum KnownInterface {
    /** NPC speaking, head on the left ("Click here to continue"). */
    DIALOGUE_NPC,
    /** Player speaking, head on the right. */
    DIALOGUE_PLAYER,
    /** "Select an Option" menu. */
    DIALOGUE_OPTIONS,
    /** Item picture with text (e.g. "You hand over the hides..."). */
    DIALOGUE_SPRITE,
    /** Two item pictures with text. */
    DIALOGUE_DOUBLE_SPRITE,
    /** Plain message box with "Click here to continue". */
    DIALOGUE_MESSAGE,
    /** Level-up notice. */
    LEVEL_UP,
    /** The chatbox: hosts the "Enter amount:" input layer. Always loaded while logged in. */
    CHATBOX,
    /** Generic "What would you like to make?" production menu (furnace, fletching, cooking, ...). */
    MAKE_X,
    /** Anvil smithing menu. */
    SMITHING,
    /** Tanner's leather menu. */
    TANNING,
    /** NPC shop. */
    SHOP,
    /** Bank. */
    BANK,
    /** Bank deposit box (deposit only). */
    DEPOSIT_BOX,
    /** Inventory side panel. */
    INVENTORY
}
