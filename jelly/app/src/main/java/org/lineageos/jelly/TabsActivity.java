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

package org.lineageos.jelly;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;

import org.lineageos.jelly.utils.TabUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All open browser windows as cards: tap to switch, X or a swipe to close,
 * long press for more, + for a new one. Two views: a grid, or big cards side
 * by side as in the recent apps overview (swipe up to close). Every tab stays
 * the window of its own it always was - in Recents too - so a tab in the
 * background holds no more memory than before: the card shows a small picture
 * taken when the tab was last left, not the live page.
 */
public class TabsActivity extends AppCompatActivity {

    public static final String EXTRA_CURRENT = "current";
    private static final String PREFS = "tabs";
    private static final String PREFS_VIEW = "tabs_view";
    private static final String KEY_CARDS = "cards";
    private static final String STATE_CURRENT_CLOSED = "current_closed";
    // Sent by the navigation bar's slot while this overview is in front.
    private static final String ACTION_CLOSE_ALL = "org.lineageos.jelly.action.CLOSE_ALL_TABS";
    private static final int MENU_NEW = 1;
    private static final int MENU_CLOSE_ALL = 2;
    private static final int MENU_VIEW = 3;

    private static final class Tab {
        ActivityManager.AppTask task;
        int id;
        String title;
        boolean incognito;
    }

    private final List<Tab> mTabs = new ArrayList<>();
    // The tab this overview was opened from; its window holds the overview.
    private int mCurrent;
    private Tab mCurrentTab;
    private int mCurrentIndex;
    // Closed here, but its window waits until a tab is picked or the
    // overview is left - closing it at once would close the overview too.
    private boolean mCurrentClosed;
    // Closed with "close all", undoable while the snackbar shows.
    private List<Tab> mClosingAll;
    private boolean mCards;
    private int mCardWidth;
    private int mActionBar;
    private FrameLayout mContent;
    private RecyclerView mList;
    private float mPageRatio = 1.4f;

