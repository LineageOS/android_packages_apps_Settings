/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.location;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.core.lifecycle.events.OnStop;

import lineageos.providers.LineageSettings;

public class XtraPreferenceController extends LocationBasePreferenceController
        implements LifecycleObserver, OnStart, OnStop {
    private static final String KEY_XTRA = "xtra";

    private SwitchPreferenceCompat mXtraPreference;

    private final ContentObserver mAgpsObserver =
            new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    updateState(mXtraPreference);
                }
            };

    public XtraPreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public String getPreferenceKey() {
        return KEY_XTRA;
    }

    @AvailabilityStatus
    public int getAvailabilityStatus() {
        return mContext.getResources().getBoolean(R.bool.config_enable_xtra_download_setting)
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        mXtraPreference = (SwitchPreferenceCompat) screen.findPreference(KEY_XTRA);
    }

    @Override
    public void onStart() {
        mContext.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ASSISTED_GPS_ENABLED),
                false /* notifyForDescendants */, mAgpsObserver);
    }

    @Override
    public void onStop() {
        mContext.getContentResolver().unregisterContentObserver(mAgpsObserver);
    }

    @Override
    public void updateState(Preference preference) {
        if (mXtraPreference != null) {
            final ContentResolver cr = mContext.getContentResolver();
            // Assisted GPS includes XTRA, so the switch is locked in the "on" state then
            final boolean assistedGpsEnabled =
                    Settings.Global.getInt(cr, Settings.Global.ASSISTED_GPS_ENABLED, 0) != 0;
            mXtraPreference.setEnabled(!assistedGpsEnabled);
            mXtraPreference.setChecked(assistedGpsEnabled || LineageSettings.Global.getInt(
                    cr, LineageSettings.Global.XTRA_ENABLED, 0) != 0);
        }
    }

    @Override
    public boolean handlePreferenceTreeClick(Preference preference) {
        if (KEY_XTRA.equals(preference.getKey())) {
            LineageSettings.Global.putInt(mContext.getContentResolver(),
                    LineageSettings.Global.XTRA_ENABLED, mXtraPreference.isChecked() ? 1 : 0);
            return true;
        }
        return false;
    }

    @Override
    public void onLocationModeChanged(int mode, boolean restricted) {}
}
