package io.github.imicknl.sonossync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class SpeakerChoiceTest {
    private static Map<String, String> found(String room, String model) {
        Map<String, String> prefs = new HashMap<>();
        if (room != null) prefs.put("room", room);
        if (model != null) prefs.put("model", model);
        prefs.put("host", "192.168.1.20");
        prefs.put("name", "Playbase");
        prefs.put("zone", "Living Room");
        prefs.put("udn", "RINCON_000E58A0000101400");
        return prefs;
    }

    @Test
    public void pickedSpeakerIsKeptByDeviceIdWithItsRoomAsFallback() {
        SonosLocator.Player office =
                new SonosLocator.Player("RINCON_000E58A0000501400", "192.168.1.40", "Office", "Era 100", "S39", false);
        Map<String, String> next = SpeakerChoice.picked(found(null, "S9,S11"), office);
        assertEquals(expect("udn", "RINCON_000E58A0000501400", "host", "192.168.1.40", "room", "Office",
                "zone", "Office", "name", "Era 100"), next);
    }

    @Test
    public void foundSpeakerKeepsTheSearchSettings() {
        SonosLocator.Player office =
                new SonosLocator.Player("RINCON_000E58A0000501400", "192.168.1.41", "Office", "Era 100", "S39", false);
        Map<String, String> next = SpeakerChoice.found(found(null, "S39"), office);
        assertEquals(expect("model", "S39", "udn", "RINCON_000E58A0000501400", "host", "192.168.1.41",
                "zone", "Office", "name", "Era 100"), next);
    }

    private static Map<String, String> expect(String... pairs) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    @Test
    public void unchosenOnlyWithoutAnySetting() {
        assertTrue(SpeakerChoice.unchosen(new HashMap<>()));
        // Display-only keys are not a choice.
        assertTrue(SpeakerChoice.unchosen(expect("zone", "Office", "name", "Era 100")));
        for (String key : new String[] {"udn", "room", "model", "host"}) {
            assertFalse(key, SpeakerChoice.unchosen(expect(key, "x")));
        }
    }

    @Test
    public void hostWithoutDeviceIdSearchesPlaybarAndPlaybase() {
        assertEquals("S9,S11", SpeakerChoice.searchModels(expect("host", "192.168.1.20", "name", "Playbase")));
    }

    @Test
    public void savedModelIsSearched() {
        assertEquals("S36", SpeakerChoice.searchModels(expect("model", "S36", "host", "192.168.1.20")));
    }

    @Test
    public void deviceIdRoomOrNothingSavedSearchNoModels() {
        assertNull(SpeakerChoice.searchModels(expect("udn", "RINCON_1", "host", "192.168.1.20")));
        assertNull(SpeakerChoice.searchModels(expect("room", "Kitchen", "host", "192.168.1.20")));
        assertNull(SpeakerChoice.searchModels(new HashMap<>()));
    }

    @Test
    public void titleShowsRoomAndModel() {
        assertEquals("Living Room · Playbase", SpeakerChoice.title(expect("zone", "Living Room", "name", "Playbase")));
        assertEquals("Sonos Playbase", SpeakerChoice.title(expect("name", "Playbase")));
        assertEquals("Sonos", SpeakerChoice.title(new HashMap<>()));
    }

    @Test
    public void modelReplacesAnEarlierRoom() {
        Map<String, String> next = SpeakerChoice.apply(found("Living Room", null), null, "S36", null, false);
        assertEquals(expect("model", "S36"), next);
    }

    @Test
    public void roomReplacesAnEarlierModel() {
        Map<String, String> next = SpeakerChoice.apply(found(null, "S36"), "Kitchen", null, null, false);
        assertEquals(expect("room", "Kitchen"), next);
    }

    @Test
    public void roomWinsWhenBothAreGiven() {
        Map<String, String> next = SpeakerChoice.apply(new HashMap<>(), "Kitchen", "S36", null, false);
        assertEquals(expect("room", "Kitchen"), next);
    }

    @Test
    public void hostKeepsRoomAsTheSearchFallbackButForgetsTheOldName() {
        Map<String, String> next = SpeakerChoice.apply(found("Living Room", null), null, null, "192.168.1.50", false);
        assertEquals(expect("room", "Living Room", "host", "192.168.1.50"), next);
    }

    @Test
    public void roomAndHostTogetherKeepBoth() {
        Map<String, String> next = SpeakerChoice.apply(found(null, "S36"), "Kitchen", null, "192.168.1.50", false);
        assertEquals(expect("room", "Kitchen", "host", "192.168.1.50"), next);
    }

    @Test
    public void resetForgetsEverything() {
        assertTrue(SpeakerChoice.apply(found("Living Room", "S36"), null, null, null, true).isEmpty());
    }

    @Test
    public void resetThenRoomInOneBroadcast() {
        Map<String, String> next = SpeakerChoice.apply(found(null, "S36"), "Kitchen", null, null, true);
        assertEquals(expect("room", "Kitchen"), next);
    }

    @Test
    public void invalidValuesChangeNothing() {
        Map<String, String> before = found("Living Room", null);
        assertEquals(before, SpeakerChoice.apply(before, "", "S36;rm", "http://x", false));
    }

    @Test
    public void inputMapIsNotModified() {
        Map<String, String> before = found("Living Room", null);
        Map<String, String> copy = new HashMap<>(before);
        SpeakerChoice.apply(before, null, "S36", null, false);
        assertEquals(copy, before);
    }
}
