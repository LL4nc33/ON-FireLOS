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
package org.lineageos.jelly.webview;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import androidx.collection.ArrayMap;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;

import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.ProgressBar;

import org.lineageos.jelly.control.Tabs;
import org.lineageos.jelly.ui.UrlBarController;
import org.lineageos.jelly.utils.PrefsUtils;
import org.lineageos.jelly.utils.UrlUtils;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class WebViewExt extends WebView {

    private static final String TAG = "WebViewExt";

    private static final String DESKTOP_DEVICE = "X11; Linux x86_64";
    private static final String DESKTOP_USER_AGENT_FALLBACK =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/37.0.2049.0 Safari/537.36";

    private WebViewExtActivity mActivity;

    private String mMobileUserAgent;
    private String mDesktopUserAgent;

    private boolean mIncognito;
    private boolean mDesktopMode;
    private String mLastLoadedUrl;
    private String mWebAppScope;

    private final Map<String, String> mRequestHeaders = new ArrayMap<>();
    private static final String HEADER_DNT = "DNT";

    public WebViewExt(Context context) {
        super(context);
    }

    public WebViewExt(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WebViewExt(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    @Override
    public void loadUrl(String url) {
        mLastLoadedUrl = url;
        followUrl(url);
    }

    void followUrl(String url) {
        String fixedUrl = UrlUtils.smartUrlFilter(url);
        if (fixedUrl != null) {
            super.loadUrl(fixedUrl, mRequestHeaders);
            return;
        }

        String templateUri = PrefsUtils.getSearchEngine(getContext());
        fixedUrl = UrlUtils.getFormattedUri(templateUri, url);
        if (fixedUrl != null) {
            super.loadUrl(fixedUrl, mRequestHeaders);
        }
    }

    public String getLastLoadedUrl() {
        return mLastLoadedUrl;
    }

    private static boolean sDebugChecked;

    /**
     * Remote DevTools (chrome://inspect over adb) only on explicit request:
     * {@code adb root}, then {@code adb shell setprop persist.jelly.devtools 1},
     * then restart Jelly. Off by default. Setting it needs adb root, which can
     * read the pages anyway, so the switch opens nothing new.
     *
     * <p>Note: WebView itself (seen with 138) keeps DevTools on for every app on
     * eng/userdebug builds and ignores the false below; the socket only accepts
     * adb (shell/root) and the app itself. On a user build this gate decides.
     */
    private static void enableDebuggingOnRequest() {
        if (sDebugChecked) {
            return;
        }
        sDebugChecked = true;
        String devtools = "0";
        try {
            devtools = (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class)
                    .invoke(null, "persist.jelly.devtools", "0");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Cannot read persist.jelly.devtools: " + e.getClass().getSimpleName());
        }
        // Explicit false: off unless asked for (where WebView lets the app decide).
        WebView.setWebContentsDebuggingEnabled("1".equals(devtools));
    }

    private void setup() {
        enableDebuggingOnRequest();
        // The context, not mActivity: the hidden tab (initBackground) has no activity.
        getSettings().setJavaScriptEnabled(PrefsUtils.getJavascript(getContext()));
        getSettings().setJavaScriptCanOpenWindowsAutomatically(
                PrefsUtils.getJavascript(getContext()));
        getSettings().setGeolocationEnabled(PrefsUtils.getLocation(getContext()));
        getSettings().setSupportMultipleWindows(true);
        getSettings().setBuiltInZoomControls(true);
        getSettings().setDisplayZoomControls(false);
        // A browser has no business letting pages near file:// or content://.
        // Both default to on for apps targeting API 28.
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);

        // AppCache is gone from Chromium since 2021; the calls did nothing.
        // In its own profile a private tab may store like any other - it is all
        // deleted with the profile. Only without one does storage stay off.
        boolean storage = !mIncognito || mPrivateProfile;
        getSettings().setDatabaseEnabled(storage);
        getSettings().setDomStorageEnabled(storage);
        applyDarkMode();

        // 2 GB of RAM: the renderer of the visible page is important, but once
        // the browser is in the background the system may reclaim it first
        // rather than an app the user is looking at. The activity then reloads
        // the page when it comes back (onRendererGone).
        setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, true);

        setOnLongClickListener(new OnLongClickListener() {
            boolean shouldAllowDownload;

            @Override
            public boolean onLongClick(View v) {
                if (mActivity == null) {
                    return false;
                }
                HitTestResult result = getHitTestResult();
                switch (result.getType()) {
                    case HitTestResult.IMAGE_TYPE:
                    case HitTestResult.SRC_IMAGE_ANCHOR_TYPE:
                        shouldAllowDownload = true;
                    case HitTestResult.SRC_ANCHOR_TYPE:
                        mActivity.showSheetMenu(result.getExtra(), shouldAllowDownload);
                        shouldAllowDownload = false;
                        return true;
                }
                return false;
            }
        });

        setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            // DownloadManager cannot fetch what exists only inside the page.
            if (mWebApis != null && (url.startsWith("blob:") || url.startsWith("data:"))) {
                mWebApis.saveUrl(url);
                return;
            }
            // The hidden tab has nobody to ask; it downloads nothing.
            if (mActivity != null) {
                mActivity.downloadFileAsk(url, contentDisposition, mimeType);
            }
        });

        // Mobile: Remove "wv" from the WebView's user agent. Some websites don't work
        // properly if the browser reports itself as a simple WebView.
        // Desktop: Generate the desktop user agent starting from the mobile one so that
        // we always report the current engine version.
        Pattern pattern = Pattern.compile("([^)]+ \\()([^)]+)(\\) .*)");
        Matcher matcher = pattern.matcher(getSettings().getUserAgentString());
        if (matcher.matches()) {
            String mobileDevice = matcher.group(2).replace("; wv", "");
            mMobileUserAgent = matcher.group(1) + mobileDevice + matcher.group(3);
            mDesktopUserAgent = matcher.group(1) + DESKTOP_DEVICE + matcher.group(3)
                    .replace(" Mobile ", " ");
            getSettings().setUserAgentString(mMobileUserAgent);
        } else {
            Log.e(TAG, "Couldn't parse the user agent");
            mMobileUserAgent = getSettings().getUserAgentString();
            mDesktopUserAgent = DESKTOP_USER_AGENT_FALLBACK;
        }

        if (PrefsUtils.getDoNotTrack(getContext())) {
            mRequestHeaders.put(HEADER_DNT, "1");
        }

        mScriptlets = new Scriptlets(this);
        mScriptlets.update();
        // Both answer to the window; the hidden tab has none.
        if (!mBackground) {
            installBridge();
            installOrientationLock();
        }
    }

    /**
     * One channel for what the injected scripts report: the playing video,
     * inner scrolling for pull-to-refresh, orientation requests.
     *
     * It used to be three @JavascriptInterface objects. Those are injected into
     * every frame, ad iframes included, and cannot tell who called: any frame
     * could fake a playing video, switch off pull-to-refresh, or lock the
     * screen - and lock(null) crashed the browser. A web message listener
     * reports the sending frame and runs on the UI thread. Page state is taken
     * from the main frame only; orientation only while the browser itself
     * shows something fullscreen, which no frame can bring about unasked.
     */
    private WebApis mWebApis;

    private void installBridge() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            return;
        }
        WebViewCompat.addWebMessageListener(this, "JellyBridge", Collections.singleton("*"),
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    String m = message.getData();
                    if (m == null) {
                        return;
                    }
                    if (m.startsWith("{")) {
                        if (mWebApis != null) {
                            mWebApis.handle(m, sourceOrigin, isMainFrame, replyProxy);
                        }
                        return;
                    }
                    if (m.startsWith("orient:")) {
                        if (!mActivity.isShowingFullscreen()) {
                            return;
                        }
                        if (m.equals("orient:unlock")) {
                            mActivity.unlockPageOrientation();
                        } else if (m.startsWith("orient:lock:")) {
                            mActivity.lockPageOrientation(m.substring(12));
                        }
                    } else if (isMainFrame && m.startsWith("ptr:")) {
                        mInnerScrolled = m.equals("ptr:1");
                    } else if (isMainFrame && m.startsWith("video:")) {
                        mPlayingVideo = m.substring(6);
                    }
                });
        mWebApis = new WebApis(mActivity, this, mIncognito);
        mWebApis.install();
        mWebApis.updateEffects();
    }

    /**
     * screen.orientation.lock() for fullscreen video. The WebView of Android 9
     * has no delegate for it and rejects every call with NotSupportedError, so
     * players that turn the screen for fullscreen fail or complain. A script
     * that runs before the page's own code puts lock() and unlock() back and
     * forwards them to the activity - only while something is fullscreen,
     * which is also where Chrome allows it.
     */
    private static final String ORIENTATION_JS = "(function(){"
            + "if(!window.screen||!screen.orientation||!window.JellyBridge)return;"
            + "var o=screen.orientation;"
            + "o.lock=function(t){var f=document.fullscreenElement||document.webkitFullscreenElement;"
            + "if(!f)return Promise.reject(new DOMException("
            + "'The page needs to be fullscreen in order to call screen.orientation.lock().',"
            + "'SecurityError'));"
            + "JellyBridge.postMessage('orient:lock:'+String(t));return Promise.resolve();};"
            + "o.unlock=function(){JellyBridge.postMessage('orient:unlock');};})()";

    private void installOrientationLock() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            return;
        }
        try {
            WebViewCompat.addDocumentStartJavaScript(this, ORIENTATION_JS,
                    Collections.singleton("*"));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot add orientation script: " + e);
        }
    }

    private Scriptlets mScriptlets;

    /** Re-reads the blocker's settings: switched in Settings or per site. */
    public void updateContentBlocking() {
        if (mScriptlets != null) {
            mScriptlets.update();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        // The blocker may have been switched in Settings meanwhile.
        updateContentBlocking();
        if (mWebApis != null) {
            mWebApis.updateEffects();
        }
        applyDarkMode();
    }

    public void init(WebViewExtActivity activity, UrlBarController urlBarController,
                     ProgressBar progressBar, boolean incognito) {
        mActivity = activity;
        mIncognito = incognito;
        // First of all: a profile can only be set on an untouched WebView.
        mPrivateProfile = incognito && PrivateProfile.attach(this);
        if (!mPrivateProfile) {
            PrivateProfile.deleteLeftovers();
        }
        ChromeClient chromeClient = new ChromeClient(activity, incognito,
                urlBarController, progressBar);
        setWebChromeClient(chromeClient);
        setWebViewClient(new WebClient(urlBarController));
        setup();
        // ON-FireLOS: one more tab the assistant can see and control.
        Tabs.register(activity, this, incognito);
    }

    public Bitmap getSnap() {
        measure(MeasureSpec.makeMeasureSpec(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        layout(0, 0, getMeasuredWidth(), getMeasuredHeight());
        setDrawingCacheEnabled(true);
        buildDrawingCache();
        int size = getMeasuredWidth() > getMeasuredHeight() ?
                getMeasuredHeight() : getMeasuredWidth();
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        int height = bitmap.getHeight();
        canvas.drawBitmap(bitmap, 0, height, paint);
        draw(canvas);
        return bitmap;
    }

    public boolean isIncognito() {
        return mIncognito;
    }

    private boolean mPrivateProfile;

    /** True if this private tab runs in its own, deleted-afterwards profile. */
    public boolean hasPrivateProfile() {
        return mPrivateProfile;
    }

    private boolean mReleased;

    /**
     * Destroys the WebView; the last private one takes its profile along.
     * closing: the tab goes away for good, so a private session ends now and
     * not only once a rebuilt tab has had the chance to pick it up again.
     */
    public void release(boolean closing) {
        // Renderer loss and onDestroy both get here for the same WebView.
        if (mReleased) {
            return;
        }
        mReleased = true;
        Tabs.unregister(this);
        mPageListeners.clear();
        if (mWebApis != null) {
            mWebApis.release();
        }
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
        }
        destroy();
        if (mPrivateProfile) {
            mPrivateProfile = false;
            PrivateProfile.detach(closing);
        }
    }

    /**
     * Dark pages. Sites with a dark theme of their own get to use it
     * (prefers-color-scheme: dark), all others are darkened by the engine.
     * For an app targeting API 28 this is setForceDark; the newer algorithmic
     * darkening only applies from API 33 targets on.
     */
    @SuppressWarnings("deprecation")
    public void applyDarkMode() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            return;
        }
        boolean dark = PrefsUtils.getDarkPages(getContext());
        WebSettingsCompat.setForceDark(getSettings(), dark
                ? WebSettingsCompat.FORCE_DARK_ON : WebSettingsCompat.FORCE_DARK_OFF);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
            WebSettingsCompat.setForceDarkStrategy(getSettings(), WebSettingsCompat
                    .DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING);
        }
    }

    public void setDesktopMode(boolean desktopMode) {
        mDesktopMode = desktopMode;
        WebSettings settings = getSettings();
        settings.setUserAgentString(desktopMode ? mDesktopUserAgent : mMobileUserAgent);
        settings.setUseWideViewPort(desktopMode);
        settings.setLoadWithOverviewMode(desktopMode);
        reload();
    }

    public boolean isDesktopMode() {
        return mDesktopMode;
    }

    /**
     * Pull-to-refresh may only start when nothing under the finger can still
     * scroll up. The page itself is easy (getScrollY), an inner scroller - a
     * chat, a mail list, a web app's main pane - is invisible from here. This
     * listener tells us, on every touch, whether the touched element or one of
     * its ancestors is scrolled down.
     */
    private static final String PTR_GUARD_JS = "(function(){"
            + "if(window.__jellyPtr||!window.JellyBridge)return;window.__jellyPtr=1;"
            + "document.addEventListener('touchstart',function(e){"
            + "for(var n=e.target;n&&n.nodeType==1;n=n.parentElement){"
            + "if(n.scrollTop>0&&n!==document.scrollingElement){"
            + "JellyBridge.postMessage('ptr:1');return;}}"
            + "JellyBridge.postMessage('ptr:0');},{passive:true,capture:true});})()";

    // Written by the bridge on the UI thread, read there too.
    private boolean mInnerScrolled;

    public void injectPullToRefreshGuard() {
        if (getSettings().getJavaScriptEnabled()) {
            evaluateJavascript(PTR_GUARD_JS, null);
        }
    }

    public boolean canPageScrollUp() {
        return getScrollY() > 0 || mInnerScrolled;
    }

    /**
     * Picture in picture for a video playing in the page, not only for one in
     * fullscreen. The page tells us which video is playing - with sound, and
     * large enough to be the thing being watched rather than an ad or a
     * background loop - so that leaving the browser can go straight into a
     * floating window: there is no time for an asynchronous question then.
     * Videos inside cross-origin frames are not seen; fullscreen still covers
     * those.
     */
    private static final String PICK_VIDEO_JS = "function(){"
            + "var b=null,ba=0,vs=document.querySelectorAll('video');"
            + "for(var i=0;i<vs.length;i++){var v=vs[i];"
            + "if(v.paused||v.ended||v.muted||v.volume==0||!v.videoWidth)continue;"
            + "var r=v.getBoundingClientRect(),a=r.width*r.height;"
            + "if(a>ba){ba=a;b=v;}}"
            + "return ba>=40000?b:null;}";

    private static final String VIDEO_WATCH_JS = "(function(){"
            + "if(window.__jellyVid||!window.JellyBridge)return;window.__jellyVid=1;"
            + "var pick=" + PICK_VIDEO_JS + ",last=null,t=0;"
            + "function scan(e){if(e&&e.type=='timeupdate'){var n=Date.now();"
            + "if(n-t<1000)return;t=n;}"
            + "var v=pick(),s=v?v.videoWidth+'x'+v.videoHeight:'';"
            + "if(s!=last){last=s;JellyBridge.postMessage('video:'+s);}}"
            + "['play','playing','pause','ended','emptied','volumechange','timeupdate']"
            + ".forEach(function(n){document.addEventListener(n,scan,true);});scan();"
            // A video taken out of the page pauses unheard by the document: while one is
            // thought to play, look again every second; the timer ends with the video.
            + "var iv=0;function watch(){if(last&&!iv)iv=setInterval(function(){scan();"
            + "if(!last){clearInterval(iv);iv=0;}},1000);}"
            + "document.addEventListener('playing',watch,true);watch();})()";

    // The video covers the page while the window is small. Everything else is
    // hidden rather than stacked over, and transforms on its ancestors are
    // lifted, because they would pin a fixed element to the ancestor instead
    // of the viewport.
    private static final String PAGE_PIP_ON_JS = "(function(){"
            + "var v=(" + PICK_VIDEO_JS + ")();if(!v)return;"
            + "v.setAttribute('data-jelly-pip','');"
            + "for(var p=v.parentElement;p;p=p.parentElement)p.setAttribute('data-jelly-pip-up','');"
            + "var s=document.createElement('style');s.id='jelly-pip';"
            + "s.textContent='html,body{background:#000!important;overflow:hidden!important}"
            + "body *{visibility:hidden!important}"
            + "[data-jelly-pip-up]{transform:none!important;filter:none!important;"
            + "contain:none!important;will-change:auto!important}"
            + "video[data-jelly-pip]{visibility:visible!important;position:fixed!important;"
            + "left:0!important;top:0!important;width:100vw!important;height:100vh!important;"
            + "max-width:none!important;max-height:none!important;margin:0!important;"
            + "transform:none!important;object-fit:contain!important;background:#000!important;"
            + "z-index:2147483647!important}';"
            + "document.documentElement.appendChild(s);})()";

    private static final String PAGE_PIP_OFF_JS = "(function(){"
            + "var s=document.getElementById('jelly-pip');if(s)s.remove();"
            + "document.querySelectorAll('[data-jelly-pip],[data-jelly-pip-up]').forEach("
            + "function(e){e.removeAttribute('data-jelly-pip');"
            + "e.removeAttribute('data-jelly-pip-up');});})()";

    // Sites tell a picture in picture window from the window size. YouTube
    // compares outerWidth x outerHeight with the largest size it has seen,
    // calls a much smaller window "picture in picture", and pauses every
    // video not cleared for background play - and, having missed the way
    // back, kept pausing after the window was full size again, until a
    // reload. While the window is small the page is shown the size it had
    // before; the real getters come back afterwards.
    private static final String FREEZE_SIZE_JS = "(function(){"
            + "if(window.__jellySize)return;var w=outerWidth,h=outerHeight;"
            + "window.__jellySize={w:Object.getOwnPropertyDescriptor(window,'outerWidth'),"
            + "h:Object.getOwnPropertyDescriptor(window,'outerHeight')};"
            + "Object.defineProperty(window,'outerWidth',{get:function(){return w;},"
            + "configurable:true,enumerable:true});"
            + "Object.defineProperty(window,'outerHeight',{get:function(){return h;},"
            + "configurable:true,enumerable:true});})()";

    private static final String THAW_SIZE_JS = "(function(){"
            + "var s=window.__jellySize;if(!s)return;delete window.__jellySize;"
            + "if(s.w)Object.defineProperty(window,'outerWidth',s.w);"
            + "if(s.h)Object.defineProperty(window,'outerHeight',s.h);})()";

    public void setWindowSizeFrozen(boolean frozen) {
        evaluateJavascript(frozen ? FREEZE_SIZE_JS : THAW_SIZE_JS, null);
    }

    // Play/pause from the floating window: the video laid over the page, the
    // one in fullscreen, or failing those the first one in the page.
    private static final String TOGGLE_VIDEO_JS = "(function(){"
            + "var v=document.querySelector('video[data-jelly-pip]');"
            + "if(!v){var f=document.fullscreenElement||document.webkitFullscreenElement;"
            + "v=f&&(f.tagName=='VIDEO'?f:f.querySelector('video'));}"
            + "if(!v)v=document.querySelector('video');if(!v)return '';"
            + "if(v.paused)v.play();else v.pause();return v.paused?'paused':'playing';})()";

    /** Calls back with true if the video now plays. */
    public void toggleVideo(ValueCallback<Boolean> result) {
        evaluateJavascript(TOGGLE_VIDEO_JS,
                value -> result.onReceiveValue(value != null && value.contains("playing")));
    }

    // Written by the bridge on the UI thread, read there too.
    private String mPlayingVideo = "";

    public void injectVideoWatch() {
        if (getSettings().getJavaScriptEnabled()) {
            evaluateJavascript(VIDEO_WATCH_JS, null);
        }
    }

    /** "WIDTHxHEIGHT" of the video playing in the page, or "" if none. */
    public String getPlayingVideo() {
        return mPlayingVideo;
    }

    private float mScaleBeforePip;

    @SuppressWarnings("deprecation")
    public void setPagePip(boolean on) {
        evaluateJavascript(on ? PAGE_PIP_ON_JS : PAGE_PIP_OFF_JS, null);
        // A page without a mobile viewport is rescaled to the small window,
        // and Chromium keeps that zoom when the window grows again. Put it
        // back once the full-size layout has settled.
        if (on) {
            mScaleBeforePip = getScale();
        } else if (mScaleBeforePip > 0) {
            final float before = mScaleBeforePip;
            mScaleBeforePip = 0;
            postDelayed(() -> {
                float now = getScale();
                if (now > 0 && Math.abs(now - before) > 0.01f) {
                    zoomBy(before / now);
                }
            }, 600);
        }
    }

    // Read by the content blocker on a WebView worker thread.
    private volatile String mPageHost;

    void setPageHost(String host) {
        mPageHost = host;
        // A new document never inherits the last one's screen orientation.
        if (mActivity != null) {
            mActivity.unlockPageOrientation();
        }
        // A new document; the old one's video is gone with it.
        mPlayingVideo = "";
    }

    public String getPageHost() {
        return mPageHost;
    }

    public void setWebAppScope(String scope) {
        mWebAppScope = scope;
    }

    public String getWebAppScope() {
        return mWebAppScope;
    }

    // ON-FireLOS: page loads, for the assistant's browser control
    // (control/Commands). WebClient and ChromeClient report here; whoever waits
    // for a page listens for as long as it waits.
    public static final int PAGE_STARTED = 1;
    public static final int PAGE_FINISHED = 2;
    public static final int PAGE_PROGRESS = 3;
    /** The address changed, also within the document (history.pushState). */
    public static final int PAGE_HISTORY = 4;

    public interface PageListener {
        void onPageEvent(int event, String url, int progress);
    }

    private final List<PageListener> mPageListeners = new ArrayList<>();
    private boolean mLoading;

    public void addPageListener(PageListener listener) {
        mPageListeners.add(listener);
    }

    public void removePageListener(PageListener listener) {
        mPageListeners.remove(listener);
    }

    void notifyPage(int event, String url, int progress) {
        if (event == PAGE_STARTED) {
            mLoading = true;
        } else if (event == PAGE_FINISHED) {
            mLoading = false;
        }
        if (mPageListeners.isEmpty()) {
            return;
        }
        for (PageListener listener : new ArrayList<>(mPageListeners)) {
            listener.onPageEvent(event, url, progress);
        }
    }

    /** Started loading, and neither finished nor at 100% yet. */
    public boolean isLoading() {
        return mLoading && getProgress() < 100;
    }

    // ON-FireLOS: the assistant's hidden tab (control/Tabs).
    private boolean mBackground;
    private Runnable mOnBackgroundGone;

    /**
     * Sets up the assistant's hidden tab instead of init(): a WebView of the
     * app with no window, no address bar and nobody to ask. Same settings,
     * user agent and profile as a normal tab. JavaScript is always on, the
     * control script needs it. Links open in the tab itself, not in a new
     * window or another app; dialogs, permission requests and downloads are
     * declined, and the page APIs of WebApis are left out - they need a window
     * to ask in. onRendererGone runs when the renderer died: the tab must go.
     */
    public void initBackground(Runnable onRendererGone) {
        mBackground = true;
        mOnBackgroundGone = onRendererGone;
        setWebChromeClient(new BackgroundChromeClient());
        setWebViewClient(new WebClient(null));
        setup();
        getSettings().setJavaScriptEnabled(true);
        getSettings().setSupportMultipleWindows(false);
    }

    public boolean isBackground() {
        return mBackground;
    }

    /** From WebClient: the hidden tab's renderer is gone. */
    void onBackgroundRendererGone() {
        if (mOnBackgroundGone != null) {
            mOnBackgroundGone.run();
        }
    }

    private static final class BackgroundChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int progress) {
            if (view instanceof WebViewExt) {
                ((WebViewExt) view).notifyPage(PAGE_PROGRESS, null, progress);
            }
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                  JsPromptResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String url, String message,
                                        JsResult result) {
            // Leaving is fine: nobody could answer the question.
            result.confirm();
            return true;
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                       GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            request.deny();
        }

        @Override
        public void onShowCustomView(View view, WebChromeClient.CustomViewCallback callback) {
            callback.onCustomViewHidden();
        }
    }

    public String getUserAgent() {
        return getSettings().getUserAgentString();
    }

    Map<String, String> getRequestHeaders() {
        return mRequestHeaders;
    }
}
