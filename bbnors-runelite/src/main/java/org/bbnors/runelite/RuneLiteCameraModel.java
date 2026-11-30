package org.bbnors.runelite;

import org.bbnors.engine.camera.CameraModel;

/**
 * Camera yaw/pitch, refreshed every client frame by {@link RuneLiteGameClient#onClientTick()}.
 * The camera controller polls these in a tight loop while rotating, so they are cached instead
 * of read through the client-thread bridge.
 *
 * <p>Defaults from {@link CameraModel} are correct for OSRS (yaw range 2048, pitch 128..383,
 * arrow keys, middle-button drag).
 */
final class RuneLiteCameraModel implements CameraModel {

    private volatile int yaw;
    private volatile int pitch;

    void update(int yaw, int pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
    }

    @Override
    public int yaw() {
        return yaw;
    }

    @Override
    public int pitch() {
        return pitch;
    }
}
