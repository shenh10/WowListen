package dev.linzhao.listen;

import android.app.Application;

public final class WowListenApplication extends Application {
    private AppUpdater updater;
    synchronized AppUpdater updater() {
        if (updater == null) updater = new AppUpdater(this);
        return updater;
    }
}
