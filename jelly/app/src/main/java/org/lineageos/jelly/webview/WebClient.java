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

import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import com.google.android.material.snackbar.Snackbar;
import androidx.appcompat.app.AlertDialog;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.webkit.HttpAuthHandler;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.lineageos.jelly.IntentFilterCompat;
import org.lineageos.jelly.R;
import org.lineageos.jelly.ui.UrlBarController;
import org.lineageos.jelly.utils.IntentUtils;
import org.lineageos.jelly.utils.UrlUtils;
import org.lineageos.jelly.webapp.WebAppManifest;

import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

class WebClient extends WebViewClient {
    private UrlBarController mUrlBarController;

    WebClient(UrlBarController urlBarController) {
        super();
        mUrlBarController = urlBarController;
    }

    @Override
    public void onPageStarted(WebView view, String url, Bitmap favicon) {
        super.onPageStarted(view, url, favicon);
        if (view instanceof WebViewExt) {
            ((WebViewExt) view).setPageHost(Uri.parse(url).getHost());
        }
        // None in the assistant's hidden tab.
        if (mUrlBarController != null) {
            mUrlBarController.onPageLoadStarted(url);
        }
        if (view.getContext() instanceof WebViewExtActivity) {
            ((WebViewExtActivity) view.getContext()).onPageStartedLoading(url);
        }
        if (view instanceof WebViewExt) {
            ((WebViewExt) view).notifyPage(WebViewExt.PAGE_STARTED, url, 0);
        }
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (mUrlBarController != null) {
            mUrlBarController.onPageLoadFinished(view.getContext(), view.getCertificate());
        }
        if (view.getContext() instanceof WebViewExtActivity) {
            ((WebViewExtActivity) view.getContext()).onPageFinishedLoading(url);
        }
        if (view instanceof WebViewExt) {
            ((WebViewExt) view).notifyPage(WebViewExt.PAGE_FINISHED, url, 100);
        }
    }

    @Override
    public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
        super.doUpdateVisitedHistory(view, url, isReload);
        // Also for navigation inside the document, which starts no load.
        if (view instanceof WebViewExt) {
            ((WebViewExt) view).notifyPage(WebViewExt.PAGE_HISTORY, url, 0);
        }
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        // Without this, a renderer killed by the low memory killer - routine on
        // a 2 GB device with a few tabs open - crashes the browser itself.
        // The assistant's hidden tab has no window to rebuild it; it just goes.
        if (view instanceof WebViewExt && ((WebViewExt) view).isBackground()) {
            ((WebViewExt) view).onBackgroundRendererGone();
            return true;
        }
        if (view.getContext() instanceof WebViewExtActivity && view instanceof WebViewExt) {
            ((WebViewExtActivity) view.getContext()).onRendererGone((WebViewExt) view,
                    detail.didCrash());
            return true;
        }
        return false;
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        // Runs on a WebView worker thread; the lookup is lock-free. The page
        // host comes from a field - view.getUrl() is UI thread only.
        String pageHost = view instanceof WebViewExt ? ((WebViewExt) view).getPageHost() : null;
        if (!request.isForMainFrame() && !ContentBlocker.isAllowedSite(pageHost)
                && ContentBlocker.isBlocked(request.getUrl().getHost())) {
            return ContentBlocker.emptyResponse();
        }
        return super.shouldInterceptRequest(view, request);
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        if (request.isForMainFrame()) {
            WebViewExt webViewExt = (WebViewExt) view;
            String url = request.getUrl().toString();
            boolean needsLookup = request.hasGesture()
                    || !TextUtils.equals(url, webViewExt.getLastLoadedUrl());
            // Inside an installed web app, its own pages stay in it instead of
            // being handed to a native app that claims the same links.
            String scope = webViewExt.getWebAppScope();
            if (WebAppManifest.isInScope(scope, url)) {
                needsLookup = false;
            }

            // The hidden tab never hands a link to another app.
            if (!webViewExt.isIncognito()
                    && !webViewExt.isBackground()
                    && needsLookup
                    && !request.isRedirect()
                    && startActivityForUrl(view, url)) {
                return true;
            } else if (!webViewExt.getRequestHeaders().isEmpty()) {
                webViewExt.followUrl(url);
                return true;
            }
        }