    // Shared with the browser windows

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "tabs");
        d.mkdirs();
        return d;
    }

    private static boolean isTab(ActivityManager.AppTask task) {
        try {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            ComponentName c = info.baseIntent != null ? info.baseIntent.getComponent() : null;
            if (c == null && info.baseActivity != null) {
                c = info.baseActivity;
            }
            return c != null && c.getClassName().endsWith(".MainActivity");
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static int count(Context c) {
        int n = 0;
        for (ActivityManager.AppTask task : c.getSystemService(ActivityManager.class).getAppTasks()) {
            if (isTab(task)) {
                n++;
            }
        }
        return n;
    }

    /** Called when a window is left: its picture and title for the card. */
    public static void remember(AppCompatActivity activity, WebView view, boolean incognito) {
        int id = activity.getTaskId();
        Context app = activity.getApplicationContext();
        String title = view.getTitle();
        app.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(id + "|t", incognito ? "" : (title != null ? title : ""))
                .putBoolean(id + "|i", incognito)
                .apply();
        File file = new File(dir(app), id + ".jpg");
        // A private tab leaves no picture of itself behind.
        if (incognito || view.getWidth() == 0 || view.getHeight() == 0) {
            file.delete();
            return;
        }
        // Sharp enough for the big cards (about 60 % of the screen wide); the
        // grid loads it at half that.
        float scale = 0.6f;
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap((int) (view.getWidth() * scale),
                    (int) (view.getHeight() * scale), Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            canvas.translate(-view.getScrollX(), -view.getScrollY());
            view.draw(canvas);
        } catch (RuntimeException | OutOfMemoryError e) {
            return;
        }
        AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out);
            } catch (IOException ignored) {
            } finally {
                bitmap.recycle();
            }
        });
    }

    private static void forget(Context c, int id) {
        new File(dir(c), id + ".jpg").delete();
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(id + "|t").remove(id + "|i").apply();
    }

    // The overview

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mCurrent = getIntent().getIntExtra(EXTRA_CURRENT, -1);
        if (savedInstanceState != null) {
            mCurrentClosed = savedInstanceState.getBoolean(STATE_CURRENT_CLOSED);
        }
        mCards = getSharedPreferences(PREFS_VIEW, MODE_PRIVATE).getBoolean(KEY_CARDS, false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        TypedValue size = new TypedValue();
        getTheme().resolveAttribute(R.attr.actionBarSize, size, true);
        TypedValue primary = new TypedValue();
        getTheme().resolveAttribute(R.attr.colorPrimary, primary, true);
        Toolbar toolbar = new Toolbar(this);
        toolbar.setBackgroundColor(primary.data);
        mActionBar = TypedValue.complexToDimensionPixelSize(size.data,
                getResources().getDisplayMetrics());
        root.addView(toolbar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, mActionBar));
        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_back);
        toolbar.setNavigationOnClickListener(v -> leave());

        // A page's shape: the screen less the address bar above it.
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        mPageRatio = (float) (screenH - mActionBar) / screenW;

        mContent = new FrameLayout(this);
        mList = new RecyclerView(this);
        mList.setClipToPadding(false);
        mList.setAdapter(mAdapter);
        mContent.addView(mList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(mContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        load();
        applyView();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_CURRENT_CLOSED, mCurrentClosed);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // "Close all" from the navigation bar; only the system may send it.
        registerReceiver(mNavBarReceiver, new IntentFilter(ACTION_CLOSE_ALL),
                android.Manifest.permission.STATUS_BAR, null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(mNavBarReceiver);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations() || isFinishing()) {
            return;
        }
        // Left for somewhere else (home, another app): what was closed here
        // goes now - without opening a tab the user did not ask for.
        if (mClosingAll != null) {
            commitCloseAll(false);
        } else if (mCurrentClosed && mCurrentTab != null) {
            finishTask(mCurrentTab);
        }
    }

    @Override
    public void onBackPressed() {
        leave();
    }

    private final BroadcastReceiver mNavBarReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            closeAll();
        }
    };

    /** Back to browsing: to the tab behind this overview, or the next one if that is closed. */
    private void leave() {
        if (mClosingAll != null) {
            commitCloseAll(true);
        } else if (mCurrentClosed && !mTabs.isEmpty()) {
            open(mTabs.get(Math.min(mCurrentIndex, mTabs.size() - 1)));
        } else {
            finish();
        }
    }

    private void load() {
        mTabs.clear();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Set<String> alive = new HashSet<>();
        for (ActivityManager.AppTask task : getSystemService(ActivityManager.class).getAppTasks()) {
            if (!isTab(task)) {
                continue;
            }
            Tab tab = new Tab();
            tab.task = task;
            try {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                tab.id = info.persistentId;
                CharSequence label = info.taskDescription != null
                        ? info.taskDescription.getLabel() : null;
                tab.title = prefs.getString(tab.id + "|t",
                        label != null ? label.toString() : "");
            } catch (RuntimeException e) {
                continue;
            }
            tab.incognito = prefs.getBoolean(tab.id + "|i", false);
            if (tab.incognito || TextUtils.isEmpty(tab.title)) {
                tab.title = getString(tab.incognito ? R.string.tabs_private
                        : R.string.menu_new_tab);
            }
            if (tab.id == mCurrent) {
                mCurrentTab = tab;
                if (mCurrentClosed) {
                    // Closed here already; its window only lives on under this overview.
                    continue;
                }
                mCurrentIndex = mTabs.size();
            }
            alive.add(String.valueOf(tab.id));
            mTabs.add(tab);
        }
        // Pictures of windows that are gone.
        File[] files = dir(this).listFiles();
        if (files != null) {
            for (File f : files) {
                if (!alive.contains(f.getName().replace(".jpg", ""))) {
                    f.delete();
                }
            }
        }
        mAdapter.notifyDataSetChanged();
        updateTitle();
    }

    private void updateTitle() {
        setTitle(getString(R.string.tabs_title) + " (" + mTabs.size() + ")");
    }

    // The two views: a grid of small cards, or big cards side by side as in
    // the recent apps overview.

    private void applyView() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (mCards) {
            // As big as fits: the list's height less room to swipe a card up
            // and away, and its title above the picture.
            int height = screenH - mActionBar - dp(24 + 48 + 120);
            mCardWidth = Math.min(Math.round(screenW * 0.62f),
                    Math.round((height - dp(44)) / mPageRatio));
            int side = (screenW - mCardWidth) / 2 - dp(10);
            mList.setPadding(side, 0, side, 0);
            mList.setLayoutManager(new LinearLayoutManager(this,
                    LinearLayoutManager.HORIZONTAL, false));
            mSnap.attachToRecyclerView(mList);
        } else {
            // Wide cards in landscape (five across), narrower ones in portrait (four).
            int column = dp(screenW > screenH ? 240 : 180) + dp(12);
            int columns = Math.max(1, (screenW - dp(12)) / column);
            mList.setPadding(dp(6), dp(6), dp(6), dp(6));
            mSnap.attachToRecyclerView(null);
            mList.setLayoutManager(new GridLayoutManager(this, columns));
        }
        mList.setAdapter(mAdapter);
        if (mCards && !mTabs.isEmpty()) {
            mList.scrollToPosition(Math.min(mCurrentIndex, mTabs.size() - 1));
        }
        invalidateOptionsMenu();
    }

    private void toggleView() {
        mCards = !mCards;
        getSharedPreferences(PREFS_VIEW, MODE_PRIVATE).edit().putBoolean(KEY_CARDS, mCards).apply();
        applyView();
    }

    private final LinearSnapHelper mSnap = new LinearSnapHelper();

    private final RecyclerView.Adapter<RecyclerView.ViewHolder> mAdapter =
            new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            FrameLayout item = new FrameLayout(TabsActivity.this);
            return new RecyclerView.ViewHolder(item) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            FrameLayout item = (FrameLayout) holder.itemView;
            item.removeAllViews();
            Tab tab = mTabs.get(position);
            if (mCards) {
                item.setLayoutParams(new RecyclerView.LayoutParams(mCardWidth + dp(20),
                        ViewGroup.LayoutParams.MATCH_PARENT));
                item.setPadding(dp(10), 0, dp(10), 0);
                item.addView(card(tab), new FrameLayout.LayoutParams(mCardWidth,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            } else {
                item.setLayoutParams(new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                item.setPadding(dp(6), dp(6), dp(6), dp(6));
                item.addView(card(tab), new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        @Override
        public int getItemCount() {
            return mTabs.size();
        }

        @Override
        public long getItemId(int position) {
            return mTabs.get(position).id;
        }
    };

    private View card(Tab tab) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(mCards ? 12 : 8));
        bg.setColor(ContextCompat.getColor(this, R.color.card_background));
        if (tab.id == mCurrent) {
            bg.setStroke(dp(3), ContextCompat.getColor(this, R.color.colorAccent));
        }
        card.setBackground(bg);
        card.setPadding(dp(3), dp(3), dp(3), dp(3));
        card.setClipToOutline(true);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(tab.title);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextAppearance(android.R.style.TextAppearance_Material_Body2);
        title.setTextColor(ContextCompat.getColor(this, R.color.inverted));
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton close = new ImageButton(this);
        close.setImageResource(R.drawable.ic_cancel);
        close.setContentDescription(getString(R.string.tab_close));
        TypedValue borderless = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                borderless, true);
        close.setBackgroundResource(borderless.resourceId);
        close.setOnClickListener(v -> close(tab));
        head.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));
        card.addView(head);

        // The picture takes the shape of a page on this screen - wide in
        // landscape, tall in portrait - so a page fits its card either way.
        FrameLayout frame = new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int w = MeasureSpec.getSize(widthSpec);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(
                        Math.round(w * mPageRatio), MeasureSpec.EXACTLY));
            }
        };
        ImageView picture = new ImageView(this);
        picture.setScaleType(ImageView.ScaleType.MATRIX);
        File file = new File(dir(this), tab.id + ".jpg");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inSampleSize = mCards ? 1 : 2;
        Bitmap bitmap = file.exists() ? BitmapFactory.decodeFile(file.getPath(), options) : null;
        if (bitmap != null) {
            picture.setImageBitmap(bitmap);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            picture.setImageResource(tab.incognito ? R.drawable.ic_incognito : R.drawable.ic_new_tab);
            picture.setScaleType(ImageView.ScaleType.CENTER);
        }
        frame.addView(picture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        card.addView(frame);
        card.setOnClickListener(v -> open(tab));
        card.setOnLongClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v, Gravity.END);
            menu.getMenu().add(0, 1, 0, R.string.tab_close);
            if (mTabs.size() > 1) {
                menu.getMenu().add(0, 2, 1, R.string.tabs_close_others);
            }
            menu.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1) {
                    close(tab);
                } else {
                    closeOthers(tab);
                }
                return true;
            });
            menu.show();
            return true;
        });
        card.setOnTouchListener(new SwipeToClose(card, tab, mCards));
        return card;
    }

    /**
     * Swiping a card away closes its tab, as in other browsers: sideways in
     * the grid, upwards in the big cards - there sideways scrolls the list, as
     * in the recent apps overview.
     */
    private final class SwipeToClose implements View.OnTouchListener {
        private final View mCard;
        private final Tab mTab;
        private final boolean mUp;
        private final int mSlop;
        private float mDownX;
        private float mDownY;
        private boolean mSwiping;
        private VelocityTracker mVelocity;

        SwipeToClose(View card, Tab tab, boolean up) {
            mCard = card;
            mTab = tab;
            mUp = up;
            mSlop = ViewConfiguration.get(TabsActivity.this).getScaledTouchSlop();
        }

        // How far along the swipe is, in its own direction (up is negative).
        private float along(MotionEvent e) {
            return mUp ? Math.min(0, e.getRawY() - mDownY) : e.getRawX() - mDownX;
        }

        private float across(MotionEvent e) {
            return mUp ? e.getRawX() - mDownX : e.getRawY() - mDownY;
        }

        private float size() {
            return mUp ? mCard.getHeight() : mCard.getWidth();
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = e.getRawX();
                    mDownY = e.getRawY();
                    mSwiping = false;
                    mVelocity = VelocityTracker.obtain();
                    mVelocity.addMovement(e);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                    }
                    float d = along(e);
                    if (!mSwiping && Math.abs(d) > mSlop
                            && Math.abs(d) > Math.abs(across(e)) * 1.5f) {
                        mSwiping = true;
                        mCard.cancelLongPress();
                        mCard.setPressed(false);
                        mCard.getParent().requestDisallowInterceptTouchEvent(true);
                        mList.requestDisallowInterceptTouchEvent(true);
                    }
                    if (mSwiping) {
                        if (mUp) {
                            mCard.setTranslationY(d);
                        } else {
                            mCard.setTranslationX(d);
                        }
                        mCard.setAlpha(Math.max(0.2f, 1 - Math.abs(d) / size()));
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean swiping = mSwiping;
                    mSwiping = false;
                    float d = along(e);
                    float speed = 0;
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                        mVelocity.computeCurrentVelocity(1000);
                        speed = mUp ? mVelocity.getYVelocity() : mVelocity.getXVelocity();
                        mVelocity.recycle();
                        mVelocity = null;
                    }
                    if (!swiping) {
                        return false;
                    }
                    boolean fling = Math.abs(speed) > dp(800) && Math.signum(speed) == Math.signum(d);
                    if (e.getActionMasked() == MotionEvent.ACTION_UP
                            && (Math.abs(d) > size() / (mUp ? 4f : 3f) || fling)) {
                        float out = Math.signum(d) * size() * 1.2f;
                        (mUp ? mCard.animate().translationY(out) : mCard.animate().translationX(out))
                                .alpha(0)
                                .setDuration(150)
                                .withEndAction(() -> close(mTab))
                                .start();
                    } else {
                        mCard.animate().translationX(0).translationY(0).alpha(1)
                                .setDuration(150).start();
                    }
                    return true;
                }
            }
            return false;
        }
    }

    private void open(Tab tab) {
        if (tab.id != mCurrent) {
            try {
                tab.task.moveToFront();
            } catch (RuntimeException ignored) {
            }
            if (mCurrentClosed && mCurrentTab != null) {
                // The window this overview was opened from was closed here:
                // it goes now, and this overview with it.
                finishTask(mCurrentTab);
                return;
            }
        }
        finish();
    }

    private void finishTask(Tab tab) {
        try {
            tab.task.finishAndRemoveTask();
        } catch (RuntimeException ignored) {
        }
    }

    private void close(Tab tab) {
        int position = mTabs.indexOf(tab);
        if (position < 0) {
            return;
        }
        forget(this, tab.id);
        mTabs.remove(position);
        if (tab.id == mCurrent) {
            // This overview lives in that tab's window: it stays open, and the
            // window goes once a tab is picked or the overview is left.
            mCurrentClosed = true;
            mCurrentIndex = position;
        } else {
            finishTask(tab);
            if (position < mCurrentIndex) {
                mCurrentIndex--;
            }
        }
        mAdapter.notifyItemRemoved(position);
        updateTitle();
        if (mTabs.isEmpty()) {
            // The last one: an empty tab to come back to, as other browsers do.
            TabUtils.openInNewTab(this, null, false);
            if (mCurrentTab != null) {
                finishTask(mCurrentTab);
            }
            finish();
        }
    }

    private void closeOthers(Tab keep) {
        if (keep.id != mCurrent) {
            // The window behind this overview goes too: bring the kept one forward first.
            try {
                keep.task.moveToFront();
            } catch (RuntimeException ignored) {
            }
        }
        for (Tab t : new ArrayList<>(mTabs)) {
            if (t.id == keep.id) {
                continue;
            }
            forget(this, t.id);
            finishTask(t);
        }
        if (mCurrentClosed && mCurrentTab != null && keep.id != mCurrent) {
            finishTask(mCurrentTab);
        }
        finish();
    }

    /** Closes every tab, with a few seconds to undo it. */
    private void closeAll() {
        if (mTabs.isEmpty() || mClosingAll != null) {
            return;
        }
        mClosingAll = new ArrayList<>(mTabs);
        int n = mTabs.size();
        mTabs.clear();
        mAdapter.notifyItemRangeRemoved(0, n);
        updateTitle();
        Snackbar.make(mContent, getString(R.string.tabs_all_closed, n), Snackbar.LENGTH_LONG)
                .setAction(R.string.history_snackbar_item_deleted_message, v -> {
                    List<Tab> back = mClosingAll;
                    mClosingAll = null;
                    if (back != null) {
                        mTabs.addAll(back);
                        mAdapter.notifyItemRangeInserted(0, back.size());
                        updateTitle();
                    }
                })
                .addCallback(new Snackbar.Callback() {
                    @Override
                    public void onDismissed(Snackbar bar, int event) {
                        if (event != DISMISS_EVENT_ACTION && mClosingAll != null) {
                            commitCloseAll(true);
                        }
                    }
                })
                .show();
    }

    private void commitCloseAll(boolean newTab) {
        List<Tab> all = mClosingAll;
        mClosingAll = null;
        if (all == null) {
            return;
        }
        if (newTab) {
            // One empty tab to come back to, as other browsers do.
            TabUtils.openInNewTab(this, null, false);
        }
        Tab current = mCurrentTab;
        for (Tab t : all) {
            forget(this, t.id);
            if (t != current) {
                finishTask(t);
            }
        }
        // The window this overview lives in goes last, and the overview with it.
        if (current != null) {
            forget(this, current.id);
            finishTask(current);
        }
        finish();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_VIEW, 0, R.string.tabs_change_view)
                .setIcon(mCards ? R.drawable.ic_view_grid : R.drawable.ic_view_cards)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, MENU_NEW, 1, R.string.menu_new_tab)
                .setIcon(R.drawable.ic_new_tab)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, MENU_CLOSE_ALL, 2, R.string.tabs_close_all)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_VIEW) {
            toggleView();
            return true;
        } else if (item.getItemId() == MENU_NEW) {
            TabUtils.openInNewTab(this, null, false);
            if (mCurrentClosed && mCurrentTab != null) {
                finishTask(mCurrentTab);
            }
            finish();
            return true;
        } else if (item.getItemId() == MENU_CLOSE_ALL) {
            closeAll();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }
}
