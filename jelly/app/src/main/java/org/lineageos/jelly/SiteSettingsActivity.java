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

import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import org.lineageos.jelly.webview.SiteSettings;
import org.lineageos.jelly.webview.SiteSheet;

import java.util.ArrayList;
import java.util.List;

/** Settings > Site settings: every site that has asked for something. */
public class SiteSettingsActivity extends AppCompatActivity {

    private final List<String> mOrigins = new ArrayList<>();
    private ArrayAdapter<String> mAdapter;
    private TextView mEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TypedValue size = new TypedValue();
        getTheme().resolveAttribute(R.attr.actionBarSize, size, true);
        TypedValue primary = new TypedValue();
        getTheme().resolveAttribute(R.attr.colorPrimary, primary, true);
        Toolbar toolbar = new Toolbar(this);
        toolbar.setBackgroundColor(primary.data);
        root.addView(toolbar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                TypedValue.complexToDimensionPixelSize(size.data,
                        getResources().getDisplayMetrics())));
        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_back);
        toolbar.setNavigationOnClickListener(v -> finish());
        setTitle(R.string.site_settings_title);

        mEmpty = new TextView(this);
        mEmpty.setText(R.string.site_settings_empty);
        mEmpty.setGravity(Gravity.CENTER);
        mEmpty.setTextAppearance(android.R.style.TextAppearance_Material_Body1);
        int pad = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 32,
                getResources().getDisplayMetrics());
        mEmpty.setPadding(pad, pad, pad, pad);
        root.addView(mEmpty);

        ListView list = new ListView(this);
        mAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(mAdapter);
        list.setOnItemClickListener((parent, view, position, id) ->
                SiteSheet.show(this, mOrigins.get(position), null, this::load));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        SiteSettings.sites(this, sites -> {
            mOrigins.clear();
            mOrigins.addAll(sites);
            mAdapter.clear();
            for (String origin : mOrigins) {
                mAdapter.add(SiteSettings.host(origin));
            }
            mEmpty.setVisibility(mOrigins.isEmpty() ? TextView.VISIBLE : TextView.GONE);
        });
    }
}