        return false;
    }

    @Override
    public void onReceivedHttpAuthRequest(WebView view,
                                          HttpAuthHandler handler, String host, String realm) {
        Context context = view.getContext();
        if (!(context instanceof android.app.Activity)) {
            // The hidden tab: no window to ask in.
            handler.cancel();
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        LayoutInflater layoutInflater = LayoutInflater.from(context);
        View dialogView = layoutInflater.inflate(R.layout.auth_dialog, new LinearLayout(context));
        EditText username = dialogView.findViewById(R.id.username);
        EditText password = dialogView.findViewById(R.id.password);
        TextView auth_detail = dialogView.findViewById(R.id.auth_detail);
        String text = context.getString(R.string.auth_dialog_detail, view.getUrl());
        auth_detail.setText(text);
        builder.setView(dialogView)
                .setTitle(R.string.auth_dialog_title)
                .setPositiveButton(R.string.auth_dialog_login,
                        (dialog, whichButton) -> handler.proceed(
                                username.getText().toString(), password.getText().toString()))
                .setNegativeButton(android.R.string.cancel,
                        (dialog, whichButton) -> handler.cancel())
                .setOnDismissListener(dialog -> handler.cancel())
                .show();
    }

    private boolean startActivityForUrl(WebView view, String url) {
        Intent intent;
        Context context = view.getContext();
        try {
            intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
        } catch (URISyntaxException ex) {
            return false;
        }

        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        intent.setComponent(null);
        intent.setSelector(null);

        Matcher m = UrlUtils.ACCEPTED_URI_SCHEMA.matcher(url);
        if (m.matches()) {
            Intent chooserIntent = makeHandlerChooserIntent(context, intent, url);
            if (chooserIntent != null) {
                intent = chooserIntent;
            } else {
                // There only are browsers for this URL, handle it ourselves
                return false;
            }
        } else {
            String packageName = intent.getPackage();
            if (packageName != null
                    && context.getPackageManager().resolveActivity(intent, 0) == null) {
                // Explicit intent, but app is not installed - try to redirect to Play Store
                Uri storeUri = Uri.parse("market://search?q=pname:" + packageName);
                intent = new Intent(Intent.ACTION_VIEW, storeUri)
                        .addCategory(Intent.CATEGORY_BROWSABLE);
            }
        }

        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            Snackbar.make(view, context.getString(R.string.error_no_activity_found),
                    Snackbar.LENGTH_LONG).show();
        }
        return false;
    }

    private Intent makeHandlerChooserIntent(Context context, Intent intent, String url) {
        final PackageManager pm = context.getPackageManager();
        final List<ResolveInfo> activities = pm.queryIntentActivities(intent,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.GET_RESOLVED_FILTER);
        if (activities == null || activities.isEmpty()) {
            return null;
        }

        final ArrayList<Intent> chooserIntents = new ArrayList<>();
        final String ourPackageName = context.getPackageName();

        activities.sort(new ResolveInfo.DisplayNameComparator(pm));

        for (ResolveInfo resolveInfo : activities) {
            IntentFilter filter = resolveInfo.filter;
            ActivityInfo info = resolveInfo.activityInfo;
            if (!info.enabled || !info.exported) {
                continue;
            }
            if (filter == null) {
                continue;
            }
            if (IntentFilterCompat.filterIsBrowser(filter)
                    && !TextUtils.equals(info.packageName, ourPackageName)) {
                continue;
            }

            Intent targetIntent = new Intent(intent);
            targetIntent.setPackage(info.packageName);
            chooserIntents.add(targetIntent);
        }

        if (chooserIntents.isEmpty()) {
            return null;
        }

        final Intent lastIntent = chooserIntents.remove(chooserIntents.size() - 1);
        if (chooserIntents.isEmpty()) {
            // there was only one, no need to show the chooser
            return TextUtils.equals(lastIntent.getPackage(), ourPackageName) ? null : lastIntent;
        }

        // Only to this app, and only to the window the link was tapped in.
        Intent changeIntent = new Intent(IntentUtils.urlResolvedAction(context))
                .setPackage(context.getPackageName())
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(IntentUtils.EXTRA_URL, url);
        PendingIntent pi = PendingIntent.getBroadcast(context, 0, changeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_ONE_SHOT);

        Intent chooserIntent = Intent.createChooser(lastIntent, null);
        chooserIntent.putExtra(Intent.EXTRA_INITIAL_INTENTS,
                chooserIntents.toArray(new Intent[chooserIntents.size()]));
        chooserIntent.putExtra(Intent.EXTRA_CHOOSER_REFINEMENT_INTENT_SENDER, pi.getIntentSender());
        return chooserIntent;
    }
}
