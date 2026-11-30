package org.bbnors.runelite;

import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

import java.awt.Color;

/**
 * RuneLite settings panel for bbnors. Open it from the plugin sidebar.
 *
 * <p><b>Script ID</b> — type the id of the script you want to run (e.g. {@code chickens},
 * {@code woodcutter}). Available scripts are logged to the RuneLite console on plugin startup.
 *
 * <p><b>Run Script</b> — toggle on to start the selected script, toggle off to stop it.
 *
 * <p><b>Diagnostic</b> — prints adapter state to the console every 10 ticks for debugging.
 */
@ConfigGroup("bbnors")
public interface BbnorsConfig extends Config {

    @ConfigSection(
            name = "Script",
            description = "Script selection and control",
            position = 0
    )
    String scriptSection = "script";

    @ConfigItem(
            keyName = "scriptId",
            name = "Script ID",
            description = "ID of the script to run (e.g. 'chickens', 'woodcutter'). "
                    + "Check the RuneLite console for available scripts.",
            section = scriptSection,
            position = 0
    )
    default String scriptId() {
        return "";
    }

    @ConfigItem(
            keyName = "running",
            name = "Run Script",
            description = "Toggle on to start the script, off to stop it.",
            section = scriptSection,
            position = 1
    )
    default boolean running() {
        return false;
    }

    @ConfigSection(
            name = "Debug",
            description = "Diagnostic and debug settings",
            position = 10
    )
    String debugSection = "debug";

    @ConfigItem(
            keyName = "diagnostic",
            name = "Adapter Diagnostic",
            description = "Print GameClient adapter diagnostic to console every 10 ticks.",
            section = debugSection,
            position = 0
    )
    default boolean diagnostic() {
        return false;
    }

    // ------------------------------------------------------------------ overlays

    /** Text size of the bbnors overlays. */
    enum OverlayFont { SMALL, REGULAR, BOLD }

    @ConfigSection(name = "Overlays", description = "Execution status and action queue overlays", position = 2)
    String overlaySection = "overlays";

    @ConfigItem(keyName = "statusOverlay", name = "Execution status overlay",
            description = "Top-right box: script, status, current action, target, destination, last error.",
            section = overlaySection, position = 0)
    default boolean statusOverlay() {
        return true;
    }

    @ConfigItem(keyName = "queueOverlay", name = "Action queue overlay",
            description = "Box under the status overlay: the action running now, planned next steps, recent results.",
            section = overlaySection, position = 1)
    default boolean queueOverlay() {
        return true;
    }

    @Range(min = 3, max = 20)
    @ConfigItem(keyName = "queueMaxEntries", name = "Queue entries", description = "Max lines in the action queue overlay.",
            section = overlaySection, position = 2)
    default int queueMaxEntries() {
        return 8;
    }

    @ConfigItem(keyName = "queueShowRecent", name = "Show finished actions",
            description = "Also list the last few completed / failed / cancelled actions in the queue overlay.",
            section = overlaySection, position = 3)
    default boolean queueShowRecent() {
        return true;
    }

    @ConfigItem(keyName = "overlayFont", name = "Overlay text size", description = "Font used by the bbnors overlays.",
            section = overlaySection, position = 4)
    default OverlayFont overlayFont() {
        return OverlayFont.REGULAR;
    }

    @ConfigItem(keyName = "overlayWhenIdle", name = "Show when no script runs",
            description = "Keep the status overlay visible (showing 'idle') when no script is running.",
            section = overlaySection, position = 5)
    default boolean overlayWhenIdle() {
        return false;
    }

    // ------------------------------------------------------------------ highlighting

    @ConfigSection(name = "Target highlighting", description = "Outline the entity the script is acting on", position = 3)
    String highlightSection = "highlight";

    @ConfigItem(keyName = "highlightTargets", name = "Highlight targets",
            description = "Master switch for target highlighting.", section = highlightSection, position = 0)
    default boolean highlightTargets() {
        return true;
    }

    @ConfigItem(keyName = "highlightNpcs", name = "NPCs", description = "Highlight non-combat NPCs (bankers, shopkeepers...).",
            section = highlightSection, position = 1)
    default boolean highlightNpcs() {
        return true;
    }

    @ConfigItem(keyName = "highlightMonsters", name = "Monsters", description = "Highlight attackable NPCs.",
            section = highlightSection, position = 2)
    default boolean highlightMonsters() {
        return true;
    }

    @ConfigItem(keyName = "highlightObjects", name = "Game objects", description = "Highlight trees, rocks, booths, doors...",
            section = highlightSection, position = 3)
    default boolean highlightObjects() {
        return true;
    }

    @ConfigItem(keyName = "highlightOutline", name = "Outline", description = "Draw the model outline.",
            section = highlightSection, position = 4)
    default boolean highlightOutline() {
        return true;
    }

    @ConfigItem(keyName = "highlightFill", name = "Fill", description = "Fill the clickable hull with a translucent colour.",
            section = highlightSection, position = 5)
    default boolean highlightFill() {
        return false;
    }

    @Alpha
    @ConfigItem(keyName = "highlightColor", name = "Outline colour", description = "Colour of the target outline.",
            section = highlightSection, position = 6)
    default Color highlightColor() {
        return new Color(0, 255, 255, 255);
    }

    @Alpha
    @ConfigItem(keyName = "monsterColor", name = "Monster colour", description = "Outline colour used for monsters.",
            section = highlightSection, position = 7)
    default Color monsterColor() {
        return new Color(255, 70, 70, 255);
    }

    @Alpha
    @ConfigItem(keyName = "fillColor", name = "Fill colour", description = "Colour of the fill (keep alpha low).",
            section = highlightSection, position = 8)
    default Color fillColor() {
        return new Color(0, 255, 255, 40);
    }

    @Range(min = 1, max = 10)
    @ConfigItem(keyName = "outlineWidth", name = "Outline width", description = "Outline width in pixels.",
            section = highlightSection, position = 9)
    default int outlineWidth() {
        return 3;
    }

    @Range(min = 0, max = 4)
    @ConfigItem(keyName = "outlineFeather", name = "Outline feather", description = "Softness of the outline edge (0 = sharp).",
            section = highlightSection, position = 10)
    default int outlineFeather() {
        return 2;
    }

    // ------------------------------------------------------------------ lab

    @ConfigSection(name = "Script Lab", description = "Live script editor and runner", position = 4)
    String labSection = "lab";

    @Range(min = 0, max = 3600)
    @ConfigItem(keyName = "watchdogSeconds", name = "Watchdog (seconds)",
            description = "Fail a script that shows no sign of life (no ctx call / API action) for this long. 0 = off.",
            section = labSection, position = 0)
    default int watchdogSeconds() {
        return 60;
    }
}
