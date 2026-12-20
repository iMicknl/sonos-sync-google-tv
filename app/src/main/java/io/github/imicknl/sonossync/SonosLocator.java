package io.github.imicknl.sonossync;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds Sonos rooms on the network: an SSDP search finds any player, which then lists every room
 * (ZoneGroupTopology). Replies to M-SEARCH are unicast, so no multicast lock is needed.
 */
final class SonosLocator {
    private static final String SEARCH = "M-SEARCH * HTTP/1.1\r\n"
            + "HOST: 239.255.255.250:1900\r\n"
            + "MAN: \"ssdp:discover\"\r\n"
            + "MX: 1\r\n"
            + "ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n";
    private static final Pattern LOCATION = Pattern.compile("(?im)^LOCATION:\\s*http://([^:/\\s]+)");
    private static final Pattern URL_HOST = Pattern.compile("^http://([^:/\\s]+)");
    private static final Pattern MEMBER = Pattern.compile("<ZoneGroupMember\\b([^>]*)>");
    private static final Pattern ATTRIBUTE = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    private static final int LISTEN_MS = 1500;
    // Only speakers with a TV input offer this service, so it tells soundbars from other speakers. Without the
    // version number, so a firmware that raises it doesn't turn every soundbar into an ordinary speaker.
    private static final String HT_CONTROL = "urn:schemas-upnp-org:service:HTControl:";

    static final class Player {
        /** Sonos device ID, e.g. RINCON_000E58A0000101400; it contains the MAC and survives IP changes. */
        final String udn;
        final String host;
        final String room;
        /** Model display name, e.g. "Playbase". */
        final String name;
        /** Model number, e.g. "S11". */
        final String model;
        /** Has a TV input (HTControl): a Playbar, Beam, Arc, Ray... */
        final boolean homeTheater;

        Player(String udn, String host, String room, String name, String model, boolean homeTheater) {
            this.udn = udn;
            this.host = host;
            this.room = room;
            this.name = name;
            this.model = model;
            this.homeTheater = homeTheater;
        }
    }

    private SonosLocator() {
    }

    /** Every visible room, soundbars first, otherwise in the order Sonos lists them. Takes about 1.5 s. */
    static List<Player> discover() throws IOException {
        Set<String> hosts = search();
        for (String host : hosts) {
            List<Player> rooms;
            try {
                rooms = parseTopology(SonosClient.topology(host));
            } catch (IOException e) {
                continue;
            }
            if (rooms.isEmpty()) continue;
            List<Player> described = new ArrayList<>();
            for (Player room : rooms) {
                try {
                    Player d = parseDescription(room.host, SonosClient.description(room.host));
                    described.add(new Player(room.udn, room.host, room.room, d.name, d.model, d.homeTheater));
                } catch (IOException e) {
                    // Still selectable, just without a model name.
                    described.add(room);
                }
            }
            return homeTheaterFirst(described);
        }
        // No player answered the topology request: each player as its own room, satellites included.
        List<Player> players = new ArrayList<>();
        for (String host : hosts) {
            try {
                players.add(parseDescription(host, SonosClient.description(host)));
            } catch (IOException ignored) {
                // A player that went away mid-search.
            }
        }
        return homeTheaterFirst(players);
    }

    /**
     * The saved device ID first; when that device is gone (replaced, or reset), its room. Then the model
     * numbers set over ADB ({@code models} is null when none are). Only when nothing at all is saved: the
     * one home theater speaker. Null means the user has to choose, or the saved speaker is switched off,
     * which must not silently move the remote to another soundbar.
     */
    static Player pick(List<Player> players, String udn, String room, String[] models) {
        if (udn != null) {
            for (Player p : players) if (udn.equals(p.udn)) return p;
        }
        if (room != null) {
            for (Player p : players) if (room.equals(p.room)) return p;
            return null;
        }
        if (models != null) {
            for (Player p : players) {
                for (String model : models) if (model.trim().equals(p.model)) return p;
            }
            return null;
        }
        if (udn != null) return null;
        Player only = null;
        for (Player p : players) {
            if (!p.homeTheater) continue;
            if (only != null) return null;
            only = p;
        }
        return only;
    }

    /** For the speaker list: the speakers a TV can feed come first. */
    static List<Player> homeTheaterFirst(List<Player> players) {
        List<Player> sorted = new ArrayList<>();
        for (Player p : players) if (p.homeTheater) sorted.add(p);
        for (Player p : players) if (!p.homeTheater) sorted.add(p);
        return sorted;
    }

    /**
     * Visible rooms from a GetZoneGroupState reply. Bonded surrounds and subs are Satellite elements, and the
     * second speaker of a stereo pair is an Invisible member; neither takes volume commands for the room.
     */
    static List<Player> parseTopology(String reply) {
        // The state is an XML document escaped inside the SOAP body.
        String xml = unescape(reply);
        List<Player> rooms = new ArrayList<>();
        Matcher member = MEMBER.matcher(xml);
        while (member.find()) {
            Map<String, String> attrs = new HashMap<>();
            Matcher a = ATTRIBUTE.matcher(member.group(1));
            while (a.find()) attrs.put(a.group(1), unescape(a.group(2)));
            if ("1".equals(attrs.get("Invisible"))) continue;
            String host = hostOf(attrs.get("Location"));
            if (host == null || attrs.get("UUID") == null) continue;
            rooms.add(new Player(attrs.get("UUID"), host, attrs.get("ZoneName"), null, null, false));
        }
        return rooms;
    }

    /** From /xml/device_description.xml. The root device's UDN comes before its sub-devices' ones. */
    static Player parseDescription(String host, String xml) {
        String udn = tag(xml, "UDN");
        if (udn != null && udn.startsWith("uuid:")) udn = udn.substring(5);
        return new Player(udn, host, tag(xml, "roomName"), tag(xml, "displayName"), tag(xml, "modelNumber"),
                xml.contains(HT_CONTROL));
    }

    private static Set<String> search() throws IOException {
        Set<String> hosts = new LinkedHashSet<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            byte[] query = SEARCH.getBytes(StandardCharsets.US_ASCII);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            // UDP can drop a datagram; a second query costs nothing.
            for (int i = 0; i < 2; i++) socket.send(new DatagramPacket(query, query.length, group, 1900));
            long end = System.currentTimeMillis() + LISTEN_MS;
            byte[] buf = new byte[2048];
            while (true) {
                int left = (int) (end - System.currentTimeMillis());
                if (left <= 0) break;
                socket.setSoTimeout(left);
                DatagramPacket reply = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(reply);
                } catch (SocketTimeoutException e) {
                    break;
                }
                Matcher m = LOCATION.matcher(new String(buf, 0, reply.getLength(), StandardCharsets.US_ASCII));
                if (m.find()) hosts.add(m.group(1));
            }
        }
        return hosts;
    }

    private static String hostOf(String url) {
        if (url == null) return null;
        Matcher m = URL_HOST.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<" + name + ">([^<]*)</" + name + ">").matcher(xml);
        return m.find() ? unescape(m.group(1)) : null;
    }

    private static String unescape(String s) {
        // &amp; last, so "&amp;lt;" becomes "&lt;" and not "<".
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
