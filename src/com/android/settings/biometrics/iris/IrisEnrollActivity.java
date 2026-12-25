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

import android.app.settings.SettingsEnums;
import android.hardware.iris.IrisManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.android.settings.R;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricEnrollBase;
import com.android.settings.biometrics.BiometricUtils;
import com.android.settings.password.ChooseLockSettingsHelper;

import com.google.android.setupcompat.template.FooterBarMixin;
import com.google.android.setupcompat.template.FooterButton;
import com.google.android.setupcompat.util.WizardManagerHelper;
import com.google.android.setupdesign.template.IconMixin;

/**
 * Adds the irises of a user. The infrared light of the scanner only stays on for a few seconds, so
 * the user first reads how to hold the phone and then starts the scan. The setup wizard shows this
 * before the other biometrics, with a way to skip it.
 */
public class IrisEnrollActivity extends BiometricEnrollBase {

    private static final String TAG = "IrisEnrollActivity";

    @Nullable private IrisManager mIrisManager;
    @Nullable private CancellationSignal mCancel;
    // Whether a scan is running; there are no events after its error or completion.
    private boolean mRunning;
    private boolean mHasPreview;
    private boolean mDone;

    private View mIntroduction;
    private View mScan;
    private IrisScanView mScanView;
    private TextView mPercent;
    private TextView mGuidance;

    /** The events of one scan; those of an abandoned one are ignored. */
    private final class Callback extends IrisManager.EnrollmentCallback {
        private final CancellationSignal mOwner;

        Callback(CancellationSignal owner) {
            mOwner = owner;
        }

        private boolean isCurrent() {
            return mRunning && mCancel == mOwner;
        }

        @Override
        public void onEnrollmentError(int errMsgId) {
            if (!isCurrent()) return;
            mRunning = false;
            showFailure(errorString(errMsgId));
        }

        @Override
        public void onEnrollmentPreview(byte[] image, int width, int height) {
            if (!isCurrent()) return;
            mScanView.setImage(image, width, height);
            if (!mHasPreview) {
                mHasPreview = true;
                setGuidance(getText(R.string.security_settings_iris_enroll_fit_eyes));
            }
        }

        @Override
        public void onEnrollmentHelp(int helpMsgId) {
            if (!isCurrent()) return;
            final CharSequence help = helpMsgId == IrisManager.IRIS_ACQUIRED_GOOD
                    ? getText(R.string.security_settings_iris_enroll_keep_looking)
                    : helpString(helpMsgId);
            if (help != null) {
                setGuidance(help);
            }
        }

