package org.bbnors.runelite;

import net.runelite.api.Client;
import org.bbnors.engine.camera.CameraModel;

/**
 * Live camera model that reads yaw and pitch directly from the RuneLite {@link Client}.
 *
 * <p>OSRS camera: yaw wraps at 2048 (one full revolution), pitch is clamped roughly
 * to [128, 383]. The client exposes these as integer fields updated every frame.
 */
final class RuneLiteCameraModel implements CameraModel {

    private final Client client;

    RuneLiteCameraModel(Client client) {
        this.client = client;
    }

    @Override
    public int yaw() {
        return client.getCameraYaw();
    }

    @Override
    public int pitch() {
        return client.getCameraPitch();
    }

    // Defaults from CameraModel interface are correct for OSRS:
    //   yawRange() = 2048, minPitch() = 128, maxPitch() = 383
    //   key bindings = arrow keys, drag semantics = middle-button
}
