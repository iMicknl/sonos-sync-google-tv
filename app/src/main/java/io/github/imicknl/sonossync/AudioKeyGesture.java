package io.github.imicknl.sonossync;

/**
 * Short and long presses of the remote's audio button. A short press only shows itself on release, so the
 * panel opens then; the service calls {@link #holdElapsed} LONG_PRESS_MS after a press it hasn't seen
 * released. No Android types: unit-tested.
 */
final class AudioKeyGesture {
    enum Action { NONE, PANEL, SPEAKERS }

    private boolean held;
    private boolean longFired;

    Action down() {
        held = true;
        longFired = false;
        return Action.NONE;
    }

    Action up() {
        boolean shortPress = held && !longFired;
        held = false;
        longFired = false;
        return shortPress ? Action.PANEL : Action.NONE;
    }

    Action holdElapsed() {
        if (!held || longFired) return Action.NONE;
        longFired = true;
        return Action.SPEAKERS;
    }
}
