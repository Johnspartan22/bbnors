package org.bbnors.api.model;

/**
 * Individual components of {@link KnownInterface}s that the dialogue manager reads by meaning.
 * Backends map them with {@link GameClient#knownComponent} (RuneLite: {@code gameval.InterfaceID}
 * nested constants such as {@code ChatLeft.TEXT}).
 */
public enum KnownComponent {
    NPC_NAME(KnownInterface.DIALOGUE_NPC),
    NPC_TEXT(KnownInterface.DIALOGUE_NPC),
    NPC_CONTINUE(KnownInterface.DIALOGUE_NPC),
    PLAYER_NAME(KnownInterface.DIALOGUE_PLAYER),
    PLAYER_TEXT(KnownInterface.DIALOGUE_PLAYER),
    PLAYER_CONTINUE(KnownInterface.DIALOGUE_PLAYER),
    /** Layer whose dynamic children are the title (index 0) and the options. */
    OPTIONS_LIST(KnownInterface.DIALOGUE_OPTIONS),
    SPRITE_TEXT(KnownInterface.DIALOGUE_SPRITE),
    DOUBLE_SPRITE_TEXT(KnownInterface.DIALOGUE_DOUBLE_SPRITE),
    MESSAGE_TEXT(KnownInterface.DIALOGUE_MESSAGE),
    MESSAGE_CONTINUE(KnownInterface.DIALOGUE_MESSAGE),
    LEVEL_UP_TEXT(KnownInterface.LEVEL_UP),
    LEVEL_UP_CONTINUE(KnownInterface.LEVEL_UP),
    /** Chatbox input layer: visible while the game asks for a number or name. */
    INPUT_LAYER(KnownInterface.CHATBOX),
    /** The question above the input ("Enter amount:"). */
    INPUT_PROMPT(KnownInterface.CHATBOX),
    /** What has been typed so far (ends with '*' while the caret shows). */
    INPUT_TEXT(KnownInterface.CHATBOX);

    private final KnownInterface owner;

    KnownComponent(KnownInterface owner) {
        this.owner = owner;
    }

    public KnownInterface owner() {
        return owner;
    }
}
