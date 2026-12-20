package io.github.imicknl.sonossync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class SonosLocatorTest {
    private static final String A = "RINCON_000E58A0000101400";
    private static final String SUB = "RINCON_000E58A0000201400";
    private static final String KITCHEN_LEFT = "RINCON_000E58A0000301400";
    private static final String KITCHEN_RIGHT = "RINCON_000E58A0000401400";
    private static final String OFFICE = "RINCON_000E58A0000501400";

    private static String location(int last) {
        return "http://192.168.1." + last + ":1400/xml/device_description.xml";
    }

    /** A GetZoneGroupState reply: the state is XML escaped inside the SOAP body, so values are escaped twice. */
    private static final String TOPOLOGY = "<s:Envelope><s:Body><u:GetZoneGroupStateResponse>"
            + "<ZoneGroupState>"
            + ("<ZoneGroupState><ZoneGroups>"
            + "<ZoneGroup Coordinator=\"" + A + "\" ID=\"" + A + ":1\">"
            + "<ZoneGroupMember UUID=\"" + A + "\" Location=\"" + location(20) + "\" ZoneName=\"Living Room\""
            + " SWGen=\"2\" HTSatChanMapSet=\"" + A + ":LF,RF;" + SUB + ":SW\">"
            + "<Satellite UUID=\"" + SUB + "\" Location=\"" + location(21) + "\" ZoneName=\"Living Room\""
            + " Invisible=\"1\"/>"
            + "</ZoneGroupMember></ZoneGroup>"
            + "<ZoneGroup Coordinator=\"" + KITCHEN_LEFT + "\" ID=\"" + KITCHEN_LEFT + ":2\">"
            + "<ZoneGroupMember UUID=\"" + KITCHEN_LEFT + "\" Location=\"" + location(30) + "\" ZoneName=\"Kitchen\"/>"
            + "<ZoneGroupMember UUID=\"" + KITCHEN_RIGHT + "\" Location=\"" + location(31) + "\" ZoneName=\"Kitchen\""
            + " Invisible=\"1\"/>"
            + "</ZoneGroup>"
            + "<ZoneGroup Coordinator=\"" + OFFICE + "\" ID=\"" + OFFICE + ":3\">"
            + "<ZoneGroupMember UUID=\"" + OFFICE + "\" Location=\"" + location(40) + "\" ZoneName=\"Tom &amp; Jerry\"/>"
            + "</ZoneGroup>"
            + "</ZoneGroups><VanishedDevices></VanishedDevices></ZoneGroupState>")
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
            + "</ZoneGroupState></u:GetZoneGroupStateResponse></s:Body></s:Envelope>";

    private static final String DESCRIPTION = "<?xml version=\"1.0\"?><root><device>"
            + "<deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>"
            + "<roomName>Living Room</roomName><displayName>Playbase</displayName>"
            + "<modelNumber>S11</modelNumber><UDN>uuid:" + A + "</UDN>"
            + "<deviceList><device><UDN>uuid:" + A + "_MR</UDN></device></deviceList>"
            + "</device></root>";

    @Test
    public void topologyListsVisibleRoomsOnly() {
        List<SonosLocator.Player> rooms = SonosLocator.parseTopology(TOPOLOGY);
        assertEquals(3, rooms.size());
        assertPlayer(rooms.get(0), A, "192.168.1.20", "Living Room");
        assertPlayer(rooms.get(1), KITCHEN_LEFT, "192.168.1.30", "Kitchen");
        assertPlayer(rooms.get(2), OFFICE, "192.168.1.40", "Tom & Jerry");
    }

    @Test
    public void descriptionAddsModel() {
        SonosLocator.Player p = SonosLocator.parseDescription("192.168.1.20", DESCRIPTION);
        assertPlayer(p, A, "192.168.1.20", "Living Room");
        assertEquals("Playbase", p.name);
        assertEquals("S11", p.model);
    }

    private static SonosLocator.Player player(String udn, String room, String model, boolean homeTheater) {
        return new SonosLocator.Player(udn, "10.0.0." + room.length(), room, model, model, homeTheater);
    }

    private final List<SonosLocator.Player> home = Arrays.asList(
            player(KITCHEN_LEFT, "Kitchen", "S38", false),
            player(A, "Living Room", "S11", true),
            player(OFFICE, "Office", "S36", false));

    @Test
    public void descriptionDetectsHomeTheater() {
        String soundbar = DESCRIPTION.replace("<deviceList>",
                "<serviceList><service><serviceType>urn:schemas-upnp-org:service:HTControl:1</serviceType>"
                        + "</service></serviceList><deviceList>");
        assertTrue(SonosLocator.parseDescription("192.168.1.20", soundbar).homeTheater);
        // Firmware may raise the service version; the speaker is still a soundbar.
        assertTrue(SonosLocator.parseDescription("192.168.1.20", soundbar.replace("HTControl:1", "HTControl:2"))
                .homeTheater);
        assertFalse(SonosLocator.parseDescription("192.168.1.20", DESCRIPTION).homeTheater);
    }

    @Test
    public void onlyHomeTheaterIsPickedWhenNothingIsSaved() {
        assertEquals(A, SonosLocator.pick(home, null, null, null).udn);
    }

    @Test
    public void twoHomeTheatersNeedAChoice() {
        List<SonosLocator.Player> two = Arrays.asList(
                player(A, "Living Room", "S11", true), player(OFFICE, "Office", "S14", true));
        assertNull(SonosLocator.pick(two, null, null, null));
    }

    @Test
    public void noHomeTheaterNeedsAChoice() {
        List<SonosLocator.Player> none = Arrays.asList(
                player(KITCHEN_LEFT, "Kitchen", "S38", false), player(OFFICE, "Office", "S36", false));
        assertNull(SonosLocator.pick(none, null, null, null));
    }

    @Test
    public void lostDeviceWithoutRoomOrModelIsNotReplaced() {
        // The saved soundbar is switched off: never swap in another one silently.
        assertNull(SonosLocator.pick(home, "RINCON_GONE", null, null));
    }

    @Test
    public void homeTheaterFirstKeepsOrderOtherwise() {
        SonosLocator.Player a = player("A", "A", "S1", false), b = player("B", "B", "S11", true);
        SonosLocator.Player c = player("C", "C", "S1", false), d = player("D", "D", "S14", true);
        assertEquals(Arrays.asList(b, d, a, c), SonosLocator.homeTheaterFirst(Arrays.asList(a, b, c, d)));
    }

    private static final String[] DEFAULT = {"S9", "S11"};

    @Test
    public void deviceIdWinsOverRoomAndModel() {
        assertEquals(OFFICE, SonosLocator.pick(home, OFFICE, "Kitchen", DEFAULT).udn);
    }

    @Test
    public void lostDeviceFallsBackToItsRoom() {
        assertEquals(KITCHEN_LEFT, SonosLocator.pick(home, "RINCON_GONE", "Kitchen", DEFAULT).udn);
    }

    @Test
    public void lostDeviceWithoutRoomFallsBackToModels() {
        assertEquals(A, SonosLocator.pick(home, "RINCON_GONE", null, DEFAULT).udn);
    }

    @Test
    public void roomMatchIgnoresModels() {
        assertNull(SonosLocator.pick(home, null, "Bedroom", DEFAULT));
    }

    @Test
    public void modelsPickTheFirstMatchingPlayer() {
        assertEquals(A, SonosLocator.pick(home, null, null, new String[] {"S36", "S11"}).udn);
    }

    private static void assertPlayer(SonosLocator.Player p, String udn, String host, String room) {
        assertEquals(udn, p.udn);
        assertEquals(host, p.host);
        assertEquals(room, p.room);
    }
}