        @Override
        public void onEnrollmentProgress(int remaining) {
            if (!isCurrent()) return;
            showProgress(100 - remaining);
            if (remaining == 0) {
                mRunning = false;
                showDone();
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The scan shows the user's eyes: keep it out of screenshots and the recent apps.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.iris_enroll);
        mIntroduction = findViewById(R.id.iris_introduction);
        mScan = findViewById(R.id.iris_scan);
        mScanView = findViewById(R.id.iris_scan_view);
        mPercent = findViewById(R.id.iris_percent);
        mGuidance = findViewById(R.id.iris_guidance);

        // The iris page of Settings, which says this too, is not part of the setup wizard.
        final boolean setupWizard = WizardManagerHelper.isAnySetupWizard(getIntent());
        findViewById(R.id.iris_step_security).setVisibility(
                setupWizard ? View.VISIBLE : View.GONE);

        mFooterBarMixin = getLayout().getMixin(FooterBarMixin.class);
        mFooterBarMixin.setSecondaryButton(new FooterButton.Builder(this)
                .setText(setupWizard ? R.string.skip_label : R.string.cancel)
                .setListener(v -> finishWith(setupWizard ? RESULT_SKIP : RESULT_CANCELED))
                .setButtonType(setupWizard
                        ? FooterButton.ButtonType.SKIP : FooterButton.ButtonType.CANCEL)
                .setTheme(com.google.android.setupdesign.R.style.SudGlifButton_Secondary)
                .build());
        mFooterBarMixin.setPrimaryButton(new FooterButton.Builder(this)
                .setText(R.string.security_settings_iris_start)
                .setListener(this::onNextButtonClick)
                .setButtonType(FooterButton.ButtonType.NEXT)
                .setTheme(com.google.android.setupdesign.R.style.SudGlifButton_Primary)
                .build());

        mIrisManager = Utils.getIrisManagerOrNull(this);
        if (mIrisManager == null) {
            finishWith(setupWizard ? RESULT_SKIP : RESULT_CANCELED);
            return;
        }
        setHeaderText(R.string.security_settings_iris_enroll_title);
        setDescriptionText(R.string.security_settings_iris_enroll_introduction);
    }

    /** Start, Try again and Done. */
    @Override
    protected void onNextButtonClick(View view) {
        if (mDone) {
            finishWith(RESULT_FINISHED);
        } else if (!mRunning) {
            startEnrollment();
        }
    }

    private void startEnrollment() {
        final long challenge = mIrisManager.generateChallenge(mUserId);
        if (challenge == 0) {
            // The user can try again; confirming the screen lock would not help.
            Log.e(TAG, "No challenge");
            Toast.makeText(this, R.string.security_settings_iris_error_unavailable,
                    Toast.LENGTH_LONG).show();
            return;
        }
        final byte[] token = requestAuthToken(challenge);
        if (token == null) {
            // The confirmation of the screen lock is only good for a while.
            Toast.makeText(this, R.string.security_settings_iris_confirm_again,
                    Toast.LENGTH_LONG).show();
            finishWith(RESULT_TIMEOUT);
            return;
        }

        // The user has to look towards the top of the phone, where the scanner is: leave out what
        // is between it and the picture. The icon keeps its space, which has the back button in it.
        getLayout().getMixin(IconMixin.class).setVisibility(View.INVISIBLE);
        setHeaderText(R.string.security_settings_iris_enroll_scanning_title);
        getLayout().getDescriptionTextView().setVisibility(View.GONE);
        final View content = findViewById(R.id.iris_content);
        content.setPadding(content.getPaddingLeft(), 0, content.getPaddingRight(),
                content.getPaddingBottom());
        mIntroduction.setVisibility(View.GONE);
        mScan.setVisibility(View.VISIBLE);
        mScanView.reset();
        showProgress(0);
        setGuidance(getText(R.string.security_settings_iris_enroll_starting));
        getNextButton().setVisibility(View.INVISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mHasPreview = false;
        mRunning = true;
        mCancel = new CancellationSignal();
        mIrisManager.enroll(mUserId, token, mCancel, new Callback(mCancel));
    }

    private void showFailure(CharSequence message) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setHeaderText(R.string.security_settings_iris_enroll_failed_title);
        setGuidance(message);
        getNextButton().setText(this, R.string.security_settings_iris_try_again);
        getNextButton().setVisibility(View.VISIBLE);
    }

    private void showDone() {
        mDone = true;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setHeaderText(R.string.security_settings_iris_enroll_done_title);
        setGuidance(getText(R.string.security_settings_iris_enroll_done));
        mScanView.setDone();
        mScanView.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        mFooterBarMixin.getSecondaryButton().setVisibility(View.GONE);
        getNextButton().setText(this, R.string.security_settings_iris_done);
        getNextButton().setVisibility(View.VISIBLE);
    }

    private void showProgress(int percent) {
        mScanView.setProgress(percent);
        mPercent.setText(getString(R.string.security_settings_iris_enroll_percent, percent));
    }

    private void setGuidance(CharSequence text) {
        // Do not let accessibility services read the same text again.
        if (!text.toString().contentEquals(mGuidance.getText())) {
            mGuidance.setText(text);
        }
    }

    private void finishWith(int result) {
        setResult(result);
        finish();
    }

    /**
     * The hardware auth token for a challenge of the iris HAL, from the screen lock that the iris
     * page or the setup wizard has confirmed.
     */
    @Nullable
    private byte[] requestAuthToken(long challenge) {
        final long handle = getIntent().getLongExtra(
                ChooseLockSettingsHelper.EXTRA_KEY_GK_PW_HANDLE, 0L);
        if (handle == 0) {
            Log.e(TAG, "No password handle");
            return null;
        }
        try {
            return BiometricUtils.requestGatekeeperHat(this, handle, mUserId, challenge);
        } catch (IllegalStateException e) {
            Log.e(TAG, "Cannot get an auth token", e);
            return null;
        }
    }

    private void stopScan() {
        if (mRunning) {
            mRunning = false;
            mCancel.cancel();
        }
    }

    @Override
    protected void onPause() {
        // The camera and the infrared light must not stay on without this screen. The base class
        // closes it once it is stopped.
        if (mRunning) {
            stopScan();
            showFailure(getText(R.string.security_settings_iris_error_canceled));
        }
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The recent apps and the notification shade cover the screen without pausing it.
        if (!hasFocus && mRunning) {
            stopScan();
            showFailure(getText(R.string.security_settings_iris_error_canceled));
        }
    }

    @Override
    protected void onDestroy() {
        stopScan();
        if (mIrisManager != null && isFinishing()) {
            mIrisManager.revokeChallenge(mUserId);
        }
        super.onDestroy();
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.PAGE_UNKNOWN;
    }

    /** The guidance for a code of the trustlet, or null when there is nothing to say. */
    @Nullable
    private CharSequence helpString(int info) {
        switch (info) {
            case IrisManager.IRIS_ACQUIRED_NOT_DETECTED:
                return getText(R.string.security_settings_iris_help_not_detected);
            case IrisManager.IRIS_ACQUIRED_TOO_CLOSE:
                return getText(R.string.security_settings_iris_help_too_close);
            case IrisManager.IRIS_ACQUIRED_TOO_FAR:
                return getText(R.string.security_settings_iris_help_too_far);
            case IrisManager.IRIS_ACQUIRED_TOO_DARK:
                return getText(R.string.security_settings_iris_help_too_dark);
            case IrisManager.IRIS_ACQUIRED_TOO_BRIGHT:
                return getText(R.string.security_settings_iris_help_too_bright);
            case IrisManager.IRIS_ACQUIRED_MOVED:
                return getText(R.string.security_settings_iris_help_moved);
            case IrisManager.IRIS_ACQUIRED_EYES_CLOSED:
                return getText(R.string.security_settings_iris_help_eyes_closed);
            default:
                return null;
        }
    }

    private CharSequence errorString(int error) {
        switch (error) {
            case IrisManager.IRIS_ERROR_HW_UNAVAILABLE:
                return getText(R.string.security_settings_iris_error_unavailable);
            case IrisManager.IRIS_ERROR_HW_NOT_PRESENT:
                return getText(R.string.security_settings_iris_unsupported);
            case IrisManager.IRIS_ERROR_TIMEOUT:
                return getText(R.string.security_settings_iris_error_timeout);
            case IrisManager.IRIS_ERROR_NO_SPACE:
                return getText(R.string.security_settings_iris_error_no_space);
            case IrisManager.IRIS_ERROR_CANCELED:
                return getText(R.string.security_settings_iris_error_canceled);
            default:
                return getText(R.string.security_settings_iris_error_generic);
        }
    }
}
