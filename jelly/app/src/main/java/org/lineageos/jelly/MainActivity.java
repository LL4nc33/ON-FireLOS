/*
 * Copyright (C) 2017 The LineageOS Project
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

import android.Manifest;
import android.app.ActivityManager;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.TransitionDrawable;
import android.net.Uri;
import android.net.http.HttpResponseCache;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.preference.PreferenceManager;
import androidx.annotation.NonNull;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.google.android.material.snackbar.Snackbar;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.appcompat.view.menu.MenuPopupHelper;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.Toolbar;
import android.text.TextUtils;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.widget.AutoCompleteTextView;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.webkit.MimeTypeMap;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;
import org.lineageos.jelly.webview.ReadAloud;
import org.lineageos.jelly.webview.Reader;
import androidx.core.view.MenuCompat;
import android.widget.Toast;

import org.lineageos.jelly.favorite.FavoriteActivity;
import org.lineageos.jelly.favorite.FavoriteProvider;
import org.lineageos.jelly.history.HistoryActivity;
import org.lineageos.jelly.suggestions.SuggestionsAdapter;
import org.lineageos.jelly.ui.SearchBarController;
import org.lineageos.jelly.ui.UrlBarController;
import org.lineageos.jelly.utils.IntentUtils;
import org.lineageos.jelly.utils.PrefsUtils;
import org.lineageos.jelly.utils.TabUtils;
import org.lineageos.jelly.utils.UiUtils;
import org.lineageos.jelly.webapp.WebAppDetector;
import org.lineageos.jelly.webapp.WebAppManifest;
import org.lineageos.jelly.webapp.WebAppStore;
import org.lineageos.jelly.webview.ContentBlocker;
import org.lineageos.jelly.webview.SiteSheet;
import org.lineageos.jelly.webview.PrivateProfile;
import org.lineageos.jelly.webview.WebViewCompat;
import org.lineageos.jelly.webview.WebViewExt;
import org.lineageos.jelly.webview.WebViewExtActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;

public class MainActivity extends WebViewExtActivity implements
         SearchBarController.OnCancelListener {
    private static final String TAG = MainActivity.class.getSimpleName();
    private static final String PROVIDER = "org.lineageos.jelly.fileprovider";
    private static final String STATE_KEY_THEME_COLOR = "theme_color";
    private static final int STORAGE_PERM_REQ = 423;
    private static final int LOCATION_PERM_REQ = 424;

    private CoordinatorLayout mCoordinator;
    private boolean mAddressBarBottom;
    private AppBarLayout mAppBar;
    private FrameLayout mWebViewContainer;
    private WebViewExt mWebView;
    private ProgressBar mLoadingProgress;
    private SearchBarController mSearchController;
    private RelativeLayout mToolbarSearchBar;
    private boolean mHasThemeColorSupport;
    private Drawable mLastActionBarDrawable;
    private int mThemeColor;

    private String mWaitingDownloadUrl;

    private Bitmap mUrlIcon;

    private boolean mIncognito;

    private View mCustomView;
    private WebChromeClient.CustomViewCallback mFullScreenCallback;

    private boolean mSearchActive = false;

    // Installable web apps
    private static final int INSTALL_NONE = 0;
    private static final int INSTALL_AVAILABLE = 1;
    private static final int INSTALL_OPEN = 2;

    private UrlBarController mUrlBarController;
    private ImageButton mInstallButton;
    private ImageButton mReaderButton;
    private ImageButton mReadAloudButton;
    // Whether the page holds an article (reader view, read aloud).
    private boolean mReaderable;
    private int mInstallState = INSTALL_NONE;
    /** Manifest of the current page, only if it is installable. */
    private WebAppManifest mPageManifest;
    /** ON-FireLOS: an app made from the page, where the site has no installable manifest. */
    private WebAppManifest mPageFallback;
    /** Installed app the current page belongs to, if any. */
    private WebAppManifest mInstalledApp;
    private String mPendingInstallKey;

    private SwipeRefreshLayout mSwipeRefresh;

    // Renderer loss (see onRendererGone)
    private boolean mResumed;
    // One object, so onDestroy can take back exactly what onResume handed out.
    private final ReadAloud.Listener mReadAloudListener = this::updateReaderButtons;
    private boolean mRendererGone;
    private String mLastUrl;

    // The launcher answers a pin request only once the user has accepted it.
    private final BroadcastReceiver mWebAppPinnedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String key = intent.getStringExtra(WebAppStore.EXTRA_KEY);
            // Every tab is its own activity; only the one that asked answers.
            if (key == null || !key.equals(mPendingInstallKey)) {
                return;
            }
            mPendingInstallKey = null;
            WebAppManifest app = WebAppStore.get(context, key);
            if (app == null) {
                return;
            }
            Snackbar.make(mCoordinator, getString(R.string.webapp_installed, app.getLabel()),
                    Snackbar.LENGTH_LONG)
                    .setAction(R.string.webapp_open, v -> startActivity(
                            WebAppStore.launchIntent(MainActivity.this, app,
                                    mWebView.getUrl())))
                    .show();
            updateInstallButton();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null && openInWebApp(getIntent())) {
            mRedirected = true;
            return;
        }
        if (savedInstanceState == null && resumeLastTab(getIntent())) {
            mRedirected = true;
            return;
        }

        setContentView(R.layout.activity_main);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        mCoordinator = findViewById(R.id.coordinator_layout);
        mAppBar = findViewById(R.id.app_bar_layout);
        mWebViewContainer = findViewById(R.id.web_view_container);
        mLoadingProgress = findViewById(R.id.load_progress);
        mToolbarSearchBar = findViewById(R.id.toolbar_search_bar);
        AutoCompleteTextView autoCompleteTextView = findViewById(R.id.url_bar);
        autoCompleteTextView.setAdapter(new SuggestionsAdapter(this));
        autoCompleteTextView.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                UiUtils.hideKeyboard(autoCompleteTextView);

                mWebView.loadUrl(autoCompleteTextView.getText().toString());
                autoCompleteTextView.clearFocus();
                return true;
            }
            return false;
        });
        autoCompleteTextView.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_ENTER) {
                UiUtils.hideKeyboard(autoCompleteTextView);

                mWebView.loadUrl(autoCompleteTextView.getText().toString());
                autoCompleteTextView.clearFocus();
                return true;
            }
            return false;
        });
        autoCompleteTextView.setOnItemClickListener((adapterView, view, pos, l) -> {
            CharSequence searchString = ((TextView) view.findViewById(R.id.title)).getText();
            String url = searchString.toString();

            UiUtils.hideKeyboard(autoCompleteTextView);

            autoCompleteTextView.clearFocus();
            mWebView.loadUrl(url);
        });

        Intent intent = getIntent();
        String url = intent.getDataString();
        mIncognito = intent.getBooleanExtra(IntentUtils.EXTRA_INCOGNITO, false);
        boolean desktopMode = false;

        // Restore from previous instance
        if (savedInstanceState != null) {
            mIncognito = savedInstanceState.getBoolean(IntentUtils.EXTRA_INCOGNITO, mIncognito);
            // The page the tab was on, not the one it was opened with.
            String savedUrl = savedInstanceState.getString(IntentUtils.EXTRA_URL, null);
            if (savedUrl != null && !savedUrl.isEmpty()) {
                url = savedUrl;
            }
            desktopMode = savedInstanceState.getBoolean(IntentUtils.EXTRA_DESKTOP_MODE, false);
            mThemeColor = savedInstanceState.getInt(STATE_KEY_THEME_COLOR, 0);
        }

        if (mIncognito) {
            autoCompleteTextView.setImeOptions(autoCompleteTextView.getImeOptions() |
                    EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }

        // Make sure prefs are set before loading them
        PreferenceManager.setDefaultValues(this, R.xml.settings, false);

        changeUiMode();
        // ON-FireLOS: with the address bar at the foot, a snackbar shows above it.
        mCoordinator.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (mAddressBarBottom && child instanceof Snackbar.SnackbarLayout) {
                    ViewGroup.MarginLayoutParams params =
                            (ViewGroup.MarginLayoutParams) child.getLayoutParams();
                    // Above the bar while it shows; hidden (fullscreen, picture in
                    // picture) it keeps its old height, and nothing is there.
                    params.bottomMargin = mAppBar.getVisibility() == View.VISIBLE
                            ? mAppBar.getHeight() : 0;
                    child.setLayoutParams(params);
                }
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });

        ImageView incognitoIcon = findViewById(R.id.incognito);
        incognitoIcon.setVisibility(mIncognito ? View.VISIBLE : View.GONE);

        setupMenu();

        mInstallButton = findViewById(R.id.install_webapp);
        mInstallButton.setOnClickListener(v -> onInstallButtonClicked());
        mReaderButton = findViewById(R.id.reader);
        mReaderButton.setOnClickListener(v -> toggleReader());
        mReadAloudButton = findViewById(R.id.read_aloud);
        mReadAloudButton.setOnClickListener(v -> toggleReadAloud());
        mReadAloudButton.setOnLongClickListener(v -> {
            ReadAloud.stop(this);
            return true;
        });
        registerReceiver(mWebAppPinnedReceiver, new IntentFilter(WebAppStore.ACTION_PINNED),
                IntentUtils.PERMISSION_INTERNAL, null);

        mUrlBarController = new UrlBarController(autoCompleteTextView,
                findViewById(R.id.secure));
        mUrlBarController.setOnFocusChangeListener((v, hasFocus) -> updateInstallButton());
        // Private tabs keep nothing, so there is nothing to show or change.
        if (!mIncognito) {
            mUrlBarController.setOnSiteInfo(this::showSiteInfo);
        }

        mWebView = findViewById(R.id.web_view);
        mWebView.init(this, mUrlBarController, mLoadingProgress, mIncognito);
        mWebView.getSettings().setMediaPlaybackRequiresUserGesture(
                !getIntent().getBooleanExtra(EXTRA_AUTOPLAY, false));

        mSwipeRefresh = findViewById(R.id.swipe_refresh);
        mSwipeRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.colorAccent));
        mSwipeRefresh.setOnChildScrollUpCallback((parent, child) -> mWebView.canPageScrollUp());
        mSwipeRefresh.setOnRefreshListener(() -> mWebView.reload());
        mWebView.setDesktopMode(desktopMode);
        if (takeHalted(url)) {
            final String halted = url;
            mWebView.loadUrl("about:blank");
            Snackbar.make(mCoordinator, R.string.renderer_halted, Snackbar.LENGTH_INDEFINITE)
                    .setAction(R.string.menu_reload, v -> mWebView.loadUrl(halted))
                    .show();
        } else {
            mWebView.loadUrl(url == null ? PrefsUtils.getHomePage(this) : url);
        }

        mHasThemeColorSupport = WebViewCompat.isThemeColorSupported(mWebView);

        mSearchController = new SearchBarController(mWebView,
                findViewById(R.id.search_menu_edit),
                findViewById(R.id.search_status),
                findViewById(R.id.search_menu_prev),
                findViewById(R.id.search_menu_next),
                findViewById(R.id.search_menu_cancel),
                this);

        applyThemeColor(mThemeColor);

        try {
            File httpCacheDir = new File(getCacheDir(), "suggestion_responses");
            long httpCacheSize = 1024 * 1024; // 1 MiB
            HttpResponseCache.install(httpCacheDir, httpCacheSize);
        } catch (IOException e) {
            Log.i(TAG, "HTTP response cache installation failed:" + e);
        }
    }

    // Forward: the system sends it for a swipe in from the right edge. Taken
    // before the views see it - the focused WebView swallowed it unused.
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_FORWARD && !mRendererGone) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && mWebView.canGoForward()) {
                mWebView.goForward();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void loadUrlHere(String url) {
        if (url != null && !mRendererGone) {
            mWebView.loadUrl(url);
        }
    }

    private boolean mRedirected;

    /**
     * The launcher icon goes back to the last tab, as in other browsers.
     * Every tab is a document of its own (documentLaunchMode="always"), so a
     * launcher start used to open yet another window on the home page each
     * time, and old ones piled up in Recents. A start with an address - a
     * link from another app, "New tab", a shortcut - still opens a new one.
     */
    /** ON-FireLOS: asks for a link to open in its installed web app (jelly-open-in-webapp.py). */
    public static final String EXTRA_PREFER_WEBAPP = "org.lineageos.jelly.extra.PREFER_WEBAPP";
    /** ON-FireLOS: media on this page may start without a touch (opened by the assistant). */
    public static final String EXTRA_AUTOPLAY = "org.lineageos.jelly.extra.AUTOPLAY";

    private boolean openInWebApp(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())
                || !intent.getBooleanExtra(EXTRA_PREFER_WEBAPP, false)) {
            return false;
        }
        final String url = intent.getDataString();
        final WebAppManifest app = WebAppStore.findInstalledForUrl(this, url);
        if (app == null) {
            return false;
        }
        // Finished first, as below: this window was never set up.
        finish();
        startActivity(WebAppStore.launchIntent(this, app, url)
                .putExtra(EXTRA_AUTOPLAY, intent.getBooleanExtra(EXTRA_AUTOPLAY, false))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }

    private boolean resumeLastTab(Intent intent) {
        if (!Intent.ACTION_MAIN.equals(intent.getAction())
                || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                || intent.getData() != null) {
            return false;
        }
        ActivityManager am = getSystemService(ActivityManager.class);
        // Most recent first.
        for (ActivityManager.AppTask task : am.getAppTasks()) {
            ActivityManager.RecentTaskInfo info;
            try {
                info = task.getTaskInfo();
            } catch (IllegalArgumentException e) {
                continue; // Removed meanwhile.
            }
            if (info.persistentId == getTaskId() || info.baseIntent == null
                    || info.baseIntent.getComponent() == null
                    || !getClass().getName().equals(
                            info.baseIntent.getComponent().getClassName())
                    // Private tabs stay where they are: the icon is not a way back in.
                    || info.baseIntent.getBooleanExtra(IntentUtils.EXTRA_INCOGNITO, false)) {
                continue;
            }
            // Finished first: an activity finished in onCreate goes straight to
            // onDestroy. Brought to the front first, the other task would
            // pause this one half set up.
            finishAndRemoveTask();
            task.moveToFront();
            return true;
        }
        return false;
    }

    @Override
    public boolean isShowingFullscreen() {
        return mCustomView != null;
    }

    @Override
    protected boolean isRendererGone() {
        return mRendererGone;
    }

    @Override
    protected void onPagePipChanged(boolean pip) {
        mAppBar.setVisibility(pip ? View.GONE : View.VISIBLE);
        mSwipeRefresh.setEnabled(!pip);
        if (pip) {
            // The page keeps a margin for the address bar; without it the
            // video gets the whole small window.
            CoordinatorLayout.LayoutParams params =
                    (CoordinatorLayout.LayoutParams) mWebViewContainer.getLayoutParams();
            params.setMargins(0, 0, 0, 0);
            mWebViewContainer.setLayoutParams(params);
        } else {
            changeUiMode();
        }
    }

    @Override
    protected void onStop() {
        if (stopVideoAfterPip()) {
            mWebView.onPause();
        }
        CookieManager.getInstance().flush();
        HttpResponseCache cache = HttpResponseCache.getInstalled();
        if (cache != null) {
            cache.flush();
        }
        super.onStop();
    }

    @Override
    public void onPause() {
        mResumed = false;
        try {
            unregisterReceiver(mNavBarReceiver);
        } catch (IllegalArgumentException ignored) {
            // Not registered: the window was never resumed.
        }
        if (!mRedirected && mWebView != null && !mRendererGone
                && !isInPictureInPictureMode()) {
            TabsActivity.remember(this, mWebView, mIncognito);
        }
        // Going into picture in picture pauses the activity - not the video.
        if (!mRedirected && !mRendererGone && !isInPictureInPictureMode()) {
            mWebView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!mRedirected && !mRendererGone) {
            maybeEnterPip(mWebView, mCustomView != null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // ON-FireLOS: the address bar was moved in Settings meanwhile.
        if (mWebView != null && mAddressBarBottom != PrefsUtils.getAddressBarBottom(this)) {
            changeUiMode();
            applyThemeColor(mThemeColor);
        }
        ReadAloud.setListener(mReadAloudListener);
        IntentFilter navBar = new IntentFilter(ACTION_SHOW_TABS);
        navBar.addAction(ACTION_NEW_TAB);
        registerReceiver(mNavBarReceiver, navBar, android.Manifest.permission.STATUS_BAR, null);
        if (mRedirected) {
            return;
        }
        mResumed = true;
        if (mRendererGone) {
            // Rebuilt only now that the tab is looked at again - not in the
            // background, where every tab would reload at once.
            recreate();
            return;
        }
        mWebView.onResume();
        // The app may have been removed from the home screen in the meantime.
        updateInstallButton();
        if (mWebView.hasPrivateProfile()) {
            // Its own cookie jar: normal tabs keep theirs untouched.
            PrivateProfile.cookies().setAcceptCookie(PrefsUtils.getCookie(this));
            CookieManager.getInstance().setAcceptCookie(PrefsUtils.getCookie(this));
        } else {
            CookieManager.getInstance()
                    .setAcceptCookie(!mWebView.isIncognito() && PrefsUtils.getCookie(this));
        }
        // A private tab always: its page must not show up as a thumbnail in
        // Recents or in screenshots, as in other browsers.
        if (PrefsUtils.getLookLock(this) || mIncognito) {
            getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    @Override
    protected void onDestroy() {
        if (mRedirected) {
            // Finished in onCreate: nothing was set up, nothing to undo.
            super.onDestroy();
            return;
        }
        unregisterReceiver(mWebAppPinnedReceiver);
        ReadAloud.clearListener(mReadAloudListener);
        if (mWebView != null) {
            mWebView.release(isFinishing());
        }
        if (mRendererGone && mIncognito && isFinishing()) {
            // Closed without being rebuilt: its private session ends here.
            PrivateProfile.abandonRebuild();
        }

        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (mSearchActive) {
            mSearchController.onCancel();
        } else if (mCustomView != null) {
            onHideCustomView();
        } else if (mWebView.canGoBack()) {
            mWebView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] results) {
        if (handleMediaPermissionResult(requestCode, results)) {
            return;
        }
        switch (requestCode) {
            case LOCATION_PERM_REQ:
                if (hasLocationPermission()) {
                    mWebView.reload();
                }
                break;
            case STORAGE_PERM_REQ:
                if (hasStoragePermission() && mWaitingDownloadUrl != null) {
                    downloadFileAsk(mWaitingDownloadUrl, null, null);
                } else {
                    if (shouldShowRequestPermissionRationale(
                            Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                        new AlertDialog.Builder(this)
                                .setTitle(R.string.permission_error_title)
                                .setMessage(R.string.permission_error_storage)
                                .setCancelable(false)
                                .setPositiveButton(getString(R.string.permission_error_ask_again),
                                        ((dialog, which) -> requestStoragePermission()))
                                .setNegativeButton(getString(R.string.dismiss),
                                        (((dialog, which) -> dialog.dismiss())))
                                .show();
                    } else {
                        Snackbar.make(mCoordinator, getString(R.string.permission_error_forever),
                                Snackbar.LENGTH_LONG).show();
                    }
                }
                break;
        }
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mRedirected) {
            return;
        }

        // Preserve webView status
        outState.putString(IntentUtils.EXTRA_URL, mRendererGone ? mLastUrl : mWebView.getUrl());
        outState.putBoolean(IntentUtils.EXTRA_INCOGNITO, mIncognito);
        outState.putBoolean(IntentUtils.EXTRA_DESKTOP_MODE, mWebView.isDesktopMode());
        outState.putInt(STATE_KEY_THEME_COLOR, mThemeColor);
    }

    private void setupMenu() {
        ImageButton menu = findViewById(R.id.search_menu);
        menu.setOnClickListener(v -> {
            boolean isDesktop = mWebView.isDesktopMode();
            ContextThemeWrapper wrapper = new ContextThemeWrapper(this,
                    R.style.AppTheme_PopupMenuOverlapAnchor);

            PopupMenu popupMenu = new PopupMenu(wrapper, menu, Gravity.NO_GRAVITY,
                    R.attr.actionOverflowMenuStyle, 0);
            popupMenu.inflate(R.menu.menu_main);

            // Same choice as the address bar button, for those who look here.
            MenuItem installApp = popupMenu.getMenu().findItem(R.id.menu_install_app);
            boolean appInstalled = mInstalledApp != null;
            // A private tab installs nothing and pins nothing: both would keep
            // the address on the home screen after the session is gone.
            installApp.setVisible(!mIncognito
                    && (appInstalled || mPageManifest != null || mPageFallback != null));
            popupMenu.getMenu().findItem(R.id.menu_shortcut).setVisible(!mIncognito);
            installApp.setTitle(appInstalled
                    ? R.string.webapp_open_button : R.string.webapp_install_button);
            installApp.setIcon(appInstalled
                    ? R.drawable.ic_open_in_app : R.drawable.ic_install_app);

            String host = mWebView.getUrl() != null ? Uri.parse(mWebView.getUrl()).getHost()
                    : null;
            // One way onto the home screen: the app where the site offers one. An app
            // made from the page (ON-FireLOS) stands beside the plain shortcut.
            popupMenu.getMenu().findItem(R.id.menu_shortcut)
                    .setVisible(!mIncognito && !appInstalled && mPageManifest == null);
            boolean inReader = Reader.isReaderUrl(mWebView.getUrl());
            MenuItem reader = popupMenu.getMenu().findItem(R.id.menu_reader);
            reader.setCheckable(true);
            reader.setChecked(inReader);
            if (ReadAloud.isActive()) {
                popupMenu.getMenu().findItem(R.id.menu_read_aloud)
                        .setTitle(R.string.read_aloud_stop);
            }
            // Ad blocking for the site now lives there, with its permissions.
            popupMenu.getMenu().findItem(R.id.menu_site_settings)
                    .setVisible(!mIncognito && host != null);
            MenuCompat.setGroupDividerEnabled(popupMenu.getMenu(), true);
            popupMenu.getMenu().findItem(R.id.menu_dark_pages)
                    .setChecked(PrefsUtils.getDarkPages(this));

            MenuItem desktopMode = popupMenu.getMenu().findItem(R.id.desktop_mode);
            desktopMode.setTitle(getString(isDesktop ?
                    R.string.menu_mobile_mode : R.string.menu_desktop_mode));
            desktopMode.setIcon(ContextCompat.getDrawable(this, isDesktop ?
                    R.drawable.ic_mobile : R.drawable.ic_desktop));

            popupMenu.setOnMenuItemClickListener(item -> {
                switch (item.getItemId()) {
                    case R.id.menu_new:
                        TabUtils.openInNewTab(this, null, false);
                        break;
                    case R.id.menu_incognito:
                        TabUtils.openInNewTab(this, null, true);
                        break;
                    case R.id.menu_reload:
                        mWebView.reload();
                        break;
                    case R.id.menu_add_favorite:
                        setAsFavorite(mWebView.getTitle(), mWebView.getUrl());
                        break;
                    case R.id.menu_share:
                        // Delay a bit to allow popup menu hide animation to play
                        new Handler().postDelayed(() -> shareUrl(mWebView.getUrl()), 300);
                        break;
                    case R.id.menu_search:
                        // Run the search setup
                        showSearch();
                        break;
                    case R.id.menu_favorite:
                        startActivity(new Intent(this, FavoriteActivity.class));
                        break;
                    case R.id.menu_history:
                        startActivity(new Intent(this, HistoryActivity.class));
                        break;
                    case R.id.menu_shortcut:
                        addShortcut();
                        break;
                    case R.id.menu_settings:
                        startActivity(new Intent(this, SettingsActivity.class));
                        break;
                    case R.id.menu_install_app:
                        onInstallButtonClicked();
                        break;
                    case R.id.menu_dark_pages:
                        PrefsUtils.setDarkPages(this, !item.isChecked());
                        mWebView.applyDarkMode();
                        // prefers-color-scheme is read when the page loads.
                        mWebView.reload();
                        break;
                    case R.id.menu_tabs:
                        showTabs();
                        break;
                    case R.id.menu_reader:
                        toggleReader();
                        break;
                    case R.id.menu_read_aloud:
                        if (ReadAloud.isActive()) {
                            ReadAloud.stop(this);
                        } else {
                            toggleReadAloud();
                        }
                        break;
                    case R.id.menu_site_settings:
                        showSiteInfo();
                        break;
                    case R.id.menu_downloads:
                        try {
                            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (RuntimeException e) {
                            Log.w(TAG, "No downloads app: " + e);
                        }
                        break;
                    case R.id.desktop_mode:
                        mWebView.setDesktopMode(!isDesktop);
                        desktopMode.setTitle(getString(isDesktop ?
                                R.string.menu_desktop_mode : R.string.menu_mobile_mode));
                        desktopMode.setIcon(ContextCompat.getDrawable(this, isDesktop ?
                                R.drawable.ic_desktop : R.drawable.ic_mobile));
                        break;
                }
                return true;
            });

            // Fuck you, lint
            //noinspection RestrictedApi
            MenuPopupHelper helper = new MenuPopupHelper(wrapper,
                    (MenuBuilder) popupMenu.getMenu(), menu);
            //noinspection RestrictedApi
            helper.setForceShowIcon(true);
            //noinspection RestrictedApi
            helper.show();
        });
    }

    private void showSearch() {
        mToolbarSearchBar.setVisibility(View.GONE);
        findViewById(R.id.toolbar_search_page).setVisibility(View.VISIBLE);
        mSearchController.onShow();
        mSearchActive = true;
        updateInstallButton();
    }

    @Override
    public void onCancelSearch() {
        findViewById(R.id.toolbar_search_page).setVisibility(View.GONE);
        mToolbarSearchBar.setVisibility(View.VISIBLE);
        mSearchActive = false;
        updateInstallButton();
    }

    private void shareUrl(String url) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.putExtra(Intent.EXTRA_TEXT, url);

        if (PrefsUtils.getAdvancedShare(this) && url.equals(mWebView.getUrl())) {
            try {
                File file = new File(getCacheDir(),
                        String.valueOf(System.currentTimeMillis()) + ".png");
                FileOutputStream out = new FileOutputStream(file);
                Bitmap bm = mWebView.getSnap();
                if (bm == null) {
                    out.close();
                    return;
                }
                bm.compress(Bitmap.CompressFormat.PNG, 70, out);
                out.flush();
                out.close();
                intent.putExtra(Intent.EXTRA_STREAM,
                        FileProvider.getUriForFile(this, PROVIDER, file));
                intent.setType("image/png");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (IOException e) {
                Log.e(TAG, e.getMessage());
            }
        } else {
            intent.setType("text/plain");
        }

        startActivity(Intent.createChooser(intent, getString(R.string.share_title)));
    }

    private void setAsFavorite(String title, String url) {
        boolean hasValidIcon = mUrlIcon != null && !mUrlIcon.isRecycled();
        int color = hasValidIcon ? UiUtils.getColor(mUrlIcon, false) : Color.TRANSPARENT;
        if (color == Color.TRANSPARENT) {
            color = ContextCompat.getColor(this, R.color.colorAccent);
        }
        new SetAsFavoriteTask(getContentResolver(), title, url, color, mCoordinator).execute();
    }

    public void downloadFileAsk(String url, String contentDisposition, String mimeType) {
        String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);

        if (!hasStoragePermission()) {
            mWaitingDownloadUrl = url;
            requestStoragePermission();
            return;
        }
        mWaitingDownloadUrl = null;

        new AlertDialog.Builder(this)
                .setTitle(R.string.download_title)
                .setMessage(getString(R.string.download_message, fileName))
                .setPositiveButton(getString(R.string.download_positive),
                        (dialog, which) -> fetchFile(url, fileName, mimeType))
                .setNegativeButton(getString(R.string.dismiss),
                        ((dialog, which) -> dialog.dismiss()))
                .show();
    }

    private void fetchFile(String url, String fileName, String mimeType) {
        DownloadManager.Request request;

        try {
            request = new DownloadManager.Request(Uri.parse(url));
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Cannot download non http or https scheme");
            return;
        }

        // DownloadManager fetches on its own, without the page's session.
        // Without these, anything behind a login comes back as the login page.
        // A private tab hands over its own session, never the normal one.
        CookieManager jar = mWebView.hasPrivateProfile() ? PrivateProfile.cookies()
                : mIncognito ? null : CookieManager.getInstance();
        String cookies = jar != null ? jar.getCookie(url) : null;
        if (cookies != null) {
            request.addRequestHeader("Cookie", cookies);
        }
        request.addRequestHeader("User-Agent", mWebView.getUserAgent());
        String referer = mWebView.getUrl();
        if (referer != null && referer.startsWith("https")) {
            request.addRequestHeader("Referer", referer);
        }

        // Let this downloaded file be scanned by MediaScanner - so that it can
        // show up in Gallery app, for example.
        request.allowScanningByMediaScanner();
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
        // The server's type first; guessing from the URL only as a fallback.
        if (TextUtils.isEmpty(mimeType)) {
            mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    MimeTypeMap.getFileExtensionFromUrl(url));
        }
        request.setMimeType(mimeType);
        getSystemService(DownloadManager.class).enqueue(request);
    }

    private void showSiteInfo() {
        String url = mWebView.getUrl();
        Uri uri = url != null ? Uri.parse(url) : null;
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            return;
        }
        String origin = uri.getScheme() + "://" + uri.getHost()
                + (uri.getPort() != -1 ? ":" + uri.getPort() : "");
        SiteSheet.show(this, origin, mUrlBarController.hasCertificate()
                ? () -> mUrlBarController.showCertificate(this) : null, () -> {
            mWebView.updateContentBlocking();
            mWebView.reload();
        });
    }

    public void showSheetMenu(String url, boolean shouldAllowDownload) {
        final BottomSheetDialog sheet = new BottomSheetDialog(this);

        View view = getLayoutInflater().inflate(R.layout.sheet_actions, new LinearLayout(this));
        int bar = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (bar != 0) {
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(),
                    view.getPaddingBottom() + getResources().getDimensionPixelSize(bar));
        }
        View tabLayout = view.findViewById(R.id.sheet_new_tab);
        View shareLayout = view.findViewById(R.id.sheet_share);
        View favouriteLayout = view.findViewById(R.id.sheet_favourite);
        View downloadLayout = view.findViewById(R.id.sheet_download);

        tabLayout.setOnClickListener(v -> {
            TabUtils.openInNewTab(this, url, mIncognito);
            sheet.dismiss();
        });
        shareLayout.setOnClickListener(v -> {
            shareUrl(url);
            sheet.dismiss();
        });
        favouriteLayout.setOnClickListener(v -> {
            setAsFavorite(url, url);
            sheet.dismiss();
        });
        if (shouldAllowDownload) {
            downloadLayout.setOnClickListener(v -> {
                downloadFileAsk(url, null, null);
                sheet.dismiss();
            });
            downloadLayout.setVisibility(View.VISIBLE);
        }
        sheet.setContentView(view);
        sheet.show();
    }

    private void requestStoragePermission() {
        String[] permissionArray = new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE};
        requestPermissions(permissionArray, STORAGE_PERM_REQ);
    }

    private boolean hasStoragePermission() {
        int result = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        return result == PackageManager.PERMISSION_GRANTED;
    }

    public void requestLocationPermission() {
        String[] permissionArray = new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        requestPermissions(permissionArray, LOCATION_PERM_REQ);
    }

    public boolean hasLocationPermission() {
        int result = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION);
        return result == PackageManager.PERMISSION_GRANTED;
    }

    public void onThemeColorSet(int color) {
        if (mHasThemeColorSupport) {
            applyThemeColor(color);
        }
    }

    public void onFaviconLoaded(Bitmap favicon) {
        if (favicon == null || favicon.isRecycled()) {
            return;
        }

        mUrlIcon = favicon.copy(favicon.getConfig(), true);
        if (!mHasThemeColorSupport) {
            applyThemeColor(UiUtils.getColor(favicon, mWebView.isIncognito()));
        }

        if (!favicon.isRecycled()) {
            favicon.recycle();
        }
    }

    private void applyThemeColor(int color) {
        boolean hasValidColor = color != Color.TRANSPARENT;
        mThemeColor = color;
        color = getThemeColorWithFallback();

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            ColorDrawable newDrawable = new ColorDrawable(color);
            if (mLastActionBarDrawable != null) {
                final Drawable[] layers = new Drawable[] { mLastActionBarDrawable, newDrawable };
                final TransitionDrawable transition = new TransitionDrawable(layers);
                transition.setCrossFadeEnabled(true);
                transition.startTransition(200);
                actionBar.setBackgroundDrawable(transition);
            } else {
                actionBar.setBackgroundDrawable(newDrawable);
            }
            mLastActionBarDrawable = newDrawable;
        }

        int progressColor = hasValidColor
                ? UiUtils.isColorLight(color) ? Color.BLACK : Color.WHITE
                : ContextCompat.getColor(this, R.color.colorAccent);
        mLoadingProgress.setProgressTintList(ColorStateList.valueOf(progressColor));
        mLoadingProgress.postInvalidate();

        // ON-FireLOS: the status and the navigation bar take the page's colour.
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);

        int flags = getWindow().getDecorView().getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (UiUtils.isColorLight(color)) {
            flags |= light;
        } else {
            flags &= ~light;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);

        // Recents only takes an opaque color (or none): a translucent one throws.
        setTaskDescription(new ActivityManager.TaskDescription(
                mWebView != null ? mWebView.getTitle() : null, mUrlIcon,
                color == 0 ? 0 : color | 0xFF000000));
    }

    private void resetSystemUIColor() {
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);

        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
    }

    private int getThemeColorWithFallback() {
        if (mThemeColor != Color.TRANSPARENT) {
            return mThemeColor;
        }
        return ContextCompat.getColor(this,
                mWebView.isIncognito() ? R.color.colorIncognito : R.color.colorPrimary);
    }

    @Override
    public void onShowCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        if (mCustomView != null) {
            callback.onCustomViewHidden();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mCustomView = view;
        mFullScreenCallback = callback;
        setImmersiveMode(true);
        mCustomView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
        addContentView(mCustomView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mAppBar.setVisibility(View.GONE);
        mWebViewContainer.setVisibility(View.GONE);
        prepareVideoPip(mWebView);
    }

    @Override
    public void onHideCustomView() {
        if (mCustomView == null) {
            return;
        }
        unlockPageOrientation();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setImmersiveMode(false);
        mAppBar.setVisibility(View.VISIBLE);
        mWebViewContainer.setVisibility(View.VISIBLE);
        ViewGroup viewGroup = (ViewGroup) mCustomView.getParent();
        viewGroup.removeView(mCustomView);
        mFullScreenCallback.onCustomViewHidden();
        mFullScreenCallback = null;
        mCustomView = null;
    }

    private void addShortcut() {
        if (mIncognito) {
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setData(Uri.parse(mWebView.getUrl()));
        intent.setAction(Intent.ACTION_MAIN);

        Icon launcherIcon;

        if (mUrlIcon != null) {
            launcherIcon = Icon.createWithBitmap(
                    UiUtils.getShortcutIcon(mUrlIcon, getThemeColorWithFallback()));
        } else {
            launcherIcon = Icon.createWithResource(this, R.mipmap.ic_launcher);
        }

        String title = mWebView.getTitle();
        ShortcutInfo shortcutInfo = new ShortcutInfo.Builder(this, title)
                .setShortLabel(title)
                .setIcon(launcherIcon)
                .setIntent(intent)
                .build();

        getSystemService(ShortcutManager.class).requestPinShortcut(shortcutInfo, null);
    }

    @Override
    public void onRendererGone(WebViewExt view, boolean crashed) {
        if (mRendererGone) {
            return;
        }
        Log.w(TAG, "Renderer gone (" + (crashed ? "crashed" : "killed for memory")
                + ")");
        mRendererGone = true;
        // Still readable: the page as the user last saw it, also after
        // in-page navigation that started no new load.
        String now = view.getUrl();
        if (now != null) {
            mLastUrl = now;
        }
        if (mResumed) {
            noteRendererGone(mLastUrl);
        }
        // The dead WebView may only be destroyed, nothing else.
        view.release(false);
        if (mResumed) {
            recreate();
        }
    }

    @Override
    public void onPageStartedLoading(String url) {
        mLastUrl = url;
        // A new document: whatever was found for the last one no longer applies,
        // unless we are still inside the same app.
        if (mPageManifest != null && !mPageManifest.isInScope(url)) {
            mPageManifest = null;
        }
        mPageFallback = null;
        mReaderable = false;
        updateInstallButton();
    }

    @Override
    public void onPageFinishedLoading(String url) {
        mLastUrl = url;
        mSwipeRefresh.setRefreshing(false);
        mWebView.injectPullToRefreshGuard();
        mWebView.injectVideoWatch();
        Reader.check(this, mWebView, article -> {
            if (!isDestroyed() && !mRendererGone) {
                mReaderable = article;
                updateReaderButtons();
            }
        });
        if (mIncognito) {
            return;
        }
        final String pageUrl = mWebView.getUrl();
        WebAppDetector.detect(mWebView, mWebView.getUserAgent(), manifest -> {
            if (isDestroyed() || mRendererGone) {
                return;
            }
            // The answer can take seconds. If the user has moved on to another
            // site meanwhile, it is about a page no longer shown: the install
            // button must not offer the previous site's app.
            String now = mWebView.getUrl();
            if (!TextUtils.equals(pageUrl, now)
                    && (manifest == null || !manifest.isInScope(now))) {
                return;
            }
            mPageManifest = manifest != null && manifest.isInstallable() ? manifest : null;
            updateInstallButton();
            // ON-FireLOS: without one, the menu still offers an app made from the page.
            mPageFallback = null;
            if (mPageManifest == null) {
                WebAppDetector.fromPage(mWebView, fallback -> {
                    if (!isDestroyed() && !mRendererGone
                            && TextUtils.equals(pageUrl, mWebView.getUrl())) {
                        mPageFallback = fallback != null && fallback.isInstallable()
                                ? fallback : null;
                    }
                });
            }
        });
    }

    // ON-FireLOS: the navigation bar's tab button (SystemUI's NavBarAppAction).
    // Registered only while this window is in front.
    private static final String ACTION_SHOW_TABS = "org.lineageos.jelly.action.SHOW_TABS";
    private static final String ACTION_NEW_TAB = "org.lineageos.jelly.action.NEW_TAB";
    private final BroadcastReceiver mNavBarReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ACTION_SHOW_TABS.equals(intent.getAction())) {
                showTabs();
            } else if (ACTION_NEW_TAB.equals(intent.getAction())) {
                TabUtils.openInNewTab(MainActivity.this, null, false);
            }
        }
    };

    private void showTabs() {
        if (!mRendererGone) {
            TabsActivity.remember(this, mWebView, mIncognito);
        }
        startActivity(new Intent(this, TabsActivity.class)
                .putExtra(TabsActivity.EXTRA_CURRENT, getTaskId()));
    }

    private void updateReaderButtons() {
        if (mReaderButton == null || mRendererGone || isDestroyed()) {
            return;
        }
        boolean editing = mUrlBarController.hasFocus() || mSearchActive;
        boolean inReader = Reader.isReaderUrl(mWebView.getUrl());
        boolean reading = ReadAloud.isActive();
        mReaderButton.setVisibility(!editing && (mReaderable || inReader)
                ? View.VISIBLE : View.GONE);
        mReaderButton.setAlpha(inReader ? 1f : 0.75f);
        mReadAloudButton.setVisibility(!editing && (mReaderable || inReader || reading)
                ? View.VISIBLE : View.GONE);
        mReadAloudButton.setImageResource(reading && !ReadAloud.isPaused()
                ? R.drawable.ic_read_aloud_pause : R.drawable.ic_read_aloud);
    }

    private void toggleReader() {
        if (Reader.isReaderUrl(mWebView.getUrl())) {
            if (mWebView.canGoBack()) {
                mWebView.goBack();
            }
            return;
        }
        Reader.extract(this, mWebView, article -> {
            if (article == null) {
                Toast.makeText(this, R.string.reader_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            Reader.show(mWebView, article);
        });
    }

    private void toggleReadAloud() {
        if (ReadAloud.isActive()) {
            ReadAloud.toggle(this);
            return;
        }
        Reader.extract(this, mWebView, article -> {
            if (article == null) {
                Toast.makeText(this, R.string.reader_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            ReadAloud.start(this, article, getTaskId());
        });
    }

    private void updateInstallButton() {
        if (mRendererGone) {
            return;
        }
        updateReaderButtons();
        String url = mWebView != null ? mWebView.getUrl() : null;
        mInstalledApp = null;
        if (mPageManifest != null && WebAppStore.isInstalled(this, mPageManifest)) {
            mInstalledApp = WebAppStore.get(this, mPageManifest.getKey());
        } else if (!mIncognito && url != null) {
            mInstalledApp = WebAppStore.findInstalledForUrl(this, url);
        }

        int state = mIncognito ? INSTALL_NONE
                : mInstalledApp != null ? INSTALL_OPEN
                : mPageManifest != null ? INSTALL_AVAILABLE : INSTALL_NONE;
        if (mUrlBarController.hasFocus() || mSearchActive) {
            // The address is being edited - the button would only take room.
            mInstallButton.animate().cancel();
            mInstallButton.setVisibility(View.GONE);
            mInstallState = INSTALL_NONE;
            return;
        }
        if (state == mInstallState) {
            return;
        }
        mInstallState = state;
        if (state == INSTALL_NONE) {
            hideInstallButton();
            return;
        }
        mInstallButton.setImageResource(state == INSTALL_OPEN
                ? R.drawable.ic_open_in_app : R.drawable.ic_install_app);
        mInstallButton.setContentDescription(getString(state == INSTALL_OPEN
                ? R.string.webapp_open_button : R.string.webapp_install_button));
        showInstallButton();
    }

    /** Pops in with a slight overshoot, then pulses once to draw the eye. */
    private void showInstallButton() {
        mInstallButton.animate().cancel();
        mInstallButton.setScaleX(0f);
        mInstallButton.setScaleY(0f);
        mInstallButton.setAlpha(0f);
        mInstallButton.setVisibility(View.VISIBLE);
        mInstallButton.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(150)
                .setDuration(350)
                .setInterpolator(new OvershootInterpolator(2.5f))
                .withEndAction(() -> mInstallButton.animate()
                        .scaleX(1.18f).scaleY(1.18f)
                        .setStartDelay(250)
                        .setDuration(140)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> mInstallButton.animate()
                                .scaleX(1f).scaleY(1f)
                                .setStartDelay(0)
                                .setDuration(180)
                                .setInterpolator(new AccelerateDecelerateInterpolator())
                                .start())
                        .start())
                .start();
    }

    private void hideInstallButton() {
        if (mInstallButton.getVisibility() != View.VISIBLE) {
            return;
        }
        mInstallButton.animate().cancel();
        mInstallButton.animate()
                .scaleX(0.5f).scaleY(0.5f).alpha(0f)
                .setStartDelay(0)
                .setDuration(120)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> mInstallButton.setVisibility(View.GONE))
                .start();
    }

    private void onInstallButtonClicked() {
        if (mIncognito) {
            return;
        }
        if (mInstalledApp != null) {
            startActivity(WebAppStore.launchIntent(this, mInstalledApp, mWebView.getUrl()));
        } else if (mPageManifest != null) {
            showInstallDialog(mPageManifest);
        } else if (mPageFallback != null) {
            // Read the page again now: a single-page site fills in its title and icons late,
            // and a fresh app gets its icons fresh.
            final WebAppManifest known = mPageFallback;
            WebAppDetector.fromPage(mWebView, fresh -> {
                if (!isDestroyed() && !mRendererGone) {
                    showInstallDialog(fresh != null && fresh.isInstallable() ? fresh : known);
                }
            });
        }
    }

    private void showInstallDialog(WebAppManifest manifest) {
        View view = getLayoutInflater().inflate(R.layout.dialog_install_webapp,
                new LinearLayout(this), false);
        ImageView iconView = view.findViewById(R.id.webapp_icon);
        TextView nameView = view.findViewById(R.id.webapp_name);
        TextView hostView = view.findViewById(R.id.webapp_host);
        nameView.setText(manifest.getTitle());
        hostView.setText(Uri.parse(manifest.startUrl).getHost());
        if (mUrlIcon != null && !mUrlIcon.isRecycled()) {
            iconView.setImageBitmap(mUrlIcon);
        } else {
            iconView.setImageResource(R.mipmap.ic_launcher);
        }

        final WebAppDetector.IconResult[] icon = new WebAppDetector.IconResult[1];
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.webapp_install_title)
                .setView(view)
                .setPositiveButton(R.string.webapp_install_positive,
                        (d, which) -> installWebApp(manifest, icon[0]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        // The real icon arrives while the user reads the dialog. Installing
        // waits for it: the icon taken stays on the home screen for good.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        WebAppDetector.loadIcon(manifest, mWebView.getUserAgent(), result -> {
            icon[0] = result;
            if (result != null) {
                iconView.setImageBitmap(result.bitmap);
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
        });
    }

    private void installWebApp(WebAppManifest manifest, WebAppDetector.IconResult icon) {
        Bitmap bitmap = icon != null ? icon.bitmap
                : mUrlIcon != null && !mUrlIcon.isRecycled() ? mUrlIcon : null;
        boolean maskable = icon != null && icon.maskable;
        manifest.iconMaskable = maskable;
        // Stored before asking: whether it counts as installed is decided by the
        // launcher's pinned shortcuts, not by this record.
        WebAppStore.save(this, manifest, bitmap);
        mPendingInstallKey = manifest.getKey();
        if (!WebAppStore.requestPin(this, manifest, bitmap, maskable)) {
            mPendingInstallKey = null;
            Snackbar.make(mCoordinator, getString(R.string.webapp_install_unsupported),
                    Snackbar.LENGTH_LONG).show();
        }
    }

    private void setImmersiveMode(boolean enable) {
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        int immersiveModeFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        if (enable) {
            flags |= immersiveModeFlags;
        } else {
            flags &= ~immersiveModeFlags;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        setImmersiveMode(hasFocus && mCustomView != null);
    }

    // ON-FireLOS: the address bar at the top, or at the foot (Settings, "Address bar at the
    // bottom", in place of reach mode) with its loading line on its upper edge.
    private void changeUiMode() {
        mAddressBarBottom = PrefsUtils.getAddressBarBottom(this);
        CoordinatorLayout.LayoutParams appBarParams =
                (CoordinatorLayout.LayoutParams) mAppBar.getLayoutParams();
        CoordinatorLayout.LayoutParams containerParams =
                (CoordinatorLayout.LayoutParams) mWebViewContainer.getLayoutParams();
        RelativeLayout.LayoutParams progressParams =
                (RelativeLayout.LayoutParams) mLoadingProgress.getLayoutParams();
        RelativeLayout.LayoutParams searchBarParams =
                (RelativeLayout.LayoutParams) mToolbarSearchBar.getLayoutParams();

        int margin = (int) UiUtils.getDimenAttr(this, R.style.AppTheme,
                android.R.attr.actionBarSize);

        if (mAddressBarBottom) {
            appBarParams.gravity = Gravity.BOTTOM;
            containerParams.setMargins(0, 0, 0, margin);
            progressParams.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            progressParams.addRule(RelativeLayout.ALIGN_PARENT_TOP, RelativeLayout.TRUE);
            searchBarParams.removeRule(RelativeLayout.ABOVE);
            searchBarParams.addRule(RelativeLayout.BELOW, R.id.load_progress);
        } else {
            appBarParams.gravity = Gravity.TOP;
            containerParams.setMargins(0, margin, 0, 0);
            progressParams.removeRule(RelativeLayout.ALIGN_PARENT_TOP);
            progressParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM, RelativeLayout.TRUE);
            searchBarParams.removeRule(RelativeLayout.BELOW);
            searchBarParams.addRule(RelativeLayout.ABOVE, R.id.load_progress);
        }

        mAppBar.setLayoutParams(appBarParams);
        mAppBar.invalidate();
        mWebViewContainer.setLayoutParams(containerParams);
        mWebViewContainer.invalidate();
        mLoadingProgress.setLayoutParams(progressParams);
        mLoadingProgress.invalidate();
        mToolbarSearchBar.setLayoutParams(searchBarParams);
        mToolbarSearchBar.invalidate();

        resetSystemUIColor();

        if (mThemeColor != 0) {
            applyThemeColor(mThemeColor);
        }
    }

    private static class SetAsFavoriteTask extends AsyncTask<Void, Void, Boolean> {
        private ContentResolver contentResolver;
        private final String title;
        private final String url;
        private final int color;
        private final WeakReference<View> parentView;

        SetAsFavoriteTask(ContentResolver contentResolver, String title, String url,
                          int color, View parentView) {
            this.contentResolver = contentResolver;
            this.title = title;
            this.url = url;
            this.color = color;
            this.parentView = new WeakReference<>(parentView);
        }

        @Override
        protected Boolean doInBackground(Void... params) {
            FavoriteProvider.addOrUpdateItem(contentResolver, title, url, color);
            return true;
        }

        @Override
        protected void onPostExecute(Boolean aBoolean) {
            View view = parentView.get();
            if (view != null) {
                Snackbar.make(view, view.getContext().getString(R.string.favorite_added),
                        Snackbar.LENGTH_LONG).show();
            }
        }
    }
}
