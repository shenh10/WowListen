package dev.linzhao.listen;

/** Require an observed route, not just a successful preferred-device request. */
final class RouteGuard {
    enum Action { MUTE, PLAY, STOP }
    private final int expectedOutput;
    private final long started;
    private boolean confirmed, stopped;

    RouteGuard(int expectedOutput, long started) {
        this.expectedOutput = expectedOutput;
        this.started = started;
    }

    Action update(boolean builtInMicrophone, int outputId, long now) {
        if (stopped) return Action.STOP;
        if (builtInMicrophone && outputId == expectedOutput) {
            confirmed = true;
            return Action.PLAY;
        }
        if (confirmed || now - started > 2500) {
            stopped = true;
            return Action.STOP;
        }
        return Action.MUTE;
    }
}
