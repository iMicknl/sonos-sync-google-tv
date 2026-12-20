package io.github.imicknl.sonossync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SoundSettingsTest {
    @Test
    public void focusStartsOnNight() {
        assertEquals(SoundSettings.Row.NIGHT, new SoundSettings(true).focus);
    }

    @Test
    public void upFromNightReachesVolume() {
        SoundSettings s = new SoundSettings(true);
        s.move(-1);
        assertEquals(SoundSettings.Row.VOLUME, s.focus);
    }

    @Test
    public void volumeRowLeavesModelToTheService() {
        SoundSettings s = new SoundSettings(true);
        s.volume = 20;
        s.move(-1);
        assertEquals(SoundSettings.Row.VOLUME, s.press(1));
        assertEquals(20, s.volume);
        assertFalse(s.muted);
    }

    @Test
    public void moveClampsAtEnds() {
        SoundSettings s = new SoundSettings(true);
        s.move(-5);
        assertEquals(SoundSettings.Row.VOLUME, s.focus);
        s.move(10);
        assertEquals(SoundSettings.Row.LOUDNESS, s.focus);
        s.move(1);
        assertEquals(SoundSettings.Row.LOUDNESS, s.focus);
    }

    @Test
    public void withoutHomeTheaterNightAndSpeechAreSkipped() {
        SoundSettings s = new SoundSettings(false);
        assertEquals(SoundSettings.Row.VOLUME, s.focus);
        s.move(1);
        assertEquals(SoundSettings.Row.BASS, s.focus);
        s.move(-1);
        assertEquals(SoundSettings.Row.VOLUME, s.focus);
        assertEquals(java.util.Arrays.asList(SoundSettings.Row.VOLUME, SoundSettings.Row.BASS,
                SoundSettings.Row.TREBLE, SoundSettings.Row.LOUDNESS), s.rows());
    }

    @Test
    public void okTogglesNight() {
        SoundSettings s = new SoundSettings(true);
        assertEquals(SoundSettings.Row.NIGHT, s.press(0));
        assertTrue(s.night);
        s.press(0);
        assertFalse(s.night);
    }

    @Test
    public void okOnBassChangesNothing() {
        SoundSettings s = new SoundSettings(true);
        s.move(2);
        assertNull(s.press(0));
        assertEquals(0, s.bass);
    }

    @Test
    public void rightOnBassAtTenReturnsNull() {
        SoundSettings s = new SoundSettings(true);
        s.bass = 10;
        s.move(2);
        assertNull(s.press(1));
        assertEquals(10, s.bass);
    }

    @Test
    public void leftOnTrebleSteps() {
        SoundSettings s = new SoundSettings(true);
        s.move(3);
        assertEquals(SoundSettings.Row.TREBLE, s.press(-1));
        assertEquals(-1, s.treble);
    }

    @Test
    public void rightOnSpeechToggles() {
        SoundSettings s = new SoundSettings(true);
        s.move(1);
        assertEquals(SoundSettings.Row.SPEECH, s.press(1));
        assertTrue(s.speech);
    }
}
