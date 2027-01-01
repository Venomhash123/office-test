package com.officelite.app;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import com.officelite.app.util.AppLog;

public class OfficeApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.init(this);
        // every screen of every module is noted in the log, and a stuck screen is reported with its place in the code
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle state) {
                AppLog.i("screen", "open " + a.getClass().getSimpleName() + " " + AppLog.mem());
            }

            @Override
            public void onActivityStarted(Activity a) {
                AppLog.screenStarted(true);
            }

            @Override
            public void onActivityStopped(Activity a) {
                AppLog.screenStarted(false);
            }

            @Override
            public void onActivityDestroyed(Activity a) {
                AppLog.i("screen", "close " + a.getClass().getSimpleName());
            }

            @Override
            public void onActivityResumed(Activity a) {
            }

            @Override
            public void onActivityPaused(Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle state) {
            }
        });
        AppLog.watchForHangs();
    }
}
