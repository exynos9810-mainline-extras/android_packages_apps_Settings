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

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;

/**
 * What the iris scanner sees, with a circle to put each eye in. The circles fill up as the scan
 * gets on. Their distance is that of the eyes in the middle of the range the scanner takes, so
 * that it tells the user how far away to hold the phone.
 */
public class IrisScanView extends View {

    // Fractions of the width of the view.
    private static final float EYE_SPACING = 0.36f;
    private static final float RADIUS = 0.12f;

    private static final int TRACK_COLOR = Color.argb(120, 255, 255, 255);
    private static final long PROGRESS_DURATION_MS = 350;

    private final Paint mTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mArc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mImage = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF mCircle = new RectF();
    private final RectF mImageBounds = new RectF();
    private final Path mCheck = new Path();
    private final float mCornerRadius;

    @Nullable private Bitmap mBitmap;
    @Nullable private int[] mPixels;
    @Nullable private ValueAnimator mAnimator;
    private boolean mShowImage;
    private boolean mDone;
    private float mShownProgress;

    public IrisScanView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        final float dp = getResources().getDisplayMetrics().density;
        mCornerRadius = 28 * dp;
        mTrack.setStyle(Paint.Style.STROKE);
        mTrack.setStrokeWidth(4 * dp);
        mTrack.setColor(TRACK_COLOR);
        mArc.setStyle(Paint.Style.STROKE);
        mArc.setStrokeWidth(6 * dp);
        mArc.setStrokeCap(Paint.Cap.ROUND);
        mArc.setStrokeJoin(Paint.Join.ROUND);
        // The background is black in the light theme too.
        mArc.setColor(context.getColor(android.R.color.system_accent1_200));
        setBackgroundColor(Color.BLACK);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mCornerRadius);
            }
        });
        setClipToOutline(true);
    }

    /** Back to empty circles, without a picture. */
    public void reset() {
        mShowImage = false;
        mDone = false;
        setProgress(0);
        invalidate();
    }

    /** Shows the scan as finished. The picture of the eyes is not needed any more. */
    public void setDone() {
        mShowImage = false;
        mDone = true;
        setProgress(100);
        invalidate();
    }

    /** Fills the circles up to this percentage. */
    public void setProgress(int percent) {
        if (mAnimator != null) {
            mAnimator.cancel();
        }
        mAnimator = ValueAnimator.ofFloat(mShownProgress, percent);
        mAnimator.setDuration(PROGRESS_DURATION_MS);
        mAnimator.setInterpolator(new DecelerateInterpolator());
        mAnimator.addUpdateListener(a -> {
            mShownProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        mAnimator.start();
    }

    /** Shows a grey picture of the scanner; it is dim, so it is brightened. */
    public void setImage(byte[] image, int width, int height) {
        if (width <= 0 || height <= 0 || image.length < width * height) {
            return;
        }
        if (mBitmap == null || mBitmap.getWidth() != width || mBitmap.getHeight() != height) {
            mBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            mPixels = new int[width * height];
        }
        int max = 1;
        for (int i = 0; i < width * height; i++) {
            max = Math.max(max, image[i] & 0xff);
        }
        // At most four times brighter, so that a dark frame does not turn into noise.
        final int scale = Math.min(4 * 256, 255 * 256 / max);
        for (int i = 0; i < width * height; i++) {
            final int v = Math.min(255, ((image[i] & 0xff) * scale) >> 8);
            mPixels[i] = Color.rgb(v, v, v);
        }
        mBitmap.setPixels(mPixels, 0, width, 0, 0, width, height);
        mShowImage = true;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // The shape of the scanner's band around the eyes.
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, width * 9 / 16);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mAnimator != null) {
            mAnimator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (mShowImage && mBitmap != null) {
            final float scale = Math.max((float) width / mBitmap.getWidth(),
                    (float) height / mBitmap.getHeight());
            final float left = (width - mBitmap.getWidth() * scale) / 2;
            final float top = (height - mBitmap.getHeight() * scale) / 2;
            mImageBounds.set(left, top, width - left, height - top);
            canvas.drawBitmap(mBitmap, null, mImageBounds, mImage);
        }
        final float offset = width * EYE_SPACING / 2;
        drawEye(canvas, width / 2f - offset, height / 2f, width * RADIUS);
        drawEye(canvas, width / 2f + offset, height / 2f, width * RADIUS);
    }

    private void drawEye(Canvas canvas, float x, float y, float radius) {
        canvas.drawCircle(x, y, radius, mTrack);
        if (mShownProgress > 0) {
            mCircle.set(x - radius, y - radius, x + radius, y + radius);
            canvas.drawArc(mCircle, -90, 360 * mShownProgress / 100, false, mArc);
        }
        if (mDone) {
            mCheck.reset();
            mCheck.moveTo(x - 0.4f * radius, y + 0.02f * radius);
            mCheck.lineTo(x - 0.1f * radius, y + 0.32f * radius);
            mCheck.lineTo(x + 0.42f * radius, y - 0.28f * radius);
            canvas.drawPath(mCheck, mArc);
        }
    }
}
