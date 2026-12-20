package io.github.imicknl.sonossync;

import java.util.HashMap;
import java.util.Map;

/**
 * How the saved speaker settings change. Two kinds of keys: what to search for (udn, room, model; see
 * SonosLocator.pick) and the speaker last found (host, plus udn, zone and name for display).
 * Room and model are alternative searches, so setting one drops the other. No Android types: unit-tested.
 */
final class SpeakerChoice {
    static final String UDN = "udn";
    static final String ROOM = "room";
    static final String MODEL = "model";
    static final String HOST = "host";
    /** Model display name, e.g. "Playbase". */
    static final String NAME = "name";
    /** Room name of the speaker last found, for display; unlike ROOM it is not a search setting. */
    static final String ZONE = "zone";

    private SpeakerChoice() {
    }

    /** A ConfigReceiver broadcast. Invalid values are ignored. Returns a new map; {@code current} is left as is. */
    static Map<String, String> apply(Map<String, String> current, String room, String model, String host,
            boolean reset) {
        Map<String, String> next = new HashMap<>(current);
        if (reset) next.clear();
        // Model before room, so a room given alongside a model wins, as it would in the search.
        if (model != null && model.matches("[A-Za-z0-9]+(,[A-Za-z0-9]+)*")) {
            choose(next, MODEL, model, ROOM);
        }
        if (room != null && !room.trim().isEmpty()) {
            choose(next, ROOM, room, MODEL);
        }
        if (host != null && host.matches("[0-9A-Za-z.-]+")) {
            forgetFound(next);
            next.put(HOST, host);
        }
        return next;
    }

    /** Chosen in the panel: kept by device ID from now on, with its room in case the device is replaced. */
    static Map<String, String> picked(Map<String, String> current, SonosLocator.Player p) {
        Map<String, String> next = new HashMap<>(current);
        next.remove(MODEL);
        putIfKnown(next, ROOM, p.room);
        return found(next, p);
    }

    /** A search result. The device ID is saved so an IP change finds this same speaker again. */
    static Map<String, String> found(Map<String, String> current, SonosLocator.Player p) {
        Map<String, String> next = new HashMap<>(current);
        forgetFound(next);
        next.put(HOST, p.host);
        putIfKnown(next, UDN, p.udn);
        putIfKnown(next, ZONE, p.room);
        putIfKnown(next, NAME, p.name);
        return next;
    }

    /**
     * Model numbers for the search, or null. A host set on its own with --es host has no device ID, room or
     * model until it first answers; searching for a Playbar or Playbase, the soundbars this app was built
     * for, keeps it from counting as nothing saved, which would let the search swap in any other soundbar.
     */
    static String searchModels(Map<String, String> prefs) {
        if (prefs.containsKey(MODEL)) return prefs.get(MODEL);
        boolean hostOnly = prefs.containsKey(HOST) && !prefs.containsKey(UDN) && !prefs.containsKey(ROOM);
        return hostOnly ? "S9,S11" : null;
    }

    /** Nothing chosen or found yet: the first run, or after a reset. Zone and name alone are display only. */
    static boolean unchosen(Map<String, String> prefs) {
        return !prefs.containsKey(UDN) && !prefs.containsKey(ROOM) && !prefs.containsKey(MODEL)
                && !prefs.containsKey(HOST);
    }

    /** Panel header, e.g. "Living Room · Playbase", so it's clear which speaker the panel controls. */
    static String title(Map<String, String> prefs) {
        String zone = prefs.get(ZONE), name = prefs.get(NAME);
        if (zone != null && name != null) return zone + " · " + name;
        if (zone != null) return zone;
        return name == null ? "Sonos" : "Sonos " + name;
    }

    /** A new search target: the speaker found belongs to the old one, so the next press searches. */
    private static void choose(Map<String, String> prefs, String key, String value, String other) {
        forgetFound(prefs);
        prefs.put(key, value);
        prefs.remove(other);
    }

    private static void forgetFound(Map<String, String> prefs) {
        prefs.remove(HOST);
        prefs.remove(UDN);
        prefs.remove(ZONE);
        prefs.remove(NAME);
    }

    private static void putIfKnown(Map<String, String> prefs, String key, String value) {
        if (value != null) prefs.put(key, value);
    }
}
