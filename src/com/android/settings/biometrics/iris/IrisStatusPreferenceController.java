/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.settings.biometrics.iris;

import android.content.Context;
import android.hardware.iris.IrisManager;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleObserver;
import androidx.lifecycle.OnLifecycleEvent;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.Settings;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricStatusPreferenceController;

/** The "Iris" row of the Device unlock page. */
public class IrisStatusPreferenceController extends BiometricStatusPreferenceController
        implements LifecycleObserver {

    public static final String KEY_IRIS_SETTINGS = "iris_settings";

    private final IrisManager mIrisManager;
    private PreferenceScreen mScreen;

    public IrisStatusPreferenceController(Context context) {
        this(context, KEY_IRIS_SETTINGS, null /* lifecycle */);
    }

    public IrisStatusPreferenceController(Context context, Lifecycle lifecycle) {
        this(context, KEY_IRIS_SETTINGS, lifecycle);
    }

    public IrisStatusPreferenceController(Context context, String key, Lifecycle lifecycle) {
        super(context, key);
        mIrisManager = Utils.getIrisManagerOrNull(context);
        if (lifecycle != null) {
            lifecycle.addObserver(this);
        }
    }

    @OnLifecycleEvent(Lifecycle.Event.ON_RESUME)
    public void onResume() {
        if (mScreen != null) {
            updateState(mScreen.findPreference(mPreferenceKey));
        }
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        mScreen = screen;
    }

    @Override
    protected boolean isDeviceSupported() {
        return Utils.hasIrisHardware(mContext);
    }

    @Override
    protected boolean isHardwareSupported() {
        return Utils.hasIrisHardware(mContext);
    }

    @Override
    public void updateState(Preference preference) {
        if (preference == null) {
            return;
        }
        super.updateState(preference);
    }

    @Override
    protected String getSummaryText() {
        final int count = mIrisManager == null ? 0
                : mIrisManager.getEnrolledIrises(getUserId()).size();
        return count > 0 ? mContext.getString(R.string.security_settings_iris_added)
                : mContext.getString(R.string.security_settings_iris_not_set_up);
    }

    @Override
    protected String getSettingsClassName() {
        return Settings.IrisSettingsActivity.class.getName();
    }
}
