/*
 * Copyright (C) 2026 ON-FireLOS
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

package org.onfirelos.ai;

import static org.onfirelos.ai.Prefs.TAG;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * The doorbell rang: who (the bell's name), the camera beside it renewed every 2s, a
 * ding-dong (not at night or with "do not disturb"), over the lock screen, closing by itself
 * after a minute. Nothing here opens a door: locks only go by voice, with a question first,
 * and never at the lock screen.
 */
public class DoorbellActivity extends Activity {

    private static final long SHOWN_FOR = 60_000;
    private static final long PICTURE_EVERY = 2000;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private ImageView mPicture;
    private String mCamera = "";
    private boolean mVisible;
    private boolean mLoading;

    static void show(Context context, HomeWatch.Bell bell) {
        Log.i(TAG, "doorbell: " + bell.id);
        context.startActivity(new Intent(context, DoorbellActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("name", bell.name)
                .putExtra("camera", bell.camera));
        if (!quiet(context)) {
            Chime.doorbell();
        }
    }

    /** Night (22 to 7) or "do not disturb": the window only, no sound. */
    private static boolean quiet(Context context) {
        final int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        return hour >= 22 || hour < 7
                || nm.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
        bind(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        bind(intent);
    }

    private TextView mName;

    private void bind(Intent intent) {
        mName.setText(intent.getStringExtra("name"));
        mCamera = String.valueOf(intent.getStringExtra("camera") == null ? ""
                : intent.getStringExtra("camera"));
        mPicture.setVisibility(mCamera.isEmpty() ? View.GONE : View.VISIBLE);
        mMain.removeCallbacks(mClose);
        mMain.postDelayed(mClose, SHOWN_FOR);
        picture();
    }

    private final Runnable mClose = this::finish;
    private final Runnable mRenew = this::picture;

    @Override
    protected void onResume() {
        super.onResume();
        mVisible = true;
        picture();
    }

    @Override
    protected void onPause() {
        mVisible = false;
        mMain.removeCallbacks(mRenew);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mMain.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** The camera's picture now, then again in 2s while the window is seen. */
    private void picture() {
        mMain.removeCallbacks(mRenew);
        if (mCamera.isEmpty() || !mVisible || mLoading) {
            return;
        }
        mLoading = true;
        final String camera = mCamera;
        new Thread(() -> {
            Bitmap b = null;
            try {
                final byte[] jpeg = HomeAssistant.bytes(this, "/api/camera_proxy/" + camera);
                b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            } catch (Exception e) {
                Log.i(TAG, "doorbell camera: " + e);
            }
            final Bitmap shown = b;
            mMain.post(() -> {
                mLoading = false;
                if (shown != null) {
                    mPicture.setImageBitmap(shown);
                }
                if (mVisible) {
                    mMain.postDelayed(mRenew, PICTURE_EVERY);
                }
            });
        }, "ONFireAI-doorbell").start();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void build() {
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.background));

        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        final GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.surface));
        bg.setCornerRadius(dp(28));
        card.setBackground(bg);
        card.setPadding(dp(28), dp(28), dp(28), dp(24));

        final ImageView bell = new ImageView(this);
        bell.setImageResource(R.drawable.ic_bell);
        bell.setColorFilter(getColor(R.color.accent));
        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(getColor(R.color.surface_variant));
        bell.setBackground(circle);
        bell.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.addView(bell, new LinearLayout.LayoutParams(dp(64), dp(64)));

        final TextView title = new TextView(this);
        title.setText(R.string.doorbell_title);
        title.setTextSize(28);
        title.setTextColor(getColor(R.color.on_background));
        title.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(16);
        card.addView(title, tLp);

        mName = new TextView(this);
        mName.setTextSize(17);
        mName.setTextColor(getColor(R.color.on_background_quiet));
        mName.setGravity(Gravity.CENTER);
        final LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nLp.topMargin = dp(4);
        card.addView(mName, nLp);

        mPicture = new ImageView(this);
        mPicture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mPicture.setBackgroundColor(getColor(R.color.surface_variant));
        mPicture.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(20));
            }
        });
        mPicture.setClipToOutline(true);
        final int width = Math.min(dp(560), getResources().getDisplayMetrics().widthPixels
                - dp(112));
        final LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(width,
                width * 9 / 16);
        pLp.topMargin = dp(20);
        card.addView(mPicture, pLp);

        final TextView close = new TextView(this);
        close.setText(R.string.doorbell_close);
        close.setTextSize(16);
        close.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        close.setTextColor(getColor(R.color.on_accent));
        close.setGravity(Gravity.CENTER);
        final GradientDrawable pill = new GradientDrawable();
        pill.setColor(getColor(R.color.accent));
        pill.setCornerRadius(dp(28));
        close.setBackground(pill);
        close.setPadding(dp(32), 0, dp(32), 0);
        close.setOnClickListener(v -> finish());
        final LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(56));
        cLp.topMargin = dp(24);
        card.addView(close, cLp);

        final FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        root.addView(card, cardLp);
        setContentView(root);
    }
}
