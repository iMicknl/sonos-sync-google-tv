package io.github.imicknl.sonossync;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Line formats copied from a MiTV-MOOR2 logcat. */
public class KeyLogParserTest {
    private static final String PREFIX = "12-13 15:13:16.466 D/WindowManager(  770): ";

    private final List<String> events = new ArrayList<>();
    private final KeyLogParser parser =
            new KeyLogParser((keyCode, down) -> events.add(keyCode + (down ? " down" : " up")));

    private static String queued(int keyCode) {
        return PREFIX + "interceptKeyTq keycode=" + keyCode
                + " interactive=true keyguardActive=false policyFlags=22000000";
    }

    private static String dispatched(int keyCode, boolean down) {
        return PREFIX + "interceptKeyTi keyCode=" + keyCode + " down=" + down
                + " repeatCount=0 keyguardOn=false canceled=false";
    }

    private void feed(String... lines) {
        for (String line : lines) parser.feed(line);
    }

    @Test
    public void pressAndReleaseAsLogged() {
        // A real press: queued, dispatched twice (Xiaomi re-dispatches), then the release.
        feed(queued(24), dispatched(24, true), dispatched(24, true), queued(24), dispatched(24, false));
        assertEquals(Arrays.asList("24 down", "24 up"), events);
    }

    @Test
    public void releaseDispatchResyncsAfterAMissedPress() {
        // The press was never logged, so the release's queue line reads as a press.
        feed(queued(25), dispatched(25, false), queued(25));
        assertEquals(Arrays.asList("25 down", "25 up", "25 down"), events);
    }

    @Test
    public void keysAreTrackedSeparately() {
        feed(queued(24), queued(164), queued(24), queued(350));
        assertEquals(Arrays.asList("24 down", "164 down", "24 up", "350 down"), events);
    }

    @Test
    public void otherKeysAreIgnored() {
        feed(queued(19), dispatched(19, false), queued(23));
        assertEquals(Arrays.asList(), events);
    }

    @Test
    public void resetForgetsHeldKeys() {
        feed(queued(24));
        parser.reset();
        feed(queued(24), dispatched(24, false));
        assertEquals(Arrays.asList("24 down", "24 down", "24 up"), events);
    }

    @Test
    public void unrelatedLinesAreIgnored() {
        feed(PREFIX + "Relayout Window{abc u0 com.netflix.ninja}: viewVisibility=0");
        assertEquals(Arrays.asList(), events);
    }
}
