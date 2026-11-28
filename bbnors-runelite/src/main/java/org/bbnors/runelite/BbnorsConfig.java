package org.bbnors.runelite;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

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
}
