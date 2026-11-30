/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.security;

import android.content.Context;

import com.android.settings.R;
import com.android.settings.core.TogglePreferenceController;

import lineageos.providers.LineageSettings;

/**
 * Controller for the switch scrambling the SIM PIN/PUK pad layout.
 */
public class SimPinScramblePreferenceController extends TogglePreferenceController {

    public SimPinScramblePreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return AVAILABLE;
    }

    @Override
    public boolean isChecked() {
        return LineageSettings.System.getInt(mContext.getContentResolver(),
                LineageSettings.System.SIM_PIN_SCRAMBLE_LAYOUT, 0) == 1;
    }

    @Override
    public boolean setChecked(boolean isChecked) {
        return LineageSettings.System.putInt(mContext.getContentResolver(),
                LineageSettings.System.SIM_PIN_SCRAMBLE_LAYOUT, isChecked ? 1 : 0);
    }

    @Override
    public int getSliceHighlightMenuRes() {
        return R.string.menu_key_security;
    }
}
