package io.github.imicknl.sonossync;

import static org.junit.Assert.assertEquals;

import io.github.imicknl.sonossync.AudioKeyGesture.Action;

import org.junit.Test;

public class AudioKeyGestureTest {
    private final AudioKeyGesture gesture = new AudioKeyGesture();

    @Test
    public void shortPressOpensPanelOnRelease() {
        assertEquals(Action.NONE, gesture.down());
        assertEquals(Action.PANEL, gesture.up());
    }

    @Test
    public void holdOpensSpeakers() {
        gesture.down();
        assertEquals(Action.SPEAKERS, gesture.holdElapsed());
    }

    @Test
    public void releaseAfterLongPressDoesNothing() {
        gesture.down();
        gesture.holdElapsed();
        assertEquals(Action.NONE, gesture.up());
    }

    @Test
    public void secondDownRestarts() {
        // KeyLogParser alternates presses and releases, so two downs only arrive after a logcat restart reset
        // it mid-press. The next press then starts over instead of counting as a hold.
        gesture.down();
        assertEquals(Action.NONE, gesture.down());
        assertEquals(Action.PANEL, gesture.up());
    }

    @Test
    public void strayUpAndLateTimerDoNothing() {
        assertEquals(Action.NONE, gesture.up());
        assertEquals(Action.NONE, gesture.holdElapsed());
    }
}
