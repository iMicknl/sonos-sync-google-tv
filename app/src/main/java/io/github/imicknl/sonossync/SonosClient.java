package io.github.imicknl.sonossync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimal client for the Sonos local UPnP RenderingControl service (port 1400). */
final class SonosClient {
    private static final String SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1";
    private static final String TOPOLOGY_SERVICE = "urn:schemas-upnp-org:service:ZoneGroupTopology:1";
    // Volume, mute and loudness take a channel; EQ, bass and treble reject one.
    private static final String MASTER = "<Channel>Master</Channel>";
    // Short connect timeout: on the LAN a reachable speaker accepts within milliseconds.
    private static final int CONNECT_TIMEOUT_MS = 800;
    private static final int READ_TIMEOUT_MS = 1500;

    private final String host;

    SonosClient(String host) {
        this.host = host;
    }

    /** Returns the new volume (0-100). */
    int changeVolume(int adjustment) throws IOException {
        String reply = call("SetRelativeVolume", MASTER + "<Adjustment>" + adjustment + "</Adjustment>");
        return number(reply, "NewVolume");
    }

    int getVolume() throws IOException {
        return number(call("GetVolume", MASTER), "CurrentVolume");
    }

    boolean isMuted() throws IOException {
        return number(call("GetMute", MASTER), "CurrentMute") == 1;
    }

    void setMute(boolean muted) throws IOException {
        call("SetMute", MASTER + "<DesiredMute>" + (muted ? 1 : 0) + "</DesiredMute>");
    }

    /** EQType is a Sonos name such as NightMode or DialogLevel; values are 0/1 for those two. */
    int getEq(String type) throws IOException {
        return number(call("GetEQ", "<EQType>" + type + "</EQType>"), "CurrentValue");
    }

    void setEq(String type, int value) throws IOException {
        call("SetEQ", "<EQType>" + type + "</EQType><DesiredValue>" + value + "</DesiredValue>");
    }

    int getBass() throws IOException {
        return number(call("GetBass", ""), "CurrentBass");
    }

    void setBass(int value) throws IOException {
        call("SetBass", "<DesiredBass>" + value + "</DesiredBass>");
    }

    int getTreble() throws IOException {
        return number(call("GetTreble", ""), "CurrentTreble");
    }

    void setTreble(int value) throws IOException {
        call("SetTreble", "<DesiredTreble>" + value + "</DesiredTreble>");
    }

    boolean getLoudness() throws IOException {
        return number(call("GetLoudness", MASTER), "CurrentLoudness") == 1;
    }

    void setLoudness(boolean on) throws IOException {
        call("SetLoudness", MASTER + "<DesiredLoudness>" + (on ? 1 : 0) + "</DesiredLoudness>");
    }

    SoundSettings readSound() throws IOException {
        boolean night;
        try {
            night = getEq("NightMode") == 1;
        } catch (UpnpError e) {
            // Only home theater speakers (Playbar, Beam, Arc, Ray...) have Night Sound and Speech Enhancement.
            return readTone(new SoundSettings(false));
        }
        SoundSettings s = new SoundSettings(true);
        s.night = night;
        s.speech = getEq("DialogLevel") == 1;
        return readTone(s);
    }

    private SoundSettings readTone(SoundSettings s) throws IOException {
        s.bass = getBass();
        s.treble = getTreble();
        s.loudness = getLoudness();
        s.volume = getVolume();
        s.muted = isMuted();
        return s;
    }

    /** The speaker answered, but refused the action (a SOAP fault), e.g. Night Sound on a speaker without it. */
    static final class UpnpError extends IOException {
        UpnpError(String message) {
            super(message);
        }
    }

    /** The household's rooms, as escaped XML; parsed by SonosLocator. Any player can answer for all. */
    static String topology(String host) throws IOException {
        return soap(host, "/ZoneGroupTopology/Control", TOPOLOGY_SERVICE, "GetZoneGroupState", "");
    }

    static String description(String host) throws IOException {
        HttpURLConnection conn = (HttpURLConnection)
                new URL("http://" + host + ":1400/xml/device_description.xml").openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            try (InputStream in = conn.getInputStream()) {
                return read(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    private String call(String action, String args) throws IOException {
        return soap(host, "/MediaRenderer/RenderingControl/Control", SERVICE, action,
                "<InstanceID>0</InstanceID>" + args);
    }

    private static String soap(String host, String path, String service, String action, String args)
            throws IOException {
        String body = "<?xml version=\"1.0\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + service + "\">" + args
                + "</u:" + action + "></s:Body></s:Envelope>";
        URL url = new URL("http://" + host + ":1400" + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPACTION", "\"" + service + "#" + action + "\"");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
            int status = conn.getResponseCode();
            // UPnP reports a refused action as HTTP 500 with a SOAP fault.
            if (status == 500) throw new UpnpError(action + " -> refused");
            if (status != 200) throw new IOException(action + " -> HTTP " + status);
            try (InputStream in = conn.getInputStream()) {
                return read(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
        return buf.toString("UTF-8");
    }

    private static int number(String xml, String tag) throws IOException {
        Matcher m = Pattern.compile("<" + tag + ">(-?\\d+)</" + tag + ">").matcher(xml);
        if (!m.find()) throw new IOException("no " + tag + " in reply");
        return Integer.parseInt(m.group(1));
    }
}
