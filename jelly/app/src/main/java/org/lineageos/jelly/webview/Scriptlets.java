/*
 * Copyright (C) 2026 The ON-FireLOS Project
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

import android.util.Log;
import android.webkit.WebView;

import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Ad blocking that a host list cannot do.
 *
 * YouTube serves its video ads from the same hosts as the videos. What the
 * player plays is decided by fields in the data it receives - the page's
 * initial player response and every later answer from its API. These scripts
 * run before any of the page's own code and take the ad fields out of that
 * data, so the player never learns there was an ad to show. The same idea as
 * the "json-prune" filters of desktop blockers, written for this browser.
 *
 * Only for the listed origins, and only while the content blocker is on and
 * the site is not let through from the menu.
 */
final class Scriptlets {
    private static final String TAG = "Scriptlets";

    private static final String[] YOUTUBE_HOSTS = {
            "m.youtube.com", "www.youtube.com", "music.youtube.com", "youtube.com",
    };

    private static final String YOUTUBE_JS = "(function(){'use strict';"
            // Fields that carry ads in YouTube's player data.
            + "var K=['adPlacements','adSlots','playerAds','adBreakHeartbeatParams'];"
            + "function prune(o){if(!o||typeof o!=='object')return o;try{"
            + "for(var i=0;i<K.length;i++)if(K[i] in o)delete o[K[i]];"
            + "if(o.playerResponse)prune(o.playerResponse);"
            + "if(Array.isArray(o))for(var j=0;j<o.length;j++)"
            + "if(o[j]&&o[j].playerResponse)prune(o[j].playerResponse);"
            + "}catch(e){}return o;}"
            // Answers parsed from text, and answers read with fetch().json().
            + "var p=JSON.parse;JSON.parse=function(){return prune(p.apply(this,arguments));};"
            + "var rj=Response.prototype.json;"
            + "Response.prototype.json=function(){return rj.apply(this,arguments).then(prune);};"
            // The first player response is assigned by an inline script.
            + "var v;try{Object.defineProperty(window,'ytInitialPlayerResponse',"
            + "{configurable:true,get:function(){return v;},set:function(x){v=prune(x);}});}"
            + "catch(e){}"
            // Ad cards in feeds and search results, and the ad slots beside a video.
            + "var css='ytm-promoted-sparkles-web-renderer,ytm-promoted-video-renderer,"
            + "ytm-companion-ad-renderer,ad-slot-renderer,ytm-ad-slot-renderer,"
            + "ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-promoted-sparkles-web-renderer,"
            + "ytm-rich-item-renderer:has(ad-slot-renderer),ytd-rich-item-renderer:has(ytd-ad-slot-renderer),"
            + "panel-ad-header-image-lockup-view-model,#player-ads,.ytp-ad-overlay-container"
            + "{display:none!important}';"
            + "function addCss(){var s=document.createElement('style');s.textContent=css;"
            + "(document.head||document.documentElement).appendChild(s);}"
            + "if(document.documentElement)addCss();"
            + "else document.addEventListener('readystatechange',addCss,{once:true});"
            + "})();";

    // Where YouTube's player runs, embeds included.
    private static final String[] YOUTUBE_PLAYER_HOSTS = {
            "m.youtube.com", "www.youtube.com", "music.youtube.com", "youtube.com",
            "www.youtube-nocookie.com", "youtube-nocookie.com",
    };

    // VP9 and AV1 reported as unplayable, so YouTube serves H.264, which the
    // hardware decodes without dropping frames (VP9 drops frames from 720p on; elsewhere VP9 above 480p
    // only counts as not smooth, see NO_AV1_JS).
    private static final String H264_JS = "(function(){'use strict';"
            + "function no(t){return /vp0?9|av01/i.test(String(t||''));}"
            + "if(window.MediaSource){var i=MediaSource.isTypeSupported.bind(MediaSource);"
            + "MediaSource.isTypeSupported=function(t){return no(t)?false:i(t);};}"
            + "var c=HTMLMediaElement.prototype.canPlayType;"
            + "HTMLMediaElement.prototype.canPlayType=function(t){return no(t)?'':c.call(this,t);};"
            + "var m=navigator.mediaCapabilities;"
            + "if(m&&m.decodingInfo){var d=m.decodingInfo.bind(m);"
            + "m.decodingInfo=function(x){return x&&x.video&&no(x.video.contentType)"
            + "?Promise.resolve({supported:false,smooth:false,powerEfficient:false}):d(x);};}"
            + "})();";

    // No AV1 decoder in this hardware: on every site AV1 is reported as
    // unplayable, so pages pick a format that is decoded in hardware. VP9 above
    // 480p counts as not smooth, so players that ask prefer H.264 or HEVC.
    private static final String NO_AV1_JS = "(function(){'use strict';"
            + "function no(t){return /av01/i.test(String(t||''));}"
            + "if(window.MediaSource){var i=MediaSource.isTypeSupported.bind(MediaSource);"
            + "MediaSource.isTypeSupported=function(t){return no(t)?false:i(t);};}"
            + "var c=HTMLMediaElement.prototype.canPlayType;"
            + "HTMLMediaElement.prototype.canPlayType=function(t){return no(t)?'':c.call(this,t);};"
            + "var m=navigator.mediaCapabilities;"
            + "if(m&&m.decodingInfo){var d=m.decodingInfo.bind(m);"
            + "m.decodingInfo=function(x){if(x&&x.video&&no(x.video.contentType))"
            + "return Promise.resolve({supported:false,smooth:false,powerEfficient:false});"
            // VP9 above 480p: playable, but not the format to prefer.
            + "var v=x&&x.video,vp9=v&&/vp0?9/i.test(String(v.contentType||''))&&(v.height||0)>480;"
            + "return d(x).then(function(r){if(!vp9||!r||!r.supported)return r;"
            + "try{r.smooth=false;r.powerEfficient=false;}catch(e){"
            + "r={supported:true,smooth:false,powerEfficient:false,configuration:r.configuration};}"
            + "return r;});};}"
            + "})();";

    private final WebView mWebView;
    private final List<ScriptHandler> mHandlers = new ArrayList<>();

    Scriptlets(WebView webView) {
        mWebView = webView;
    }

    static boolean isSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
    }

    /** Installs or removes the scripts to match the blocker's settings. */
    void update() {
        for (ScriptHandler h : mHandlers) {
            h.remove();
        }
        mHandlers.clear();
        if (!isSupported()) {
            return;
        }
        Set<String> players = new HashSet<>();
        for (String host : YOUTUBE_PLAYER_HOSTS) {
            players.add("https://" + host);
        }
        try {
            mHandlers.add(WebViewCompat.addDocumentStartJavaScript(mWebView, NO_AV1_JS,
                    Collections.singleton("*")));
            mHandlers.add(WebViewCompat.addDocumentStartJavaScript(mWebView, H264_JS, players));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot add the codec script: " + e);
        }
        if (!ContentBlocker.isEnabled()) {
            return;
        }
        Set<String> origins = new HashSet<>();
        for (String host : YOUTUBE_HOSTS) {
            if (!ContentBlocker.isAllowedSite(host)) {
                origins.add("https://" + host);
            }
        }
        if (origins.isEmpty()) {
            return;
        }
        try {
            mHandlers.add(WebViewCompat.addDocumentStartJavaScript(mWebView, YOUTUBE_JS, origins));
        } catch (RuntimeException e) {
            // A WebView that refuses the script still browses; it only shows ads.
            Log.w(TAG, "Cannot add document start script: " + e);
        }
        Log.i(TAG, "Installed for " + Arrays.toString(origins.toArray()));
    }
}
