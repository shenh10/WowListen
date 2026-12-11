package dev.linzhao.listen;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class RouteGuardTest {
    @Test public void unknownRouteIsMutedUntilBothDevicesMatch() {
        RouteGuard guard = new RouteGuard(42, 1000);
        assertEquals(RouteGuard.Action.MUTE, guard.update(false, -1, 1000));
        assertEquals(RouteGuard.Action.MUTE, guard.update(false, 42, 1100));
        assertEquals(RouteGuard.Action.MUTE, guard.update(true, -1, 1200));
        assertEquals(RouteGuard.Action.PLAY, guard.update(true, 42, 1300));
    }

    @Test public void unconfirmedRouteTimesOutAndCannotResumeItself() {
        RouteGuard guard = new RouteGuard(42, 1000);
        assertEquals(RouteGuard.Action.STOP, guard.update(true, 13, 3501));
        assertEquals(RouteGuard.Action.STOP, guard.update(true, 42, 3600));
    }

    @Test public void speakerFallbackStopsImmediately() {
        RouteGuard guard = new RouteGuard(42, 1000);
        assertEquals(RouteGuard.Action.PLAY, guard.update(true, 42, 1001));
        assertEquals(RouteGuard.Action.STOP, guard.update(true, 13, 1002));
    }

    @Test public void lostRouteStopsEvenIfTheHeadphoneReturns() {
        RouteGuard guard = new RouteGuard(42, 1000);
        assertEquals(RouteGuard.Action.PLAY, guard.update(true, 42, 1001));
        assertEquals(RouteGuard.Action.STOP, guard.update(true, -1, 1002));
        assertEquals(RouteGuard.Action.STOP, guard.update(true, 42, 1003));
    }

    @Test public void microphoneChangeStopsEvenWithTheCorrectEarphone() {
        RouteGuard guard = new RouteGuard(42, 1000);
        assertEquals(RouteGuard.Action.PLAY, guard.update(true, 42, 1001));
        assertEquals(RouteGuard.Action.STOP, guard.update(false, 42, 1002));
    }
}
