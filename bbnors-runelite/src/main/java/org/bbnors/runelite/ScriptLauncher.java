package org.bbnors.runelite;

import org.bbnors.api.script.Script;

import java.util.function.Supplier;

/** How the panels ask the plugin to run things. All methods return immediately (work happens on the control thread). */
interface ScriptLauncher {

    /** Starts a script built by {@code factory}, stopping whatever runs now. */
    void launch(String id, String displayName, Supplier<Script> factory, String sourceClassName);

    void stop();

    void pause();

    void resume();

    /** Pause if running, resume if paused. */
    void togglePause();
}
