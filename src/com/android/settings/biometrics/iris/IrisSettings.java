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

import static android.app.Activity.RESULT_OK;

import static com.android.settings.biometrics.BiometricEnrollBase.CHOOSE_LOCK_GENERIC_REQUEST;
import static com.android.settings.biometrics.BiometricEnrollBase.CONFIRM_REQUEST;
import static com.android.settings.biometrics.BiometricEnrollBase.ENROLL_REQUEST;
import static com.android.settings.biometrics.BiometricEnrollBase.RESULT_FINISHED;
import static com.android.settings.biometrics.BiometricEnrollBase.RESULT_TIMEOUT;

import android.app.admin.DevicePolicyManager;
import android.app.settings.SettingsEnums;
import android.content.Intent;
import android.hardware.iris.Iris;
import android.hardware.iris.IrisManager;
import android.os.Bundle;
import android.os.UserHandle;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricUtils;
import com.android.settings.password.ChooseLockGeneric;
import com.android.settings.password.ChooseLockSettingsHelper;
import com.android.settingslib.RestrictedLockUtilsInternal;
import com.android.settingslib.RestrictedSwitchPreference;
import com.android.settingslib.iris.IrisUnlock;

import java.util.List;

/**
 * Sets up unlocking with the irises. The page opens after the screen lock is confirmed and closes
 * when the user leaves it, so that it always takes the screen lock to get here.
 */
public class IrisSettings extends SettingsPreferenceFragment {

    private static final String TAG = "IrisSettings";

    private static final String KEY_CATEGORY = "iris_category";
    private static final String KEY_ADD = "iris_add";
    private static final String KEY_REMOVE = "iris_remove";
    private static final String KEY_KEYGUARD = "iris_keyguard";

    private static final String STATE_CONFIRMED = "confirmed";
    private static final String STATE_GK_PW_HANDLE = "gk_pw_handle";
    private static final String STATE_CONFIRMING = "confirming";
    private static final String STATE_ENROLLING = "enrolling";

    @Nullable private IrisManager mIrisManager;
    private int mUserId;
    private boolean mConfirmed;
    // Whether a screen of our own is in front, which does not count as leaving the page.
    private boolean mConfirming;
    private boolean mEnrolling;
    // Proves the confirmed screen lock to LockSettingsService when an enrollment needs a token.
    private long mGkPwHandle;
    @Nullable private AlertDialog mDialog;

    private Preference mCategory;
    private Preference mAdd;
    private Preference mRemove;
    private RestrictedSwitchPreference mKeyguard;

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
        if (mIrisManager == null || !mIrisManager.isHardwareDetected()) {
            Log.e(TAG, "No iris scanner");
            Toast.makeText(getContext(), R.string.security_settings_iris_error_unavailable,
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (savedInstanceState != null) {
            mConfirmed = savedInstanceState.getBoolean(STATE_CONFIRMED);
            mGkPwHandle = savedInstanceState.getLong(STATE_GK_PW_HANDLE);
            mConfirming = savedInstanceState.getBoolean(STATE_CONFIRMING);
            mEnrolling = savedInstanceState.getBoolean(STATE_ENROLLING);
        }

        mCategory = findPreference(KEY_CATEGORY);
        mAdd = findPreference(KEY_ADD);
        mAdd.setOnPreferenceClickListener(p -> {
            startEnrollment();
            return true;
        });
        mRemove = findPreference(KEY_REMOVE);
        mRemove.setOnPreferenceClickListener(p -> {
            confirmRemoval();
            return true;
        });
        mKeyguard = findPreference(KEY_KEYGUARD);
        mKeyguard.setOnPreferenceChangeListener((p, value) ->
                IrisUnlock.setEnabled(getContext(), mUserId, (Boolean) value));

        // The page behind the recent apps should not tell what is set up here.
        getActivity().setRecentsScreenshotEnabled(false);
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_CONFIRMING, mConfirming);
        outState.putBoolean(STATE_ENROLLING, mEnrolling);
        // Only a page that is recreated right away, as for a rotation, stays confirmed.
        if (getActivity().isChangingConfigurations()) {
            outState.putBoolean(STATE_CONFIRMED, mConfirmed);
            outState.putLong(STATE_GK_PW_HANDLE, mGkPwHandle);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity().isFinishing()) {
            return;
        }
        if (!mConfirmed && !mConfirming) {
            mConfirming = true;
            launchChooseOrConfirmLock();
        }
        refresh();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (!getActivity().isChangingConfigurations() && !mConfirming && !mEnrolling) {
            getActivity().setResult(RESULT_TIMEOUT);
            getActivity().finish();
        }
    }

