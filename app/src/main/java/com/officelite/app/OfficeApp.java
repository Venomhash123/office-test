package com.officelite.app;

import android.app.Application;

import com.officelite.app.util.AppLog;

public class OfficeApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.init(this);
    }
}
