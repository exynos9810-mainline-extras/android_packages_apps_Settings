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

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Paint;
import android.hardware.iris.IrisManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.UserHandle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.android.settings.R;
import com.android.settings.Utils;
import com.android.settings.biometrics.BiometricUtils;
import com.android.settings.password.ChooseLockSettingsHelper;

/** Walks the user through capturing an iris and reports the result of the enrollment. */
public class IrisEnrollActivity extends Activity {

    private static final String TAG = "IrisEnrollActivity";

    private IrisManager mIrisManager;
    private CancellationSignal mCancel;
    private int mUserId;
    // Whether a capture is running; nothing runs after an error or the completion.
    private boolean mRunning;
    private boolean mHasPreview;

    private TextView mStatus;
    private TextView mPercent;
    private ProgressBar mProgress;
    private Button mButton;
    private Button mRetry;
    private ImageView mPreview;
    private EyeGuide mGuide;
    private Bitmap mPreviewBitmap;
    private int[] mPreviewPixels;

    /** The events of one capture; those of an abandoned one are ignored. */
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
            showPreview(image, width, height);
            if (!mHasPreview) {
                mHasPreview = true;
                mStatus.setText(R.string.security_settings_iris_enroll_fit_eyes);
            }
        }

        @Override
        public void onEnrollmentHelp(int helpMsgId) {
            if (!isCurrent()) return;
            if (helpMsgId == IrisManager.IRIS_ACQUIRED_GOOD) {
                mStatus.setText(R.string.security_settings_iris_enroll_keep_looking);
                mGuide.setAccepted(true);
                return;
            }
            final CharSequence help = helpString(helpMsgId);
            if (help != null) {
                mStatus.setText(help);
                mGuide.setAccepted(false);
            }
        }

        @Override
        public void onEnrollmentProgress(int remaining) {
            if (!isCurrent()) return;
            showProgress(100 - remaining);
            mGuide.setAccepted(true);
            if (remaining == 0) {
                mRunning = false;
                mStatus.setText(R.string.security_settings_iris_enroll_done);
                mButton.setText(R.string.security_settings_iris_done);
            } else {
                mStatus.setText(R.string.security_settings_iris_enroll_keep_looking);
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The layout has its own title.
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        mIrisManager = Utils.getIrisManagerOrNull(this);
        mUserId = getIntent().getIntExtra(Intent.EXTRA_USER_ID, UserHandle.myUserId());
        setTitle(R.string.security_settings_iris_add);
        // The preview shows the user's eyes: keep it out of screenshots and the recents list.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildContent());

        if (mIrisManager == null) {
            mStatus.setText(R.string.security_settings_iris_unsupported);
            mButton.setText(R.string.security_settings_iris_close);
            return;
        }
        startEnrollment();
    }

    private void startEnrollment() {
        mHasPreview = false;
        mRetry.setVisibility(View.GONE);
        mButton.setText(android.R.string.cancel);
        mPreview.setImageDrawable(null);
        mGuide.setAccepted(false);
        showProgress(0);
        mStatus.setText(R.string.security_settings_iris_enroll_starting);

        final byte[] token = requestAuthToken();
        if (token == null) {
            showFailure(getText(R.string.security_settings_iris_error_generic));
            return;
        }
        mCancel = new CancellationSignal();
        mRunning = true;
        mIrisManager.enroll(mUserId, token, mCancel, new Callback(mCancel));
    }

    private void showFailure(CharSequence message) {
        mStatus.setText(message);
        mGuide.setAccepted(false);
        mRetry.setVisibility(View.VISIBLE);
        mButton.setText(R.string.security_settings_iris_close);
    }

    private void showProgress(int percent) {
        mProgress.setProgress(percent);
        mPercent.setText(getString(R.string.security_settings_iris_enroll_percent, percent));
    }

    /**
     * The hardware auth token for a new challenge of the iris HAL, from the screen lock that
     * the iris page has confirmed.
     */
    private byte[] requestAuthToken() {
        final long handle = getIntent().getLongExtra(
                ChooseLockSettingsHelper.EXTRA_KEY_GK_PW_HANDLE, 0L);
        final long challenge = mIrisManager.generateChallenge(mUserId);
        if (handle == 0 || challenge == 0) {
            Log.e(TAG, "No password handle or challenge");
            return null;
        }
        try {
            return BiometricUtils.requestGatekeeperHat(this, handle, mUserId, challenge);
        } catch (IllegalStateException e) {
            Log.e(TAG, "Cannot get an auth token", e);
            return null;
        }
    }

    private void stopCapture() {
        if (mRunning) {
            mRunning = false;
            mCancel.cancel();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Leaving the screen, also by turning it off, ends the capture: the camera and the
        // infrared light must not stay on without it.
        if (mRunning && !isChangingConfigurations()) {
            stopCapture();
            finish();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The recent apps and the notification shade cover the screen without pausing it.
        if (!hasFocus && mRunning) {
            stopCapture();
            showFailure(getText(R.string.security_settings_iris_error_canceled));
        }
    }

    @Override
    protected void onDestroy() {
        stopCapture();
        if (mIrisManager != null && isFinishing()) {
            mIrisManager.revokeChallenge(mUserId);
        }
        super.onDestroy();
    }

    private View buildContent() {
        final float dp = getResources().getDisplayMetrics().density;
        final int pad = (int) (24 * dp);

        final LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        final TextView title = text(android.R.style.TextAppearance_DeviceDefault_Large);
        title.setText(R.string.security_settings_iris_enroll_title);
        title.setPadding(pad, pad, pad, pad / 2);
        column.addView(title, matchWidth(0));

        // The eyes should look towards the top of the phone, where the iris camera is: the
        // picture goes there, as wide as the screen.
        final EyeFrame frame = new EyeFrame(this);
        frame.setBackgroundColor(Color.BLACK);
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 16 * dp);
            }
        });
        frame.setClipToOutline(true);
        mPreview = new ImageView(this);
        mPreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(mPreview);
        mGuide = new EyeGuide(this);
        frame.addView(mGuide);
        final LinearLayout.LayoutParams frameParams = matchWidth(pad / 3);
        frameParams.leftMargin = frameParams.rightMargin = pad / 3;
        column.addView(frame, frameParams);

        mStatus = text(android.R.style.TextAppearance_DeviceDefault_Large);
        mStatus.setGravity(Gravity.CENTER);
        mStatus.setMinLines(2);
        mStatus.setTextSize(18);
        mStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        mStatus.setPadding(pad, 0, pad, 0);
        column.addView(mStatus, matchWidth(pad));

        mProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mProgress.setMax(100);
        mProgress.setPadding(pad, 0, pad, 0);
        column.addView(mProgress, matchWidth(pad / 2));

        mPercent = text(android.R.style.TextAppearance_DeviceDefault_Small);
        mPercent.setGravity(Gravity.CENTER);
        column.addView(mPercent, matchWidth(pad / 4));

        final TextView instructions = text(android.R.style.TextAppearance_DeviceDefault_Medium);
        instructions.setText(R.string.security_settings_iris_enroll_instructions);
        instructions.setPadding(pad, 0, pad, 0);
        column.addView(instructions, matchWidth(pad));

        final ScrollView scroll = new ScrollView(this);
        scroll.addView(column);

        final LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(pad, pad / 2, pad, pad / 2);
        mButton = new Button(this);
        mButton.setText(android.R.string.cancel);
        mButton.setOnClickListener(v -> finish());
        buttons.addView(mButton);
        mRetry = new Button(this);
        mRetry.setText(R.string.security_settings_iris_try_again);
        mRetry.setOnClickListener(v -> startEnrollment());
        mRetry.setVisibility(View.GONE);
        final LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.setMarginStart(pad);
        buttons.addView(mRetry, retryParams);

        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            final Insets insets = windowInsets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsets.CONSUMED;
        });
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(buttons, matchWidth(0));
        return root;
    }

    private TextView text(int appearance) {
        final TextView view = new TextView(this);
        view.setTextAppearance(appearance);
        return view;
    }

    private static LinearLayout.LayoutParams matchWidth(int topMargin) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        return params;
    }

    /** Draws the sensor's view; the infrared image is dim, so it is brightened for display. */
    private void showPreview(byte[] image, int width, int height) {
        if (width <= 0 || height <= 0 || image.length < width * height) {
            return;
        }
        if (mPreviewBitmap == null || mPreviewBitmap.getWidth() != width
                || mPreviewBitmap.getHeight() != height) {
            mPreviewBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            mPreviewPixels = new int[width * height];
        }
        int max = 1;
        for (int i = 0; i < width * height; i++) {
            max = Math.max(max, image[i] & 0xff);
        }
        // At most four times brighter, so that a dark frame does not turn into noise.
        final int scale = Math.min(4 * 256, 255 * 256 / max);
        for (int i = 0; i < width * height; i++) {
            final int v = Math.min(255, ((image[i] & 0xff) * scale) >> 8);
            mPreviewPixels[i] = Color.rgb(v, v, v);
        }
        mPreviewBitmap.setPixels(mPreviewPixels, 0, width, 0, 0, width, height);
        mPreview.setImageBitmap(mPreviewBitmap);
        mPreview.invalidate();
    }

    /** The guidance for a code of the trustlet, or null when there is nothing to say. */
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

    /** A 16:9 window, the shape of the sensor's band around the eyes. */
    private static final class EyeFrame extends FrameLayout {
        EyeFrame(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
        }
    }

    /**
     * The two circles to put the eyes in. The distance between the eyes in the picture tells how
     * far away the phone is: they are as far apart as in the middle of the range the scanner takes.
     */
    private static final class EyeGuide extends View {
        // Fractions of the width of the picture.
        private static final float EYE_SPACING = 0.36f;
        private static final float RADIUS = 0.12f;

        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mAcceptedColor;

        EyeGuide(Context context) {
            super(context);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
            final TypedArray a = context.obtainStyledAttributes(
                    new int[] {android.R.attr.colorAccent});
            mAcceptedColor = a.getColor(0, Color.GREEN);
            a.recycle();
            setAccepted(false);
        }

        void setAccepted(boolean accepted) {
            mPaint.setColor(accepted ? mAcceptedColor : Color.argb(200, 255, 255, 255));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float offset = getWidth() * EYE_SPACING / 2;
            final float radius = getWidth() * RADIUS;
            final float y = getHeight() / 2f;
            canvas.drawCircle(getWidth() / 2f - offset, y, radius, mPaint);
            canvas.drawCircle(getWidth() / 2f + offset, y, radius, mPaint);
        }
    }
}