    @Override
    public void onDestroy() {
        if (mDialog != null) {
            mDialog.dismiss();
        }
        if (getActivity().isFinishing() && mGkPwHandle != 0) {
            BiometricUtils.removeGatekeeperPasswordHandle(getContext(), mGkPwHandle);
        }
        super.onDestroy();
    }

    private void launchChooseOrConfirmLock() {
        final boolean launched = new ChooseLockSettingsHelper.Builder(getActivity(), this)
                .setRequestCode(CONFIRM_REQUEST)
                .setTitle(getString(R.string.security_settings_iris_preference_title))
                .setUserId(mUserId)
                .setForegroundOnly(true)
                // Both: without the former, Settings uses the public confirmation screen,
                // which cannot hand out a password handle.
                .setReturnCredentials(true)
                .setRequestGatekeeperPasswordHandle(true)
                .show();
        if (!launched) {
            final Intent intent = new Intent(getContext(), ChooseLockGeneric.class);
            intent.putExtra(ChooseLockGeneric.ChooseLockGenericFragment.HIDE_INSECURE_OPTIONS,
                    true);
            intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_REQUEST_GK_PW_HANDLE, true);
            intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
            startActivityForResult(intent, CHOOSE_LOCK_GENERIC_REQUEST);
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CONFIRM_REQUEST || requestCode == CHOOSE_LOCK_GENERIC_REQUEST) {
            mConfirming = false;
            if ((resultCode == RESULT_OK || resultCode == RESULT_FINISHED)
                    && BiometricUtils.containsGatekeeperPasswordHandle(data)) {
                mConfirmed = true;
                mGkPwHandle = BiometricUtils.getGatekeeperPasswordHandle(data);
            } else {
                finish();
            }
        } else if (requestCode == ENROLL_REQUEST) {
            mEnrolling = false;
            if (resultCode == RESULT_TIMEOUT) {
                // The user left during the setup.
                finish();
            }
        }
    }

    private void refresh() {
        // Nothing about the user before the screen lock is confirmed.
        mCategory.setVisible(mConfirmed);
        if (!mConfirmed) {
            return;
        }
        // One template covers both eyes. It is removed before another one can be added.
        final boolean enrolled = !mIrisManager.getEnrolledIrises(mUserId).isEmpty();
        mAdd.setVisible(!enrolled);
        mRemove.setVisible(enrolled);
        mKeyguard.setChecked(IrisUnlock.isEnabled(getContext(), mUserId));
        mKeyguard.setEnabled(enrolled);
        mKeyguard.setDisabledByAdmin(RestrictedLockUtilsInternal.checkIfKeyguardFeaturesDisabled(
                getContext(), DevicePolicyManager.KEYGUARD_DISABLE_IRIS, mUserId));
    }

    private void startEnrollment() {
        mEnrolling = true;
        final Intent intent = new Intent(getContext(), IrisEnrollActivity.class);
        intent.putExtra(Intent.EXTRA_USER_ID, mUserId);
        intent.putExtra(ChooseLockSettingsHelper.EXTRA_KEY_GK_PW_HANDLE, mGkPwHandle);
        startActivityForResult(intent, ENROLL_REQUEST);
    }

    private void confirmRemoval() {
        mDialog = new AlertDialog.Builder(getActivity())
                .setTitle(R.string.security_settings_iris_remove_title)
                .setMessage(R.string.security_settings_iris_remove_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.security_settings_iris_remove, (d, w) -> remove())
                .show();
    }

    private void remove() {
        final List<Iris> irises = mIrisManager.getEnrolledIrises(mUserId);
        if (irises.isEmpty()) {
            refresh();
            return;
        }
        mRemove.setEnabled(false);
        mIrisManager.remove(irises.get(0), mUserId, new IrisManager.RemovalCallback() {
            @Override
            public void onRemovalError(Iris iris, int errMsgId) {
                Log.e(TAG, "Removal failed: " + errMsgId);
                onRemovalEnded();
                if (isAdded()) {
                    Toast.makeText(getContext(), R.string.security_settings_iris_remove_failed,
                            Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onRemovalSucceeded(@Nullable Iris iris, int remaining) {
                onRemovalEnded();
            }

            private void onRemovalEnded() {
                mRemove.setEnabled(true);
                if (isAdded()) {
                    refresh();
                }
            }
        });
    }
}
