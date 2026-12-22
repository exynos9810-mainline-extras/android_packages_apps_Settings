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

import static com.android.settings.biometrics.BiometricEnrollBase.CONFIRM_REQUEST;
import static com.android.settings.biometrics.BiometricEnrollBase.RESULT_FINISHED;

import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Intent;
import android.hardware.iris.Iris;
import android.hardware.iris.IrisManager;
import android.os.Bundle;
import android.os.UserHandle;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricUtils;
import com.android.settings.password.ChooseLockSettingsHelper;

import java.util.List;

/**
 * The iris page: confirms the screen lock, lists the enrolled irises and starts the enrollment.
 */
public class IrisSettings extends SettingsPreferenceFragment {

    private static final String TAG = "IrisSettings";
    private static final String KEY_CONFIRMED = "confirmed";
    private static final String KEY_GK_PW_HANDLE = "gk_pw_handle";

    private IrisManager mIrisManager;
    private int mUserId;
    private boolean mConfirmed;
    private boolean mConfirming;
    // Proves the confirmed screen lock to LockSettingsService when an enrollment needs a token.
    private long mGkPwHandle;

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.PAGE_UNKNOWN;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.security_settings_iris);
        mIrisManager = Utils.getIrisManagerOrNull(getContext());
        mUserId = getActivity().getIntent().getIntExtra(Intent.EXTRA_USER_ID,
                UserHandle.myUserId());
        if (savedInstanceState != null) {
            mConfirmed = savedInstanceState.getBoolean(KEY_CONFIRMED);
            mGkPwHandle = savedInstanceState.getLong(KEY_GK_PW_HANDLE);
        }
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_CONFIRMED, mConfirmed);
        outState.putLong(KEY_GK_PW_HANDLE, mGkPwHandle);
    }

    @Override
    public void onDestroy() {
        if (getActivity().isFinishing() && mGkPwHandle != 0) {
            BiometricUtils.removeGatekeeperPasswordHandle(getContext(), mGkPwHandle);
        }
        super.onDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!mConfirmed && !mConfirming) {
            mConfirming = new ChooseLockSettingsHelper.Builder(getActivity(), this)
                    .setRequestCode(CONFIRM_REQUEST)
                    .setTitle(getString(R.string.security_settings_iris_preference_title))
                    .setUserId(mUserId)
                    .setForegroundOnly(true)
                    // Both: without the former, Settings uses the public confirmation screen,
                    // which cannot hand out a password handle.
                    .setReturnCredentials(true)
                    .setRequestGatekeeperPasswordHandle(true)
                    .show();
            if (!mConfirming) {
                // no screen lock, nothing to confirm; the page explains that one is needed
                Log.w(TAG, "No credential to confirm");
            }
        }
        refresh();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CONFIRM_REQUEST) {
            mConfirming = false;
            if (resultCode == android.app.Activity.RESULT_OK || resultCode == RESULT_FINISHED) {
                mConfirmed = true;
                if (BiometricUtils.containsGatekeeperPasswordHandle(data)) {
                    mGkPwHandle = BiometricUtils.getGatekeeperPasswordHandle(data);
                }
                refresh();
            } else {
                finish();
            }
        }
    }

    private void refresh() {
        final PreferenceScreen screen = getPreferenceScreen();
        screen.removeAll();
        if (mIrisManager == null || !mIrisManager.isHardwareDetected()) {
            addInfo(screen, getString(R.string.security_settings_iris_unsupported));
            return;
        }
        if (!mConfirmed) {
            addInfo(screen, getString(R.string.security_settings_iris_need_screen_lock));
            return;
        }
        addInfo(screen, getString(R.string.security_settings_iris_description));

        final List<Iris> irises = mIrisManager.getEnrolledIrises(mUserId);
        for (Iris iris : irises) {
            final Preference pref = new Preference(getPrefContext());
            pref.setTitle(iris.getName());
            pref.setSummary(R.string.security_settings_iris_tap_to_remove);
            pref.setOnPreferenceClickListener(p -> {
                confirmRemoval(iris);
                return true;
            });
            screen.addPreference(pref);
        }

        // One template covers both eyes: it has to be removed before another one can be added.
        if (!irises.isEmpty()) {
            return;
        }

        final Preference add = new Preference(getPrefContext());
        add.setTitle(R.string.security_settings_iris_add);
        add.setIcon(R.drawable.ic_add_24dp);
        add.setOnPreferenceClickListener(p -> {
            final Intent intent = new Intent(getContext(), IrisEnrollActivity.class);
            intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
            intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_GK_PW_HANDLE, mGkPwHandle);
            startActivity(intent);
            return true;
        });
        screen.addPreference(add);
    }

    private void addInfo(PreferenceScreen screen, CharSequence text) {
        final Preference info = new Preference(getPrefContext());
        info.setSummary(text);
        info.setSelectable(false);
        screen.addPreference(info);
    }

    private void confirmRemoval(Iris iris) {
        new AlertDialog.Builder(getActivity())
                .setTitle(R.string.security_settings_iris_remove_title)
                .setMessage(R.string.security_settings_iris_remove_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.security_settings_iris_remove, (d, w) ->
                        mIrisManager.remove(iris, mUserId, new IrisManager.RemovalCallback() {
                            @Override
                            public void onRemovalError(Iris i, int errMsgId) {
                                Log.e(TAG, "Removal failed: " + errMsgId);
                                refresh();
                            }

                            @Override
                            public void onRemovalSucceeded(@Nullable Iris i, int remaining) {
                                refresh();
                            }
                        }))
                .show();
    }
}
