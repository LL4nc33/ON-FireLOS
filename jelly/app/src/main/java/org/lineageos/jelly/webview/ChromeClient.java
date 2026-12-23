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

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Message;
import android.net.Uri;
import android.view.View;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import org.lineageos.jelly.R;
import org.lineageos.jelly.history.HistoryProvider;
import org.lineageos.jelly.ui.UrlBarController;
import org.lineageos.jelly.utils.TabUtils;

import java.util.ArrayList;
import java.util.List;

class ChromeClient extends WebChromeClientCompat {
    private final WebViewExtActivity mActivity;
    private final boolean mIncognito;

    private final UrlBarController mUrlBarController;
    private final ProgressBar mProgressBar;
    private AlertDialog mLocationPrompt;
    private AlertDialog mMediaPrompt;
    private static final String MEDIA_PREFS = "site_media";

    ChromeClient(WebViewExtActivity activity, boolean incognito,
                 UrlBarController urlBarController, ProgressBar progressBar) {
        super();
        mActivity = activity;
        mIncognito = incognito;
        mUrlBarController = urlBarController;
        mProgressBar = progressBar;
    }

    @Override
    public void onProgressChanged(WebView view, int progress) {
        mProgressBar.setVisibility(progress == 100 ? View.INVISIBLE : View.VISIBLE);
        mProgressBar.setProgress(progress == 100 ? 0 : progress);
        mActivity.onLoadProgress(progress);
        if (view instanceof WebViewExt) {
            ((WebViewExt) view).notifyPage(WebViewExt.PAGE_PROGRESS, null, progress);
        }
        super.onProgressChanged(view, progress);
    }

    @Override
    public void onThemeColorChanged(WebView view, int color) {
        mActivity.onThemeColorSet(color);
        super.onThemeColorChanged(view, color);
    }

    @Override
    public void onReceivedTitle(WebView view, String title) {
        mUrlBarController.onTitleReceived(title);
        if (!mIncognito && !Reader.isReaderUrl(view.getUrl())) {
            HistoryProvider.addOrUpdateItem(mActivity.getContentResolver(), title, view.getUrl());
        }
    }

    @Override
    public void onReceivedIcon(WebView view, Bitmap icon) {
        mActivity.onFaviconLoaded(icon);
    }

    @Override
    public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> path,
                                     FileChooserParams params) {
        // The chosen file used to be dropped: the chooser was started without
        // asking for a result, the page never got its file, and because the
        // callback was never answered no second chooser would open either.
        if (!mActivity.showFileChooser(path, params)) {
            Toast.makeText(mActivity, mActivity.getString(R.string.error_no_activity_found),
                    Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    @Override
    public void onGeolocationPermissionsShowPrompt(String origin,
                                                   GeolocationPermissions.Callback callback) {
        // Every site used to get the location without being asked, as soon as
        // the browser itself held the permission. Now each site asks once.
        String host = Uri.parse(origin).getHost();
        mLocationPrompt = new AlertDialog.Builder(mActivity)
                .setTitle(R.string.location_prompt_title)
                .setMessage(mActivity.getString(R.string.location_prompt_message,
                        host != null ? host : origin))
                .setPositiveButton(R.string.location_prompt_allow, (d, w) -> {
                    callback.invoke(origin, true, !mIncognito);
                    if (!mActivity.hasLocationPermission()) {
                        mActivity.requestLocationPermission();
                    }
                })
                .setNegativeButton(R.string.location_prompt_block,
                        (d, w) -> callback.invoke(origin, false, !mIncognito))
                .setOnCancelListener(d -> callback.invoke(origin, false, false))
                .show();
    }

    @Override
    public void onGeolocationPermissionsHidePrompt() {
        if (mLocationPrompt != null && mLocationPrompt.isShowing()) {
            mLocationPrompt.dismiss();
        }
        mLocationPrompt = null;
    }

    @Override
    public void onPermissionRequest(PermissionRequest request) {
        // Camera and microphone used to be refused without a word: the browser
        // held neither permission and never answered. Each site asks once, as
        // for the location; the answer is kept per site (not in incognito).
        List<String> resources = new ArrayList<>();
        List<String> permissions = new ArrayList<>();
        boolean camera = false;
        boolean microphone = false;
        for (String resource : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                resources.add(resource);
                permissions.add(Manifest.permission.CAMERA);
                camera = true;
            } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                resources.add(resource);
                permissions.add(Manifest.permission.RECORD_AUDIO);
                microphone = true;
            }
        }
        if (resources.isEmpty()) {
            request.deny();
            return;
        }
        String origin = request.getOrigin().toString();
        String[] grant = resources.toArray(new String[0]);
        String[] runtime = permissions.toArray(new String[0]);
        SharedPreferences prefs = mActivity.getSharedPreferences(MEDIA_PREFS,
                Context.MODE_PRIVATE);
        String key = origin + (camera ? "|camera" : "") + (microphone ? "|microphone" : "");
        String saved = mIncognito ? null : prefs.getString(key, null);
        if ("allow".equals(saved)) {
            mActivity.requestMediaPermissions(runtime, () -> request.grant(grant),
                    request::deny);
            return;
        }
        if ("block".equals(saved)) {
            request.deny();
            return;
        }
        String host = request.getOrigin().getHost();
        int message = camera && microphone ? R.string.media_prompt_camera_microphone
                : camera ? R.string.media_prompt_camera : R.string.media_prompt_microphone;
        mMediaPrompt = new AlertDialog.Builder(mActivity)
                .setTitle(R.string.media_prompt_title)
                .setMessage(mActivity.getString(message, host != null ? host : origin))
                .setPositiveButton(R.string.location_prompt_allow, (d, w) -> {
                    if (!mIncognito) {
                        prefs.edit().putString(key, "allow").apply();
                    }
                    mActivity.requestMediaPermissions(runtime, () -> request.grant(grant),
                            request::deny);
                })
                .setNegativeButton(R.string.location_prompt_block, (d, w) -> {
                    if (!mIncognito) {
                        prefs.edit().putString(key, "block").apply();
                    }
                    request.deny();
                })
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    @Override
    public void onPermissionRequestCanceled(PermissionRequest request) {
        if (mMediaPrompt != null && mMediaPrompt.isShowing()) {
            mMediaPrompt.dismiss();
        }
        mMediaPrompt = null;
    }

    @Override
    public void onShowCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        mActivity.onShowCustomView(view, callback);
    }

    @Override
    public void onHideCustomView() {
        mActivity.onHideCustomView();
    }

    @Override
    public boolean onCreateWindow(WebView view, boolean isDialog,
                                  boolean isUserGesture, Message resultMsg) {
        WebView.HitTestResult result = view.getHitTestResult();
        String url = result.getExtra();
        TabUtils.openInNewTab(mActivity, url, mIncognito);
        return true;
    }
}
